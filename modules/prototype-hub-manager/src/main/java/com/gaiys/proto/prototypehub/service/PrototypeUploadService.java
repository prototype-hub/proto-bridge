package com.gaiys.proto.prototypehub.service;

import com.gaiys.proto.prototypehub.entity.PrototypeRevisionEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeRevisionMaterialEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeVersionEntity;
import com.gaiys.proto.prototypehub.exception.PrototypeHubException;
import com.gaiys.proto.prototypehub.service.PrototypeStorageService.UploadPaths;
import com.gaiys.proto.prototypehub.service.content.PrototypeContentCatalog;
import com.gaiys.proto.prototypehub.service.content.PrototypeContentProvider;
import com.gaiys.proto.prototypehub.service.validation.RevisionMaterialSource;
import com.gaiys.proto.prototypehub.storage.builder.PrototypeManifestBuilder;
import com.gaiys.proto.prototypehub.storage.copy.FixedSnapshotFiles;
import com.gaiys.proto.prototypehub.storage.extractor.SecureZipExtractor;
import com.gaiys.proto.prototypehub.storage.work.FileWork;
import com.gaiys.proto.prototypehub.web.request.RevisionMaterialRequests;
import com.gaiys.proto.prototypehub.web.response.UploadOperationResponse;
import java.io.OutputStream;
import java.nio.file.Files;
import java.security.DigestInputStream;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionSynchronization;
import org.springframework.transaction.reactive.TransactionSynchronizationManager;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

/**
 * 协调原型 ZIP 接收、解压和版本持久化。
 *
 * <p>每次订阅独立创建上传目录和事务结果信号；usingWhen 等待数据库最终结果决定目录归属， 提交后的取消不会删除已生效的文件；历史及软删除目录持续保留。
 */
@Service
@Slf4j
@AllArgsConstructor
public class PrototypeUploadService {
    private final PrototypeProjectService projects;
    private final PrototypeInstallationService installations;
    private final PrototypeVersionService versions;
    private final PrototypeStorageService storage;
    private final SecureZipExtractor extractor;
    private final FileWork work;
    private final TransactionalOperator transactions;
    private final FileCleanupService cleanup;
    private final PrototypeCreationReceiptService receipts;
    private final PrototypeProjectAccessService access;
    private final PrototypeRevisionService revisions;
    private final PrototypeManifestBuilder manifests;

    private final PrototypeRevisionMaterialService materials;
    private final FixedSnapshotFiles snapshotFiles;

    private final PrototypeContentCatalog content = new PrototypeContentCatalog();

    @Autowired(required = false)
    void contentProviders(List<PrototypeContentProvider> providers) {
        content.register(providers);
    }

    public Mono<PrototypeVersionEntity> upload(
            String project, String name, String description, FilePart file, String actor) {
        return upload(project, name, description, file, actor, null);
    }

    /** 可选请求键仅影响创建重试；未提供的已发布客户端保持原有创建语义。 */
    public Mono<PrototypeVersionEntity> upload(
            String project,
            String name,
            String description,
            FilePart file,
            String actor,
            String key) {
        return upload(
                project,
                name,
                description,
                file,
                actor,
                key,
                new RevisionMaterialRequests.Source());
    }

    public Mono<PrototypeVersionEntity> upload(
            String project,
            String name,
            String description,
            FilePart file,
            String actor,
            String key,
            RevisionMaterialRequests.Source sourceInput) {
        return upload(
                project,
                name,
                description,
                file,
                actor,
                key,
                sourceInput,
                null,
                ignored -> Mono.empty());
    }

    /** 扩展创建上下文参与幂等校验，回调仅在首次创建的持锁事务内执行。 */
    public Mono<PrototypeVersionEntity> uploadWithHooks(
            String project,
            String name,
            String description,
            FilePart file,
            String actor,
            String key,
            String context,
            Function<PrototypeVersionEntity, Mono<Void>> afterPersist) {
        return upload(
                project,
                name,
                description,
                file,
                actor,
                key,
                new RevisionMaterialRequests.Source(),
                context,
                afterPersist);
    }

