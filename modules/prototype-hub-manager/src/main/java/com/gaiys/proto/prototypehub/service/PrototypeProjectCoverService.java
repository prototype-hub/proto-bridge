package com.gaiys.proto.prototypehub.service;

import com.gaiys.proto.prototypehub.configuration.properties.PrototypeHubStorageProperties;
import com.gaiys.proto.prototypehub.entity.PrototypeProjectEntity;
import com.gaiys.proto.prototypehub.exception.PrototypeHubException;
import com.gaiys.proto.prototypehub.service.PrototypeProjectAccessService.Action;
import com.gaiys.proto.prototypehub.storage.paths.SafePaths;
import com.gaiys.proto.prototypehub.storage.work.FileWork;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import lombok.RequiredArgsConstructor;
import org.hswebframework.ezorm.rdb.mapping.ReactiveRepository;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;

/** 项目私有封面复用有界图片上传及事务候选回收；软删保留，替换和到期清理由持久队列接管。 */
@Service
@RequiredArgsConstructor
public class PrototypeProjectCoverService {
    private final PrototypeProjectAccessService access;
    private final ReactiveRepository<PrototypeProjectEntity, String> projects;
    private final PrototypeReviewImageService images;
    private final FileCleanupService cleanup;
    private final PrototypeHubStorageProperties properties;
    private final FileWork work;
    private final TransactionalOperator transactions;

    public Mono<PrototypeProjectEntity> upload(String projectId, FilePart file) {
        return access.requireProject(projectId, Action.EDIT)
                .then(
                        images.upload(
                                projectId,
                                null,
                                file,
                                candidate ->
                                        access.lockProject(projectId)
                                                .then(access.requireProject(projectId, Action.EDIT))
                                                .flatMap(
                                                        grant ->
                                                                replace(
                                                                        grant.project(),
                                                                        url(
                                                                                projectId,
                                                                                candidate.id())))
                                                .map(
                                                        project ->
                                                                new PrototypeReviewImageService
                                                                        .Stored<>(
                                                                        project, candidate.id()))))
                .checkpoint("prototype-hub/project/cover-upload");
    }

    public Mono<PrototypeProjectEntity> remove(String projectId) {
        return access.lockProject(projectId)
                .then(access.requireProject(projectId, Action.EDIT))
                .flatMap(grant -> replace(grant.project(), null))
                .as(transactions::transactional);
    }

    Mono<PrototypeProjectEntity> replace(PrototypeProjectEntity project, String cover) {
        String previous = storagePath(project.getId(), project.getCover());
        long modified = System.currentTimeMillis();
        var update = projects.createUpdate();
        if (cover == null) update.setNull(PrototypeProjectEntity::getCover);
        else update.set(PrototypeProjectEntity::getCover, cover);
        // 引用更新和旧文件入队同事务；任何回滚仍由上传候选生命周期负责补偿。
        return update.set(PrototypeProjectEntity::getModifyTime, modified)
                .where(PrototypeProjectEntity::getId, project.getId())
                .execute()
                .then(
                        previous == null
                                ? Mono.empty()
                                : cleanup.enqueueReviewImage(project.getId(), null, previous))
                .thenReturn(project)
                .doOnNext(
                        saved -> {
                            saved.setCover(cover);
                            saved.setModifyTime(modified);
                        });
    }

    public Mono<ResponseEntity<Resource>> read(String projectId, String imageId) {
        String cover = url(projectId, imageId);
        return access.requireProject(projectId, Action.READ)
                .filter(grant -> cover.equals(grant.project().getCover()))
                .switchIfEmpty(Mono.error(PrototypeReviewImageService::unavailable))
                .then(
                        work.call(() -> readFile(projectId, cover))
                                .onErrorMap(
                                        IOException.class,
                                        ignored -> PrototypeReviewImageService.unavailable()))
                .checkpoint("prototype-hub/project/cover-read");
    }

    private ResponseEntity<Resource> readFile(String projectId, String cover) throws IOException {
        var path =
                SafePaths.reviewImage(
                        properties.getRoot(), projectId, storagePath(projectId, cover));
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                || Files.size(path) > PrototypeReviewImageService.MAX_BYTES)
            throw PrototypeReviewImageService.unavailable();
        byte[] bytes;
        try (var input = Files.newInputStream(path)) {
            bytes = input.readNBytes(PrototypeReviewImageService.MAX_BYTES + 1);
        }
        var image = PrototypeReviewImageService.inspect(bytes);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(image.contentType()))
                .contentLength(bytes.length)
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .header("X-Content-Type-Options", "nosniff")
                .body((Resource) new ByteArrayResource(bytes));
    }

    /** URL仅由上传端生成；历史外部地址不是本地文件引用，绝不尝试删除。 */
    static String storagePath(String projectId, String cover) {
        String prefix = "/prototype-hub/projects/" + SafePaths.id(projectId) + "/cover/";
        if (cover == null || !cover.startsWith(prefix)) return null;
        String imageId = cover.substring(prefix.length());
        if (!imageId.matches("[A-Za-z0-9_-]{43}")) return null;
        return "projects/" + projectId + "/review-images/" + imageId + "/image";
    }

    static String url(String projectId, String imageId) {
        return "/prototype-hub/projects/"
                + SafePaths.id(projectId)
                + "/cover/"
                + SafePaths.id(imageId);
    }

    static void validateRequest(String submitted, String persisted) {
        if (submitted != null && !submitted.isBlank() && !submitted.equals(persisted))
            throw PrototypeHubException.badRequest(
                    "error.prototype-hub.project_cover_upload_required",
                    "PROTOTYPE_HUB_PROJECT_COVER_UPLOAD_REQUIRED");
    }
}
