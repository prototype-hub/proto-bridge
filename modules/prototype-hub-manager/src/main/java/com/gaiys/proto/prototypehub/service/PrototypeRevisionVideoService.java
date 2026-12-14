package com.gaiys.proto.prototypehub.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gaiys.proto.prototypehub.entity.PrototypeRevisionEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeRevisionVideoEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeVersionEntity;
import com.gaiys.proto.prototypehub.exception.PrototypeHubException;
import com.gaiys.proto.prototypehub.service.PrototypeCreationReceiptService.Request;
import com.gaiys.proto.prototypehub.service.PrototypeProjectAccessService.Action;
import com.gaiys.proto.prototypehub.service.PrototypeRevisionVideoFileService.Candidate;
import com.gaiys.proto.prototypehub.service.PrototypeRevisionVideoFileService.Stored;
import com.gaiys.proto.prototypehub.service.validation.RevisionVideoConfiguration;
import com.gaiys.proto.prototypehub.web.info.RevisionVideoPoint;
import com.gaiys.proto.prototypehub.web.request.RevisionVideoRequests;
import com.gaiys.proto.prototypehub.web.response.RevisionVideoMutationResponse;
import com.gaiys.proto.prototypehub.web.response.RevisionVideoResponse;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.hswebframework.ezorm.rdb.mapping.ReactiveQuery;
import org.hswebframework.ezorm.rdb.mapping.ReactiveRepository;
import org.hswebframework.web.api.crud.entity.PagerResult;
import org.hswebframework.web.api.crud.entity.QueryParamEntity;
import org.hswebframework.web.crud.query.QueryHelper;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** 固定修订视频唯一业务边界；复用当前成员授权、父级锁、持久回执和事务文件清理。 */
@Service
@RequiredArgsConstructor
public class PrototypeRevisionVideoService {
    public static final int MAX_VIDEOS = 10;
    public static final long MAX_REVISION_BYTES = 500L * 1024 * 1024;
    private final ReactiveRepository<PrototypeRevisionVideoEntity, String> videos;
    private final PrototypeRevisionVideoFileService files;
    private final PrototypeProjectAccessService access;
    private final PrototypeRevisionService revisions;
    private final PrototypeCreationReceiptService receipts;
    private final FileCleanupService cleanup;
    private final TransactionalOperator transactions;
    private final ObjectMapper json;

    private record Scope(
            String user, String project, String version, PrototypeRevisionEntity fixed) {}

    public Mono<RevisionVideoMutationResponse> upload(
            String version,
            String revision,
            FilePart file,
            String title,
            String description,
            String rightsConfirmed,
            String key) {
        return Mono.defer(
                        () -> {
                            var config =
                                    RevisionVideoConfiguration.of(
                                            title, description, List.of(), json);
                            if (!"true".equals(rightsConfirmed)) return Mono.error(invalid());
                            requireKey(key);
                            return prepare(version, revision, Action.EDIT)
                                    .flatMap(
                                            scope ->
                                                    files.uploadVideo(
                                                            scope.project(),
                                                            version,
                                                            file,
                                                            candidate ->
                                                                    locked(
                                                                            scope,
                                                                            () ->
                                                                                    create(
                                                                                            scope,
                                                                                            candidate,
                                                                                            config,
                                                                                            key))));
                        })
                .checkpoint("prototype-hub/video/upload");
    }