    private Mono<PrototypeVersionEntity> upload(
            String project,
            String name,
            String description,
            FilePart file,
            String actor,
            String key,
            RevisionMaterialRequests.Source sourceInput,
            String context,
            Function<PrototypeVersionEntity, Mono<Void>> afterPersist) {
        return Mono.defer(
                () -> {
                    validate(name, description, file);
                    var source = RevisionMaterialSource.of(sourceInput);
                    String[] fields;
                    if (source.recorded()) {
                        fields =
                                new String[] {
                                    name.trim(),
                                    description,
                                    source.tool(),
                                    source.name(),
                                    source.url(),
                                    source.notes()
                                };
                    } else if (context != null) {
                        fields = new String[] {name.trim(), description, context};
                    } else {
                        fields = new String[] {name.trim(), description};
                    }
                    var request = receipts.request(actor, "create-version", project, key, fields);
                    String id = PrototypeShareService.random();
                    UploadAttempt attempt = new UploadAttempt();
                    // 带键请求的回执可能指向已删除资源，须在读取完整指纹后统一返回幂等冲突。
                    Mono<Void> existingProject =
                            request == null
                                    ? access.requireProject(
                                                    project,
                                                    PrototypeProjectAccessService.Action.EDIT)
                                            .then()
                                    : projects.findActiveById(project)
                                            .flatMap(
                                                    found ->
                                                            access.requireProject(
                                                                    project,
                                                                    PrototypeProjectAccessService
                                                                            .Action.EDIT))
                                            .then();
                    return existingProject.then(
                            Mono.usingWhen(
                                    Mono.just(attempt),
                                    acquired ->
                                            prepareUpload(project, id, acquired)
                                                    .flatMap(
                                                            paths ->
                                                                    receiveAndCreate(
                                                                            project,
                                                                            id,
                                                                            name,
                                                                            description,
                                                                            file,
                                                                            actor,
                                                                            request,
                                                                            source,
                                                                            paths,
                                                                            acquired,
                                                                            afterPersist)),
                                    // 重放返回旧资源时本次目录不归任何版本所有，成功路径同样回收。
                                    paths -> cleanup(project, id, attempt),
                                    (paths, error) -> cleanup(project, id, attempt),
                                    paths -> cleanup(project, id, attempt)));
                });
    }

    public Mono<PrototypeVersionEntity> update(
            String id, String name, String description, FilePart file) {
        return update(id, name, description, file, null);
    }

    /** 可选客户端前置条件；缺省同样使用上传前快照比较，不能后到覆盖先提交的结果。 */
    public Mono<PrototypeVersionEntity> update(
            String id, String name, String description, FilePart file, String expectedRevisionId) {
        return update(
                id,
                name,
                description,
                file,
                expectedRevisionId,
                new RevisionMaterialRequests.Source());
    }

    public Mono<PrototypeVersionEntity> update(
            String id,
            String name,
            String description,
            FilePart file,
            String expectedRevisionId,
            RevisionMaterialRequests.Source sourceInput) {
        return update(
                id, name, description, file, expectedRevisionId, sourceInput, null, Mono::empty);
    }

    /**
     * 替换上传的公共协调入口；调用方不得持有外层事务或在文件接收期间持业务锁。
     *
     * @param key 可空的稳定请求键；元数据、前置修订与原始ZIP字节共同定义一次意图
     * @param commitAuthorization 文件已校验后、短事务内且项目锁之前执行的准入检查；每次订阅重新创建，
     *     可先取得调用方权限锁，空完成表示允许，异常原样传播并回滚；不得执行文件或外部网络I/O
     * @return 首次成功的固定修订；重放保留真实current指针，失败不发布候选
     * @since 1.0.0
     */
    public Mono<PrototypeVersionEntity> update(
            String id,
            String name,
            String description,
            FilePart file,
            String expectedRevisionId,
            RevisionMaterialRequests.Source sourceInput,
            String key,
            Supplier<Mono<Void>> commitAuthorization) {
        return Mono.defer(
                () -> {
                    validate(name, description, file);
                    var source = RevisionMaterialSource.of(sourceInput);
                    return access.current()
                            .flatMap(
                                    actor -> {
                                        var request =
                                                receipts.request(
                                                        actor.userId(),
                                                        "replace-version",
                                                        id,
                                                        key,
                                                        name.trim(),
                                                        description,
                                                        expectedRevisionId,
                                                        source.tool(),
                                                        source.name(),
                                                        source.url(),
                                                        source.notes());
                                        return access.requireVersion(
                                                        id,
                                                        PrototypeProjectAccessService.Action.EDIT)
                                                .flatMap(
                                                        old ->
                                                                revisions
                                                                        .current(old)
                                                                        .thenReturn(old))
                                                .flatMap(
                                                        old ->
                                                                updateExistingVersion(
                                                                        id,
                                                                        old,
                                                                        name,
                                                                        description,
                                                                        file,
                                                                        actor.userId(),
                                                                        source,
                                                                        expectedRevisionId,
                                                                        request,
                                                                        commitAuthorization));
                                    });
                });
    }

    /** 成功回执是唯一结果证据；查无回执不能证明另一请求未在途。 */
    public Mono<UploadOperationResponse> operation(String id, String key) {
        if (key == null)
            return Mono.error(
                    PrototypeHubException.badRequest(
                            "error.prototype-hub.idempotency_key_invalid",
                            "PROTOTYPE_HUB_IDEMPOTENCY_KEY_INVALID"));
        return access.current()
                .flatMap(
                        actor -> {
                            if (actor.contentTypes().stream()
                                    .noneMatch(type -> actor.has(type, "version", "query", "save")))
                                return Mono.error(PrototypeProjectAccessService.roleDenied());
                            var lookup =
                                    receipts.request(actor.userId(), "replace-version", id, key);
                            return access.requireVersion(
                                            actor,
                                            id,
                                            PrototypeProjectAccessService.Action.EDIT,
                                            true)
                                    .filter(
                                            version ->
                                                    actor.has(
                                                            version.getProjectType(),
                                                            "version",
                                                            "query",
                                                            "save"))
                                    .switchIfEmpty(
                                            Mono.error(PrototypeProjectAccessService::roleDenied))
                                    .flatMap(
                                            version ->
                                                    receipts.findById(lookup.id())
                                                            .filter(
                                                                    receipt ->
                                                                            id.equals(
                                                                                            receipt
                                                                                                    .getResourceId())
                                                                                    && receipt
                                                                                                    .getRevisionId()
                                                                                            != null)
                                                            .flatMap(
                                                                    receipt ->
                                                                            revisions
                                                                                    .require(
                                                                                            version,
                                                                                            receipt
                                                                                                    .getRevisionId())
                                                                                    .map(
                                                                                            revision ->
                                                                                                    new UploadOperationResponse(
                                                                                                            "succeeded",
                                                                                                            id,
                                                                                                            revision
                                                                                                                    .getId(),
                                                                                                            version
                                                                                                                    .getCurrentRevisionId())))
                                                            .defaultIfEmpty(
                                                                    UploadOperationResponse
                                                                            .notFound()));
                        });
    }

