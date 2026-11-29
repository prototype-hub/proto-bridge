package com.gaiys.proto;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.gaiys.proto.prototypehub.entity.FileCleanupEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeProjectEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeProjectMemberEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeRevisionVideoEntity;
import com.gaiys.proto.prototypehub.service.FileCleanupService;
import com.gaiys.proto.prototypehub.service.PrototypeRetentionService;
import com.gaiys.proto.prototypehub.service.PrototypeRevisionVideoService;
import com.gaiys.proto.prototypehub.storage.extractor.SecureZipExtractor;
import com.gaiys.proto.prototypehub.web.info.PrototypePageInfo;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.hswebframework.ezorm.rdb.mapping.ReactiveRepository;
import org.hswebframework.web.authorization.token.ParsedToken;
import org.hswebframework.web.authorization.token.SimpleParsedToken;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.BodyInserters;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

/** 真实HTTP/PostgreSQL检验固定视频、字幕原字节、当前回执、权限、CAS及事务清理。 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.config.import=classpath:application-default.yml",
            "proto.redis.enabled=false",
            "proto.logging.elasticsearch.enabled=false",
            "proto.security.login-encryption-enabled=false",
            "prototype-hub.cleanup.interval-ms=3600000"
        })
@Testcontainers
class PrototypeHubRevisionVideoIntegrationTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final Path FILES = temporaryStorage();
    private static final String PAGE = PrototypePageInfo.page("Home", "index.html").pageId();
    private static final String CHILD = PrototypePageInfo.page("Child", "child.html").pageId();
    private static final byte[] VIDEO = resource("/video/original.mp4");
    private static final byte[] CAPTION =
            "WEBVTT\n\n00:00.000 --> 00:01.500\nFirst caption\n".getBytes(StandardCharsets.UTF_8);

    @Container
    static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) {
        properties.add(
                "spring.r2dbc.url",
                () ->
                        "r2dbc:postgresql://"
                                + DATABASE.getHost()
                                + ":"
                                + DATABASE.getMappedPort(5432)
                                + "/"
                                + DATABASE.getDatabaseName());
        properties.add("spring.r2dbc.username", DATABASE::getUsername);
        properties.add("spring.r2dbc.password", DATABASE::getPassword);
        properties.add("spring.r2dbc.pool.max-size", () -> 2);
        properties.add("spring.r2dbc.pool.initial-size", () -> 1);
        properties.add("proto.admin.password", () -> PASSWORD);
        properties.add("prototype-hub.storage.root", FILES::toString);
    }

    @Autowired WebTestClient client;
    @Autowired DatabaseClient database;
    @Autowired ReactiveRepository<PrototypeProjectEntity, String> projects;
    @Autowired ReactiveRepository<PrototypeRevisionVideoEntity, String> videos;
    @Autowired ReactiveRepository<PrototypeProjectMemberEntity, String> members;
    @Autowired PrototypeRetentionService retention;
    @Autowired FileCleanupService cleanup;
    @Autowired PrototypeRevisionVideoService videoService;
    private String admin;

    @BeforeEach
    void isolate() {
        PrototypeHubTestData.clear(database);
        client = client.mutate().responseTimeout(TIMEOUT).build();
        admin = login("admin");
    }

    @AfterAll
    static void removeFiles() throws IOException {
        SecureZipExtractor.deleteRecursively(FILES);
    }

    @Test
    void originalKeysReturnCurrentThenMissingAndPreserveBothOriginalByteStreams() throws Exception {
        Fixture f = fixture();
        JsonNode created = video(f, f.owner().token(), "original-upload");
        assertEquals(3, created.size());
        assertEquals("current", created.path("outcome").asText());
        JsonNode initial = created.path("current");
        assertEquals(15, initial.size());
        assertEquals(VIDEO.length, initial.path("fileSize").asInt());
        assertEquals(4000, initial.path("durationMs").asLong());
        assertTrue(initial.path("caption").isNull());
        String id = created.path("id").asText(), path = endpoint(f) + "/" + id;
        assertFalse(initial.has("storagePath"));
        assertArrayEquals(VIDEO, read(path + "/content", f.owner().token()));
        assertEquals(created, video(f, f.owner().token(), "original-upload"));
        var input = update(0, "original-update");
        JsonNode edited = result(HttpMethod.PUT, path, f.owner().token(), input);
        assertEquals("start", edited.path("current").path("points").get(0).path("id").asText());
        assertEquals("", edited.path("current").path("points").get(0).path("notes").asText());
        assertEquals(edited, video(f, f.owner().token(), "original-upload"));
        JsonNode attached = caption(f, id, 1, "original-caption", CAPTION);
        assertEquals(5, attached.path("current").path("caption").size());
        assertArrayEquals(CAPTION, read(path + "/caption/content", f.owner().token()));
        String originalCaption = videos.findById(id).block(TIMEOUT).getCaptionStoragePath();
        byte[] replacement =
                "WEBVTT\n\n00:01.500 --> 00:03.000\nReplacement\n".getBytes(StandardCharsets.UTF_8);
        JsonNode replaced = caption(f, id, 2, "replacement-caption", replacement);
        String replacementCaption = videos.findById(id).block(TIMEOUT).getCaptionStoragePath();
        assertNotEquals(originalCaption, replacementCaption);
        assertEquals(replaced, caption(f, id, 1, "original-caption", CAPTION));
        assertArrayEquals(replacement, read(path + "/caption/content", f.owner().token()));
        cleanup.retryPending().block(TIMEOUT);
        assertFalse(Files.exists(FILES.resolve(originalCaption)));
        assertTrue(Files.exists(FILES.resolve(replacementCaption)));
        JsonNode removed =
                result(
                        HttpMethod.POST,
                        path + "/caption/_delete",
                        f.owner().token(),
                        mutation(3, "remove-caption"));
        assertTrue(removed.path("current").path("caption").isNull());
        assertEquals(2, removed.path("current").path("points").size());
        assertEquals(removed, caption(f, id, 1, "original-caption", CAPTION));
        assertEquals(removed, result(HttpMethod.PUT, path, f.owner().token(), input));
        assertEquals(
                removed.path("current"), result(HttpMethod.GET, path, f.owner().token(), null));
        var changed = new LinkedHashMap<>(input);
        changed.put("title", "Changed fingerprint");
        call(HttpMethod.PUT, path, f.owner().token(), changed, 409);
        changed.put("clientRequestId", "fresh-stale");
        call(HttpMethod.PUT, path, f.owner().token(), changed, 409);
        JsonNode missing =
                result(
                        HttpMethod.POST,
                        path + "/_delete",
                        f.owner().token(),
                        mutation(4, "delete-original"));
        assertEquals("missing", missing.path("outcome").asText());
        assertTrue(missing.path("current").isNull());
        assertEquals(missing, video(f, f.owner().token(), "original-upload"));
        assertEquals(missing, result(HttpMethod.PUT, path, f.owner().token(), input));
        assertEquals(missing, caption(f, id, 1, "original-caption", CAPTION));
        assertEquals(
                missing,
                result(
                        HttpMethod.POST,
                        path + "/caption/_delete",
                        f.owner().token(),
                        mutation(3, "remove-caption")));
        assertEquals(
                missing,
                result(
                        HttpMethod.POST,
                        path + "/_delete",
                        f.owner().token(),
                        mutation(4, "delete-original")));
        assertEquals(0, count("select count(*) as count from p_revision_video"));
        cleanup.retryPending().block(TIMEOUT);
        assertFalse(Files.exists(FILES.resolve(replacementCaption)));
        assertTrue(count("select count(*) as count from p_creation_receipt") >= 6);
    }

    @Test
    void currentMenuProjectAndFixedPageScopeAreEnforcedWithoutShareAccess() throws Exception {
        Fixture f = fixture();
        Actor viewer = actor(List.of("query", "save")),
                outsider = actor(List.of("query", "save")),
                saveOnly = actor(List.of("save")),
                queryOnly = actor(List.of("query"));
        member(f.project(), viewer.id(), "viewer");
        member(f.project(), saveOnly.id(), "editor");
        member(f.project(), queryOnly.id(), "editor");
        JsonNode created = video(f, f.owner().token(), "permissions-upload");
        String id = created.path("id").asText(), path = endpoint(f) + "/" + id;
        for (String token : List.of(viewer.token(), queryOnly.token())) {
            result(HttpMethod.GET, path, token, null);
            result(HttpMethod.POST, endpoint(f) + "/_query", token, Map.of());
            assertArrayEquals(VIDEO, read(path + "/content", token));
            multipart(
                    endpoint(f),
                    token,
                    id(),
                    VIDEO,
                    "original.mp4",
                    Map.of("title", "T", "rightsConfirmed", "true"),
                    403);
            call(HttpMethod.PUT, path, token, update(0, id()), 403);
            call(HttpMethod.POST, path + "/_delete", token, mutation(0, id()), 403);
            multipart(
                    path + "/caption",
                    token,
                    id(),
                    CAPTION,
                    "captions.vtt",
                    Map.of("expectedVersion", "0", "language", "en"),
                    403);
            call(HttpMethod.POST, path + "/caption/_delete", token, mutation(0, id()), 403);
        }
        JsonNode saved = video(f, saveOnly.token(), "save-only-upload");
        call(
                HttpMethod.GET,
                endpoint(f) + "/" + saved.path("id").asText(),
                saveOnly.token(),
                null,
                403);
        call(HttpMethod.GET, path, outsider.token(), null, 404);
        call(HttpMethod.POST, endpoint(f) + "/_query", null, Map.of(), 401);
        var invalid = update(0, "bad-page");
        invalid.put(
                "points",
                List.of(
                        Map.of(
                                "id",
                                "one",
                                "timeMs",
                                1,
                                "title",
                                "T",
                                "pageId",
                                "other-revision-page")));
        call(HttpMethod.PUT, path, f.owner().token(), invalid, 404);
        invalid.put("points", List.of(Map.of("id", "one", "timeMs", 4000, "title", "T")));
        call(HttpMethod.PUT, path, f.owner().token(), invalid, 400);
        invalid.put(
                "points",
                List.of(
                        Map.of("id", "same", "timeMs", 1, "title", "T"),
                        Map.of("id", "same", "timeMs", 2, "title", "T")));
        call(HttpMethod.PUT, path, f.owner().token(), invalid, 400);
        invalid.put("points", List.of(Map.of("id", "one", "timeMs", "1", "title", "T")));
        call(HttpMethod.PUT, path, f.owner().token(), invalid, 400);
        invalid.put("points", List.of());
        invalid.put("storagePath", "injected");
        call(HttpMethod.PUT, path, f.owner().token(), invalid, 400);
        multipart(
                endpoint(f),
                f.owner().token(),
                "no-rights",
                VIDEO,
                "original.mp4",
                Map.of("title", "T", "rightsConfirmed", "false"),
                400);
        String next =
                upload(f.project(), f.version(), f.revision(), "R2")
                        .path("currentRevisionId")
                        .asText();
        String nextEndpoint = endpoint(f).replace(f.revision(), next);
        assertEquals(
                0,
                result(HttpMethod.POST, nextEndpoint + "/_query", f.owner().token(), Map.of())
                        .path("total")
                        .asInt());
        call(HttpMethod.GET, nextEndpoint + "/" + id, f.owner().token(), null, 404);
        result(HttpMethod.GET, path, f.owner().token(), null);
        sql("delete from p_project_member where user_id='" + saveOnly.id() + "'");
        multipart(
                endpoint(f),
                saveOnly.token(),
                "save-only-upload",
                VIDEO,
                "original.mp4",
                Map.of(
                        "title",
                        "Original title",
                        "description",
                        "Original description",
                        "rightsConfirmed",
                        "true"),
                404);
    }

    @Test
    void concurrentCasAndCapacityChecksHaveOneWinnerAndSameKeyDoesNotConsumeAnotherSlot()
            throws Exception {
        Fixture f = fixture();
        String id = video(f, f.owner().token(), "race-original").path("id").asText(),
                path = endpoint(f) + "/" + id;
        var a =
                CompletableFuture.supplyAsync(
                        () -> status(HttpMethod.PUT, path, f.owner().token(), update(0, "race-a")));
        var b =
                CompletableFuture.supplyAsync(
                        () -> status(HttpMethod.PUT, path, f.owner().token(), update(0, "race-b")));
        assertEquals(
                List.of(200, 409),
                List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS)).stream()
                        .sorted()
                        .toList());
        for (int n = 1; n < 9; n++) video(f, f.owner().token(), "capacity-" + n);
        Map<String, String> fields = Map.of("title", "Last", "rightsConfirmed", "true");
        var first =
                CompletableFuture.supplyAsync(
                        () ->
                                multipartStatus(
                                        endpoint(f), f.owner().token(), "last-a", VIDEO, fields));
        var second =
                CompletableFuture.supplyAsync(
                        () ->
                                multipartStatus(
                                        endpoint(f), f.owner().token(), "last-b", VIDEO, fields));
        int firstStatus = first.get(30, TimeUnit.SECONDS),
                secondStatus = second.get(30, TimeUnit.SECONDS);
        assertEquals(
                List.of(200, 409), List.of(firstStatus, secondStatus).stream().sorted().toList());
        String winningKey = firstStatus == 200 ? "last-a" : "last-b";
        assertEquals(10, count("select count(*) as count from p_revision_video"));
        JsonNode replay =
                multipart(
                        endpoint(f),
                        f.owner().token(),
                        winningKey,
                        VIDEO,
                        "original.mp4",
                        fields,
                        200);
        assertEquals("current", replay.path("result").path("outcome").asText());
        assertEquals(10, count("select count(*) as count from p_revision_video"));
        JsonNode page =
                result(
                        HttpMethod.POST,
                        endpoint(f) + "/_query",
                        f.owner().token(),
                        Map.of("pageSize", 3));
        JsonNode next =
                result(
                        HttpMethod.POST,
                        endpoint(f) + "/_query",
                        f.owner().token(),
                        Map.of("pageIndex", 1, "pageSize", 3));
        assertEquals(10, page.path("total").asInt());
        assertEquals(3, page.path("data").size());
        var ids = new java.util.HashSet<String>();
        page.path("data").forEach(row -> ids.add(row.path("id").asText()));
        next.path("data").forEach(row -> assertTrue(ids.add(row.path("id").asText())));
    }

    @Test
    void originalByteBudgetUsesPersistedRevisionScopeAndMaximumCasCannotIncrement()
            throws Exception {
        Fixture f = fixture();
        String id = video(f, f.owner().token(), "byte-budget-0").path("id").asText();
        for (int i = 1; i < 5; i++) video(f, f.owner().token(), "byte-budget-" + i);
        // Seed the authoritative quota metadata at its boundary; no download/integrity claim uses
        // these rows.
        sql("update p_revision_video set file_size=104857600");
        multipart(
                endpoint(f),
                f.owner().token(),
                "over-bytes",
                VIDEO,
                "original.mp4",
                Map.of("title", "T", "rightsConfirmed", "true"),
                409);
        assertEquals(5, count("select count(*) as count from p_revision_video"));
        assertEquals(
                "current", video(f, f.owner().token(), "byte-budget-0").path("outcome").asText());
        sql("update p_revision_video set config_version=9007199254740991 where id='" + id + "'");
        call(
                HttpMethod.PUT,
                endpoint(f) + "/" + id,
                f.owner().token(),
                update(9007199254740991L, "max-update"),
                409);
        multipart(
                endpoint(f) + "/" + id + "/caption",
                f.owner().token(),
                "max-caption",
                CAPTION,
                "captions.vtt",
                Map.of("expectedVersion", "9007199254740991", "language", "en"),
                409);
        assertEquals(
                "missing",
                result(
                                HttpMethod.POST,
                                endpoint(f) + "/" + id + "/_delete",
                                f.owner().token(),
                                mutation(9007199254740991L, "max-delete"))
                        .path("outcome")
                        .asText());
    }

    @Test
    void rollbackKeepsBothFilesAndSoftDeleteRestoreThenPermanentPurgeRemovesTheWholeVideoGraph()
            throws Exception {
        Fixture f = fixture();
        String id = video(f, f.owner().token(), "retention-video").path("id").asText(),
                path = endpoint(f) + "/" + id;
        caption(f, id, 0, "retention-caption", CAPTION);
        var original = videos.findById(id).block(TIMEOUT);
        sql("create table f35_video_blocker(video_id varchar(64) references p_revision_video(id))");
        try {
            sql("insert into f35_video_blocker select id from p_revision_video");
            long receipts = count("select count(*) as count from p_creation_receipt"),
                    pending = count("select count(*) as count from p_file_cleanup");
            call(
                    HttpMethod.POST,
                    path + "/_delete",
                    f.owner().token(),
                    mutation(1, "rollback-delete"),
                    500);
            assertEquals(1, count("select count(*) as count from p_revision_video"));
            assertEquals(receipts, count("select count(*) as count from p_creation_receipt"));
            assertEquals(pending, count("select count(*) as count from p_file_cleanup"));
            assertArrayEquals(VIDEO, read(path + "/content", f.owner().token()));
            assertArrayEquals(CAPTION, read(path + "/caption/content", f.owner().token()));
        } finally {
            sql("drop table f35_video_blocker");
        }
        call(HttpMethod.DELETE, "/prototype-hub/versions/" + f.version(), admin, null, 200);
        call(HttpMethod.GET, path, f.owner().token(), null, 404);
        assertEquals(1, count("select count(*) as count from p_revision_video"));
        result(
                HttpMethod.POST,
                "/prototype-hub/versions/" + f.version() + "/_restore",
                admin,
                null);
        assertEquals(
                1,
                result(HttpMethod.GET, path, f.owner().token(), null)
                        .path("configVersion")
                        .asInt());
        call(HttpMethod.DELETE, "/prototype-hub/versions/" + f.version(), admin, null, 200);
        database.sql("update p_version set deleted_time=:cutoff where id=:id")
                .bind(
                        "cutoff",
                        System.currentTimeMillis()
                                - PrototypeRetentionService.RETENTION_MILLIS
                                - 1000)
                .bind("id", f.version())
                .fetch()
                .rowsUpdated()
                .block(TIMEOUT);
        assertTrue(retention.purgeVersion(f.version()).block(TIMEOUT));
        assertEquals(0, count("select count(*) as count from p_revision_video"));
        assertEquals(0, count("select count(*) as count from p_creation_receipt"));
        cleanup.retryPending().block(TIMEOUT);
        assertFalse(Files.exists(FILES.resolve(original.getStoragePath())));
        assertFalse(Files.exists(FILES.resolve(original.getCaptionStoragePath())));
    }

    @Test
    void mistakenCleanupTasksRetainLiveVideoAndCaptionReferencesAndBackOff() throws Exception {
        Fixture f = fixture();
        String id = video(f, f.owner().token(), "live-cleanup-video").path("id").asText();
        caption(f, id, 0, "live-cleanup-caption", CAPTION);
        var original = videos.findById(id).block(TIMEOUT);
        for (String storagePath :
                List.of(original.getStoragePath(), original.getCaptionStoragePath())) {
            cleanup.enqueueVideoFile(f.project(), f.version(), storagePath).block(TIMEOUT);
            var task =
                    cleanup.createQuery()
                            .where(FileCleanupEntity::getStoragePath, storagePath)
                            .fetch()
                            .single()
                            .block(TIMEOUT);
            assertEquals("video-file", task.getResourceType());
            assertEquals(0, task.getAttempts().intValue());
            long attemptedAt = System.currentTimeMillis();
            cleanup.attempt(task).block(TIMEOUT);
            var deferred = cleanup.findById(task.getId()).block(TIMEOUT);
            assertNotNull(deferred);
            assertEquals(1, deferred.getAttempts().intValue());
            assertTrue(deferred.getNextAttempt() > attemptedAt);
            assertTrue(Files.isRegularFile(FILES.resolve(storagePath)));
            assertArrayEquals(
                    storagePath.equals(original.getStoragePath()) ? VIDEO : CAPTION,
                    Files.readAllBytes(FILES.resolve(storagePath)));
        }
        assertEquals(
                2,
                count(
                        "select count(*) as count from p_file_cleanup where resource_type='video-file'"));
        assertEquals(1L, videos.findById(id).block(TIMEOUT).getConfigVersion().longValue());
        assertArrayEquals(VIDEO, read(endpoint(f) + "/" + id + "/content", f.owner().token()));
        assertArrayEquals(
                CAPTION, read(endpoint(f) + "/" + id + "/caption/content", f.owner().token()));
    }

    @Test
    void revokedEditorCannotCommitAfterVideoIoAlreadyStarted() throws Exception {
        Fixture f = fixture();
        Actor editor = actor(List.of("query", "save"));
        member(f.project(), editor.id(), "editor");
        Sinks.One<Void> entered = Sinks.one(), release = Sinks.one();
        FilePart file = mock(FilePart.class);
        when(file.filename()).thenReturn("original.mp4");
        when(file.content())
                .thenAnswer(
                        ignored ->
                                Flux.defer(
                                        () -> {
                                            entered.tryEmitEmpty();
                                            return release.asMono()
                                                    .thenMany(
                                                            Flux.just(
                                                                    DefaultDataBufferFactory
                                                                            .sharedInstance
                                                                            .wrap(VIDEO)));
                                        }));
        var operation =
                videoService
                        .upload(
                                f.version(),
                                f.revision(),
                                file,
                                "Pending upload",
                                "",
                                "true",
                                "revoked-upload")
                        .contextWrite(
                                context ->
                                        context.put(
                                                ParsedToken.class,
                                                SimpleParsedToken.of(
                                                        "default",
                                                        editor.token(),
                                                        (headers, token) ->
                                                                headers.set(
                                                                        "X-Access-Token", token))))
                        .toFuture();
        entered.asMono().block(TIMEOUT);
        database.sql("delete from p_project_member where project_id=:project and user_id=:user")
                .bind("project", f.project())
                .bind("user", editor.id())
                .fetch()
                .rowsUpdated()
                .block(TIMEOUT);
        release.tryEmitEmpty();
        var failure =
                assertThrows(
                        java.util.concurrent.ExecutionException.class,
                        () -> operation.get(30, TimeUnit.SECONDS));
        assertInstanceOf(
                com.gaiys.proto.prototypehub.exception.PrototypeHubException.class,
                failure.getCause());
        assertEquals(
                404,
                ((com.gaiys.proto.prototypehub.exception.PrototypeHubException) failure.getCause())
                        .getStatus());
        assertEquals(0, count("select count(*) as count from p_revision_video"));
        assertEquals(
                0,
                count(
                        "select count(*) as count from p_creation_receipt where revision_id='"
                                + f.revision()
                                + "' and resource_id='"
                                + f.version()
                                + "'"));
        cleanup.retryPending().block(TIMEOUT);
        Path videoRoot = FILES.resolve("projects").resolve(f.project()).resolve("videos");
        if (Files.exists(videoRoot)) {
            try (var paths = Files.walk(videoRoot)) {
                assertTrue(paths.noneMatch(Files::isRegularFile));
            }
        }
    }

    private int multipartStatus(
            String path, String token, String key, byte[] content, Map<String, String> fields) {
        var parts = new MultipartBodyBuilder();
        fields.forEach(parts::part);
        parts.part(
                "file",
                new ByteArrayResource(content) {
                    @Override
                    public String getFilename() {
                        return "original.mp4";
                    }
                });
        return client.post()
                .uri(path)
                .header("X-Access-Token", token)
                .header("Idempotency-Key", key)
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(BodyInserters.fromMultipartData(parts.build()))
                .exchange()
                .expectBody()
                .returnResult()
                .getStatus()
                .value();
    }

    private JsonNode video(Fixture f, String token, String key) {
        return multipart(
                        endpoint(f),
                        token,
                        key,
                        VIDEO,
                        "original.mp4",
                        Map.of(
                                "title",
                                "Original title",
                                "description",
                                "Original description",
                                "rightsConfirmed",
                                "true"),
                        200)
                .path("result");
    }

    private JsonNode caption(Fixture f, String id, long expected, String key, byte[] content) {
        return multipart(
                        endpoint(f) + "/" + id + "/caption",
                        f.owner().token(),
                        key,
                        content,
                        "captions.vtt",
                        Map.of(
                                "expectedVersion",
                                Long.toString(expected),
                                "language",
                                "en",
                                "label",
                                "English"),
                        200)
                .path("result");
    }

    private JsonNode multipart(
            String path,
            String token,
            String key,
            byte[] content,
            String fileName,
            Map<String, String> fields,
            int status) {
        var parts = new MultipartBodyBuilder();
        fields.forEach(parts::part);
        parts.part(
                        "file",
                        new ByteArrayResource(content) {
                            @Override
                            public String getFilename() {
                                return fileName;
                            }
                        })
                .contentType(MediaType.APPLICATION_OCTET_STREAM);
        var request = client.post().uri(path).contentType(MediaType.MULTIPART_FORM_DATA);
        if (token != null) request.header("X-Access-Token", token);
        if (key != null) request.header("Idempotency-Key", key);
        return request.body(BodyInserters.fromMultipartData(parts.build()))
                .exchange()
                .expectStatus()
                .isEqualTo(status)
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody();
    }

    private byte[] read(String path, String token) {
        return client.get()
                .uri(path)
                .header("X-Access-Token", token)
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals("Cache-Control", "private, no-store")
                .expectHeader()
                .valueEquals("X-Content-Type-Options", "nosniff")
                .expectHeader()
                .valueMatches("Content-Disposition", "attachment;.*")
                .expectBody()
                .returnResult()
                .getResponseBody();
    }

    private static byte[] resource(String name) {
        try (var input = PrototypeHubRevisionVideoIntegrationTest.class.getResourceAsStream(name)) {
            if (input == null) throw new IllegalStateException("Missing video fixture");
            return input.readAllBytes();
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private Fixture fixture() throws Exception {
        Actor owner = actor(List.of("query", "save", "delete"));
        String project = id();
        var row = new PrototypeProjectEntity();
        row.setId(project);
        row.setName("Delivery project");
        row.setOwnerId(owner.id());
        row.setAccessEpoch(id());
        row.setCreatorId(owner.id());
        row.setModifierId(owner.id());
        row.setCreateTime(System.currentTimeMillis());
        row.setModifyTime(System.currentTimeMillis());
        projects.insert(row).block(TIMEOUT);
        JsonNode version = upload(project, null, null, "R1");
        return new Fixture(
                project,
                version.path("id").asText(),
                version.path("currentRevisionId").asText(),
                owner);
    }

    private JsonNode upload(String project, String version, String expected, String label)
            throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (String path : List.of("index.html", "child.html")) {
                zip.putNextEntry(new ZipEntry(path));
                zip.write(
                        ("<html><body>" + label + "<a href='child.html'>Child</a></body></html>")
                                .getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        var parts = new MultipartBodyBuilder();
        parts.part("versionName", label);
        if (expected != null) parts.part("expectedRevisionId", expected);
        parts.part(
                        "file",
                        new ByteArrayResource(bytes.toByteArray()) {
                            @Override
                            public String getFilename() {
                                return "site.zip";
                            }
                        })
                .contentType(MediaType.APPLICATION_OCTET_STREAM);
        return client.method(version == null ? HttpMethod.POST : HttpMethod.PUT)
                .uri(
                        version == null
                                ? "/prototype-hub/projects/" + project + "/versions"
                                : "/prototype-hub/versions/" + version)
                .header("X-Access-Token", admin)
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(BodyInserters.fromMultipartData(parts.build()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody()
                .path("result");
    }

    private Actor actor(List<String> actions) {
        String role = id();
        result(HttpMethod.POST, "/role", admin, Map.of("id", role, "name", "Video test"));
        result(
                HttpMethod.PATCH,
                "/autz-setting",
                admin,
                Map.of(
                        "id",
                        id(),
                        "permission",
                        "prototype-hub-version",
                        "dimensionType",
                        "role",
                        "dimensionTarget",
                        role,
                        "actions",
                        actions,
                        "state",
                        1));
        String username = "video-" + role;
        String user =
                result(
                                HttpMethod.POST,
                                "/user/detail/_create",
                                admin,
                                Map.of(
                                        "name",
                                        "Video test",
                                        "username",
                                        username,
                                        "password",
                                        PASSWORD))
                        .path("id")
                        .asText();
        result(HttpMethod.POST, "/role/" + role + "/users/_bind", admin, List.of(user));
        return new Actor(user, login(username));
    }

    private void member(String project, String user, String role) {
        var row = new PrototypeProjectMemberEntity();
        row.setId(id());
        row.setProjectId(project);
        row.setUserId(user);
        row.setRole(role);
        row.setCreateTime(1L);
        members.insert(row).block(TIMEOUT);
    }

    private String login(String username) {
        return result(
                        HttpMethod.POST,
                        "/authorize/login",
                        null,
                        Map.of("username", username, "password", PASSWORD))
                .path("token")
                .asText();
    }

    private String endpoint(Fixture f) {
        return "/prototype-hub/versions/" + f.version() + "/revisions/" + f.revision() + "/videos";
    }

    private Map<String, Object> update(long expected, String key) {
        var input = new LinkedHashMap<String, Object>();
        input.put("clientRequestId", key);
        input.put("expectedVersion", expected);
        input.put("title", "Video <b>ordinary text</b>");
        input.put("description", "line\ntext");
        input.put(
                "points",
                List.of(
                        Map.of(
                                "id", "later", "timeMs", 1500, "title", "Later", "notes", "Second",
                                "pageId", CHILD),
                        Map.of("id", "start", "timeMs", 0, "title", "Start", "pageId", PAGE)));
        return input;
    }

    private Map<String, Object> mutation(long expected, String key) {
        return Map.of("expectedVersion", expected, "clientRequestId", key);
    }

    private void sql(String source) {
        database.sql(source).fetch().rowsUpdated().block(TIMEOUT);
    }

    private long count(String sql) {
        return database.sql(sql).map((r, m) -> r.get("count", Long.class)).one().block(TIMEOUT);
    }

    private JsonNode result(HttpMethod method, String path, String token, Object body) {
        return call(method, path, token, body, 200).path("result");
    }

    private JsonNode call(HttpMethod method, String path, String token, Object body, int status) {
        var request = client.method(method).uri(path);
        if (token != null) request.header("X-Access-Token", token);
        if (body != null) request.bodyValue(body);
        JsonNode response =
                request.exchange()
                        .expectStatus()
                        .isEqualTo(status)
                        .expectBody(JsonNode.class)
                        .returnResult()
                        .getResponseBody();
        assertNotNull(response);
        return response;
    }

    private int status(HttpMethod method, String path, String token, Object body) {
        return client.method(method)
                .uri(path)
                .header("X-Access-Token", token)
                .bodyValue(body)
                .exchange()
                .expectBody()
                .returnResult()
                .getStatus()
                .value();
    }

    private static Path temporaryStorage() {
        try {
            return Files.createTempDirectory("prototype-video-items-");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static String id() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private record Actor(String id, String token) {}

    private record Fixture(String project, String version, String revision, Actor owner) {}
}
