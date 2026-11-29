package com.gaiys.proto.prototypehub.web;

import com.gaiys.proto.prototypehub.service.PrototypeRevisionVideoService;
import com.gaiys.proto.prototypehub.web.request.RevisionVideoRequests;
import com.gaiys.proto.prototypehub.web.response.RevisionVideoMutationResponse;
import com.gaiys.proto.prototypehub.web.response.RevisionVideoResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.hswebframework.web.api.crud.entity.PagerResult;
import org.hswebframework.web.authorization.annotation.Authorize;
import org.hswebframework.web.authorization.annotation.QueryAction;
import org.hswebframework.web.authorization.annotation.Resource;
import org.hswebframework.web.authorization.annotation.SaveAction;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/** 成员专用固定修订视频；菜单动作在服务中与当前项目READ/EDIT相交，不接受分享或访客授权。 */
@RestController
@RequiredArgsConstructor
@Authorize
@Resource(id = "prototype-hub-version", name = "原型版本管理")
@Tag(name = "固定修订视频说明")
@RequestMapping("/prototype-hub/versions/{versionId}/revisions/{revisionId}/videos")
public class PrototypeRevisionVideoController {
    private final PrototypeRevisionVideoService videos;

    @PostMapping("/_query")
    @QueryAction
    public Mono<PagerResult<RevisionVideoResponse>> query(
            @PathVariable String versionId,
            @PathVariable String revisionId,
            @Valid @RequestBody RevisionVideoRequests.Query input,
            ServerHttpResponse response) {
        response.getHeaders().setCacheControl("private, no-store");
        return videos.query(versionId, revisionId, input);
    }

    @GetMapping("/{id}")
    @QueryAction
    public Mono<RevisionVideoResponse> detail(
            @PathVariable String versionId,
            @PathVariable String revisionId,
            @PathVariable String id,
            ServerHttpResponse response) {
        response.getHeaders().setCacheControl("private, no-store");
        return videos.detail(versionId, revisionId, id);
    }

    @PostMapping(consumes = "multipart/form-data")
    @SaveAction
    @Operation(summary = "显式确认使用权后保存MP4原始字节")
    public Mono<RevisionVideoMutationResponse> upload(
            @PathVariable String versionId,
            @PathVariable String revisionId,
            @RequestPart FilePart file,
            @RequestPart String title,
            @RequestPart(required = false) String description,
            @RequestPart String rightsConfirmed,
            @RequestHeader("Idempotency-Key") String key) {
        return videos.upload(versionId, revisionId, file, title, description, rightsConfirmed, key);
    }

    @PutMapping("/{id}")
    @SaveAction
    @Operation(summary = "CAS替换视频说明与时间点，原视频字节保持不可变")
    public Mono<RevisionVideoMutationResponse> update(
            @PathVariable String versionId,
            @PathVariable String revisionId,
            @PathVariable String id,
            @Valid @RequestBody RevisionVideoRequests.Update input) {
        return videos.update(versionId, revisionId, id, input);
    }

    @PostMapping("/{id}/_delete")
    @SaveAction
    public Mono<RevisionVideoMutationResponse> delete(
            @PathVariable String versionId,
            @PathVariable String revisionId,
            @PathVariable String id,
            @Valid @RequestBody RevisionVideoRequests.Delete input) {
        return videos.delete(versionId, revisionId, id, input);
    }

    @GetMapping("/{id}/content")
    @QueryAction
    public Mono<ResponseEntity<org.springframework.core.io.Resource>> content(
            @PathVariable String versionId,
            @PathVariable String revisionId,
            @PathVariable String id) {
        return videos.read(versionId, revisionId, id, false);
    }

    @PostMapping(value = "/{id}/caption", consumes = "multipart/form-data")
    @SaveAction
    @Operation(summary = "CAS保存或替换一个WebVTT原始字幕文件")
    public Mono<RevisionVideoMutationResponse> caption(
            @PathVariable String versionId,
            @PathVariable String revisionId,
            @PathVariable String id,
            @RequestPart FilePart file,
            @RequestPart String language,
            @RequestPart(required = false) String label,
            @RequestPart String expectedVersion,
            @RequestHeader("Idempotency-Key") String key) {
        return videos.uploadCaption(
                versionId, revisionId, id, file, language, label, expectedVersion, key);
    }

    @PostMapping("/{id}/caption/_delete")
    @SaveAction
    public Mono<RevisionVideoMutationResponse> deleteCaption(
            @PathVariable String versionId,
            @PathVariable String revisionId,
            @PathVariable String id,
            @Valid @RequestBody RevisionVideoRequests.Delete input) {
        return videos.deleteCaption(versionId, revisionId, id, input);
    }

    @GetMapping("/{id}/caption/content")
    @QueryAction
    public Mono<ResponseEntity<org.springframework.core.io.Resource>> captionContent(
            @PathVariable String versionId,
            @PathVariable String revisionId,
            @PathVariable String id) {
        return videos.read(versionId, revisionId, id, true);
    }
}