    /**
     * 将已授权固定快照原字节物化为新逻辑版本。调用方负责自己的菜单/权益准入； callbacks只在既有短事务内操作数据库，不得执行文件I/O或包外层事务。
     * beforePersist可取得账号等前置锁并重验当前意图；afterPersist与CE版本/回执原子提交。
     */
    public Mono<PrototypeVersionEntity> createFromSnapshot(
            String sourceVersionId,
            String sourceRevisionId,
            String expectedManifestSha256,
            String name,
            String description,
            String key,
            Supplier<Mono<Void>> beforePersist,
            Function<PrototypeVersionEntity, Mono<Void>> afterPersist) {
        return materialize(
                sourceVersionId,
                sourceRevisionId,
                expectedManifestSha256,
                null,
                name,
                description,
                null,
                key,
                beforePersist,
                afterPersist);
    }

    /** 固定快照整包替换既有版本，保留原expected/CAS/回执与候选清理语义。 */
    public Mono<PrototypeVersionEntity> replaceFromSnapshot(
            String sourceVersionId,
            String sourceRevisionId,
            String expectedManifestSha256,
            String targetVersionId,
            String expectedTargetRevisionId,
            String key,
            Supplier<Mono<Void>> beforePersist,
            Function<PrototypeVersionEntity, Mono<Void>> afterPersist) {
        return access.requireVersion(targetVersionId, PrototypeProjectAccessService.Action.EDIT)
                .flatMap(
                        target ->
                                materialize(
                                        sourceVersionId,
                                        sourceRevisionId,
                                        expectedManifestSha256,
                                        target,
                                        target.getVersionName(),
                                        target.getDescription(),
                                        expectedTargetRevisionId,
                                        key,
                                        beforePersist,
                                        afterPersist));
    }

    private Mono<PrototypeVersionEntity> materialize(
            String sourceVersionId,
            String sourceRevisionId,
            String expectedManifestSha256,
            PrototypeVersionEntity target,
            String name,
            String description,
            String expectedTargetRevisionId,
            String key,
            Supplier<Mono<Void>> beforePersist,
            Function<PrototypeVersionEntity, Mono<Void>> afterPersist) {
        return access.current()
                .flatMap(
                        actor ->
                                sourceForCopy(
                                                sourceVersionId,
                                                sourceRevisionId,
                                                expectedManifestSha256,
                                                target)
                                        .flatMap(
                                                fixed ->
                                                        materializeFixed(
                                                                actor.userId(),
                                                                fixed,
                                                                target,
                                                                name,
                                                                description,
                                                                expectedTargetRevisionId,
                                                                key,
                                                                beforePersist,
                                                                afterPersist)))
                .checkpoint("prototype-hub/snapshot/materialize");
    }

    private Mono<PrototypeRevisionEntity> sourceForCopy(
            String versionId,
            String revisionId,
            String manifestSha256,
            PrototypeVersionEntity target) {
        return access.requireVersion(versionId, PrototypeProjectAccessService.Action.READ)
                .delayUntil(version -> access.requireLegacyPackage(version.getProjectId()))
                .flatMap(version -> revisions.requireManifest(version, revisionId))
                .map(
                        fixed -> {
                            if (!fixed.getManifestSha256().equals(manifestSha256)
                                    || (target != null
                                            && !fixed.getProjectId().equals(target.getProjectId())))
                                throw versionConflict();
                            return fixed;
                        });
    }

    private Mono<PrototypeVersionEntity> materializeFixed(
            String actor,
            PrototypeRevisionEntity fixed,
            PrototypeVersionEntity target,
            String name,
            String description,
            String expectedTargetRevisionId,
            String key,
            Supplier<Mono<Void>> beforePersist,
            Function<PrototypeVersionEntity, Mono<Void>> afterPersist) {
        String versionId = target == null ? PrototypeShareService.random() : target.getId();
        String revisionId = PrototypeShareService.random();
        String storageId = target == null ? versionId : versionId + "-revision-" + revisionId;
        // 替换的名称/说明来自目标当前投影而非客户端意图，不能让其后续变化改变同一copy请求指纹。
        var request =
                copyRequest(actor, fixed, target, name, description, expectedTargetRevisionId, key);
        var attempt = new UploadAttempt();
        return Mono.usingWhen(
                Mono.just(attempt),
                acquired ->
                        prepareUpload(fixed.getProjectId(), storageId, acquired)
                                .flatMap(
                                        paths ->
                                                copyAndPersist(
                                                        actor,
                                                        fixed,
                                                        target,
                                                        name,
                                                        description,
                                                        expectedTargetRevisionId,
                                                        request,
                                                        acquired,
                                                        paths,
                                                        storageId,
                                                        revisionId,
                                                        beforePersist,
                                                        afterPersist)),
                ignored -> cleanup(fixed.getProjectId(), storageId, attempt),
                (ignored, error) -> cleanup(fixed.getProjectId(), storageId, attempt),
                ignored -> cleanup(fixed.getProjectId(), storageId, attempt));
    }