    private Mono<Stored<RevisionVideoMutationResponse>> create(
            Scope scope, Candidate candidate, RevisionVideoConfiguration config, String key) {
        Request request =
                request(
                        scope,
                        "upload",
                        key,
                        null,
                        null,
                        config.title(),
                        config.description(),
                        "true",
                        candidate.fileName(),
                        Long.toString(candidate.size()),
                        candidate.sha256());
        String id = request.id();
        return replayStored(scope, request, id, false)
                .switchIfEmpty(
                        Mono.defer(
                                () ->
                                        scoped(scope)
                                                .count()
                                                .flatMap(
                                                        count -> {
                                                            if (count >= MAX_VIDEOS)
                                                                return Mono.error(limit());
                                                            // 至多十条原视频行；统计和插入处在同一个版本锁与事务内。
                                                            return scoped(scope)
                                                                    .paging(0, MAX_VIDEOS)
                                                                    .fetch()
                                                                    .map(
                                                                            PrototypeRevisionVideoEntity
                                                                                    ::getFileSize)
                                                                    .reduce(0L, Long::sum)
                                                                    .flatMap(
                                                                            bytes -> {
                                                                                if (bytes
                                                                                                + candidate
                                                                                                        .size()
                                                                                        > MAX_REVISION_BYTES)
                                                                                    return Mono
                                                                                            .error(
                                                                                                    limit());
                                                                                var row =
                                                                                        row(
                                                                                                scope,
                                                                                                id,
                                                                                                candidate,
                                                                                                config);
                                                                                return videos.insert(
                                                                                                row)
                                                                                        .then(
                                                                                                record(
                                                                                                        scope,
                                                                                                        request))
                                                                                        .thenReturn(
                                                                                                new Stored<>(
                                                                                                        current(
                                                                                                                row),
                                                                                                        row
                                                                                                                .getStoragePath()));
                                                                            });
                                                        })));
    }

    public Mono<PagerResult<RevisionVideoResponse>> query(
            String version, String revision, RevisionVideoRequests.Query input) {
        return prepare(version, revision, Action.READ)
                .flatMap(
                        scope -> {
                            var query =
                                    QueryParamEntity.newQuery()
                                            .where(
                                                    PrototypeRevisionVideoEntity::getProjectId,
                                                    scope.project())
                                            .and(
                                                    PrototypeRevisionVideoEntity::getVersionId,
                                                    scope.version())
                                            .and(
                                                    PrototypeRevisionVideoEntity::getRevisionId,
                                                    scope.fixed().getId())
                                            .orderByDesc(PrototypeRevisionVideoEntity::getCreatedAt)
                                            .orderByAsc(PrototypeRevisionVideoEntity::getId)
                                            .getParam();
                            query.doPaging(input.getPageIndex(), input.getPageSize());
                            query.setParallelPager(true);
                            return QueryHelper.queryPager(
                                    query, videos::createQuery, this::response);
                        });
    }

    public Mono<RevisionVideoResponse> detail(String version, String revision, String id) {
        return prepare(version, revision, Action.READ)
                .flatMap(scope -> require(scope, id))
                .map(this::response);
    }

    public Mono<RevisionVideoMutationResponse> update(
            String version, String revision, String id, RevisionVideoRequests.Update input) {
        return Mono.defer(
                        () -> {
                            var config =
                                    RevisionVideoConfiguration.of(
                                            input.getTitle(),
                                            input.getDescription(),
                                            input.getPoints(),
                                            json);
                            return prepare(version, revision, Action.EDIT)
                                    // 不可变清单的文件解析不持业务锁；事务内仍重验当前固定范围与EDIT。
                                    .flatMap(
                                            scope ->
                                                    revisions
                                                            .pages(scope.fixed())
                                                            .map(
                                                                    pages -> {
                                                                        config.requirePages(pages);
                                                                        return scope;
                                                                    }))
                                    .flatMap(
                                            scope ->
                                                    locked(
                                                            scope,
                                                            () -> {
                                                                Request request =
                                                                        request(
                                                                                scope,
                                                                                "update",
                                                                                input
                                                                                        .getClientRequestId(),
                                                                                id,
                                                                                input
                                                                                        .getExpectedVersion(),
                                                                                config.title(),
                                                                                config
                                                                                        .description(),
                                                                                config
                                                                                        .pointsJson());
                                                                return replay(scope, request, id)
                                                                        .switchIfEmpty(
                                                                                Mono.defer(
                                                                                        () ->
                                                                                                require(
                                                                                                                scope,
                                                                                                                id)
                                                                                                        .flatMap(
                                                                                                                row ->
                                                                                                                        updateConfiguration(
                                                                                                                                scope,
                                                                                                                                row,
                                                                                                                                config,
                                                                                                                                input
                                                                                                                                        .getExpectedVersion(),
                                                                                                                                request))));
                                                            }));
                        })
                .checkpoint("prototype-hub/video/update");
    }

