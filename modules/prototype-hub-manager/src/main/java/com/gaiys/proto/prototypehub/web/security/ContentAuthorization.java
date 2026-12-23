package com.gaiys.proto.prototypehub.web.security;

import com.gaiys.proto.prototypehub.entity.PrototypeProjectEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeShareEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeVersionEntity;
import com.gaiys.proto.prototypehub.exception.PrototypeHubException;
import com.gaiys.proto.prototypehub.service.PrototypeProjectService;
import com.gaiys.proto.prototypehub.service.content.PrototypeContentCatalog;
import com.gaiys.proto.prototypehub.service.content.PrototypeContentPermissions;
import com.gaiys.proto.prototypehub.web.request.ProjectRequest;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.hswebframework.ezorm.rdb.mapping.ReactiveRepository;
import org.hswebframework.web.aop.MethodInterceptorContext;
import org.hswebframework.web.authorization.events.AuthorizingHandleBeforeEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/** 在 hsweb 的 RBAC 扩展点按持久化关联选择资源，沿用控制器声明的动作。 仅处理三种共享资源的独立声明，项目角色和关联一致性仍由资产范围服务校验。 */
@Component
@RequiredArgsConstructor
public class ContentAuthorization {
    private static final Map<String, String> RESOURCES =
            Map.of(
                    "prototype-hub-project", "project",
                    "prototype-hub-version", "version",
                    "prototype-hub-share", "share");
    private final PrototypeProjectService projects;
    private final ReactiveRepository<PrototypeProjectEntity, String> projectRows;
    private final ReactiveRepository<PrototypeVersionEntity, String> versions;
    private final ReactiveRepository<PrototypeShareEntity, String> shares;

    @EventListener
    public void authorize(AuthorizingHandleBeforeEvent event) {
        var context = event.getContext();
        var definition = context.getDefinition();
        var resources = definition.getResources().getResources();
        if (resources.size() != 1) return;
        var declared = resources.iterator().next();
        String resource = RESOURCES.get(declared.getId());
        if (resource == null) return;
        if (definition.getDimensions() != null && !definition.getDimensions().isEmpty()) {
            event.setAllow(false);
            return;
        }
        // 空动作集保留 hsweb 的资源级检查，能力探测仍由各服务校验具体操作。
        var allowed =
                projects.projectTypes().stream()
                        .filter(PrototypeContentCatalog.Type::available)
                        .map(PrototypeContentCatalog.Type::value)
                        .filter(
                                type ->
                                        context.getAuthentication()
                                                .hasPermission(
                                                        PrototypeContentPermissions.resource(
                                                                type, resource),
                                                        declared.getActionIds()))
                        .toList();
        if (allowed.isEmpty()) {
            event.setAllow(false);
            return;
        }
        event.async(check(context.getParamContext(), resource, allowed).doOnNext(event::setAllow));
    }

    private Mono<Boolean> check(
            MethodInterceptorContext call, String resource, List<String> allowed) {
        var args = call.getNamedArguments();
        // 路径上的关联 ID 优先于请求体中的类型，覆盖恢复、成员管理和分享操作。
        if (args.get("projectId") instanceof String id && !id.isBlank())
            return project(id, allowed);
        if (args.get("versionId") instanceof String id) return version(id, allowed);
        if (args.get("shareId") instanceof String id) return share(id, allowed);
        if (args.get("id") instanceof String id) {
            return switch (resource) {
                case "project" -> project(id, allowed);
                case "version" -> version(id, allowed);
                case "share" -> share(id, allowed);
                default -> Mono.just(false);
            };
        }
        if (args.get("input") instanceof ProjectRequest input)
            return Mono.just(
                    allowed.contains(PrototypeContentCatalog.canonical(input.projectType())));
        if (!call.getMethod().isAnnotationPresent(ContentCollection.class)) return Mono.just(false);
        return Mono.just(
                !(args.get("projectType") instanceof String type)
                        || allowed.contains(PrototypeContentCatalog.canonical(type)));
    }

    private Mono<Boolean> version(String id, List<String> allowed) {
        return versions.findById(id)
                .switchIfEmpty(Mono.error(() -> PrototypeHubException.missing("version")))
                .flatMap(version -> project(version.getProjectId(), allowed));
    }

    private Mono<Boolean> share(String id, List<String> allowed) {
        return shares.findById(id)
                .switchIfEmpty(Mono.error(() -> PrototypeHubException.missing("share")))
                .flatMap(share -> project(share.getProjectId(), allowed));
    }

    private Mono<Boolean> project(String id, List<String> allowed) {
        return projectRows
                .findById(id)
                .switchIfEmpty(Mono.error(() -> PrototypeHubException.missing("project")))
                .map(
                        project ->
                                allowed.contains(
                                        PrototypeContentCatalog.canonical(
                                                project.getProjectType())));
    }
}