    private PrototypeCreationReceiptService.Request copyRequest(
            String actor,
            PrototypeRevisionEntity source,
            PrototypeVersionEntity target,
            String name,
            String description,
            String expectedTargetRevisionId,
            String key) {
        return target == null
                ? receipts.request(
                        actor,
                        "copy-version",
                        source.getVersionId(),
                        key,
                        source.getVersionId(),
                        source.getId(),
                        source.getManifestSha256(),
                        name.trim(),
                        description)
                : receipts.request(
                        actor,
                        "copy-revision",
                        target.getId(),
                        key,
                        source.getVersionId(),
                        source.getId(),
                        source.getManifestSha256(),
                        expectedTargetRevisionId);
    }

    private Mono<PrototypeVersionEntity> copyAndPersist(
            String actor,
            PrototypeRevisionEntity fixed,
            PrototypeVersionEntity target,
            String name,
            String description,
            String expectedTargetRevisionId,
            PrototypeCreationReceiptService.Request request,
            UploadAttempt attempt,
            UploadPaths paths,
            String storageId,
            String revisionId,
            Supplier<Mono<Void>> beforePersist,
            Function<PrototypeVersionEntity, Mono<Void>> afterPersist) {
        return work.call(() -> copyFilesNow(fixed, paths, attempt))
                .flatMap(
                        manifest ->
                                persistCopy(
                                        actor,
                                        fixed,
                                        target,
                                        name,
                                        description,
                                        expectedTargetRevisionId,
                                        request,
                                        attempt,
                                        manifest,
                                        storageId,
                                        revisionId,
                                        beforePersist,
                                        afterPersist));
    }

    /** 取消可能早于阻塞文件写入结束，沿既有物理finally握手后才允许候选清理。 */
    private PrototypeManifestBuilder.Built copyFilesNow(
            PrototypeRevisionEntity source, UploadPaths paths, UploadAttempt attempt)
            throws Exception {
        if (!attempt.beginWriting()) throw new CancellationException();
        try {
            attempt.contentMetadataJson = source.getContentMetadataJson();
            return snapshotFiles.copy(source, paths);
        } finally {
            attempt.completeWriting();
        }
    }

    private Mono<PrototypeVersionEntity> persistCopy(
            String actor,
            PrototypeRevisionEntity source,
            PrototypeVersionEntity target,
            String name,
            String description,
            String expectedTargetRevisionId,
            PrototypeCreationReceiptService.Request request,
            UploadAttempt attempt,
            PrototypeManifestBuilder.Built manifest,
            String storageId,
            String revisionId,
            Supplier<Mono<Void>> beforePersist,
            Function<PrototypeVersionEntity, Mono<Void>> afterPersist) {
        var noMaterial = RevisionMaterialSource.of(new RevisionMaterialRequests.Source());
        return target == null
                ? createAndPersistVersionWithHooks(
                        source.getProjectId(),
                        storageId,
                        name,
                        description,
                        source.getEntryFile(),
                        actor,
                        attempt,
                        request,
                        manifest,
                        noMaterial,
                        beforePersist,
                        afterPersist)
                : replaceVersionWithHooks(
                        target,
                        name,
                        description,
                        storageId,
                        source.getEntryFile(),
                        revisionId,
                        actor,
                        manifest,
                        attempt,
                        noMaterial,
                        expectedTargetRevisionId,
                        request,
                        beforePersist,
                        afterPersist);
    }

    private Mono<UploadPaths> prepareUpload(
            String project, String storageId, UploadAttempt attempt) {
        return work.call(
                () -> {
                    if (!attempt.beginWriting()) throw new CancellationException();
                    try {
                        return storage.prepareUploadNow(project, storageId, attempt::ownDirectory);
                    } finally {
                        attempt.completeWriting();
                    }
                });
    }

    private Mono<String> receiveAndExtract(
            String projectId, FilePart file, UploadPaths paths, UploadAttempt attempt) {
        // 接收完成后才解压，阻塞 ZIP 操作沿用 FileWork 的专用调度边界。
        // 这里只选择上传解析器；活动状态和已删除资源的旧回执仍在提交锁内重验。
        return projects.findById(projectId)
                .switchIfEmpty(Mono.error(() -> PrototypeHubException.missing("project")))
                .flatMap(
                        project -> {
                            var provider = content.validateUpload(project.getProjectType(), file);
                            return storage.receive(file, paths.zip())
                                    .then(
                                            work.call(
                                                    () -> {
                                                        // 取消仅会 interrupt 调度线程；ZIP/文件库可能继续写，必须等物理
                                                        // finally 才删除目录。
                                                        if (!attempt.beginWriting())
                                                            throw new CancellationException();
                                                        try {
                                                            if (provider == null)
                                                                return extractor.extract(
                                                                        paths.zip(), paths.site());
                                                            var imported =
                                                                    provider.importFiles(
                                                                            paths.zip(),
                                                                            paths.site());
                                                            attempt.contentMetadataJson =
                                                                    imported.metadataJson();
                                                            return imported.entryFile();
                                                        } finally {
                                                            attempt.completeWriting();
                                                        }
                                                    }));
                        });
    }

