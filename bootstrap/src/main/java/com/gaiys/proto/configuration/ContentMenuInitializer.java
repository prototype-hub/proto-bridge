package com.gaiys.proto.configuration;

import com.gaiys.proto.prototypehub.service.content.PrototypeContentPermissions;
import com.gaiys.proto.prototypehub.service.content.PrototypeContentProvider;
import com.gaiys.proto.system.service.MenuStartupInitializationService;
import com.gaiys.proto.system.service.MenuStartupInitializationService.ProjectMenu;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import org.hswebframework.web.authorization.define.AuthorizeDefinitionContext;
import org.hswebframework.web.authorization.define.AuthorizeDefinitionCustomizer;
import org.hswebframework.web.authorization.define.ResourceDefinition;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 共享控制器无法静态声明分类型权限，按已装配的内容提供者注册资源及对应菜单。 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 301)
public class ContentMenuInitializer implements ApplicationRunner, AuthorizeDefinitionCustomizer {
    private final List<ProjectMenu> entries = new ArrayList<>();
    private final MenuStartupInitializationService menus;

    public ContentMenuInitializer(
            List<PrototypeContentProvider> providers, MenuStartupInitializationService menus) {
        this.menus = menus;
        for (var provider : providers) {
            String type = provider.projectType();
            var menu = provider.menu();
            // The original design importer predates provider menu metadata.
            if (menu == null && "ui_design".equals(type))
                menu = new PrototypeContentProvider.Menu("Design", "UI 设计", "UI Design");
            if (menu == null) continue;
            var resources = new LinkedHashMap<String, String>();
            resources.put(PrototypeContentPermissions.resource(type, "project"), "项目管理");
            resources.put(PrototypeContentPermissions.resource(type, "version"), "版本管理");
            resources.put(PrototypeContentPermissions.resource(type, "share"), "分享管理");
            entries.add(new ProjectMenu(menu.component(), menu.name(), menu.nameEn(), resources));
        }
    }

    @Override
    public void custom(AuthorizeDefinitionContext context) {
        for (var menu : entries)
            menu.resources()
                    .forEach(
                            (id, suffix) ->
                                    context.addResource(
                                            ResourceDefinition.of(id, menu.name() + suffix)
                                                    .addAction("query", "查询")
                                                    .addAction("save", "保存")
                                                    .addAction("delete", "删除")));
    }

    @Override
    public void run(ApplicationArguments args) {
        menus.synchronizeContentMenus(entries).block(Duration.ofMinutes(2));
    }
}
