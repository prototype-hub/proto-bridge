package com.gaiys.proto;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.gaiys.proto.prototypehub.configuration.properties.PrototypeLicenseProperties;
import com.gaiys.proto.prototypehub.entity.PrototypeInstallationEntity;
import com.gaiys.proto.prototypehub.service.PrototypeInstallationService;
import com.gaiys.proto.prototypehub.service.PrototypeLicenseService;
import com.gaiys.proto.prototypehub.service.license.PrototypeAdvancedFeaturePolicy;
import com.gaiys.proto.prototypehub.service.license.PrototypeCapacityPolicy;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** 真实HTTP和PostgreSQL的安装锁、单调序列、动作权限及实时ADMIN边界。 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.config.import=classpath:application-default.yml",
            "proto.redis.enabled=false",
            "proto.logging.elasticsearch.enabled=false",
            "proto.security.login-encryption-enabled=false",
            "prototype-hub.cleanup.interval-ms=3600000",
            "prototype-hub.capacity.project-limit=-1",
            "prototype-hub.capacity.version-limit=999"
        })
@Testcontainers
class PrototypeLicenseIntegrationTest {
    static final Duration TIMEOUT = Duration.ofSeconds(30);
    static final String PASSWORD = UUID.randomUUID().toString();

    @Container
    static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry p) {
        p.add(
                "spring.r2dbc.url",
                () ->
                        "r2dbc:postgresql://"
                                + DATABASE.getHost()
                                + ":"
                                + DATABASE.getMappedPort(5432)
                                + "/"
                                + DATABASE.getDatabaseName());
        p.add("spring.r2dbc.username", DATABASE::getUsername);
        p.add("spring.r2dbc.password", DATABASE::getPassword);
        p.add("proto.admin.password", () -> PASSWORD);
        p.add("spring.r2dbc.pool.max-size", () -> 6);
        p.add(
                "prototype-hub.license.trusted-public-keys[test]",
                () ->
                        Base64.getEncoder()
                                .encodeToString(
                                        PrototypeLicenseVerificationTest.KEY
                                                .getPublic()
                                                .getEncoded()));
    }

    @Autowired WebTestClient client;
    @Autowired DatabaseClient database;
    @Autowired PrototypeInstallationService installations;
    @Autowired PrototypeLicenseService licenses;
    @Autowired PrototypeLicenseProperties trust;
    @Autowired ObjectProvider<PrototypeCapacityPolicy> capacityPolicies;
    @Autowired ObjectProvider<PrototypeAdvancedFeaturePolicy> featurePolicies;
    String admin, installation;

    @BeforeEach
    void reset() {
        client = client.mutate().responseTimeout(TIMEOUT).build();
        admin = login("admin");
        trust.setTrustedPublicKeys(PrototypeLicenseVerificationTest.trust().getTrustedPublicKeys());
        installations
                .createUpdate()
                .setNull(PrototypeInstallationEntity::getLicenseDocument)
                .setNull(PrototypeInstallationEntity::getLicenseId)
                .setNull(PrototypeInstallationEntity::getLicenseSequence)
                .setNull(PrototypeInstallationEntity::getLicenseFingerprint)
                .setNull(PrototypeInstallationEntity::getLicenseAcceptedAt)
                .setNull(PrototypeInstallationEntity::getLicenseKeyId)
                .setNull(PrototypeInstallationEntity::getFirstTrialAcceptedAt)
                .where(PrototypeInstallationEntity::getId, "default")
                .execute()
                .block(TIMEOUT);
        installation = installations.current().block(TIMEOUT).getInstallationId();
    }

    JsonNode call(HttpMethod method, String path, String token, Object body, int status) {
        var request = client.method(method).uri(path);
        if (token != null) request.header("X-Access-Token", token);
        var response = body == null ? request.exchange() : request.bodyValue(body).exchange();
        var value =
                response.expectStatus()
                        .isEqualTo(status)
                        .expectBody(JsonNode.class)
                        .returnResult()
                        .getResponseBody();
        assertNotNull(value);
        return value;
    }

    JsonNode result(HttpMethod method, String path, String token, Object body) {
        return call(method, path, token, body, 200).path("result");
    }

    String login(String username) {
        return result(
                        HttpMethod.POST,
                        "/authorize/login",
                        null,
                        Map.of("username", username, "password", PASSWORD))
                .path("token")
                .asText();
    }

    JsonNode status() {
        return result(HttpMethod.GET, "/prototype-hub/license", admin, null);
    }

    String document(long sequence) {
        return PrototypeLicenseVerificationTest.sign(
                PrototypeLicenseVerificationTest.payload(installation, sequence));
    }

    JsonNode upload(String document) {
        return result(
                HttpMethod.POST,
                "/prototype-hub/license/_import",
                admin,
                Map.of("document", document));
    }

    @Test
    void missingCredentialKeepsFreeDefaultAndReturnsNoSecrets() throws Exception {
        JsonNode value = status();
        assertEquals("missing", value.path("status").asText());
        assertEquals(installation, value.path("installationId").asText());
        assertTrue(value.path("acceptedCredential").isNull());
        assertTrue(value.path("verifiedEntitlements").isNull());
        assertEquals(5, value.path("freeEntitlements").path("maxProjects").asInt());
        assertEquals(5, value.path("enforcedCapacity").path("projectLimit").asInt());
        String json =
                PrototypeLicenseVerificationTest.MAPPER.writeValueAsString(
                        installations.current().block(TIMEOUT));
        assertFalse(json.contains("statisticsSigningKey"));
        assertFalse(json.contains("licenseDocument"));
        assertFalse(json.contains("firstTrialAcceptedAt"));
    }

    @Test
    void firstValidRelativeTrialStartsOnceEvenWithoutProAndSurvivesReplacementAndReload() {
        assertTrue(status().path("trialActivation").path("startedAt").isNull());
        var invalid = PrototypeLicenseVerificationTest.relativePayload(installation, 1, true);
        invalid.put("trialDurationDays", 31);
        call(
                HttpMethod.POST,
                "/prototype-hub/license/_import",
                admin,
                Map.of("document", PrototypeLicenseVerificationTest.sign(invalid)),
                400);
        assertNull(installations.current().block(TIMEOUT).getFirstTrialAcceptedAt());
        var trial = PrototypeLicenseVerificationTest.relativePayload(installation, 1, true);
        long before = System.currentTimeMillis();
        JsonNode imported = upload(PrototypeLicenseVerificationTest.sign(trial));
        long after = System.currentTimeMillis();
        JsonNode receipt = imported.path("status").path("trialActivation");
        long start = receipt.path("startedAt").asLong();
        assertTrue(start >= before && start <= after);
        assertEquals(
                start
                        + com.gaiys.proto.prototypehub.service.license.PrototypeLicenseVerifier
                                .TRIAL_MILLIS,
                receipt.path("endsAt").asLong());
        assertEquals(start, installations.current().block(TIMEOUT).getFirstTrialAcceptedAt());
        var advanced = imported.path("status").path("advancedEntitlements");
        boolean installed = featurePolicies.getIfAvailable() != null;
        assertEquals(installed, advanced.required("moduleAvailable").booleanValue());
        assertEquals(installed ? "trial" : "module_unavailable", advanced.path("status").asText());
        assertEquals(
                installed
                        ? trial.path("features")
                        : PrototypeLicenseVerificationTest.MAPPER.createArrayNode(),
                advanced.path("features"));
        assertEquals(
                "unchanged",
                upload(PrototypeLicenseVerificationTest.sign(trial)).path("result").asText());
        upload(
                PrototypeLicenseVerificationTest.sign(
                        PrototypeLicenseVerificationTest.relativePayload(installation, 2, true)));
        upload(
                PrototypeLicenseVerificationTest.sign(
                        PrototypeLicenseVerificationTest.relativePayload(installation, 3, false)));
        installations.initialize().block(TIMEOUT);
        assertEquals(
                receipt.path("startedAt").asLong(),
                licenses.current().block(TIMEOUT).trialActivation().startedAt());
        assertEquals(receipt, status().path("trialActivation"));
        assertEnforcedCapacity(status());
    }

    @Test
    void concurrentRelativeTrialImportsShareExactlyOnePersistedStart() {
        String trial =
                PrototypeLicenseVerificationTest.sign(
                        PrototypeLicenseVerificationTest.relativePayload(installation, 1, true));
        var futures =
                java.util.stream.IntStream.range(0, 8)
                        .mapToObj(i -> CompletableFuture.supplyAsync(() -> upload(trial)))
                        .toList();
        var values = futures.stream().map(CompletableFuture::join).toList();
        assertEquals(
                1,
                values.stream()
                        .filter(value -> value.path("result").asText().equals("imported"))
                        .count());
        JsonNode receipt = status().path("trialActivation");
        for (JsonNode value : values)
            assertEquals(receipt, value.path("status").path("trialActivation"));
        assertEquals(
                receipt.path("startedAt").asLong(),
                installations.current().block(TIMEOUT).getFirstTrialAcceptedAt());
    }

    @Test
    void legacyTrialDoesNotStartRelativeClockAndTrustChangesKeepReceipt() {
        var old = PrototypeLicenseVerificationTest.payload(installation, 1);
        old.put("edition", "trial").put("trialEndsAt", System.currentTimeMillis() + 100000);
        upload(PrototypeLicenseVerificationTest.sign(old));
        assertTrue(status().path("trialActivation").path("startedAt").isNull());
        upload(
                PrototypeLicenseVerificationTest.sign(
                        PrototypeLicenseVerificationTest.relativePayload(installation, 2, true)));
        JsonNode receipt = status().path("trialActivation");
        trust.setTrustedPublicKeys(Map.of());
        assertEquals("untrusted", status().path("status").asText());
        assertEquals(receipt, status().path("trialActivation"));
        trust.setTrustedPublicKeys(PrototypeLicenseVerificationTest.trust().getTrustedPublicKeys());
        assertEquals(receipt, status().path("trialActivation"));
    }

    @Test
    void atomicImportAndReplayKeepOriginalAcceptanceAndRespectInstalledPolicy() {
        JsonNode first = upload(document(1));
        assertEquals("imported", first.path("result").asText());
        assertEquals("valid", first.path("status").path("status").asText());
        JsonNode accepted = first.path("status").path("acceptedCredential");
        assertEquals("unchanged", upload(document(1)).path("result").asText());
        assertEquals(accepted, status().path("acceptedCredential"));
        assertEquals(12, status().path("verifiedEntitlements").path("maxProjects").asInt());
        assertEnforcedCapacity(status());
        assertFalse(status().path("verifiedEntitlements").has("orderId"));
        assertFalse(status().toString().contains("signature"));
    }

    private void assertEnforcedCapacity(JsonNode status) {
        var capacity = status.path("enforcedCapacity");
        boolean licensed = capacityPolicies.getIfAvailable() != null;
        assertEquals(licensed ? "license" : "free", capacity.path("source").asText());
        assertEquals(licensed ? 12 : 5, capacity.path("projectLimit").asInt());
        assertEquals(licensed ? 20 : 5, capacity.path("versionLimit").asInt());
    }

    @Test
    void invalidAndStaleImportsPreserveTheLastAcceptedDocument() {
        upload(document(2));
        JsonNode accepted = status().path("acceptedCredential");
        var response =
                call(
                        HttpMethod.POST,
                        "/prototype-hub/license/_import",
                        admin,
                        Map.of("document", document(1)),
                        409);
        assertEquals("PROTOTYPE_HUB_LICENSE_SEQUENCE_CONFLICT", response.path("code").asText());
        var payload = PrototypeLicenseVerificationTest.payload(installation, 2);
        payload.put("customer", "Changed");
        call(
                HttpMethod.POST,
                "/prototype-hub/license/_import",
                admin,
                Map.of("document", PrototypeLicenseVerificationTest.sign(payload)),
                409);
        payload.put("licenseId", "other-lineage");
        call(
                HttpMethod.POST,
                "/prototype-hub/license/_import",
                admin,
                Map.of("document", PrototypeLicenseVerificationTest.sign(payload)),
                409);
        call(
                HttpMethod.POST,
                "/prototype-hub/license/_import",
                admin,
                Map.of("document", "invalid"),
                400);
        assertEquals(accepted, status().path("acceptedCredential"));
    }

    @Test
    void simultaneousSameEnvelopeCreatesOneDurableAcceptance() {
        String document = document(1);
        List<CompletableFuture<JsonNode>> futures =
                java.util.stream.IntStream.range(0, 12)
                        .mapToObj(i -> CompletableFuture.supplyAsync(() -> upload(document)))
                        .toList();
        var values = futures.stream().map(CompletableFuture::join).toList();
        assertEquals(
                1,
                values.stream()
                        .filter(value -> value.path("result").asText().equals("imported"))
                        .count());
        assertEquals(
                11,
                values.stream()
                        .filter(value -> value.path("result").asText().equals("unchanged"))
                        .count());
        assertEquals(1, status().path("acceptedCredential").path("sequence").asLong());
    }

    @Test
    void trustRemovalAndRestorationRevalidatePersistedClaimsWithoutDataLoss() {
        upload(document(1));
        JsonNode accepted = status().path("acceptedCredential");
        trust.setTrustedPublicKeys(Map.of());
        assertEquals("untrusted", status().path("status").asText());
        assertTrue(status().path("verifiedEntitlements").isNull());
        assertEquals(accepted, status().path("acceptedCredential"));
        call(
                HttpMethod.POST,
                "/prototype-hub/license/_import",
                admin,
                Map.of("document", document(2)),
                400);
        trust.setTrustedPublicKeys(PrototypeLicenseVerificationTest.trust().getTrustedPublicKeys());
        installations.initialize().block(TIMEOUT);
        assertEquals("valid", status().path("status").asText());
        assertEquals(accepted, status().path("acceptedCredential"));
    }

    @Test
    void untrustedWrongInstallationAndFutureAreRejectedBeforeAcceptance() {
        trust.setTrustedPublicKeys(Map.of());
        call(
                HttpMethod.POST,
                "/prototype-hub/license/_import",
                admin,
                Map.of("document", document(1)),
                400);
        assertTrue(status().path("acceptedCredential").isNull());
        trust.setTrustedPublicKeys(PrototypeLicenseVerificationTest.trust().getTrustedPublicKeys());
        call(
                HttpMethod.POST,
                "/prototype-hub/license/_import",
                admin,
                Map.of(
                        "document",
                        PrototypeLicenseVerificationTest.sign(
                                PrototypeLicenseVerificationTest.payload(
                                        UUID.randomUUID().toString(), 1))),
                400);
        var payload = PrototypeLicenseVerificationTest.payload(installation, 1);
        payload.put("notBefore", System.currentTimeMillis() + 600000);
        call(
                HttpMethod.POST,
                "/prototype-hub/license/_import",
                admin,
                Map.of("document", PrototypeLicenseVerificationTest.sign(payload)),
                400);
        assertEquals("missing", status().path("status").asText());
    }

    @Test
    void oldTestRecordsAreUnsupportedWithoutClearingInstallationOrAcceptance() throws Exception {
        var old = PrototypeLicenseVerificationTest.payload(installation, 3);
        old.put("licenseId", "old-test-lineage");
        old.put("schemaVersion", 1);
        old.remove("maxVersionsPerProject");
        old.put("baseVersionsPerProject", 5);
        old.putArray("projectVersionGrants");
        String document = PrototypeLicenseVerificationTest.sign(old);
        String canonical =
                new com.gaiys.proto.prototypehub.service.license.PrototypeLicenseVerifier(
                                PrototypeLicenseVerificationTest.MAPPER, trust)
                        .canonical(PrototypeLicenseVerificationTest.MAPPER.readTree(document));
        String fingerprint =
                java.util.HexFormat.of()
                        .formatHex(
                                java.security.MessageDigest.getInstance("SHA-256")
                                        .digest(
                                                canonical.getBytes(
                                                        java.nio.charset.StandardCharsets.UTF_8)));
        installations
                .createUpdate()
                .set(PrototypeInstallationEntity::getLicenseDocument, canonical)
                .set(PrototypeInstallationEntity::getLicenseId, "old-test-lineage")
                .set(PrototypeInstallationEntity::getLicenseSequence, 3L)
                .set(PrototypeInstallationEntity::getLicenseFingerprint, fingerprint)
                .set(PrototypeInstallationEntity::getLicenseAcceptedAt, System.currentTimeMillis())
                .set(PrototypeInstallationEntity::getLicenseKeyId, "test")
                .where(PrototypeInstallationEntity::getId, "default")
                .execute()
                .block(TIMEOUT);
        JsonNode accepted = status().path("acceptedCredential");
        assertEquals("unsupported", status().path("status").asText());
        assertTrue(status().path("verifiedEntitlements").isNull());
        assertEquals(5, status().path("enforcedCapacity").path("versionLimit").asInt());
        assertEquals(installation, status().path("installationId").asText());
        var rejected =
                call(
                        HttpMethod.POST,
                        "/prototype-hub/license/_import",
                        admin,
                        Map.of("document", document),
                        400);
        assertEquals("PROTOTYPE_HUB_LICENSE_SCHEMA_UNSUPPORTED", rejected.path("code").asText());
        rejected =
                call(
                        HttpMethod.POST,
                        "/prototype-hub/license/_import",
                        admin,
                        Map.of("document", document(4)),
                        409);
        assertEquals("PROTOTYPE_HUB_LICENSE_LINEAGE_CONFLICT", rejected.path("code").asText());
        assertEquals(accepted, status().path("acceptedCredential"));
        assertEquals(canonical, installations.current().block(TIMEOUT).getLicenseDocument());
    }

    @Test
    void rotatingKeysStillRequiresMonotoneSequenceWithinTheAcceptedLineage() {
        upload(document(2));
        var accepted = status().path("acceptedCredential");
        var rotated = PrototypeLicenseVerificationTest.keyPair();
        trust.setTrustedPublicKeys(
                Map.of(
                        "rotated",
                        Base64.getEncoder().encodeToString(rotated.getPublic().getEncoded())));
        assertEquals("untrusted", status().path("status").asText());
        String stale =
                PrototypeLicenseVerificationTest.sign(
                        PrototypeLicenseVerificationTest.payload(installation, 1),
                        "rotated",
                        rotated);
        var rejected =
                call(
                        HttpMethod.POST,
                        "/prototype-hub/license/_import",
                        admin,
                        Map.of("document", stale),
                        409);
        assertEquals("PROTOTYPE_HUB_LICENSE_SEQUENCE_CONFLICT", rejected.path("code").asText());
        assertEquals(accepted, status().path("acceptedCredential"));
        String replacement =
                PrototypeLicenseVerificationTest.sign(
                        PrototypeLicenseVerificationTest.payload(installation, 3),
                        "rotated",
                        rotated);
        assertEquals("imported", upload(replacement).path("result").asText());
        assertEquals(2, status().path("verifiedEntitlements").path("schemaVersion").asInt());
        assertEquals(
                20, status().path("verifiedEntitlements").path("maxVersionsPerProject").asInt());
        assertFalse(status().path("verifiedEntitlements").has("projectVersionGrants"));
        assertEquals("unchanged", upload(replacement).path("result").asText());
    }

    @Test
    void projectManagersAndAnonymousCannotReadOrImportInstallationCredentials() {
        call(HttpMethod.GET, "/prototype-hub/license", null, null, 401);
        String key = UUID.randomUUID().toString().replace("-", "");
        result(HttpMethod.POST, "/role", admin, Map.of("id", key, "name", "License boundary test"));
        result(
                HttpMethod.PATCH,
                "/autz-setting",
                admin,
                Map.of(
                        "id",
                        UUID.randomUUID().toString().replace("-", ""),
                        "permission",
                        "prototype-hub-license",
                        "dimensionType",
                        "role",
                        "dimensionTarget",
                        key,
                        "actions",
                        List.of("query", "save"),
                        "state",
                        1));
        String username = "license-" + key;
        String id =
                result(
                                HttpMethod.POST,
                                "/user/detail/_create",
                                admin,
                                Map.of(
                                        "name",
                                        "License boundary test",
                                        "username",
                                        username,
                                        "password",
                                        PASSWORD))
                        .path("id")
                        .asText();
        result(HttpMethod.POST, "/role/" + key + "/users/_bind", admin, List.of(id));
        String token = login(username);
        call(HttpMethod.GET, "/prototype-hub/license", token, null, 403);
        call(
                HttpMethod.POST,
                "/prototype-hub/license/_import",
                token,
                Map.of("document", document(1)),
                403);
        result(HttpMethod.POST, "/role/ADMIN/users/_bind", admin, List.of(id));
        token = login(username);
        assertEquals(
                installation,
                result(HttpMethod.GET, "/prototype-hub/license", token, null)
                        .path("installationId")
                        .asText());
        database.sql("delete from s_dimension_user where dimension_id=:role and user_id=:user")
                .bind("role", "ADMIN")
                .bind("user", id)
                .fetch()
                .rowsUpdated()
                .block(TIMEOUT);
        call(HttpMethod.GET, "/prototype-hub/license", token, null, 403);
    }
}