    /** 接收、解压和散列均先完成，再进入持锁的短事务。 */
    private Mono<PrototypeVersionEntity> receiveAndCreate(
            String project,
            String id,
            String name,
            String description,
            FilePart file,
            String actor,
            PrototypeCreationReceiptService.Request request,
            RevisionMaterialSource source,
            UploadPaths paths,
            UploadAttempt attempt,
            Function<PrototypeVersionEntity, Mono<Void>> afterPersist) {
        return receiveAndExtract(project, file, paths, attempt)
                .flatMap(
                        entry ->
                                work.call(() -> manifests.build(paths.site(), entry))
                                        .zipWith(payloadDigest(request, paths))
                                        .flatMap(
                                                received ->
                                                        createAndPersistVersionWithHooks(
                                                                project,
                                                                id,
                                                                name,
                                                                description,
                                                                entry,
                                                                actor,
                                                                attempt,
                                                                request == null
                                                                        ? null
                                                                        : request.withPayload(
                                                                                received.getT2()),
                                                                received.getT1(),
                                                                source,
                                                                Mono::empty,
                                                                afterPersist)));
    }

    private Mono<String> payloadDigest(
            PrototypeCreationReceiptService.Request request, UploadPaths paths) {
        if (request == null) return Mono.just("");
        // 原始 ZIP 流式散列在专用文件线程执行，不聚合上传内容到内存，不占用数据库锁。
        return work.call(
                () -> {
                    var digest = PrototypeCreationReceiptService.sha256();
                    try (var input =
                            new DigestInputStream(Files.newInputStream(paths.zip()), digest)) {
                        input.transferTo(OutputStream.nullOutputStream());
                    }
                    return HexFormat.of().formatHex(digest.digest());
                });
    }

    private Mono<PrototypeVersionEntity> createAndPersistVersionWithHooks(
            String project,
            String id,
            String name,
            String description,
            String entry,
            String actor,
            UploadAttempt attempt,
            PrototypeCreationReceiptService.Request request,
            PrototypeManifestBuilder.Built manifest,
            RevisionMaterialSource source,
            Supplier<Mono<Void>> beforePersist,
            Function<PrototypeVersionEntity, Mono<Void>> afterPersist) {
        PrototypeVersionEntity version = new PrototypeVersionEntity();
        version.setId(id);
        version.setProjectId(project);
        version.setVersionName(name.trim());
        version.setDescription(description);
        version.setStoragePath(storage.relativeSitePath(project, id));
        version.setEntryFile(entry);
        version.setPreviewKey(PrototypeShareService.random());
        version.setStatus("ready");
        version.setCreatorId(actor);
        version.setCreateTime(System.currentTimeMillis());
        version.setCurrentRevisionId(PrototypeShareService.random());
        PrototypeRevisionEntity revision =
                revisions.candidate(version, version.getCurrentRevisionId(), manifest);
        revision.setContentMetadataJson(attempt.contentMetadataJson);
        // 解压完成后按安装→项目持锁，与换证串行；回执、计数和INSERT共用短事务，不在锁内做文件I/O。
        return materials
                .preparePrototype(revision, source)
                .flatMap(
                        material -> {
                            Mono<PrototypeVersionEntity> creation =
                                    Mono.defer(beforePersist)
                                            .then(installations.lock())
                                            .then(access.tryLockProject(project))
                                            .then(projects.findActiveById(project).hasElement())
                                            .flatMap(
                                                    active ->
                                                            active
                                                                    ? access.requireProject(
                                                                                    project,
                                                                                    PrototypeProjectAccessService
                                                                                            .Action
                                                                                            .EDIT)
                                                                            .then(
                                                                                    replayOrCreateVersion(
                                                                                            true,
                                                                                            version,
                                                                                            revision,
                                                                                            request,
                                                                                            material,
                                                                                            afterPersist))
                                                                    : replayOrCreateVersion(
                                                                            false,
                                                                            version,
                                                                            revision,
                                                                            request,
                                                                            material,
                                                                            afterPersist));
                            return inUploadTransaction(
                                    attempt, creation, result -> id.equals(result.getId()));
                        });
    }