    private Mono<RevisionVideoMutationResponse> updateConfiguration(
            Scope scope,
            PrototypeRevisionVideoEntity row,
            RevisionVideoConfiguration config,
            long expected,
            Request request) {
        checkVersion(row, expected, true);
        config.requireDuration(row.getDurationMs());
        row.setTitle(config.title());
        row.setDescription(config.description());
        row.setPointsJson(config.pointsJson());
        changed(scope, row, expected);
        return videos.createUpdate()
                .set(row::getTitle)
                .set(row::getDescription)
                .set(row::getPointsJson)
                .set(row::getConfigVersion)
                .set(row::getUpdaterId)
                .set(row::getUpdatedAt)
                .where(PrototypeRevisionVideoEntity::getId, row.getId())
                .and(PrototypeRevisionVideoEntity::getConfigVersion, expected)
                .execute()
                .flatMap(count -> count == 1 ? record(scope, request) : Mono.error(conflict()))
                .thenReturn(current(row));
    }

    public Mono<RevisionVideoMutationResponse> delete(
            String version, String revision, String id, RevisionVideoRequests.Delete input) {
        return prepare(version, revision, Action.EDIT)
                .flatMap(
                        scope ->
                                locked(
                                        scope,
                                        () -> {
                                            Request request =
                                                    request(
                                                            scope,
                                                            "delete",
                                                            input.getClientRequestId(),
                                                            id,
                                                            input.getExpectedVersion());
                                            return replay(scope, request, id)
                                                    .switchIfEmpty(
                                                            Mono.defer(
                                                                    () ->
                                                                            require(scope, id)
                                                                                    .flatMap(
                                                                                            row -> {
                                                                                                checkVersion(
                                                                                                        row,
                                                                                                        input
                                                                                                                .getExpectedVersion(),
                                                                                                        false);
                                                                                                return queue(
                                                                                                                row)
                                                                                                        .then(
                                                                                                                videos.createDelete()
                                                                                                                        .where(
                                                                                                                                PrototypeRevisionVideoEntity
                                                                                                                                        ::getId,
                                                                                                                                id)
                                                                                                                        .and(
                                                                                                                                PrototypeRevisionVideoEntity
                                                                                                                                        ::getConfigVersion,
                                                                                                                                input
                                                                                                                                        .getExpectedVersion())
                                                                                                                        .execute())
                                                                                                        .flatMap(
                                                                                                                count ->
                                                                                                                        count
                                                                                                                                        == 1
                                                                                                                                ? record(
                                                                                                                                        scope,
                                                                                                                                        request)
                                                                                                                                : Mono
                                                                                                                                        .error(
                                                                                                                                                conflict()))
                                                                                                        .thenReturn(
                                                                                                                missing(
                                                                                                                        id));
                                                                                            })));
                                        }))
                .checkpoint("prototype-hub/video/delete");
    }

    public Mono<RevisionVideoMutationResponse> uploadCaption(
            String version,
            String revision,
            String id,
            FilePart file,
            String language,
            String label,
            String expectedVersion,
            String key) {
        return Mono.defer(
                        () -> {
                            long expected = RevisionVideoConfiguration.expected(expectedVersion);
                            String tag = RevisionVideoConfiguration.language(language);
                            String name = RevisionVideoConfiguration.text(label, 80, false);
                            requireKey(key);
                            return prepare(version, revision, Action.EDIT)
                                    .flatMap(
                                            scope ->
                                                    find(scope, id)
                                                            .map(
                                                                    PrototypeRevisionVideoEntity
                                                                            ::getDurationMs)
                                                            // 已删视频仍须验证原文件指纹才能重放missing；新写入在锁内require后才可能成功。
                                                            .defaultIfEmpty(24L * 60 * 60 * 1000)
                                                            .flatMap(
                                                                    duration ->
                                                                            files.uploadCaption(
                                                                                    scope.project(),
                                                                                    version,
                                                                                    file,
                                                                                    duration,
                                                                                    candidate ->
                                                                                            locked(
                                                                                                    scope,
                                                                                                    () ->
                                                                                                            replaceCaption(
                                                                                                                    scope,
                                                                                                                    id,
                                                                                                                    candidate,
                                                                                                                    tag,
                                                                                                                    name,
                                                                                                                    expected,
                                                                                                                    key)))));
                        })
                .checkpoint("prototype-hub/video/caption-upload");
    }

