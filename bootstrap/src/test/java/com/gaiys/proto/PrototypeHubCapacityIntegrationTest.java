package com.gaiys.proto;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.gaiys.proto.prototypehub.entity.FileCleanupEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeProjectEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeRevisionVideoEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeVersionEntity;
import com.gaiys.proto.prototypehub.exception.PrototypeHubException;
import com.gaiys.proto.prototypehub.service.FileCleanupService;
import com.gaiys.proto.prototypehub.service.PrototypeCreationReceiptService;
import com.gaiys.proto.prototypehub.service.PrototypeDeletionService;
import com.gaiys.proto.prototypehub.service.PrototypeInstallationService;
import com.gaiys.proto.prototypehub.service.PrototypeProjectAccessService;
import com.gaiys.proto.prototypehub.service.PrototypeProjectService;
import com.gaiys.proto.prototypehub.service.PrototypeRetentionService;
import com.gaiys.proto.prototypehub.service.PrototypeRevisionMaterialService;
import com.gaiys.proto.prototypehub.service.PrototypeRevisionMigrationService;
import com.gaiys.proto.prototypehub.service.PrototypeRevisionService;
import com.gaiys.proto.prototypehub.service.PrototypeStorageService;
import com.gaiys.proto.prototypehub.service.PrototypeUploadService;
import com.gaiys.proto.prototypehub.service.PrototypeVersionService;
import com.gaiys.proto.prototypehub.service.content.PrototypeContentProvider;
import com.gaiys.proto.prototypehub.service.license.PrototypeCapacityPolicy;
import com.gaiys.proto.prototypehub.storage.builder.PrototypeManifestBuilder;
import com.gaiys.proto.prototypehub.storage.copy.FixedSnapshotFiles;
import com.gaiys.proto.prototypehub.storage.extractor.SecureZipExtractor;
import com.gaiys.proto.prototypehub.storage.work.FileWork;
import com.gaiys.proto.prototypehub.web.request.ProjectRequest;
import com.gaiys.proto.prototypehub.web.response.PrototypeLicenseStatus.EnforcedCapacity;
import com.gaiys.proto.prototypehub.web.response.PrototypeLicenseStatus.VerifiedEntitlements;
import com.gaiys.proto.system.service.MenuGrantService;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.hswebframework.ezorm.rdb.mapping.ReactiveRepository;
import org.hswebframework.web.api.crud.entity.TransactionManagers;
import org.hswebframework.web.authorization.token.ParsedToken;
import org.hswebframework.web.authorization.token.SimpleParsedToken;
import org.hswebframework.web.system.authorization.api.entity.UserEntity;
import org.hswebframework.web.system.authorization.api.service.reactive.ReactiveUserService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.ReactiveTransaction;
import org.springframework.transaction.ReactiveTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.reactive.TransactionalOperator;
import org.springframework.web.reactive.function.BodyInserters;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Signal;
import reactor.core.publisher.Sinks;
import reactor.test.StepVerifier;