    private Mono<PrototypeVersionEntity> replayOrCreateVersion(
            boolean projectExists,
            PrototypeVersionEntity version,
            PrototypeRevisionEntity revision,
            PrototypeCreationReceiptService.Request request,
            Optional<PrototypeRevisionMaterialEntity> material,
            Function<PrototypeVersionEntity, Mono<Void>> afterPersist) {
        return receipts.replayReceipt(
                        request,
                        receipt -> {
                            // 父项目活动状态已在项目行锁内读取；部分恢复遗留的活动子版本也不得重放。
                            if (!projectExists) return Mono.empty();
                            return versions.findActiveById(receipt.getResourceId())
                                    .flatMap(
                                            found ->
                                                    access.requireVersion(
                                                            found.getId(),
                                                            PrototypeProjectAccessService.Action
                                                                    .EDIT))
                                    .flatMap(
                                            found ->
                                                    revisions
                                                            .require(found, receipt.getRevisionId())
                                                            .map(
                                                                    original -> {
                                                                        PrototypeVersionEntity
                                                                                response =
                                                                                        found
                                                                                                .copyTo(
                                                                                                        new PrototypeVersionEntity());
                                                                        response
                                                                                .setResponseRevisionId(
                                                                                        original
                                                                                                .getId());
                                                                        response.setVersionName(
                                                                                original
                                                                                        .getVersionName());
                                                                        response.setDescription(
                                                                                original
                                                                                        .getDescription());
                                                                        response.setEntryFile(
                                                                                original
                                                                                        .getEntryFile());
                                                                        return response;
                                                                    }));
                        })
                .switchIfEmpty(
                        Mono.defer(
                                () ->
                                        insertWithinCapacity(
                                                        projectExists,
                                                        version,
                                                        revision,
                                                        request,
                                                        material)
                                                .flatMap(
                                                        created ->
                                                                afterPersist
                                                                        .apply(created)
                                                                        .thenReturn(created))));
    }

    private Mono<PrototypeVersionEntity> insertWithinCapacity(
            boolean projectExists,
            PrototypeVersionEntity version,
            PrototypeRevisionEntity revision,
            PrototypeCreationReceiptService.Request request,
            Optional<PrototypeRevisionMaterialEntity> material) {
        if (!projectExists) return Mono.error(PrototypeHubException.missing("project"));
        return versions.requireCapacity(version.getProjectId())
                .then(versions.insert(version))
                .then(revisions.insert(revision))
                .then(materials.insertPrototype(material))
                .then(receipts.record(request, version.getId(), revision.getId()))
                .thenReturn(version);
    }

    private Mono<PrototypeVersionEntity> updateExistingVersion(
            String id,
            PrototypeVersionEntity old,
            String name,
            String description,
            FilePart file,
            String actor,
            RevisionMaterialSource source,
            String expectedRevisionId,
            PrototypeCreationReceiptService.Request request,
            Supplier<Mono<Void>> commitAuthorization) {
        String revisionId = PrototypeShareService.random();
        String replacement = id + "-revision-" + revisionId;
        UploadAttempt attempt = new UploadAttempt();
        return Mono.usingWhen(
                Mono.just(attempt),
                acquired ->
                        prepareUpload(old.getProjectId(), replacement, acquired)
                                .flatMap(
                                        paths ->
                                                receiveAndExtract(
                                                                old.getProjectId(),
                                                                file,
                                                                paths,
                                                                acquired)
                                                        .flatMap(
                                                                entry ->
                                                                        work.call(
                                                                                        () ->
                                                                                                manifests
                                                                                                        .build(
                                                                                                                paths
                                                                                                                        .site(),
                                                                                                                entry))
                                                                                .zipWith(
                                                                                        payloadDigest(
                                                                                                request,
                                                                                                paths))
                                                                                .flatMap(
                                                                                        received ->
                                                                                                replaceVersion(
                                                                                                        old,
                                                                                                        name,
                                                                                                        description,
                                                                                                        replacement,
                                                                                                        entry,
                                                                                                        revisionId,
                                                                                                        actor,
                                                                                                        received
                                                                                                                .getT1(),
                                                                                                        acquired,
                                                                                                        source,
                                                                                                        expectedRevisionId,
                                                                                                        request
                                                                                                                        == null
                                                                                                                ? null
                                                                                                                : request
                                                                                                                        .withPayload(
                                                                                                                                received
                                                                                                                                        .getT2()),
                                                                                                        commitAuthorization)))),
                paths -> cleanup(old.getProjectId(), replacement, attempt),
                (paths, error) -> cleanup(old.getProjectId(), replacement, attempt),
                paths -> cleanup(old.getProjectId(), replacement, attempt));
    }

    private Mono<PrototypeVersionEntity> replaceVersion(
            PrototypeVersionEntity old,
            String name,
            String description,
            String replacement,
            String entry,
            String revisionId,
            String actor,
            PrototypeManifestBuilder.Built manifest,
            UploadAttempt attempt,
            RevisionMaterialSource source,
            String expectedRevisionId,
            PrototypeCreationReceiptService.Request request,
            Supplier<Mono<Void>> commitAuthorization) {
        return replaceVersionWithHooks(
                old,
                name,
                description,
                replacement,
                entry,
                revisionId,
                actor,
                manifest,
                attempt,
                source,
                expectedRevisionId,
                request,
                commitAuthorization,
                ignored -> Mono.empty());
    }

