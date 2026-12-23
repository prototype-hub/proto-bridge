package com.gaiys.proto.prototypehub.web;

import com.gaiys.proto.prototypehub.enums.ProjectRole;
import com.gaiys.proto.prototypehub.service.PrototypeDeletionService;
import com.gaiys.proto.prototypehub.service.PrototypeProjectAccessService;
import com.gaiys.proto.prototypehub.service.PrototypeProjectAccessService.Action;
import com.gaiys.proto.prototypehub.service.PrototypeProjectCoverService;
import com.gaiys.proto.prototypehub.service.PrototypeProjectOrganizationService;
import com.gaiys.proto.prototypehub.service.PrototypeProjectService;
import com.gaiys.proto.prototypehub.service.content.PrototypeContentCatalog;
import com.gaiys.proto.prototypehub.service.query.PrototypeScopeQuery;
import com.gaiys.proto.prototypehub.web.request.ProjectListQueryRequest;
import com.gaiys.proto.prototypehub.web.request.ProjectOrganizationRequests;
import com.gaiys.proto.prototypehub.web.request.ProjectRequest;
import com.gaiys.proto.prototypehub.web.request.PrototypeListQueryRequest;
import com.gaiys.proto.prototypehub.web.response.ProjectResponse;
import com.gaiys.proto.prototypehub.web.response.ProjectUsageResponse;
import com.gaiys.proto.prototypehub.web.security.ContentCollection;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import lombok.AllArgsConstructor;
import org.hswebframework.web.api.crud.entity.PagerResult;
import org.hswebframework.web.authorization.Authentication;
import org.hswebframework.web.authorization.annotation.Authorize;
import org.hswebframework.web.authorization.annotation.DeleteAction;
import org.hswebframework.web.authorization.annotation.QueryAction;
import org.hswebframework.web.authorization.annotation.Resource;
import org.hswebframework.web.authorization.annotation.SaveAction;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * 提供原型项目的管理接口。
 *
 * <p>请求校验和操作权限由 Web 层及 hsweb 注解承接，项目删除约束与文件清理由对应服务完成。
 */
@RestController
@Tag(name = "原型项目管理")
@AllArgsConstructor
@Authorize
@Resource(id = "prototype-hub-project", name = "原型项目管理")
@RequestMapping("/prototype-hub/projects")
public class PrototypeProjectController {
    private final PrototypeProjectService projects;
    private final PrototypeDeletionService deletion;
    private final PrototypeProjectAccessService access;
    private final PrototypeProjectOrganizationService organization;
    private final PrototypeScopeQuery scope;
    private final PrototypeProjectCoverService covers;

