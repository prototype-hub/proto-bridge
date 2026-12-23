package com.gaiys.proto.system.service;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gaiys.proto.system.entity.MenuEntity;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.hswebframework.web.api.crud.entity.TransactionManagers;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.ReactiveTransactionManager;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Imports the packaged default menu tree into an empty table and adds missing built-in entries to
 * an existing product tree after EasyORM startup.
 *
 * <p>Every invocation takes the shared initialization row lock and rechecks the table in the same
 * reactive transaction as the existing tree save. Existing rows prevent full import; the targeted
 * addition preserves customized or disabled entries and never assigns role grants. Classpath I/O is
 * bounded and isolated; this service never reads the source export or local config.
 */
@Service
public class MenuStartupInitializationService {
    static final String DEFAULT_RESOURCE = "menus/default-menus.json";
    // 启动仅导入当前产品的内置资源；既有 iot 等归属由非空表保护保留，不做迁移或覆盖。
    static final String DEFAULT_OWNER = "proto";
    private static final String PROTOTYPE_PARENT = "131a644480a0c3253a08103fedfe3280";
    private static final String RECYCLE_ID = "prototype-hub-recycle";
    private static final String RECYCLE_CODE = "prototype-hub/Recycle";
    private static final String RECYCLE_URL = "/prototype-hub/recycle-bin";
    private static final int MAX_RESOURCE_BYTES = 1024 * 1024;
    private final SystemInitializationLockService initializationLock;
    private final MenuService menus;
    private final MenuInitializationService initialization;
    private final ObjectMapper mapper;
    private final TransactionalOperator transactions;

    public MenuStartupInitializationService(
            SystemInitializationLockService initializationLock,
            MenuService menus,
            MenuInitializationService initialization,
            ObjectMapper mapper,
            @Qualifier(TransactionManagers.reactiveTransactionManager)
                    ReactiveTransactionManager manager) {
        this.initializationLock = initializationLock;
        this.menus = menus;
        this.initialization = initialization;
        this.mapper = mapper;
        this.transactions = TransactionalOperator.create(manager);
    }

    public Mono<Boolean> initializeIfEmpty() {
        return initializeIfEmpty(new ClassPathResource(DEFAULT_RESOURCE));
    }

    /** 仅补已存在产品树中缺失的回收站入口；不重写自定义菜单、禁用项或任何角色授权。 */
    public Mono<Boolean> ensureRecycleMenuIfMissing() {
        return ensureBuiltInMenuIfMissing(RECYCLE_ID, RECYCLE_CODE, RECYCLE_URL);
    }

    /** 仅补缺失统计入口，保留既有首页、自定义/禁用菜单和角色授权。 */
    public Mono<Boolean> ensureStatisticsMenuIfMissing() {
        return ensureBuiltInMenuIfMissing(
                "prototype-hub-statistics",
                "prototype-hub/Statistics",
                "/prototype-hub/statistics");
    }

    /** 仅补缺失的安装凭证入口，不改变原菜单、首页或角色授权。 */
    public Mono<Boolean> ensureLicenseMenuIfMissing() {
        return ensureBuiltInMenuIfMissing(
                "prototype-hub-license", "prototype-hub/License", "/prototype-hub/license");
    }

    /** 仅补诊断入口，不覆盖定制或禁用菜单，也不扩充已有角色授权。 */
    public Mono<Boolean> ensureDiagnosticsMenuIfMissing() {
        return ensureBuiltInMenuIfMissing(
                "prototype-hub-diagnostics",
                "prototype-hub/Diagnostics",
                "/prototype-hub/diagnostics");
    }

    /** 仅补缺失搜索入口，查询范围由各业务模块独立控制。 */
    public Mono<Boolean> ensureSearchMenuIfMissing() {
        return ensureBuiltInMenuIfMissing(
                "prototype-hub-search", "prototype-hub/Search", "/prototype-hub/search");
    }

    private Mono<Boolean> ensureBuiltInMenuIfMissing(String id, String code, String url) {
        return ensureMenuIfMissing(id, code, url, builtInMenu(id));
    }

    public record ProjectMenu(
            String component, String name, String nameEn, Map<String, String> resources) {}

    /** 在同一初始化锁内迁移旧默认权限和装配已安装扩展，不推断旧角色对新模块的访问权。 */
    public Mono<Void> synchronizeContentMenus(List<ProjectMenu> extensions) {
        return builtInProjectMenus()
                .flatMap(
                        packaged ->
                                initializationLock
                                        .acquire()
                                        .then(
                                                menus.createQuery()
                                                        .fetch()
                                                        .collectMap(MenuEntity::getId))
                                        .flatMap(
                                                existing ->
                                                        synchronizeContentMenus(
                                                                extensions, packaged, existing)))
                .as(transactions::transactional);
    }