    private Mono<PrototypeVersionEntity> replaceVersionWithHooks(
            PrototypeVersionEntity old,
            String name,
            String description,
            String replacement,
            String entry,
            String revisionId,
            String actor,
            PrototypeManifestBuilder.Built manifest,
            UploadAttempt attempt,
            RevisionMaterialSource source,
            String expectedRevisionId,
            PrototypeCreationReceiptService.Request request,
            Supplier<Mono<Void>> commitAuthorization,
            Function<PrototypeVersionEntity, Mono<Void>> afterPersist) {
        PrototypeRevisionEntity revision = revisions.candidate(old, revisionId, manifest);
        revision.setContentMetadataJson(attempt.contentMetadataJson);
        revision.setVersionName(name.trim());
        revision.setDescription(description);
        revision.setStoragePath(storage.relativeSitePath(old.getProjectId(), replacement));
        revision.setEntryFile(entry);
        revision.setCreatorId(actor);
        return materials
                .preparePrototype(revision, source)
                .flatMap(
                        material -> {
                            // 项目→版本行锁；CAS 当前指针和路径防止并发覆盖。只发布 ready 快照，失败候选不进入历史。
                            // 新快照与当前投影同一短事务提交，旧目录持续被旧 revision 引用，替换不得登记清理。
                            Mono<PrototypeVersionEntity> result =
                                    Mono.defer(commitAuthorization)
                                            .then(access.lockProject(old.getProjectId()))
                                            .then(access.lockVersion(old.getId()))
                                            .then(
                                                    access.requireVersion(
                                                            old.getId(),
                                                            PrototypeProjectAccessService.Action
                                                                    .EDIT))
                                            .flatMap(
                                                    current ->
                                                            receipts.replayReceipt(
                                                                            request,
                                                                            receipt ->
                                                                                    replayReplacement(
                                                                                            current,
                                                                                            receipt
                                                                                                    .getRevisionId()))
                                                                    .switchIfEmpty(
                                                                            Mono.defer(
                                                                                    () -> {
                                                                                        // 重放必须先于前置条件；成功后原键携旧expected仍返回原修订。
                                                                                        if (expectedRevisionId
                                                                                                        != null
                                                                                                && !expectedRevisionId
                                                                                                        .equals(
                                                                                                                current
                                                                                                                        .getCurrentRevisionId()))
                                                                                            return Mono
                                                                                                    .error(
                                                                                                            versionConflict());
                                                                                        return versions.replace(
                                                                                                        old,
                                                                                                        name,
                                                                                                        description,
                                                                                                        storage
                                                                                                                .relativeSitePath(
                                                                                                                        old
                                                                                                                                .getProjectId(),
                                                                                                                        replacement),
                                                                                                        entry,
                                                                                                        revisionId)
                                                                                                .flatMap(
                                                                                                        updated ->
                                                                                                                revisions
                                                                                                                        .insert(
                                                                                                                                revision)
                                                                                                                        .then(
                                                                                                                                materials
                                                                                                                                        .insertPrototype(
                                                                                                                                                material))
                                                                                                                        .then(
                                                                                                                                receipts
                                                                                                                                        .record(
                                                                                                                                                request,
                                                                                                                                                old
                                                                                                                                                        .getId(),
                                                                                                                                                revisionId))
                                                                                                                        .then(
                                                                                                                                afterPersist
                                                                                                                                        .apply(
                                                                                                                                                updated))
                                                                                                                        .thenReturn(
                                                                                                                                updated));
                                                                                    })));
                            return inUploadTransaction(
                                    attempt,
                                    result,
                                    updated ->
                                            revisionId.equals(updated.getCurrentRevisionId())
                                                    && updated.getResponseRevisionId() == null);
                        });
    }

    private Mono<PrototypeVersionEntity> replayReplacement(
            PrototypeVersionEntity current, String revisionId) {
        return revisions
                .require(current, revisionId)
                .map(
                        original -> {
                            var response = current.copyTo(new PrototypeVersionEntity());
                            response.setResponseRevisionId(original.getId());
                            response.setVersionName(original.getVersionName());
                            response.setDescription(original.getDescription());
                            response.setEntryFile(original.getEntryFile());
                            return response;
                        });
    }

    private static PrototypeHubException versionConflict() {
        return new PrototypeHubException(
                "error.prototype-hub.version_conflict", "PROTOTYPE_HUB_VERSION_CONFLICT", 409);
    }

    /**
     * 当前上传入口拥有独立物理事务，不能随意再套外层 REQUIRED 事务，否则目录清理会等待外层提交。 同步在首个 SQL 前登记，内层取消与外层清理共用登记握手，避免回滚之后才登记同步。
     */
    private <T> Mono<T> inUploadTransaction(
            UploadAttempt attempt, Mono<T> operation, Predicate<T> candidateOwned) {
        return TransactionSynchronizationManager.forCurrentTransaction()
                .flatMap(
                        manager ->
                                attempt.enlist(manager)
                                        ? operation.doOnNext(
                                                result ->
                                                        attempt.candidateOwned(
                                                                candidateOwned.test(result)))
                                        : Mono.empty())
                .doOnCancel(attempt::closeBeforeEnlistment)
                .as(transactions::transactional);
    }