    private Mono<Stored<RevisionVideoMutationResponse>> replaceCaption(
            Scope scope,
            String id,
            Candidate candidate,
            String language,
            String label,
            long expected,
            String key) {
        Request request =
                request(
                        scope,
                        "caption-upload",
                        key,
                        id,
                        expected,
                        language,
                        label,
                        candidate.fileName(),
                        Long.toString(candidate.size()),
                        candidate.sha256());
        return replayStored(scope, request, id, true)
                .switchIfEmpty(
                        Mono.defer(
                                () ->
                                        require(scope, id)
                                                .flatMap(
                                                        row -> {
                                                            checkVersion(row, expected, true);
                                                            Mono<Void> previous = queueCaption(row);
                                                            row.setCaptionStoragePath(
                                                                    candidate.path());
                                                            row.setCaptionFileName(
                                                                    candidate.fileName());
                                                            row.setCaptionSize(candidate.size());
                                                            row.setCaptionSha256(
                                                                    candidate.sha256());
                                                            row.setCaptionLanguage(language);
                                                            row.setCaptionLabel(label);
                                                            changed(scope, row, expected);
                                                            return previous.then(
                                                                            videos.createUpdate()
                                                                                    .set(
                                                                                            row
                                                                                                    ::getCaptionStoragePath)
                                                                                    .set(
                                                                                            row
                                                                                                    ::getCaptionFileName)
                                                                                    .set(
                                                                                            row
                                                                                                    ::getCaptionSize)
                                                                                    .set(
                                                                                            row
                                                                                                    ::getCaptionSha256)
                                                                                    .set(
                                                                                            row
                                                                                                    ::getCaptionLanguage)
                                                                                    .set(
                                                                                            row
                                                                                                    ::getCaptionLabel)
                                                                                    .set(
                                                                                            row
                                                                                                    ::getConfigVersion)
                                                                                    .set(
                                                                                            row
                                                                                                    ::getUpdaterId)
                                                                                    .set(
                                                                                            row
                                                                                                    ::getUpdatedAt)
                                                                                    .where(
                                                                                            PrototypeRevisionVideoEntity
                                                                                                    ::getId,
                                                                                            id)
                                                                                    .and(
                                                                                            PrototypeRevisionVideoEntity
                                                                                                    ::getConfigVersion,
                                                                                            expected)
                                                                                    .execute())
                                                                    .flatMap(
                                                                            count ->
                                                                                    count == 1
                                                                                            ? record(
                                                                                                    scope,
                                                                                                    request)
                                                                                            : Mono
                                                                                                    .error(
                                                                                                            conflict()))
                                                                    .thenReturn(
                                                                            new Stored<>(
                                                                                    current(row),
                                                                                    candidate
                                                                                            .path()));
                                                        })));
    }

    public Mono<RevisionVideoMutationResponse> deleteCaption(
            String version, String revision, String id, RevisionVideoRequests.Delete input) {
        return prepare(version, revision, Action.EDIT)
                .flatMap(
                        scope ->
                                locked(
                                        scope,
                                        () -> {
                                            Request request =
                                                    request(
                                                            scope,
                                                            "caption-delete",
                                                            input.getClientRequestId(),
                                                            id,
                                                            input.getExpectedVersion());
                                            return replay(scope, request, id)
                                                    .switchIfEmpty(
                                                            Mono.defer(
                                                                    () ->
                                                                            require(scope, id)
                                                                                    .flatMap(
                                                                                            row ->
                                                                                                    removeCaption(
                                                                                                            scope,
                                                                                                            row,
                                                                                                            input
                                                                                                                    .getExpectedVersion(),
                                                                                                            request))));
                                        }))
                .checkpoint("prototype-hub/video/caption-delete");
    }