/** 部署容量、持久化身份及创建重试的真实 PostgreSQL/HTTP/文件系统闭环。 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.config.import=classpath:application-default.yml",
            "proto.redis.enabled=false",
            "proto.logging.elasticsearch.enabled=false",
            "proto.security.login-encryption-enabled=false",
            "CORS_ENABLED=true",
            "CORS_ALLOWED_ORIGINS=http://localhost:5173",
            "prototype-hub.cleanup.interval-ms=3600000"
        })
@Testcontainers
@Import(PrototypeHubCapacityIntegrationTest.CapacityConfiguration.class)
class PrototypeHubCapacityIntegrationTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private String actor;
    private String otherActor;
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final Path FILES = temporaryStorage();

    @Container
    static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add(
                "spring.r2dbc.url",
                () ->
                        "r2dbc:postgresql://"
                                + DATABASE.getHost()
                                + ":"
                                + DATABASE.getMappedPort(5432)
                                + "/"
                                + DATABASE.getDatabaseName());
        registry.add("spring.r2dbc.username", DATABASE::getUsername);
        registry.add("spring.r2dbc.password", DATABASE::getPassword);
        registry.add("proto.admin.password", () -> PASSWORD);
        registry.add("prototype-hub.storage.root", () -> FILES.toString());
    }

    @Autowired PrototypeRevisionMaterialService materials;
    @Autowired TestCapacityPolicy capacity;
    @Autowired PrototypeProjectService projects;
    @Autowired PrototypeProjectAccessService access;
    @Autowired ReactiveUserService users;
    @Autowired PrototypeVersionService versions;
    @Autowired PrototypeUploadService uploads;
    @Autowired PrototypeRevisionService revisions;
    @Autowired PrototypeRevisionMigrationService revisionMigration;
    @Autowired PrototypeManifestBuilder manifests;
    @Autowired PrototypeDeletionService deletion;
    @Autowired PrototypeCreationReceiptService receipts;
    @Autowired PrototypeInstallationService installations;
    @Autowired PrototypeStorageService storage;
    @Autowired SecureZipExtractor extractor;
    @Autowired FixedSnapshotFiles snapshotFiles;
    @Autowired FileWork work;
    @Autowired FileCleanupService cleanup;
    @Autowired ReactiveRepository<PrototypeRevisionVideoEntity, String> videoRows;
    @Autowired PrototypeRetentionService retention;

    @Autowired
    @Qualifier(TransactionManagers.reactiveTransactionManager)
    ReactiveTransactionManager transactionManager;

    @Autowired DatabaseClient database;
    @Autowired ApplicationContext context;
    @Autowired WebTestClient client;
    private String admin;

    @BeforeEach
    void isolateBusinessData() throws IOException {
        capacity.setProjectLimit("5");
        capacity.setVersionLimit("5");
        PrototypeHubTestData.clear(database);
        SecureZipExtractor.deleteRecursively(FILES);
        Files.createDirectories(FILES);
        client = client.mutate().responseTimeout(TIMEOUT).build();
        admin =
                response(
                                client.post()
                                        .uri("/authorize/login")
                                        .bodyValue(
                                                Map.of("username", "admin", "password", PASSWORD))
                                        .exchange(),
                                200)
                        .path("result")
                        .path("token")
                        .asText();
        assertFalse(admin.isBlank());
        actor = users.findByUsername("admin").block(TIMEOUT).getId();
        var second = new UserEntity();
        second.setUsername("capacity-other-" + UUID.randomUUID());
        second.setName("Capacity second actor");
        second.setPassword(PASSWORD);
        second.setStatus((byte) 1);
        otherActor = users.addUser(second).block(TIMEOUT).getId();
    }

    @AfterAll
    static void removeFiles() throws IOException {
        SecureZipExtractor.deleteRecursively(FILES);
    }

    @Test
    void optionalContentUsesProjectScopeSharedCapacityAndImmutableRevisions() throws IOException {
        capacity.setProjectLimit("2");
        capacity.setVersionLimit("1");
        project();
        var input = new ProjectRequest("Fixture", null, null, "fixture");
        String id = asAdmin(projects.create(input, actor, "create")).block(TIMEOUT).getId();
        assertEquals(id, asAdmin(projects.create(input, actor, "create")).block(TIMEOUT).getId());
        expectCode(
                asAdmin(projects.create(input("full"), actor)),
                "PROTOTYPE_HUB_PROJECT_LIMIT_REACHED");
        StepVerifier.create(
                        access.actor(otherActor)
                                .flatMap(
                                        user ->
                                                access.requireProject(
                                                        user,
                                                        id,
                                                        PrototypeProjectAccessService.Action.EDIT,
                                                        false)))
                .expectErrorSatisfies(
                        error ->
                                assertEquals(
                                        404,
                                        assertInstanceOf(PrototypeHubException.class, error)
                                                .getStatus()))
                .verify(TIMEOUT);

        var body = new MultipartBodyBuilder();
        body.part("versionName", "raw upload");
        body.part("file", new ByteArrayResource(new byte[] {1})).filename("fixture.sample");
        JsonNode rejected =
                response(
                        client.post()
                                .uri("/prototype-hub/projects/" + id + "/versions")
                                .header("X-Access-Token", admin)
                                .body(BodyInserters.fromMultipartData(body.build()))
                                .exchange(),
                        400);
        assertEquals("PROTOTYPE_HUB_CONTENT_FILE_REQUIRED", rejected.path("code").asText());
        assertEquals(0, versions.usage(id).block(TIMEOUT).versions().used());
        var original =
                asAdmin(uploads.upload(id, "first", null, fixture("one"), actor, "v1"))
                        .block(TIMEOUT);
        expectCode(
                asAdmin(uploads.upload(id, "extra", null, fixture("two"), actor, "v2")),
                "PROTOTYPE_HUB_VERSION_LIMIT_REACHED");
        var changed =
                asAdmin(
                                uploads.update(
                                        original.getId(),
                                        "second",
                                        null,
                                        fixture("two"),
                                        original.getCurrentRevisionId()))
                        .block(TIMEOUT);
        assertNotEquals(original.getCurrentRevisionId(), changed.getCurrentRevisionId());
        assertEquals(1, versions.usage(id).block(TIMEOUT).versions().used());
        assertEquals(
                "one",
                Files.readString(
                        FILES.resolve(original.getStoragePath()).resolveSibling("original.zip")));
        assertEquals(
                "two",
                Files.readString(
                        FILES.resolve(changed.getStoragePath()).resolveSibling("original.zip")));
        expectCode(
                asAdmin(revisionMigration.migrate(changed.getId(), true)),
                "PROTOTYPE_HUB_CONTENT_UNAVAILABLE");
        var fixed = revisions.current(changed).block(TIMEOUT);
        expectCode(
                asAdmin(
                        uploads.createFromSnapshot(
                                changed.getId(),
                                fixed.getId(),
                                fixed.getManifestSha256(),
                                "copy",
                                null,
                                "copy-key",
                                Mono::empty,
                                ignored -> Mono.empty())),
                "PROTOTYPE_HUB_CONTENT_UNAVAILABLE");
        response(
                client.post()
                        .uri(
                                "/prototype-hub/versions/"
                                        + changed.getId()
                                        + "/revisions/"
                                        + fixed.getId()
                                        + "/materials/prototype-source")
                        .header("X-Access-Token", admin)
                        .bodyValue(Map.of("sourceName", "source", "clientRequestId", "source-key"))
                        .exchange(),
                409);
        expectCode(
                asAdmin(
                        uploads.update(
                                original.getId(),
                                "stale",
                                null,
                                fixture("stale"),
                                original.getCurrentRevisionId())),
                "PROTOTYPE_HUB_VERSION_CONFLICT");
    }

    @Test
    void missingProviderDefersExpiryWithoutBlockingOtherProjects() {
        var held =
                asAdmin(projects.create(new ProjectRequest("Held", null, null, "fixture"), actor))
                        .block(TIMEOUT)
                        .getId();
        var version =
                asAdmin(uploads.upload(held, "first", null, fixture("stored"), actor, "v1"))
                        .block(TIMEOUT);
        var empty = project();
        var design = project();
        var legacy = project();
        asAdmin(deletion.deleteVersion(version.getId())).block(TIMEOUT);
        ageVersion(version.getId());
        for (var id : List.of(held, empty, design, legacy)) {
            asAdmin(deletion.deleteProject(id)).block(TIMEOUT);
            ageProject(id);
        }

        // Simulate a database restored after removing a provider, then reinstall it.
        storedType(held, "absent");
        storedType(empty, "absent");
        storedType(design, "ui_design");
        retention.purgeExpired().block(TIMEOUT);
        assertNotNull(versions.findById(version.getId()).block(TIMEOUT));
        assertTrue(
                Files.exists(
                        FILES.resolve(version.getStoragePath()).resolveSibling("original.zip")));
        assertEquals(0, cleanup.createQuery().count().block(TIMEOUT));
        assertNotNull(projects.findById(empty).block(TIMEOUT));
        assertNull(projects.findById(design).block(TIMEOUT));
        assertNull(projects.findById(legacy).block(TIMEOUT));
        assertEquals(2, projects.countForCapacity().block(TIMEOUT));

        storedType(held, "fixture");
        storedType(empty, "fixture");
        retention.purgeExpired().block(TIMEOUT);
        assertNull(versions.findById(version.getId()).block(TIMEOUT));
        assertNull(projects.findById(empty).block(TIMEOUT));
        assertNotNull(projects.findById(held).block(TIMEOUT));
        assertEquals(1, cleanup.createQuery().count().block(TIMEOUT));
    }

    private void storedType(String id, String type) {
        projects.createUpdate()
                .set(PrototypeProjectEntity::getProjectType, type)
                .where(PrototypeProjectEntity::getId, id)
                .execute()
                .block(TIMEOUT);
    }

    @Test
    void projectTypeFiltersApplyBeforePaginationAndRetainLegacyProjectsInTrash() {
        var menus = context.getBean(com.gaiys.proto.system.service.MenuService.class);
        var menu = menus.findById("prototype-hub-fixture").block(TIMEOUT);
        assertNotNull(menu);
        assertEquals("prototype-hub/Fixture", menu.getCode());
        assertEquals("/prototype-hub/fixture", menu.getUrl());
        assertEquals(
                Map.of(
                        "prototype-hub-fixture-project",
                        Set.of("query"),
                        "prototype-hub-fixture-version",
                        Set.of("query"),
                        "prototype-hub-fixture-share",
                        Set.of("query")),
                MenuGrantService.permissions(menu, List.of()));
        var legacy = project();
        database.sql("update p_project set project_type = null where id = :id")
                .bind("id", legacy)
                .fetch()
                .rowsUpdated()
                .block(TIMEOUT);
        var first = project();
        var fixture =
                asAdmin(
                                projects.create(
                                        new ProjectRequest("Fixture", null, null, "fixture"),
                                        actor))
                        .block(TIMEOUT);
        String base = "/prototype-hub/projects";
        assertEquals(3, projectPage(base + "/_query").path("total").asInt());
        var prototypePage = projectPage(base + "/_query?projectType=prototype");
        assertEquals(2, prototypePage.path("total").asInt());
        assertEquals(1, prototypePage.path("data").size());
        assertEquals("prototype", prototypePage.path("data").get(0).path("projectType").asText());
        var typed = projectPage(base + "/_query?projectType=fixture");
        assertEquals(1, typed.path("total").asInt());
        assertEquals(fixture.getId(), typed.path("data").get(0).path("id").asText());
        asAdmin(deletion.deleteProject(first)).block(TIMEOUT);
        asAdmin(deletion.deleteProject(fixture.getId())).block(TIMEOUT);
        var deleted = projectPage(base + "/_deleted/_query?projectType=fixture");
        assertEquals(1, deleted.path("total").asInt());
        assertEquals(fixture.getId(), deleted.path("data").get(0).path("id").asText());
        assertEquals(3, projects.countForCapacity().block(TIMEOUT));
    }

    private JsonNode projectPage(String uri) {
        return response(
                        client.post()
                                .uri(uri)
                                .header("X-Access-Token", admin)
                                .bodyValue(Map.of("pageSize", 1))
                                .exchange(),
                        200)
                .path("result");
    }

    private interface FixturePart extends FilePart {}

    private static FilePart fixture(String content) {
        var part = mock(FixturePart.class);
        when(part.filename()).thenReturn("fixture.sample");
        when(part.content())
                .thenAnswer(
                        ignored ->
                                Flux.just(
                                        new DefaultDataBufferFactory()
                                                .wrap(content.getBytes(StandardCharsets.UTF_8))));
        return part;
    }

    @ParameterizedTest(name = "project limit={0}, version limit={1}")
    @CsvSource({"5,5"})
    void independentLimitsApplyToNewResourcesRestoresAndIdempotentReplay(
            int projectLimit, int versionLimit) throws Exception {
        capacity.setProjectLimit(Integer.toString(projectLimit));
        capacity.setVersionLimit(Integer.toString(versionLimit));
        String project =
                asAdmin(projects.create(input("matrix"), actor, "matrix-project"))
                        .block(TIMEOUT)
                        .getId();
        createProjects(4);
        if (projectLimit == -1) project();
        else
            expectCode(
                    asAdmin(projects.create(input("full"), actor)),
                    "PROTOTYPE_HUB_PROJECT_LIMIT_REACHED");
        assertEquals(
                project,
                asAdmin(projects.create(input("matrix"), actor, "matrix-project"))
                        .block(TIMEOUT)
                        .getId());
        var projectUsage = projects.usage().block(TIMEOUT).projects();
        assertEquals(projectLimit, projectUsage.limit());
        assertEquals(projectLimit == -1 ? 6 : 5, projectUsage.used());
        assertEquals(projectLimit == -1 ? -1 : 0, projectUsage.remaining());
        assertEquals(projectLimit == -1, projectUsage.canCreate());
        assertFalse(projectUsage.overLimit());

        byte[] zip = zip("matrix");
        var first = upload(project, "matrix", zip, "matrix-version").block(TIMEOUT);
        for (int index = 1; index < 5; index++)
            upload(project, "matrix-" + index, zip, null).block(TIMEOUT);
        if (versionLimit == -1) upload(project, "extra", zip, null).block(TIMEOUT);
        else expectCode(upload(project, "full", zip, null), "PROTOTYPE_HUB_VERSION_LIMIT_REACHED");
        assertEquals(
                first.getId(),
                upload(project, "matrix", zip, "matrix-version").block(TIMEOUT).getId());
        var versionUsage = versions.usage(project).block(TIMEOUT).versions();
        assertEquals(versionLimit, versionUsage.limit());
        assertEquals(versionLimit == -1 ? 6 : 5, versionUsage.used());
        assertEquals(versionLimit == -1 ? -1 : 0, versionUsage.remaining());
        assertEquals(versionLimit == -1, versionUsage.canCreate());
        assertFalse(versionUsage.overLimit());
        asAdmin(uploads.update(first.getId(), "updated", null, file(zip("new revision"))))
                .block(TIMEOUT);
        assertEquals(versionUsage.used(), versions.usage(project).block(TIMEOUT).versions().used());
        asAdmin(deletion.deleteVersion(first.getId())).block(TIMEOUT);
        asAdmin(deletion.restoreVersion(first.getId())).block(TIMEOUT);
        assertEquals(versionUsage.used(), versions.usage(project).block(TIMEOUT).versions().used());
        String empty =
                projects.activeQuery()
                        .not(PrototypeProjectEntity::getId, project)
                        .fetchOne()
                        .block(TIMEOUT)
                        .getId();
        asAdmin(deletion.deleteProject(empty)).block(TIMEOUT);
        asAdmin(deletion.restoreProject(empty)).block(TIMEOUT);
        assertEquals(projectUsage.used(), projects.usage().block(TIMEOUT).projects().used());
    }

    @Test
    void recycledProjectDoesNotReleaseItsCapacity() {
        createProjects(5);
        String recycled = projects.activeQuery().fetchOne().block(TIMEOUT).getId();
        asAdmin(deletion.deleteProject(recycled)).block(TIMEOUT);

        var usage = projects.usage().block(TIMEOUT).projects();
        var creation =
                asAdmin(projects.create(input("must-remain-full"), actor))
                        .materialize()
                        .block(TIMEOUT);
        assertAll(
                () -> assertEquals(5, usage.used(), "Recycled projects still occupy capacity"),
                () -> assertEquals(0, usage.remaining()),
                () -> assertFalse(usage.canCreate()),
                () ->
                        assertTrue(
                                creation.isOnError(),
                                "Moving a project to recycle must not allow another creation"),
                () -> {
                    if (creation.isOnError())
                        assertCode(creation.getThrowable(), "PROTOTYPE_HUB_PROJECT_LIMIT_REACHED");
                });
    }

    @Test
    void configuredFiniteLimitsKeepTheLastSlotAtomicAcrossCreationAndRestore() throws Exception {
        capacity.setProjectLimit("2");
        capacity.setVersionLimit("2");
        String project = project();
        String deleted = project();
        asAdmin(deletion.deleteProject(deleted)).block(TIMEOUT);
        var replica =
                context.getAutowireCapableBeanFactory().createBean(PrototypeDeletionService.class);
        assertLastSlot(
                concurrent(
                        List.of(
                                asAdmin(replica.restoreProject(deleted)),
                                asAdmin(projects.create(input("new"), actor)))),
                "PROTOTYPE_HUB_PROJECT_LIMIT_REACHED");
        assertEquals(2, projects.usage().block(TIMEOUT).projects().used());
        assertEquals(2, projects.usage().block(TIMEOUT).projects().limit());

        byte[] zip = zip("finite");
        String version = upload(project, "restore", zip, null).block(TIMEOUT).getId();
        asAdmin(deletion.deleteVersion(version)).block(TIMEOUT);
        upload(project, "active", zip, null).block(TIMEOUT);
        assertLastSlot(
                concurrent(
                        List.of(
                                asAdmin(replica.restoreVersion(version)),
                                upload(project, "new", zip, null))),
                "PROTOTYPE_HUB_VERSION_LIMIT_REACHED");
        assertEquals(2, versions.usage(project).block(TIMEOUT).versions().used());
        assertEquals(2, versions.usage(project).block(TIMEOUT).versions().limit());
    }

    @Test
    void capacityDoesNotGrantAnonymousOrUnprivilegedHttpAccess() {
        capacity.setProjectLimit("5");
        capacity.setVersionLimit("5");
        String project = project();
        client.post()
                .uri("/prototype-hub/projects")
                .bodyValue(Map.of("name", "anonymous"))
                .exchange()
                .expectStatus()
                .isUnauthorized();
        String token =
                response(
                                client.post()
                                        .uri("/authorize/login")
                                        .bodyValue(
                                                Map.of(
                                                        "username",
                                                        users.findById(otherActor)
                                                                .block(TIMEOUT)
                                                                .getUsername(),
                                                        "password",
                                                        PASSWORD))
                                        .exchange(),
                                200)
                        .path("result")
                        .path("token")
                        .asText();
        assertFalse(token.isBlank());
        client.post()
                .uri("/prototype-hub/projects")
                .header("X-Access-Token", token)
                .bodyValue(Map.of("name", "unprivileged"))
                .exchange()
                .expectStatus()
                .isForbidden();
        client.get()
                .uri("/prototype-hub/versions/_usage?projectId=" + project)
                .header("X-Access-Token", token)
                .exchange()
                .expectStatus()
                .isForbidden();
        assertEquals(1, count("p_project"));
    }

    @Test
    void installationIdentitySurvivesConcurrentInitializationAndNewServiceInstances() {
        String original = installations.current().block(TIMEOUT).getInstallationId();
        var replica =
                context.getAutowireCapableBeanFactory()
                        .createBean(PrototypeInstallationService.class);
        assertNotSame(installations, replica);
        List<String> identities =
                Flux.range(0, 8)
                        .flatMap(i -> (i % 2 == 0 ? installations : replica).initialize())
                        .map(row -> row.getInstallationId())
                        .collectList()
                        .block(TIMEOUT);
        assertEquals(List.of(original), identities.stream().distinct().toList());
        assertEquals(1, count("p_installation"));
        assertEquals(original, projects.usage().block(TIMEOUT).installationId());
    }

    @Test
    void independentProjectServicesCannotBothTakeTheLastProjectSlot() {
        createProjects(4);
        // 独立服务实例共用真实连接池；每次创建拥有独立事务，不能依靠 JVM 内锁通过此测试。
        var replica =
                context.getAutowireCapableBeanFactory().createBean(PrototypeProjectService.class);
        assertNotSame(projects, replica);
        var requests = new ArrayList<Mono<PrototypeProjectEntity>>();
        for (int i = 0; i < 8; i++) {
            requests.add(
                    asAdmin((i % 2 == 0 ? projects : replica).create(input("race-" + i), actor)));
        }
        assertLastSlot(concurrent(requests), "PROTOTYPE_HUB_PROJECT_LIMIT_REACHED");
        assertEquals(5, count("p_project"));
        assertFalse(projects.usage().block(TIMEOUT).projects().canCreate());
        assertEquals(0, count("p_creation_receipt"));
    }

    @Test
    void independentUploadServicesCannotBothTakeTheLastVersionSlot() throws Exception {
        String project = project();
        byte[] zip = zip("original");
        for (int i = 0; i < 4; i++) upload(project, "v" + i, zip, null).block(TIMEOUT);
        var replica =
                context.getAutowireCapableBeanFactory().createBean(PrototypeUploadService.class);
        assertNotSame(uploads, replica);
        var requests = new ArrayList<Mono<PrototypeVersionEntity>>();
        for (int i = 0; i < 8; i++) {
            requests.add(
                    asAdmin(
                            (i % 2 == 0 ? uploads : replica)
                                    .upload(project, "race-" + i, null, file(zip), actor)));
        }
        assertLastSlot(concurrent(requests), "PROTOTYPE_HUB_VERSION_LIMIT_REACHED");
        assertEquals(5, count("p_version"));
        assertEquals(5, directoryCount(project));
        assertFalse(versions.usage(project).block(TIMEOUT).versions().canCreate());
    }

    @Test
    void projectRetriesReplayBeforeQuotaAndBindTheKeyToActorAndPayload() {
        createProjects(4);
        var replica =
                context.getAutowireCapableBeanFactory().createBean(PrototypeProjectService.class);
        var results =
                concurrent(
                        List.of(
                                asAdmin(projects.create(input(" project "), actor, "same-key")),
                                asAdmin(replica.create(input("project"), actor, "same-key"))));
        assertTrue(results.stream().allMatch(Signal::isOnNext));
        String id = results.getFirst().get().getId();
        assertEquals(id, results.getLast().get().getId());
        assertEquals(5, count("p_project"));
        assertEquals(1, count("p_creation_receipt"));
        assertEquals(
                id,
                asAdmin(projects.create(input("project"), actor, "same-key"))
                        .block(TIMEOUT)
                        .getId());
        expectCode(
                asAdmin(projects.create(input("different"), actor, "same-key")),
                "PROTOTYPE_HUB_IDEMPOTENCY_CONFLICT");
        asAdmin(deletion.deleteProject(id)).block(TIMEOUT);
        expectCode(
                asAdmin(projects.create(input("project"), actor, "same-key")),
                "PROTOTYPE_HUB_IDEMPOTENCY_CONFLICT");
        assertEquals(5, count("p_project"));
        assertEquals(5, projects.usage().block(TIMEOUT).projects().used());
        expectCode(
                asAdmin(projects.create(input("project"), otherActor, "same-key")),
                "PROTOTYPE_HUB_PROJECT_LIMIT_REACHED");
        capacity.setProjectLimit("6");
        assertNotEquals(
                id,
                asAdmin(projects.create(input("project"), otherActor, "same-key"))
                        .block(TIMEOUT)
                        .getId());
        assertEquals(6, count("p_project"));
        assertEquals(6, projects.usage().block(TIMEOUT).projects().used());
    }

    @Test
    void projectRestoreKeepsItsSlotAtCapacityAndAfterLimitReduction() {
        String id =
                asAdmin(projects.create(input("retained project"), actor, "restore-project"))
                        .block(TIMEOUT)
                        .getId();
        asAdmin(deletion.deleteProject(id)).block(TIMEOUT);
        createProjects(4);
        assertEquals(5, projects.usage().block(TIMEOUT).projects().used());
        capacity.setProjectLimit("4");
        assertTrue(projects.usage().block(TIMEOUT).projects().overLimit());
        var restored = asAdmin(deletion.restoreProject(id)).block(TIMEOUT);
        assertEquals(id, restored.getId());
        assertNull(restored.getDeletedTime());
        assertEquals(
                id,
                asAdmin(projects.create(input("retained project"), actor, "restore-project"))
                        .block(TIMEOUT)
                        .getId());
        expectCode(asAdmin(deletion.restoreProject(id)), "PROTOTYPE_HUB_RESOURCE_ACTIVE");
        assertEquals(5, projects.usage().block(TIMEOUT).projects().used());
        expectCode(
                asAdmin(projects.create(input("still-over-limit"), actor)),
                "PROTOTYPE_HUB_PROJECT_LIMIT_REACHED");
        assertEquals(1, count("p_creation_receipt"));
    }

    @Test
    void projectRestoreDoesNotCompeteWithCreateForItsExistingSlot() {
        String id = project();
        asAdmin(deletion.deleteProject(id)).block(TIMEOUT);
        createProjects(4);
        var replica =
                context.getAutowireCapableBeanFactory().createBean(PrototypeDeletionService.class);
        var results =
                concurrent(
                        List.of(
                                asAdmin(replica.restoreProject(id)),
                                asAdmin(projects.create(input("competing create"), otherActor))));
        assertLastSlot(results, "PROTOTYPE_HUB_PROJECT_LIMIT_REACHED");
        assertEquals(
                id,
                results.stream().filter(Signal::isOnNext).findFirst().orElseThrow().get().getId());
        assertEquals(5, projects.usage().block(TIMEOUT).projects().used());
    }

    @Test
    void expiredProjectKeepsCapacityUntilPendingFilesHaveActuallyBeenDeleted() throws Exception {
        var rows = createProjects(5);
        String project = rows.getFirst().getId();
        var version = upload(project, "retained", zip("retained"), null).block(TIMEOUT);
        Path site = FILES.resolve(version.getStoragePath());
        asAdmin(deletion.deleteVersion(version.getId())).block(TIMEOUT);
        asAdmin(deletion.deleteProject(project)).block(TIMEOUT);
        ageVersion(version.getId());
        ageProject(project);
        assertTrue(retention.purgeVersion(version.getId()).block(TIMEOUT));
        assertFalse(retention.purgeProject(project).block(TIMEOUT));
        assertNotNull(projects.findById(project).block(TIMEOUT));
        assertEquals(5, projects.countForCapacity().block(TIMEOUT));
        assertTrue(Files.exists(site));

        PrototypeStorageService failing = mock(PrototypeStorageService.class);
        when(failing.deleteStoredVersion(anyString(), anyString(), anyString()))
                .thenReturn(Mono.error(new IOException("controlled cleanup failure")));
        var task = cleanup.createQuery().fetchOne().block(TIMEOUT);
        cleanupWorker(failing).attempt(task).block(TIMEOUT);
        assertEquals(1, cleanup.findById(task.getId()).block(TIMEOUT).getAttempts());
        assertFalse(retention.purgeProject(project).block(TIMEOUT));
        assertTrue(Files.exists(site));
        var replica =
                context.getAutowireCapableBeanFactory().createBean(PrototypeProjectService.class);
        assertEquals(5, replica.usage().block(TIMEOUT).projects().used());
        expectCode(
                asAdmin(replica.create(input("cleanup-pending"), actor)),
                "PROTOTYPE_HUB_PROJECT_LIMIT_REACHED");

        cleanup.createUpdate()
                .set(FileCleanupEntity::getNextAttempt, 0L)
                .where(FileCleanupEntity::getProjectId, project)
                .execute()
                .block(TIMEOUT);
        cleanup.retryPending().block(TIMEOUT);
        assertFalse(Files.exists(site));
        assertEquals(0, count("p_file_cleanup"));
        assertTrue(retention.purgeProject(project).block(TIMEOUT));
        assertFalse(retention.purgeProject(project).block(TIMEOUT));
        assertEquals(4, projects.countForCapacity().block(TIMEOUT));
        assertLastSlot(
                concurrent(
                        List.of(
                                asAdmin(projects.create(input("reclaimed-a"), actor)),
                                asAdmin(replica.create(input("reclaimed-b"), actor)))),
                "PROTOTYPE_HUB_PROJECT_LIMIT_REACHED");
        assertEquals(5, projects.countForCapacity().block(TIMEOUT));
    }

    @Test
    void occupiedProjectRestoreKeepsPermissionStateAndRetentionGuards() {
        String project = project();
        asAdmin(deletion.deleteProject(project)).block(TIMEOUT);
        client.post()
                .uri("/prototype-hub/projects/" + project + "/_restore")
                .exchange()
                .expectStatus()
                .isUnauthorized();
        String token =
                response(
                                client.post()
                                        .uri("/authorize/login")
                                        .bodyValue(
                                                Map.of(
                                                        "username",
                                                        users.findById(otherActor)
                                                                .block(TIMEOUT)
                                                                .getUsername(),
                                                        "password",
                                                        PASSWORD))
                                        .exchange(),
                                200)
                        .path("result")
                        .path("token")
                        .asText();
        client.post()
                .uri("/prototype-hub/projects/" + project + "/_restore")
                .header("X-Access-Token", token)
                .exchange()
                .expectStatus()
                .isForbidden();
        ageProject(project);
        client.post()
                .uri("/prototype-hub/projects/" + project + "/_restore")
                .header("X-Access-Token", admin)
                .exchange()
                .expectStatus()
                .isNotFound();
        assertEquals(1, projects.countForCapacity().block(TIMEOUT));
    }

    @Test
    void versionRestoreSharesCapacityLockWithUploadAndKeepsReceiptAndRevision() throws Exception {
        String project = project();
        byte[] zip = zip("retained");
        var original = upload(project, "retained version", zip, "restore-version").block(TIMEOUT);
        String id = original.getId();
        asAdmin(deletion.deleteVersion(id)).block(TIMEOUT);
        for (int index = 0; index < 5; index++)
            upload(project, "active-" + index, zip, null).block(TIMEOUT);
        expectCode(asAdmin(deletion.restoreVersion(id)), "PROTOTYPE_HUB_VERSION_LIMIT_REACHED");
        assertNotNull(versions.findById(id).block(TIMEOUT).getDeletedTime());
        var active =
                versions.activeQuery()
                        .where(PrototypeVersionEntity::getProjectId, project)
                        .fetchOne()
                        .block(TIMEOUT);
        asAdmin(deletion.deleteVersion(active.getId())).block(TIMEOUT);
        var replica =
                context.getAutowireCapableBeanFactory().createBean(PrototypeDeletionService.class);
        assertLastSlot(
                concurrent(
                        List.of(
                                asAdmin(replica.restoreVersion(id)),
                                asAdmin(
                                        uploads.upload(
                                                project,
                                                "competing upload",
                                                null,
                                                file(zip),
                                                otherActor)))),
                "PROTOTYPE_HUB_VERSION_LIMIT_REACHED");
        assertEquals(5, versions.usage(project).block(TIMEOUT).versions().used());
        var retained = versions.findById(id).block(TIMEOUT);
        if (retained.getDeletedTime() != null) {
            var extra =
                    versions.activeQuery()
                            .where(PrototypeVersionEntity::getProjectId, project)
                            .fetchOne()
                            .block(TIMEOUT);
            asAdmin(deletion.deleteVersion(extra.getId())).block(TIMEOUT);
            retained = asAdmin(deletion.restoreVersion(id)).block(TIMEOUT);
        }
        assertEquals(original.getCurrentRevisionId(), retained.getCurrentRevisionId());
        assertEquals(original.getStoragePath(), retained.getStoragePath());
        assertNull(retained.getDeletedTime());
        assertEquals(
                id,
                upload(project, "retained version", zip, "restore-version").block(TIMEOUT).getId());
        expectCode(asAdmin(deletion.restoreVersion(id)), "PROTOTYPE_HUB_RESOURCE_ACTIVE");
        assertEquals(5, versions.usage(project).block(TIMEOUT).versions().used());
        assertEquals(1, count("p_creation_receipt"));
        assertTrue(
                Files.isRegularFile(
                        FILES.resolve(original.getStoragePath()).resolve("index.html")));
    }

    @Test
    void versionRetriesBindZipBytesAndProjectAndCleanSuccessfulReplayDirectories()
            throws Exception {
        String project = project();
        byte[] zip = zip("original");
        var replica =
                context.getAutowireCapableBeanFactory().createBean(PrototypeUploadService.class);
        var results =
                concurrent(
                        List.of(
                                upload(project, "release", zip, "same-key"),
                                asAdmin(
                                        replica.upload(
                                                project,
                                                "release",
                                                null,
                                                file(zip),
                                                actor,
                                                "same-key"))));
        assertTrue(results.stream().allMatch(Signal::isOnNext));
        String id = results.getFirst().get().getId();
        assertEquals(id, results.getLast().get().getId());
        assertEquals(1, directoryCount(project));
        for (int i = 0; i < 4; i++) upload(project, "v" + i, zip, null).block(TIMEOUT);
        assertEquals(id, upload(project, "release", zip, "same-key").block(TIMEOUT).getId());
        expectCode(
                upload(project, "different", zip, "same-key"),
                "PROTOTYPE_HUB_IDEMPOTENCY_CONFLICT");
        expectCode(
                upload(project, "release", zip("changed"), "same-key"),
                "PROTOTYPE_HUB_IDEMPOTENCY_CONFLICT");
        assertEquals(5, directoryCount(project));
        assertEquals(5, count("p_version"));
        String another = project();
        assertNotEquals(id, upload(another, "release", zip, "same-key").block(TIMEOUT).getId());
        asAdmin(deletion.deleteVersion(id)).block(TIMEOUT);
        cleanup.retryPending().block(TIMEOUT);
        expectCode(
                upload(project, "release", zip, "same-key"), "PROTOTYPE_HUB_IDEMPOTENCY_CONFLICT");
        assertEquals(5, directoryCount(project));
        assertEquals(6, count("p_version"));
        assertNotNull(versions.findById(id).block(TIMEOUT).getDeletedTime());
        assertEquals(4, versions.usage(project).block(TIMEOUT).versions().used());
        assertNotEquals(id, upload(project, "release", zip, "fresh-key").block(TIMEOUT).getId());
        assertEquals(5, versions.usage(project).block(TIMEOUT).versions().used());
    }

    @Test
    void versionReplayAfterItsProjectWasDeletedIsAConflictAndDoesNotResurrectIt() throws Exception {
        String project = project();
        byte[] zip = zip("original");
        var original = upload(project, "release", zip, "deleted-project-key").block(TIMEOUT);
        asAdmin(deletion.deleteVersion(original.getId())).block(TIMEOUT);
        asAdmin(deletion.deleteProject(project)).block(TIMEOUT);
        expectCode(
                upload(project, "release", zip, "deleted-project-key"),
                "PROTOTYPE_HUB_IDEMPOTENCY_CONFLICT");
        assertEquals(1, count("p_project"));
        assertEquals(1, count("p_version"));
        assertNotNull(projects.findById(project).block(TIMEOUT).getDeletedTime());
        assertNotNull(versions.findById(original.getId()).block(TIMEOUT).getDeletedTime());
        assertEquals(1, projects.usage().block(TIMEOUT).projects().used());
        assertEquals(1, directoryCount(project));
    }

    @Test
    void activeVersionReceiptCannotReplayUnderASoftDeletedParentFromAnIncompleteRestore()
            throws Exception {
        String project = project();
        byte[] zip = zip("retained original");
        var original = upload(project, "release", zip, "partial-restore-key").block(TIMEOUT);
        database.sql("update p_project set deleted_time=1 where id=:id")
                .bind("id", project)
                .fetch()
                .rowsUpdated()
                .block(TIMEOUT);
        assertNull(versions.findById(original.getId()).block(TIMEOUT).getDeletedTime());
        Mono<String> retainedRows =
                database.sql(
                                "select jsonb_build_array("
                                        + "(select jsonb_agg(to_jsonb(p) order by id) from p_project p),"
                                        + "(select jsonb_agg(to_jsonb(v) order by id) from p_version v),"
                                        + "(select jsonb_agg(to_jsonb(r) order by id) from p_revision r),"
                                        + "(select jsonb_agg(to_jsonb(c) order by id) from p_creation_receipt c)"
                                        + ")::text as snapshot")
                        .map((row, metadata) -> row.get("snapshot", String.class))
                        .one();
        String before = retainedRows.block(TIMEOUT);
        Path retainedFile = FILES.resolve(original.getStoragePath()).resolve("index.html");
        String retainedContent = Files.readString(retainedFile);
        expectCode(
                upload(project, "release", zip, "partial-restore-key"),
                "PROTOTYPE_HUB_IDEMPOTENCY_CONFLICT");
        for (var denied :
                List.of(
                        upload(project, "release", zip, "fresh-key"),
                        asAdmin(
                                uploads.upload(
                                        project,
                                        "release",
                                        null,
                                        file(zip),
                                        otherActor,
                                        "partial-restore-key"))))
            StepVerifier.create(denied)
                    .expectErrorSatisfies(
                            error -> {
                                var failure = assertInstanceOf(PrototypeHubException.class, error);
                                assertEquals(404, failure.getStatus());
                                assertEquals("PROTOTYPE_HUB_PROJECT_NOT_FOUND", failure.getCode());
                            })
                    .verify(TIMEOUT);
        client.get()
                .uri("/prototype-hub/versions/" + original.getId())
                .header("X-Access-Token", admin)
                .exchange()
                .expectStatus()
                .isNotFound();
        var body = new MultipartBodyBuilder();
        body.part("versionName", "release");
        body.part("file", new ByteArrayResource(zip)).filename("prototype.zip");
        client.post()
                .uri("/prototype-hub/projects/" + project + "/versions")
                .header("Idempotency-Key", "partial-restore-key")
                .body(BodyInserters.fromMultipartData(body.build()))
                .exchange()
                .expectStatus()
                .isUnauthorized();
        client.post()
                .uri("/role/MEMBER/users/_bind")
                .header("X-Access-Token", admin)
                .bodyValue(List.of(otherActor))
                .exchange()
                .expectStatus()
                .isOk();
        String readOnlyToken =
                response(
                                client.post()
                                        .uri("/authorize/login")
                                        .bodyValue(
                                                Map.of(
                                                        "username",
                                                        users.findById(otherActor)
                                                                .block(TIMEOUT)
                                                                .getUsername(),
                                                        "password",
                                                        PASSWORD))
                                        .exchange(),
                                200)
                        .path("result")
                        .path("token")
                        .asText();
        client.post()
                .uri("/prototype-hub/projects/" + project + "/versions")
                .header("X-Access-Token", readOnlyToken)
                .header("Idempotency-Key", "partial-restore-key")
                .body(BodyInserters.fromMultipartData(body.build()))
                .exchange()
                .expectStatus()
                .isForbidden();
        assertEquals(before, retainedRows.block(TIMEOUT));
        assertEquals(1, count("p_project"));
        assertEquals(1, count("p_version"));
        assertEquals(1, count("p_revision"));
        assertEquals(1, count("p_creation_receipt"));
        assertEquals(0, count("p_file_cleanup"));
        assertEquals(1, directoryCount(project));
        assertEquals(retainedContent, Files.readString(retainedFile));
    }

    @Test
    void failedReceiptInsertRollsBackBothResourcesAndFilesAndAllowsTheSameKeysToRetry()
            throws Exception {
        String project = project();
        byte[] zip = zip("original");
        rejectMutation("p_creation_receipt", "insert");
        try {
            StepVerifier.create(asAdmin(projects.create(input("rollback"), actor, "project-retry")))
                    .expectError()
                    .verify(TIMEOUT);
            StepVerifier.create(upload(project, "rollback", zip, "version-retry"))
                    .expectError()
                    .verify(TIMEOUT);
            assertEquals(1, count("p_project"));
            assertEquals(0, count("p_version"));
            assertEquals(0, count("p_creation_receipt"));
            assertEquals(0, directoryCount(project));
        } finally {
            allowMutation("p_creation_receipt");
        }
        asAdmin(projects.create(input("rollback"), actor, "project-retry")).block(TIMEOUT);
        upload(project, "rollback", zip, "version-retry").block(TIMEOUT);
        assertEquals(2, count("p_project"));
        assertEquals(1, count("p_version"));
        assertEquals(2, count("p_creation_receipt"));
        assertEquals(1, directoryCount(project));
    }

    @Test
    void onlyPermanentProjectDeletionAndCommittedVersionDeletionReleaseCapacity() throws Exception {
        var rows = createProjects(5);
        String empty = rows.getLast().getId();
        rejectMutation("p_project", "update");
        try {
            StepVerifier.create(asAdmin(deletion.deleteProject(empty)))
                    .expectError()
                    .verify(TIMEOUT);
            assertEquals(5, count("p_project"));
            expectCode(
                    asAdmin(projects.create(input("denied"), actor)),
                    "PROTOTYPE_HUB_PROJECT_LIMIT_REACHED");
        } finally {
            allowMutation("p_project");
        }
        asAdmin(deletion.deleteProject(empty)).block(TIMEOUT);
        assertFalse(projects.usage().block(TIMEOUT).projects().canCreate());
        ageProject(empty);
        assertTrue(retention.purgeProject(empty).block(TIMEOUT));
        assertTrue(projects.usage().block(TIMEOUT).projects().canCreate());
        asAdmin(projects.create(input("reclaimed"), actor)).block(TIMEOUT);
        String project = rows.getFirst().getId();
        byte[] zip = zip("original");
        PrototypeVersionEntity version = null;
        for (int i = 0; i < 5; i++) version = upload(project, "v" + i, zip, null).block(TIMEOUT);
        rejectMutation("p_version", "update");
        try {
            StepVerifier.create(asAdmin(deletion.deleteVersion(version.getId())))
                    .expectError()
                    .verify(TIMEOUT);
            expectCode(upload(project, "denied", zip, null), "PROTOTYPE_HUB_VERSION_LIMIT_REACHED");
            assertEquals(5, directoryCount(project));
        } finally {
            allowMutation("p_version");
        }
        JsonNode retainedShare =
                response(
                                client.post()
                                        .uri(
                                                "/prototype-hub/versions/"
                                                        + version.getId()
                                                        + "/shares")
                                        .header("X-Access-Token", admin)
                                        .bodyValue(Map.of())
                                        .exchange(),
                                200)
                        .path("result");
        // 分享撤销发生在 tombstone 写入之后；后续失败也必须回滚删除状态和额度。
        rejectMutation("p_share", "update");
        try {
            StepVerifier.create(asAdmin(deletion.deleteVersion(version.getId())))
                    .expectError()
                    .verify(TIMEOUT);
            assertNull(versions.requireById(version.getId()).block(TIMEOUT).getDeletedTime());
            assertEquals(5, versions.usage(project).block(TIMEOUT).versions().used());
            client.get()
                    .uri("/prototype-hub/public/shares/" + retainedShare.path("token").asText())
                    .exchange()
                    .expectStatus()
                    .isOk();
        } finally {
            allowMutation("p_share");
        }
        asAdmin(deletion.deleteVersion(version.getId())).block(TIMEOUT);
        cleanup.retryPending().block(TIMEOUT);
        assertEquals(4, versions.usage(project).block(TIMEOUT).versions().used());
        upload(project, "reclaimed", zip, null).block(TIMEOUT);
        assertEquals(6, count("p_version"));
        assertEquals(6, directoryCount(project));
    }

    @Test
    void existingOverLimitDataCanStartBeReadReplacedAndDeletedWithoutBeingPruned()
            throws Exception {
        var rows = createProjects(5);
        PrototypeProjectEntity extra = rows.getFirst().copyTo(new PrototypeProjectEntity());
        extra.setId(UUID.randomUUID().toString().replace("-", ""));
        projects.insert(extra).block(TIMEOUT); // 模拟已有库或备份恢复，不能借业务配置关闭额度。
        String project = rows.getFirst().getId();
        var oldVersions = new ArrayList<PrototypeVersionEntity>();
        for (int i = 0; i < 6; i++) oldVersions.add(seedVersion(project, i));
        String identity = installations.current().block(TIMEOUT).getInstallationId();
        assertEquals(identity, installations.initialize().block(TIMEOUT).getInstallationId());
        var projectUsage = projects.usage().block(TIMEOUT).projects();
        assertEquals(6, projectUsage.used());
        assertEquals(0, projectUsage.remaining());
        assertTrue(projectUsage.overLimit());
        assertFalse(projectUsage.canCreate());
        assertTrue(versions.usage(project).block(TIMEOUT).versions().overLimit());
        expectCode(
                asAdmin(projects.create(input("denied"), actor)),
                "PROTOTYPE_HUB_PROJECT_LIMIT_REACHED");
        expectCode(
                upload(project, "denied", zip("denied"), null),
                "PROTOTYPE_HUB_VERSION_LIMIT_REACHED");
        var old = oldVersions.getFirst();
        asAdmin(revisionMigration.migrate(old.getId(), true)).block(TIMEOUT);
        var replaced =
                asAdmin(uploads.update(old.getId(), "replacement", null, file(zip("replacement"))))
                        .block(TIMEOUT);
        assertEquals(old.getId(), replaced.getId());
        assertEquals(old.getPreviewKey(), replaced.getPreviewKey());
        assertTrue(
                Files.readString(FILES.resolve(replaced.getStoragePath()).resolve("index.html"))
                        .contains("replacement"));
        assertEquals(6, count("p_project"));
        assertEquals(6, count("p_version"));
        assertEquals(7, directoryCount(project));
        for (var row : rows) assertNotNull(projects.requireById(row.getId()).block(TIMEOUT));
        for (var row : oldVersions) assertNotNull(versions.requireById(row.getId()).block(TIMEOUT));
        asAdmin(deletion.deleteVersion(oldVersions.getLast().getId())).block(TIMEOUT);
        assertFalse(versions.usage(project).block(TIMEOUT).versions().canCreate());
        asAdmin(deletion.deleteVersion(oldVersions.get(4).getId())).block(TIMEOUT);
        assertTrue(versions.usage(project).block(TIMEOUT).versions().canCreate());
        upload(project, "reclaimed", zip("new"), null).block(TIMEOUT);
        asAdmin(deletion.deleteProject(rows.getLast().getId())).block(TIMEOUT);
        assertFalse(projects.usage().block(TIMEOUT).projects().canCreate());
        asAdmin(deletion.deleteProject(rows.get(3).getId())).block(TIMEOUT);
        assertEquals(6, projects.usage().block(TIMEOUT).projects().used());
        expectCode(
                asAdmin(projects.create(input("still-retained"), actor)),
                "PROTOTYPE_HUB_PROJECT_LIMIT_REACHED");
        for (String expired : List.of(rows.getLast().getId(), rows.get(3).getId())) {
            ageProject(expired);
            assertTrue(retention.purgeProject(expired).block(TIMEOUT));
        }
        asAdmin(projects.create(input("reclaimed"), actor)).block(TIMEOUT);
        assertEquals(5, count("p_project"));
        assertEquals(5, projects.usage().block(TIMEOUT).projects().used());
    }

    @Test
    void httpUsageAndOptionalIdempotencyHeadersFollowTheExistingPermissionBoundary()
            throws Exception {
        client.get()
                .uri("/prototype-hub/projects/_usage")
                .exchange()
                .expectStatus()
                .isUnauthorized();
        client.get()
                .uri("/prototype-hub/versions/_usage?projectId=missing")
                .exchange()
                .expectStatus()
                .isUnauthorized();
        String project = projectHttp("HTTP project", "http-project-key", 200).path("id").asText();
        for (String path :
                List.of(
                        "/prototype-hub/projects",
                        "/prototype-hub/projects/" + project + "/versions")) {
            client.options()
                    .uri(path)
                    .header("Origin", "http://localhost:5173")
                    .header("Access-Control-Request-Method", "POST")
                    .header(
                            "Access-Control-Request-Headers",
                            "content-type,x-access-token,idempotency-key")
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectHeader()
                    .value(
                            "Access-Control-Allow-Headers",
                            value ->
                                    assertTrue(
                                            value.toLowerCase(java.util.Locale.ROOT)
                                                    .contains("idempotency-key")));
        }
        assertEquals(
                project, projectHttp("HTTP project", "http-project-key", 200).path("id").asText());
        projectHttp("changed", "http-project-key", 409);
        projectHttp("invalid", "invalid key", 400);
        byte[] zip = zip("HTTP");
        String version =
                uploadHttp(HttpMethod.POST, project, "http-version-key", zip, 200)
                        .path("id")
                        .asText();
        assertEquals(
                version,
                uploadHttp(HttpMethod.POST, project, "http-version-key", zip, 200)
                        .path("id")
                        .asText());
        var projectUsage =
                response(
                                client.get()
                                        .uri("/prototype-hub/projects/_usage")
                                        .header("X-Access-Token", admin)
                                        .exchange(),
                                200)
                        .path("result");
        assertEquals(
                installations.current().block(TIMEOUT).getInstallationId(),
                projectUsage.path("installationId").asText());
        assertEquals(1, projectUsage.path("projects").path("used").asLong());
        assertEquals(5, projectUsage.path("projects").path("limit").asInt());
        assertEquals(4, projectUsage.path("projects").path("remaining").asLong());
        assertTrue(projectUsage.path("projects").path("canCreate").asBoolean());
        var versionUsage =
                response(
                                client.get()
                                        .uri("/prototype-hub/versions/_usage?projectId=" + project)
                                        .header("X-Access-Token", admin)
                                        .exchange(),
                                200)
                        .path("result");
        assertEquals(project, versionUsage.path("projectId").asText());
        assertEquals(1, versionUsage.path("versions").path("used").asLong());
        response(
                client.get()
                        .uri("/prototype-hub/versions/_usage?projectId=missing")
                        .header("X-Access-Token", admin)
                        .exchange(),
                404);
        assertEquals(1, directoryCount(project));
    }

    @ParameterizedTest(name = "cancel while commit is pending, replace={0}")
    @ValueSource(booleans = {false, true})
    void cancellationDuringCommitRetainsTheFilesOwnedByTheCommittedVersion(boolean replace)
            throws Exception {
        String project = project();
        PrototypeVersionEntity original =
                replace ? upload(project, "original", zip("original"), null).block(TIMEOUT) : null;
        var commit = new CommitGate(transactionManager);
        var observedStorage = spy(storage);
        AtomicBoolean deletionSubscribed = new AtomicBoolean();
        Sinks.One<Void> deletionFinished = Sinks.one();
        doAnswer(
                        invocation -> {
                            Mono<Void> realDeletion =
                                    storage.deleteVersion(
                                            invocation.getArgument(0), invocation.getArgument(1));
                            return realDeletion
                                    .doOnSubscribe(ignored -> deletionSubscribed.set(true))
                                    .doFinally(ignored -> deletionFinished.tryEmitEmpty());
                        })
                .when(observedStorage)
                .deleteVersion(anyString(), anyString());
        var service =
                new PrototypeUploadService(
                        projects,
                        installations,
                        versions,
                        observedStorage,
                        extractor,
                        work,
                        TransactionalOperator.create(commit),
                        cleanup,
                        receipts,
                        access,
                        revisions,
                        manifests,
                        materials,
                        snapshotFiles);
        Mono<PrototypeVersionEntity> operation =
                replace
                        ? asAdmin(
                                service.update(
                                        original.getId(),
                                        "committed",
                                        null,
                                        file(zip("committed"))))
                        : asAdmin(
                                service.upload(
                                        project,
                                        "committed",
                                        null,
                                        file(zip("committed")),
                                        actor,
                                        "commit-key"));
        AtomicReference<Throwable> failure = new AtomicReference<>();
        var subscription = operation.subscribe(ignored -> {}, failure::set);
        boolean deletedBeforeOutcome;
        try {
            commit.entered.asMono().block(TIMEOUT);
            // 真实 PG 尚未提交：新增不可见，替换仍能读到旧目录；取消发生在 asyncComplete 内。
            if (replace) {
                assertEquals(
                        original.getStoragePath(),
                        versions.requireById(original.getId()).block(TIMEOUT).getStoragePath());
            } else {
                assertEquals(0, count("p_version"));
            }
            subscription.dispose();
            deletedBeforeOutcome = deletionSubscribed.get();
        } finally {
            subscription.dispose();
            commit.release.tryEmitEmpty();
            commit.finished.asMono().block(TIMEOUT);
        }
        if (deletionSubscribed.get()) deletionFinished.asMono().block(TIMEOUT);
        var persisted = versions.findByProjectId(project).single().block(TIMEOUT);
        assertNotNull(persisted);
        assertAll(
                () -> assertFalse(deletedBeforeOutcome, "事务结果未知时不得订阅临时目录删除操作"),
                () -> assertFalse(deletionSubscribed.get(), "已提交版本的新目录不得在取消清理中删除"),
                () ->
                        assertTrue(
                                Files.exists(
                                        FILES.resolve(persisted.getStoragePath())
                                                .resolve("index.html")),
                                "已提交的版本必须仍有可读取的原型文件"),
                () -> assertNull(failure.get()));
        assertEquals("committed", persisted.getVersionName());
        if (replace) {
            assertEquals(original.getId(), persisted.getId());
            assertTrue(
                    Files.exists(FILES.resolve(original.getStoragePath()).resolve("index.html")));
            assertEquals(2, count("p_revision"));
        } else assertEquals(1, count("p_creation_receipt"));
    }

    /** 门控的是事务管理器的公共 commit Publisher，不更改数据库或 Reactor 内部实现。 */
    private static final class CommitGate implements ReactiveTransactionManager {
        private final ReactiveTransactionManager delegate;
        private final Sinks.One<Void> entered = Sinks.one();
        private final Sinks.One<Void> release = Sinks.one();
        private final Sinks.One<Void> finished = Sinks.one();

        private CommitGate(ReactiveTransactionManager delegate) {
            this.delegate = delegate;
        }

        @Override
        public Mono<ReactiveTransaction> getReactiveTransaction(TransactionDefinition definition) {
            return delegate.getReactiveTransaction(definition);
        }

        @Override
        public Mono<Void> commit(ReactiveTransaction transaction) {
            return Mono.defer(
                    () -> {
                        entered.tryEmitEmpty();
                        return release.asMono()
                                .then(Mono.defer(() -> delegate.commit(transaction)))
                                .doOnSuccess(ignored -> finished.tryEmitEmpty())
                                .doOnError(error -> finished.tryEmitError(error));
                    });
        }

        @Override
        public Mono<Void> rollback(ReactiveTransaction transaction) {
            return delegate.rollback(transaction);
        }
    }

    private List<PrototypeProjectEntity> createProjects(int count) {
        return Flux.range(0, count)
                .concatMap(i -> asAdmin(projects.create(input("project-" + i), actor)))
                .collectList()
                .block(TIMEOUT);
    }

    private String project() {
        return asAdmin(projects.create(input("project"), actor)).block(TIMEOUT).getId();
    }

    /** 复用真实登录令牌与框架 ParsedToken 扩展，不替换权限供应方或关闭生产校验。 */
    private <T> Mono<T> asAdmin(Mono<T> operation) {
        return operation.contextWrite(
                context ->
                        context.put(
                                ParsedToken.class,
                                SimpleParsedToken.of(
                                        "default",
                                        admin,
                                        (headers, token) -> headers.set("X-Access-Token", token))));
    }

    private static ProjectRequest input(String name) {
        return new ProjectRequest(name, null, null);
    }

    private Mono<PrototypeVersionEntity> upload(
            String project, String name, byte[] zip, String key) {
        return asAdmin(uploads.upload(project, name, null, file(zip), actor, key));
    }

    private static FilePart file(byte[] zip) {
        FilePart file = mock(FilePart.class);
        when(file.filename()).thenReturn("prototype.zip");
        when(file.content())
                .thenAnswer(ignored -> Flux.just(new DefaultDataBufferFactory().wrap(zip)));
        return file;
    }

    private static byte[] zip(String content) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var output = new ZipOutputStream(bytes)) {
            output.putNextEntry(new ZipEntry("index.html"));
            output.write(
                    ("<html><body>" + content + "</body></html>").getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
        }
        return bytes.toByteArray();
    }

    private PrototypeVersionEntity seedVersion(String project, int number) throws IOException {
        var version = new PrototypeVersionEntity();
        version.setId(UUID.randomUUID().toString().replace("-", ""));
        version.setProjectId(project);
        version.setVersionName("legacy-" + number);
        version.setStoragePath("projects/" + project + "/versions/" + version.getId() + "/site");
        version.setEntryFile("index.html");
        version.setPreviewKey(UUID.randomUUID().toString());
        version.setStatus("ready");
        version.setCreatorId(actor);
        version.setCreateTime(System.currentTimeMillis());
        Path site = FILES.resolve(version.getStoragePath());
        Files.createDirectories(site);
        Files.writeString(site.resolve("index.html"), "<html>legacy</html>");
        versions.insert(version).block(TIMEOUT);
        return version;
    }

    private long directoryCount(String project) throws IOException {
        Path directories = FILES.resolve("projects/" + project + "/versions");
        if (!Files.exists(directories)) return 0;
        try (var paths = Files.list(directories)) {
            return paths.count();
        }
    }

    private long count(String table) {
        return database.sql("select count(*) from " + table)
                .map((row, metadata) -> ((Number) row.get(0)).longValue())
                .one()
                .block(TIMEOUT);
    }

    private void ageProject(String id) {
        projects.createUpdate()
                .set(
                        PrototypeProjectEntity::getDeletedTime,
                        System.currentTimeMillis() - Duration.ofDays(31).toMillis())
                .where(PrototypeProjectEntity::getId, id)
                .execute()
                .block(TIMEOUT);
    }

    private void ageVersion(String id) {
        versions.createUpdate()
                .set(
                        PrototypeVersionEntity::getDeletedTime,
                        System.currentTimeMillis() - Duration.ofDays(31).toMillis())
                .where(PrototypeVersionEntity::getId, id)
                .execute()
                .block(TIMEOUT);
    }

    private FileCleanupService cleanupWorker(PrototypeStorageService supplied) {
        return new FileCleanupService(
                supplied,
                revisions.getRepository(),
                versions.getRepository(),
                null,
                projects.getRepository(),
                null,
                null,
                videoRows) {
            @Override
            public ReactiveRepository<FileCleanupEntity, String> getRepository() {
                return cleanup.getRepository();
            }
        };
    }

    private void rejectMutation(String table, String event) {
        sql(
                "create function reject_capacity_mutation() returns trigger language plpgsql as $$"
                        + " begin raise exception 'controlled capacity failure'; end $$");
        sql(
                "create trigger reject_capacity_mutation before "
                        + event
                        + " on "
                        + table
                        + " for each row execute function reject_capacity_mutation()");
    }

    private void allowMutation(String table) {
        sql("drop trigger reject_capacity_mutation on " + table);
        sql("drop function reject_capacity_mutation()");
    }

    private void sql(String statement) {
        database.sql(statement).fetch().rowsUpdated().block(TIMEOUT);
    }

    private static <T> List<Signal<T>> concurrent(List<Mono<T>> requests) {
        return Flux.merge(requests.stream().map(Mono::materialize).toList())
                .collectList()
                .block(TIMEOUT);
    }

    private static void assertLastSlot(List<? extends Signal<?>> results, String code) {
        assertEquals(1, results.stream().filter(Signal::isOnNext).count());
        assertEquals(results.size() - 1, results.stream().filter(Signal::isOnError).count());
        results.stream()
                .filter(Signal::isOnError)
                .forEach(signal -> assertCode(signal.getThrowable(), code));
    }

    private static void expectCode(Mono<?> operation, String code) {
        StepVerifier.create(operation)
                .expectErrorSatisfies(error -> assertCode(error, code))
                .verify(TIMEOUT);
    }

    private static void assertCode(Throwable error, String code) {
        PrototypeHubException failure = assertInstanceOf(PrototypeHubException.class, error);
        assertEquals(409, failure.getStatus());
        assertEquals(code, failure.getCode());
    }

    private JsonNode projectHttp(String name, String key, int status) {
        return response(
                        client.post()
                                .uri("/prototype-hub/projects")
                                .header("X-Access-Token", admin)
                                .header("Idempotency-Key", key)
                                .bodyValue(Map.of("name", name))
                                .exchange(),
                        status)
                .path("result");
    }

    private JsonNode uploadHttp(
            HttpMethod method, String project, String key, byte[] zip, int status) {
        var body = new MultipartBodyBuilder();
        body.part("versionName", "HTTP version");
        body.part("file", new ByteArrayResource(zip)).filename("prototype.zip");
        return response(
                        client.method(method)
                                .uri("/prototype-hub/projects/" + project + "/versions")
                                .header("X-Access-Token", admin)
                                .header("Idempotency-Key", key)
                                .body(BodyInserters.fromMultipartData(body.build()))
                                .exchange(),
                        status)
                .path("result");
    }

    private static JsonNode response(WebTestClient.ResponseSpec response, int status) {
        JsonNode body =
                response.expectStatus()
                        .isEqualTo(status)
                        .expectBody(JsonNode.class)
                        .returnResult()
                        .getResponseBody();
        assertNotNull(body);
        return body;
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FixtureConfiguration {
        @Bean
        PrototypeContentProvider fixtureProvider() {
            return new PrototypeContentProvider() {
                @Override
                public String projectType() {
                    return "fixture";
                }

                @Override
                public String labelKey() {
                    return "fixture.project";
                }

                @Override
                public String extension() {
                    return ".sample";
                }

                @Override
                public Menu menu() {
                    return new Menu("Fixture", "测试", "Fixture");
                }

                @Override
                public boolean acceptsUpload(FilePart file) {
                    return file instanceof FixturePart;
                }

                @Override
                public Imported importFiles(Path source, Path site) throws IOException {
                    Files.createDirectories(site);
                    Files.writeString(
                            site.resolve("index.html"), "<html><body>Preview</body></html>");
                    return new Imported("index.html", "{}");
                }
            };
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    @Import(FixtureConfiguration.class)
    static class CapacityConfiguration {
        @Bean
        @Primary
        TestCapacityPolicy testCapacityPolicy() {
            return new TestCapacityPolicy();
        }
    }

    /** 仅测试事务容量边界，不通过生产部署配置取得准入。 */
    static class TestCapacityPolicy implements PrototypeCapacityPolicy {
        private volatile int projects = 5;
        private volatile int versions = 5;

        void setProjectLimit(String value) {
            projects = Integer.parseInt(value);
        }

        void setVersionLimit(String value) {
            versions = Integer.parseInt(value);
        }

        public EnforcedCapacity resolve(VerifiedEntitlements claims) {
            return new EnforcedCapacity(projects, versions, "free");
        }
    }

    private static Path temporaryStorage() {
        try {
            return Files.createTempDirectory("prototype-hub-capacity-");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }
}