    private Mono<Void> cleanup(String project, String storageId, UploadAttempt attempt) {
        return Mono.defer(
                () -> {
                    // 接收/解压失败或事务尚未开始时也能结束归属判断；已登记则必须等 afterCompletion。
                    attempt.closeBeforeEnlistment();
                    return attempt.closeWriting()
                            .then(attempt.completion.asMono())
                            .flatMap(
                                    outcome ->
                                            attempt.ownsDirectory()
                                                    ? cleanupAfterTransaction(
                                                            project, storageId, outcome)
                                                    : Mono.empty());
                });
    }

    private Mono<Void> cleanupAfterTransaction(
            String project, String storageId, UploadOutcome outcome) {
        if (outcome.status() == TransactionSynchronization.STATUS_UNKNOWN) {
            // 提交结果未知时禁止推断回滚，以免删除可能已被数据库引用的文件。
            log.error(
                    "Upload transaction outcome is unknown; retaining files: project={},"
                            + " storage={}",
                    project,
                    storageId);
            return Mono.empty();
        }
        if (outcome.status() == TransactionSynchronization.STATUS_COMMITTED
                && outcome.candidateOwned()) {
            return Mono.empty();
        }
        return storage.deleteVersion(project, storageId)
                .onErrorResume(
                        error -> {
                            log.error(
                                    "Upload files require cleanup: project={}, storage={}",
                                    project,
                                    storageId);
                            // 已确认不属于任何已提交快照的候选目录也登记持久重试，进程重启后可收敛。
                            return cleanup.enqueueCandidate(
                                            project,
                                            storageId,
                                            storage.relativeSitePath(project, storageId))
                                    .then()
                                    .onErrorResume(
                                            databaseError -> {
                                                log.error(
                                                        "Unable to persist upload cleanup task:"
                                                                + " project={}, storage={}",
                                                        project,
                                                        storageId);
                                                return Mono.empty();
                                            });
                        });
    }

    /** 单次上传的有限生命周期状态，无常驻缓存；结果不可变且只在数据库完成后发布。 */
    private record UploadOutcome(int status, boolean candidateOwned) {
        private static final int NO_DB_WRITE = -1;
    }

    /** 每次订阅独占的上传状态；协调事务登记与取消，仅在确认最终结果后释放候选目录。 */
    private static final class UploadAttempt {
        private final Sinks.One<UploadOutcome> completion = Sinks.one();
        private String contentMetadataJson;
        private final Sinks.One<Void> writeCompletion = Sinks.one();
        private int activeWrites;
        private boolean writeClosed;
        private boolean directoryOwned;

        private synchronized boolean beginWriting() {
            if (writeClosed) return false;
            activeWrites++;
            return true;
        }

        private synchronized void ownDirectory() {
            directoryOwned = true;
        }

        private void completeWriting() {
            boolean complete;
            synchronized (this) {
                activeWrites--;
                complete = writeClosed && activeWrites == 0;
            }
            if (complete) writeCompletion.tryEmitEmpty();
        }

        private Mono<Void> closeWriting() {
            boolean complete;
            synchronized (this) {
                writeClosed = true;
                complete = activeWrites == 0;
            }
            if (complete) writeCompletion.tryEmitEmpty();
            return writeCompletion.asMono();
        }

        private synchronized boolean ownsDirectory() {
            return directoryOwned;
        }

        private boolean enlisted;
        private boolean closed;
        private boolean candidateOwned;

        private synchronized boolean enlist(TransactionSynchronizationManager manager) {
            if (closed) return false;
            // 只在此极短状态门内登记内存同步，不执行 I/O，也不等待响应式信号。
            manager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public Mono<Void> afterCompletion(int status) {
                            completed(status);
                            return Mono.empty();
                        }
                    });
            enlisted = true;
            return true;
        }

        private synchronized void candidateOwned(boolean owned) {
            // 只表示业务结果引用本次新目录；此处不声称事务已经提交。
            candidateOwned = owned;
        }

        private void closeBeforeEnlistment() {
            boolean noDatabaseWrite;
            synchronized (this) {
                noDatabaseWrite = !enlisted;
                if (noDatabaseWrite) closed = true;
            }
            if (noDatabaseWrite) {
                completion.tryEmitValue(new UploadOutcome(UploadOutcome.NO_DB_WRITE, false));
            }
        }

        private void completed(int status) {
            UploadOutcome outcome;
            synchronized (this) {
                outcome = new UploadOutcome(status, candidateOwned);
            }
            // 不在事务同步中等清理结束；usingWhen 在事务外订阅结果并处理目录。
            completion.tryEmitValue(outcome);
        }
    }

    private static void validate(String name, String description, FilePart file) {
        if (name == null || name.isBlank() || name.trim().length() > 128)
            throw PrototypeHubException.badRequest(
                    "error.prototype-hub.version_name_invalid",
                    "PROTOTYPE_HUB_VERSION_NAME_INVALID");
        // 在接收和解压文件前检查持久化列的边界；省略说明仍保持可选语义。
        if (description != null && description.length() > 2000)
            throw PrototypeHubException.badRequest(
                    "error.prototype-hub.version_description_invalid",
                    "PROTOTYPE_HUB_VERSION_DESCRIPTION_INVALID");
        if (file == null)
            throw PrototypeHubException.badRequest(
                    "error.prototype-hub.zip_required", "PROTOTYPE_HUB_ZIP_REQUIRED");
    }
}