    private Mono<RevisionVideoMutationResponse> removeCaption(
            Scope scope, PrototypeRevisionVideoEntity row, long expected, Request request) {
        checkVersion(row, expected, true);
        Mono<Void> previous = queueCaption(row);
        row.setCaptionStoragePath(null);
        row.setCaptionFileName(null);
        row.setCaptionSize(null);
        row.setCaptionSha256(null);
        row.setCaptionLanguage(null);
        row.setCaptionLabel(null);
        changed(scope, row, expected);
        return previous.then(
                        videos.createUpdate()
                                .setNull(PrototypeRevisionVideoEntity::getCaptionStoragePath)
                                .setNull(PrototypeRevisionVideoEntity::getCaptionFileName)
                                .setNull(PrototypeRevisionVideoEntity::getCaptionSize)
                                .setNull(PrototypeRevisionVideoEntity::getCaptionSha256)
                                .setNull(PrototypeRevisionVideoEntity::getCaptionLanguage)
                                .setNull(PrototypeRevisionVideoEntity::getCaptionLabel)
                                .set(row::getConfigVersion)
                                .set(row::getUpdaterId)
                                .set(row::getUpdatedAt)
                                .where(PrototypeRevisionVideoEntity::getId, row.getId())
                                .and(PrototypeRevisionVideoEntity::getConfigVersion, expected)
                                .execute())
                .flatMap(count -> count == 1 ? record(scope, request) : Mono.error(conflict()))
                .thenReturn(current(row));
    }

    /** 完整性I/O前后都核当前权限与原字节归属，字幕被替换时不能返回旧文件。 */
    public Mono<ResponseEntity<Resource>> read(
            String version, String revision, String id, boolean caption) {
        return prepare(version, revision, Action.READ)
                .flatMap(scope -> require(scope, id))
                .flatMap(
                        row -> {
                            if (caption && row.getCaptionStoragePath() == null)
                                return Mono.error(fileMissing());
                            return files.read(
                                            row.getProjectId(),
                                            path(row, caption),
                                            caption ? row.getCaptionFileName() : row.getFileName(),
                                            caption ? row.getCaptionSize() : row.getFileSize(),
                                            hash(row, caption),
                                            caption)
                                    .flatMap(
                                            content ->
                                                    prepare(version, revision, Action.READ)
                                                            .flatMap(scope -> require(scope, id))
                                                            .filter(
                                                                    now ->
                                                                            Objects.equals(
                                                                                            path(
                                                                                                    row,
                                                                                                    caption),
                                                                                            path(
                                                                                                    now,
                                                                                                    caption))
                                                                                    && Objects
                                                                                            .equals(
                                                                                                    hash(
                                                                                                            row,
                                                                                                            caption),
                                                                                                    hash(
                                                                                                            now,
                                                                                                            caption)))
                                                            .switchIfEmpty(
                                                                    Mono.error(
                                                                            PrototypeRevisionVideoService
                                                                                    ::fileMissing))
                                                            .thenReturn(content));
                        })
                .checkpoint("prototype-hub/video/read");
    }

    private Mono<RevisionVideoMutationResponse> replay(Scope scope, Request request, String id) {
        return receipts.replay(
                request, ignored -> find(scope, id).map(this::current).defaultIfEmpty(missing(id)));
    }

    private Mono<Stored<RevisionVideoMutationResponse>> replayStored(
            Scope scope, Request request, String id, boolean caption) {
        return receipts.replay(
                request,
                ignored ->
                        find(scope, id)
                                .map(row -> new Stored<>(current(row), path(row, caption)))
                                .defaultIfEmpty(new Stored<>(missing(id), null)));
    }

    private Mono<Scope> prepare(String version, String revision, Action action) {
        return access.current()
                .flatMap(
                        actor ->
                                authorize(actor.userId(), version, action, true)
                                        .flatMap(
                                                row ->
                                                        revisions
                                                                .require(row, revision)
                                                                .map(
                                                                        fixed ->
                                                                                new Scope(
                                                                                        actor
                                                                                                .userId(),
                                                                                        row
                                                                                                .getProjectId(),
                                                                                        version,
                                                                                        fixed))));
    }

    private Mono<PrototypeVersionEntity> authorize(
            String user, String version, Action action, boolean audit) {
        return access.actor(user)
                .flatMap(
                        actor ->
                                actor.authentication()
                                                .hasPermission(
                                                        "prototype-hub-version",
                                                        action == Action.READ ? "query" : "save")
                                        ? access.requireVersion(actor, version, action, audit)
                                        : Mono.error(PrototypeProjectAccessService.roleDenied()));
    }