    private Mono<Void> synchronizeContentMenus(
            List<ProjectMenu> extensions,
            List<MenuEntity> packaged,
            Map<String, MenuEntity> existing) {
        var parent = existing.get(PROTOTYPE_PARENT);
        if (parent == null
                || !DEFAULT_OWNER.equals(parent.getOwner())
                || !"prototype-hub".equals(parent.getCode())) return Mono.empty();

        var prototype =
                packaged.stream()
                        .filter(menu -> "protohub".equals(menu.getId()))
                        .findFirst()
                        .orElseThrow();
        var originalButtons =
                prototype.getButtons().stream()
                        .filter(
                                button ->
                                        List.of("add", "update", "delete")
                                                .contains(button.get("id")))
                        .toList();
        var changed = new ArrayList<MenuEntity>();
        for (var target : packaged) {
            var row = existing.get(target.getId());
            if (!sameEntry(row, target)) continue;
            boolean legacy =
                    switch (target.getId()) {
                        case "protohub" ->
                                prototype.getPermissions().equals(row.getPermissions())
                                        && originalButtons.equals(row.getButtons());
                        case "prototype-hub-statistics" ->
                                legacyQuery(row, "prototype-hub-project");
                        case "prototype-hub-search" -> legacyQuery(row, "prototype-hub-version");
                        case RECYCLE_ID -> legacyRecycleLabels(row, target);
                        default -> false;
                    };
            if (legacy) {
                row.setPermissions(target.getPermissions());
                row.setButtons(target.getButtons());
                changed.add(row);
            }
        }

        for (var menu : extensions) {
            if (!menu.component().matches("[A-Z][A-Za-z0-9]{0,31}") || menu.resources().isEmpty())
                throw new IllegalArgumentException("Invalid project menu");
            String slug = menu.component().toLowerCase(Locale.ROOT);
            String code = "prototype-hub/" + menu.component();
            String url = "/prototype-hub/" + slug;
            String id = "prototype-hub-" + slug;
            var row = existing.get(id);
            if (row == null) {
                if (!Boolean.TRUE.equals(parent.getEnabled())
                        || existing.values().stream()
                                .anyMatch(
                                        other ->
                                                code.equals(other.getCode())
                                                        || code.equals(other.getComponentCode())
                                                        || url.equals(other.getUrl()))) continue;
                row = mapper.convertValue(prototype, MenuEntity.class);
                row.setId(id);
                row.setCode(code);
                row.setComponentCode(code);
                row.setUrl(url);
                row.setName(menu.name());
                row.setI18nMessages(
                        Map.of(
                                "name",
                                Map.of(
                                        "zh_CN",
                                        menu.name(),
                                        "en_US",
                                        menu.nameEn(),
                                        "en",
                                        menu.nameEn())));
            } else if (!sameEntry(row, code, url)
                    || !prototype.getPermissions().equals(row.getPermissions())
                    || !originalButtons.equals(row.getButtons())) continue;

            row.setPermissions(permissions(menu, "query"));
            var buttons = new ArrayList<Map<String, Object>>();
            for (var original : originalButtons) {
                var button = new java.util.LinkedHashMap<>(original);
                button.put(
                        "permissions",
                        permissions(menu, MenuGrantService.actions().get(button.get("id"))));
                buttons.add(button);
            }
            row.setButtons(buttons);
            changed.add(row);
        }
        // 走标准实体事件，由 MenuGrantReconciliation 收缩旧菜单授权并清除认证缓存。
        return changed.isEmpty() ? Mono.empty() : menus.save(Flux.fromIterable(changed)).then();
    }

    private static boolean sameEntry(MenuEntity row, MenuEntity target) {
        return sameEntry(row, target.getCode(), target.getUrl());
    }

    private static boolean sameEntry(MenuEntity row, String code, String url) {
        return row != null
                && DEFAULT_OWNER.equals(row.getOwner())
                && PROTOTYPE_PARENT.equals(row.getParentId())
                && code.equals(row.getCode())
                && code.equals(row.getComponentCode())
                && url.equals(row.getUrl())
                && row.getPermission() == null
                && row.getAction() == null;
    }

    private static boolean legacyQuery(MenuEntity row, String resource) {
        return List.of(Map.of("permission", resource, "actions", List.of("query")))
                        .equals(row.getPermissions())
                && List.of().equals(row.getButtons());
    }

