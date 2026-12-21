package com.gaiys.proto.configuration;

import com.gaiys.proto.prototypehub.service.content.PrototypeContentProvider;
import com.gaiys.proto.system.service.MenuStartupInitializationService;
import java.time.Duration;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Reuse the product tree only after built-in menu initialization has completed. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 301)
@RequiredArgsConstructor
public class ContentMenuInitializer implements ApplicationRunner {
    private final List<PrototypeContentProvider> providers;
    private final MenuStartupInitializationService menus;

    @Override
    public void run(ApplicationArguments args) {
        Flux.fromIterable(providers)
                .concatMap(
                        provider -> {
                            var menu = provider.menu();
                            // The original design importer predates provider menu metadata.
                            if (menu == null && "ui_design".equals(provider.projectType()))
                                menu =
                                        new PrototypeContentProvider.Menu(
                                                "Design", "UI 设计", "UI Design");
                            return menu == null
                                    ? Mono.empty()
                                    : menus.ensureProjectMenuIfMissing(
                                            menu.component(), menu.name(), menu.nameEn());
                        })
                .then()
                .block(Duration.ofMinutes(2));
    }
}