    private <T> Mono<T> locked(Scope scope, Supplier<Mono<T>> operation) {
        // 所有写入及原键重放先锁活跃账号，再锁项目/版本，最后复核当前授权与固定归属。
        return access.lockActiveUsers(scope.user())
                .then(access.lockProject(scope.project()))
                .then(access.lockVersion(scope.version()))
                .then(authorize(scope.user(), scope.version(), Action.EDIT, false))
                .filter(version -> scope.project().equals(version.getProjectId()))
                .switchIfEmpty(Mono.error(() -> PrototypeHubException.missing("version")))
                .flatMap(version -> revisions.require(version, scope.fixed().getId()))
                .then(Mono.defer(operation))
                .as(transactions::transactional);
    }

    private ReactiveQuery<PrototypeRevisionVideoEntity> scoped(Scope scope) {
        return videos.createQuery()
                .where(PrototypeRevisionVideoEntity::getProjectId, scope.project())
                .and(PrototypeRevisionVideoEntity::getVersionId, scope.version())
                .and(PrototypeRevisionVideoEntity::getRevisionId, scope.fixed().getId());
    }

    private Mono<PrototypeRevisionVideoEntity> find(Scope scope, String id) {
        return scoped(scope).and(PrototypeRevisionVideoEntity::getId, id).fetch().singleOrEmpty();
    }

    private Mono<PrototypeRevisionVideoEntity> require(Scope scope, String id) {
        return find(scope, id)
                .switchIfEmpty(Mono.error(() -> PrototypeHubException.missing("video")));
    }

    private PrototypeRevisionVideoEntity row(
            Scope scope, String id, Candidate candidate, RevisionVideoConfiguration config) {
        var row = new PrototypeRevisionVideoEntity();
        row.setId(id);
        row.setProjectId(scope.project());
        row.setVersionId(scope.version());
        row.setRevisionId(scope.fixed().getId());
        row.setTitle(config.title());
        row.setDescription(config.description());
        row.setPointsJson(config.pointsJson());
        row.setStoragePath(candidate.path());
        row.setFileName(candidate.fileName());
        row.setFileSize(candidate.size());
        row.setSha256(candidate.sha256());
        row.setDurationMs(candidate.durationMs());
        row.setConfigVersion(0L);
        row.setCreatorId(scope.user());
        row.setUpdaterId(scope.user());
        row.setCreatedAt(System.currentTimeMillis());
        row.setUpdatedAt(row.getCreatedAt());
        return row;
    }

    private static void changed(Scope scope, PrototypeRevisionVideoEntity row, long expected) {
        row.setConfigVersion(expected + 1);
        row.setUpdaterId(scope.user());
        row.setUpdatedAt(System.currentTimeMillis());
    }

    private RevisionVideoResponse response(PrototypeRevisionVideoEntity row) {
        try {
            List<RevisionVideoPoint> points =
                    json.readValue(row.getPointsJson(), new TypeReference<>() {});
            var caption =
                    row.getCaptionStoragePath() == null
                            ? null
                            : new RevisionVideoResponse.Caption(
                                    row.getCaptionFileName(),
                                    row.getCaptionSize(),
                                    row.getCaptionSha256(),
                                    row.getCaptionLanguage(),
                                    row.getCaptionLabel());
            return new RevisionVideoResponse(
                    row.getId(),
                    row.getProjectId(),
                    row.getVersionId(),
                    row.getRevisionId(),
                    row.getTitle(),
                    row.getDescription(),
                    row.getFileName(),
                    row.getFileSize(),
                    row.getSha256(),
                    row.getDurationMs(),
                    points,
                    caption,
                    row.getConfigVersion(),
                    row.getCreatedAt(),
                    row.getUpdatedAt());
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Unable to decode video points", error);
        }
    }

    private RevisionVideoMutationResponse current(PrototypeRevisionVideoEntity row) {
        return new RevisionVideoMutationResponse(row.getId(), "current", response(row));
    }

    private static RevisionVideoMutationResponse missing(String id) {
        return new RevisionVideoMutationResponse(id, "missing", null);
    }