    private static boolean legacyRecycleLabels(MenuEntity row, MenuEntity target) {
        if (!target.getPermissions().equals(row.getPermissions())
                || row.getButtons() == null
                || row.getButtons().size() != target.getButtons().size()) return false;
        var names = List.of("查询项目回收站", "查询版本回收站", "恢复项目", "恢复版本");
        for (int i = 0; i < names.size(); i++) {
            var old = row.getButtons().get(i);
            var current = target.getButtons().get(i);
            if (!names.get(i).equals(old.get("name"))
                    || !current.get("id").equals(old.get("id"))
                    || !current.get("permissions").equals(old.get("permissions"))) return false;
        }
        return true;
    }

    private static List<Map<String, Object>> permissions(ProjectMenu menu, String action) {
        return menu.resources().keySet().stream()
                .map(id -> Map.<String, Object>of("permission", id, "actions", List.of(action)))
                .toList();
    }

    private Mono<Boolean> ensureMenuIfMissing(
            String id, String code, String url, Mono<MenuEntity> entry) {
        return Mono.defer(
                        () ->
                                initializationLock
                                        .acquire()
                                        .then(menus.findById(PROTOTYPE_PARENT))
                                        .filter(
                                                parent ->
                                                        DEFAULT_OWNER.equals(parent.getOwner())
                                                                && "prototype-hub"
                                                                        .equals(parent.getCode())
                                                                && Boolean.TRUE.equals(
                                                                        parent.getEnabled()))
                                        .flatMap(
                                                parent ->
                                                        menus.createQuery()
                                                                .where(MenuEntity::getId, id)
                                                                .or(MenuEntity::getCode, code)
                                                                .or(
                                                                        MenuEntity
                                                                                ::getComponentCode,
                                                                        code)
                                                                .or(MenuEntity::getUrl, url)
                                                                .count()
                                                                .flatMap(
                                                                        count ->
                                                                                count > 0
                                                                                        ? Mono.just(
                                                                                                false)
                                                                                        : menus.save(
                                                                                                        entry)
                                                                                                .thenReturn(
                                                                                                        true)))
                                        .defaultIfEmpty(false))
                .as(transactions::transactional);
    }

    private Mono<List<MenuEntity>> builtInProjectMenus() {
        return Mono.fromCallable(() -> readMenus(new ClassPathResource(DEFAULT_RESOURCE)))
                .subscribeOn(Schedulers.boundedElastic())
                .map(
                        rows ->
                                rows.stream()
                                        .filter(row -> PROTOTYPE_PARENT.equals(row.getId()))
                                        .findFirst()
                                        .orElseThrow()
                                        .getChildren());
    }

    private Mono<MenuEntity> builtInMenu(String id) {
        return builtInProjectMenus()
                .map(
                        rows ->
                                rows.stream()
                                        .filter(row -> id.equals(row.getId()))
                                        .findFirst()
                                        .orElseThrow(
                                                () ->
                                                        new IllegalStateException(
                                                                "Packaged built-in menu is"
                                                                        + " missing")));
    }

    // Package-private resource seam keeps failure tests independent of the production classpath.
    Mono<Boolean> initializeIfEmpty(Resource resource) {
        return Mono.defer(
                        () ->
                                initializationLock
                                        .acquire()
                                        .then(menus.createQuery().count())
                                        .flatMap(
                                                count ->
                                                        count == 0
                                                                ? importMenus(resource)
                                                                : Mono.just(false)))
                // The nested replace() uses REQUIRED and joins this connection. Every application
                // startup follows the same row-lock protocol through commit/rollback.
                .as(transactions::transactional);
    }

    private Mono<Boolean> importMenus(Resource resource) {
        return Mono.fromCallable(() -> readMenus(resource))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(
                        rows ->
                                Mono.defer(() -> initialization.replace(DEFAULT_OWNER, rows))
                                        .thenReturn(true));
    }

    private List<MenuEntity> readMenus(Resource resource) throws IOException {
        // The resource is only opened after the locked empty-table check. Its byte limit also
        // bounds parsing while the transaction holds the lock; tree limits belong to replace().
        try (var stream = resource.getInputStream()) {
            byte[] bytes = stream.readNBytes(MAX_RESOURCE_BYTES + 1);
            if (bytes.length > MAX_RESOURCE_BYTES)
                throw new IllegalStateException("Default menu resource exceeds the 1 MiB limit");
            List<MenuEntity> rows =
                    mapper.readerFor(new TypeReference<List<MenuEntity>>() {})
                            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                            .without(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
                            .with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                            .readValue(bytes);
            if (rows == null || rows.isEmpty())
                throw new IllegalStateException("Default menu resource must contain a menu array");
            return rows;
        }
    }
}
