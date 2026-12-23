package com.gaiys.proto.prototypehub.service.content;

import com.gaiys.proto.prototypehub.entity.PrototypeVersionEntity;
import com.gaiys.proto.prototypehub.service.PrototypeProjectAccessService;
import com.gaiys.proto.prototypehub.service.PrototypeProjectAccessService.Action;
import com.gaiys.proto.prototypehub.service.PrototypeProjectAccessService.Actor;
import java.util.List;
import org.hswebframework.web.authorization.Authentication;
import reactor.core.publisher.Mono;

/** 同一业务按项目、版本、分享分别授权。空类型只对应历史原型，未知扩展不能沿用原型权限。 */
public final class PrototypeContentPermissions {
    private PrototypeContentPermissions() {}

    public static String resource(String type, String resource) {
        String prefix =
                switch (PrototypeContentCatalog.canonical(type)) {
                    case "prototype" -> "";
                    case "ui_design" -> "design-";
                    default -> type + "-";
                };
        return "prototype-hub-" + prefix + resource;
    }

    public static boolean has(
            Authentication auth, String type, String resource, String... actions) {
        return auth.hasPermission(resource(type, resource), actions);
    }

    /** 撤权后先拒绝缺少动作的请求，再按真实父项目校验，不能拼接不同业务的动作。 */
    public static Mono<PrototypeVersionEntity> requireVersion(
            PrototypeProjectAccessService access,
            Actor actor,
            String id,
            Action action,
            boolean audit) {
        String required = action == Action.READ ? "query" : "save";
        if (actor.contentTypes().stream().noneMatch(type -> actor.has(type, "version", required)))
            return Mono.error(PrototypeProjectAccessService.roleDenied());
        return access.requireVersion(actor, id, action, audit)
                .filter(row -> actor.has(row.getProjectType(), "version", required))
                .switchIfEmpty(Mono.error(PrototypeProjectAccessService::roleDenied));
    }

    public static List<String> allowed(
            Authentication auth, List<String> types, String resource, String action) {
        return types.stream().filter(type -> has(auth, type, resource, action)).toList();
    }
}