    private Request request(
            Scope scope,
            String operation,
            String key,
            String id,
            Long expected,
            String... payload) {
        requireKey(key);
        var fields =
                new ArrayList<>(
                        Arrays.asList(
                                scope.project(),
                                scope.version(),
                                scope.fixed().getId(),
                                id,
                                expected == null ? null : expected.toString()));
        fields.addAll(Arrays.asList(payload));
        return receipts.request(
                scope.user(),
                "video-" + operation,
                scope.fixed().getId(),
                key,
                fields.toArray(String[]::new));
    }

    private Mono<Void> record(Scope scope, Request request) {
        // 与资料包一致由逻辑版本拥有回执，视频删除保留回执，版本永久清理才结束去重。
        return receipts.record(request, scope.version(), scope.fixed().getId());
    }

    private static void requireKey(String key) {
        if (key == null)
            throw PrototypeHubException.badRequest(
                    "error.prototype-hub.idempotency_key_invalid",
                    "PROTOTYPE_HUB_IDEMPOTENCY_KEY_INVALID");
    }

    private static void checkVersion(
            PrototypeRevisionVideoEntity row, long expected, boolean increment) {
        if (row.getConfigVersion() != expected || (increment && expected >= 9007199254740991L))
            throw conflict();
    }

    private static String path(PrototypeRevisionVideoEntity row, boolean caption) {
        return caption ? row.getCaptionStoragePath() : row.getStoragePath();
    }

    private static String hash(PrototypeRevisionVideoEntity row, boolean caption) {
        return caption ? row.getCaptionSha256() : row.getSha256();
    }

    private Mono<Void> queueCaption(PrototypeRevisionVideoEntity row) {
        return row.getCaptionStoragePath() == null
                ? Mono.empty()
                : cleanup.enqueueVideoFile(
                        row.getProjectId(), row.getVersionId(), row.getCaptionStoragePath());
    }

    private Mono<Void> queue(PrototypeRevisionVideoEntity row) {
        return cleanup.enqueueVideoFile(
                        row.getProjectId(), row.getVersionId(), row.getStoragePath())
                .then(queueCaption(row));
    }

    public Mono<Void> purgeVersion(String id) {
        return purge("versionId", id);
    }

    public Mono<Void> purgeProject(String id) {
        return purge("projectId", id);
    }

    /** 父资源永久清理事务内分批删除引用和登记清理；软删保留视频与原字节。 */
    private Mono<Void> purge(String field, String id) {
        return videos.createQuery()
                .select(
                        PrototypeRevisionVideoEntity::getId,
                        PrototypeRevisionVideoEntity::getProjectId,
                        PrototypeRevisionVideoEntity::getVersionId,
                        PrototypeRevisionVideoEntity::getStoragePath,
                        PrototypeRevisionVideoEntity::getCaptionStoragePath)
                .where(field, id)
                .paging(0, 100)
                .fetch()
                .collectList()
                .flatMap(
                        rows -> {
                            if (rows.isEmpty()) return Mono.empty();
                            return Flux.fromIterable(rows)
                                    .concatMap(this::queue, 1)
                                    .then(
                                            videos.createDelete()
                                                    .in(
                                                            PrototypeRevisionVideoEntity::getId,
                                                            rows.stream()
                                                                    .map(
                                                                            PrototypeRevisionVideoEntity
                                                                                    ::getId)
                                                                    .toList())
                                                    .execute())
                                    .then(Mono.defer(() -> purge(field, id)));
                        });
    }

    private static PrototypeHubException invalid() {
        return RevisionVideoConfiguration.invalid();
    }

    private static PrototypeHubException conflict() {
        return new PrototypeHubException(
                "error.prototype-hub.video_conflict", "PROTOTYPE_HUB_VIDEO_CONFLICT", 409);
    }

    private static PrototypeHubException limit() {
        return new PrototypeHubException(
                "error.prototype-hub.video_limit_reached",
                "PROTOTYPE_HUB_VIDEO_LIMIT_REACHED",
                409);
    }

    private static PrototypeHubException fileMissing() {
        return PrototypeHubException.notFound(
                "error.prototype-hub.video_file_missing", "PROTOTYPE_HUB_VIDEO_FILE_MISSING");
    }
}