    @PostMapping(value = "/{id}/cover", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @SaveAction
    @Operation(summary = "上传或替换项目封面", description = "PNG/JPEG，最多5MiB；软删保留，替换或30天到期后清理旧文件")
    public Mono<ProjectResponse> uploadCover(
            @PathVariable String id, @RequestPart("file") FilePart file) {
        return covers.upload(id, file)
                .then(access.requireProject(id, Action.READ))
                .flatMap(access::response);
    }

    @DeleteMapping("/{id}/cover")
    @SaveAction
    @Operation(summary = "移除项目封面")
    public Mono<ProjectResponse> removeCover(@PathVariable String id) {
        return covers.remove(id)
                .then(access.requireProject(id, Action.READ))
                .flatMap(access::response);
    }

    @GetMapping("/{id}/cover/{imageId}")
    @QueryAction
    @Operation(summary = "读取有项目访问权限的封面")
    public Mono<ResponseEntity<org.springframework.core.io.Resource>> cover(
            @PathVariable String id, @PathVariable String imageId) {
        return covers.read(id, imageId);
    }

    @GetMapping("/_types")
    @QueryAction
    @ContentCollection
    public Mono<List<PrototypeContentCatalog.Type>> types() {
        return access.current()
                .map(
                        actor ->
                                projects.projectTypes().stream()
                                        .filter(type -> actor.has(type.value(), "project", "query"))
                                        .toList());
    }

    @GetMapping
    @QueryAction
    @Operation(summary = "查询原型项目列表")
    @ContentCollection
    public Flux<ProjectResponse> list(@RequestParam(required = false) String projectType) {
        return access.readableProjects(projectType);
    }

    /** 已发布 GET 保留数组响应；分页、筛选和稳定排序由此入口在数据库内执行。 */
    @PostMapping("/_query")
    @QueryAction
    @Operation(summary = "按授权范围分页查询原型项目", description = "支持名称字面包含和稳定排序；越界页返回真实总数及空列表")
    @ContentCollection
    public Mono<PagerResult<ProjectResponse>> query(
            @Valid @RequestBody ProjectListQueryRequest input,
            @RequestParam(required = false) String projectType) {
        return access.readableProjects(input, projectType);
    }

    /** Options share READ scope, independent of the currently selected list filters. */
    @PostMapping("/_organization/options")
    @QueryAction
    @Operation(summary = "Page accessible group or tag names")
    @ContentCollection
    public Mono<PagerResult<String>> organizationOptions(
            @Valid @RequestBody ProjectOrganizationRequests.Options input) {
        return access.current()
                .flatMap(
                        actor ->
                                scope.organizationOptions(
                                        actor.userId(),
                                        actor.administrator(),
                                        actor.readable("project"),
                                        input));
    }

    /**
     * Shared full replacement uses EDIT; personal preferences use the existing query+READ
     * self-service boundary.
     */
    @PutMapping("/{id}/_organization")
    @SaveAction
    @Operation(summary = "Replace shared project organization with CAS and original-key retry")
    public Mono<ProjectResponse> organization(
            @PathVariable String id,
            @Valid @RequestBody ProjectOrganizationRequests.Organization input) {
        return organization.organization(id, input);
    }

    @PutMapping("/{id}/_favorite")
    @QueryAction
    @Operation(
            summary =
                    "Set the current account favorite with independent CAS and original-key retry")
    public Mono<ProjectResponse> favorite(
            @PathVariable String id,
            @Valid @RequestBody ProjectOrganizationRequests.Favorite input) {
        return organization.favorite(id, input);
    }

    /** 回收站查询仍使用项目查询动作，范围仅当前所有者及有效管理员。 */
    @PostMapping("/_deleted/_query")
    @QueryAction
    @Operation(summary = "分页查询可恢复的已删除项目", description = "保留30天后自动彻底清理，清理成功前仍占项目额度；仅当前所有者或有效管理员可见")
    @ContentCollection
    public Mono<PagerResult<ProjectResponse>> deleted(
            @Valid @RequestBody PrototypeListQueryRequest input,
            @RequestParam(required = false) String projectType) {
        return access.deletedProjects(input, projectType);
    }

    @PostMapping("/{id}/_restore")
    @SaveAction
    @Operation(
            summary = "恢复已删除项目",
            description = "重验当前所有权、状态和保留期，已计数项目不重复占额；只恢复项目本身，历史版本及旧分享不会自动恢复")
    public Mono<ProjectResponse> restore(@PathVariable String id) {
        return deletion.restoreProject(id)
                .flatMap(project -> access.requireProject(project.getId(), Action.READ))
                .flatMap(access::response);
    }

    /** 沿用项目查询权限，统计整个安装实例，不新增菜单权限或按创建者缩小统计。 */
    @GetMapping("/_usage")
    @QueryAction
    @Operation(summary = "查询部署身份及项目容量")
    @ContentCollection
    public Mono<ProjectUsageResponse> usage() {
        return access.current().then(projects.usage());
    }

    @GetMapping("/{id}")
    @QueryAction
    @Operation(summary = "查询原型项目详情")
    public Mono<ProjectResponse> detail(@PathVariable String id) {
        return access.requireProject(id, Action.READ).flatMap(access::response);
    }

    @PostMapping
    @SaveAction
    @Operation(summary = "创建原型项目")
    public Mono<ProjectResponse> create(
            @Valid @RequestBody ProjectRequest input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return access.current()
                .flatMap(actor -> projects.create(input, actor.userId(), key))
                .flatMap(project -> access.requireProject(project.getId(), Action.READ))
                .flatMap(access::response);
    }

    @PutMapping("/{id}")
    @SaveAction
    @Operation(summary = "修改原型项目")
    public Mono<ProjectResponse> update(
            @PathVariable String id, @Valid @RequestBody ProjectRequest input) {
        return Authentication.currentReactive()
                .flatMap(auth -> projects.update(id, input, auth.getUser().getId()))
                .flatMap(project -> access.requireProject(project.getId(), Action.READ))
                .flatMap(access::response);
    }

    @DeleteMapping("/{id}")
    @DeleteAction
    @Operation(
            summary = "软删除空原型项目",
            description = "仅当项目下不存在活动版本时软删除；保留历史引用、成员谱系和文件，释放项目占用并阻断访问",
            responses = @ApiResponse(responseCode = "409", description = "项目下仍存在版本"))
    public Mono<ProjectResponse> delete(@PathVariable String id) {
        return access.current()
                .flatMap(
                        actor ->
                                deletion.deleteProject(id)
                                        .flatMap(
                                                project ->
                                                        access.response(
                                                                new PrototypeProjectAccessService
                                                                        .Grant(
                                                                        project,
                                                                        actor.administrator()
                                                                                ? ProjectRole.admin
                                                                                        .name()
                                                                                : ProjectRole.owner
                                                                                        .name()))));
    }
}
