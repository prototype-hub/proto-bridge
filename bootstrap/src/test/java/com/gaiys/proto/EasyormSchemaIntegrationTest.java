package com.gaiys.proto;

import static org.junit.jupiter.api.Assertions.*;

import com.gaiys.proto.prototypehub.entity.PrototypeComponentCodeMappingEntity;
import com.gaiys.proto.prototypehub.entity.PrototypePageRelationEntity;
import com.gaiys.proto.prototypehub.entity.PrototypePageTraceContextEntity;
import com.gaiys.proto.prototypehub.entity.PrototypePageTraceDecisionEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeProjectEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeProjectFavoriteEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeProjectTagEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeReviewChallengeEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeReviewEventEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeReviewInvitationEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeReviewMessageEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeReviewSessionEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeReviewThreadEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeReviewUnverifiedGuestEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeShareEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeVersionEntity;
import com.gaiys.proto.prototypehub.service.content.PrototypeContentProvider;
import com.gaiys.proto.system.configuration.initializer.AdministratorInitializer;
import com.gaiys.proto.system.configuration.initializer.MenuStartupInitializer;
import com.gaiys.proto.system.entity.MenuEntity;
import com.gaiys.proto.system.service.SystemBootstrapService;
import io.swagger.v3.oas.annotations.media.Schema;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.*;
import javax.persistence.Column;
import javax.persistence.Index;
import javax.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hswebframework.web.api.crud.entity.GenericEntity;
import org.hswebframework.web.crud.configuration.AutoDDLProcessor;
import org.hswebframework.web.crud.configuration.EasyormProperties;
import org.hswebframework.web.crud.configuration.EntityInfo;
import org.hswebframework.web.crud.configuration.EntityTableMetadataResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** 使用独立 PostgreSQL 验证无运行 SQL 的冷启动、安全增量结构和初始化保留边界。 */
@SpringBootTest(
        classes = ProtoBridgeApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.config.import=classpath:application-default.yml",
            "proto.redis.enabled=false",
            "proto.logging.elasticsearch.enabled=false",
            "proto.security.login-encryption-enabled=false"
        })
@Testcontainers
class EasyormSchemaIntegrationTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @Container
    static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add(
                "spring.r2dbc.url",
                () ->
                        "r2dbc:postgresql://"
                                + DATABASE.getHost()
                                + ":"
                                + DATABASE.getMappedPort(5432)
                                + "/"
                                + DATABASE.getDatabaseName());
        registry.add("spring.r2dbc.username", DATABASE::getUsername);
        registry.add("spring.r2dbc.password", DATABASE::getPassword);
        registry.add("proto.admin.password", () -> UUID.randomUUID().toString());
    }

    @Autowired ObjectProvider<AutoDDLProcessor> registrations;
    @Autowired EntityTableMetadataResolver resolver;
    @Autowired EasyormProperties properties;
    @Autowired Environment environment;
    @Autowired SystemBootstrapService bootstrap;
    @Autowired AdministratorInitializer administrator;
    @Autowired MenuStartupInitializer menus;
    @Autowired ApplicationContext context;

    @BeforeEach
    void removeOnlyPrivateSchemaFixture() throws Exception {
        execute("DROP TABLE IF EXISTS public.easyorm_addition_fixture");
    }

    @Test
    void independentAdministratorInitializersCreateAndBindTheMissingAccountExactlyOnce()
            throws Exception {
        var user = scalar("SELECT id FROM s_user WHERE username='admin'");
        execute("DELETE FROM s_dimension_user WHERE user_id='" + user + "'");
        execute("DELETE FROM s_user WHERE id='" + user + "'");
        var independent =
                context.getAutowireCapableBeanFactory().createBean(AdministratorInitializer.class);
        Flux.merge(
                        Mono.fromRunnable(
                                        () -> administrator.run(new DefaultApplicationArguments()))
                                .subscribeOn(Schedulers.boundedElastic()),
                        Mono.fromRunnable(() -> independent.run(new DefaultApplicationArguments()))
                                .subscribeOn(Schedulers.boundedElastic()))
                .then()
                .block(TIMEOUT);
        assertEquals("1", scalar("SELECT count(*)::text FROM s_user WHERE username='admin'"));
        assertEquals(
                "1",
                scalar(
                        "SELECT count(*)::text FROM s_dimension_user d JOIN s_user u ON u.id=d.user_id"
                                + " WHERE u.username='admin' AND d.dimension_type_id='role' AND d.dimension_id='ADMIN'"));
        String unchanged =
                scalar("SELECT row_to_json(u)::text FROM s_user u WHERE username='admin'");
        administrator.run(new DefaultApplicationArguments());
        assertEquals(
                unchanged,
                scalar("SELECT row_to_json(u)::text FROM s_user u WHERE username='admin'"));
    }

    private Set<Class<?>> registeredEntities() {
        Set<Class<?>> types = new HashSet<>();
        registrations.stream()
                .flatMap(processor -> processor.getEntities().stream())
                .map(EntityInfo::getEntityType)
                .forEach(types::add);
        return types;
    }

    /** 基础表数量独立于已装配扩展。每个升级阶段只排除该阶段刻意删除的表。 */
    private void assertTables(int baseline, String... absent) throws SQLException {
        Set<String> core = new HashSet<>();
        Set<String> expected = new HashSet<>();
        for (var type : registeredEntities()) {
            String table = resolver.resolve(type).getName();
            expected.add(table);
            String owner = type.getPackageName();
            if (owner.equals(PrototypeProjectEntity.class.getPackageName())
                    || owner.equals(MenuEntity.class.getPackageName())
                    || owner.startsWith("org.hswebframework.")) core.add(table);
        }
        assertEquals(55, core.size(), core.toString());
        if (context.getBeansOfType(PrototypeContentProvider.class).isEmpty())
            assertEquals(core, expected);
        for (String table : absent) {
            assertTrue(core.remove(table), table);
            assertTrue(expected.remove(table), table);
        }
        assertEquals(baseline, core.size());
        assertFalse(expected.contains("flyway_schema_history"));
        assertEquals(
                expected,
                strings(
                        "SELECT table_name FROM information_schema.tables WHERE"
                                + " table_schema='public' AND table_type='BASE TABLE'"));
    }

    @Test
    void coldStartCreatesEveryRegisteredEntityAndItsColumnsWithoutFlyway() throws Exception {
        assertTrue(properties.isAutoDdl());
        assertEquals("false", environment.getProperty("spring.flyway.enabled"));
        assertNull(getClass().getClassLoader().getResource("db/migration/V1__system_schema.sql"));
        assertNull(getClass().getClassLoader().getResource("db/migration/V2__protohub_schema.sql"));
        assertTables(55);
        for (var type : registeredEntities()) {
            var mapping = resolver.resolve(type);
            assertEquals("public", mapping.getSchema().getName());
            Set<String> columns =
                    strings(
                            "SELECT column_name FROM information_schema.columns WHERE"
                                    + " table_schema='public' AND table_name='"
                                    + mapping.getName()
                                    + "'");
            assertFalse(columns.isEmpty(), mapping.getName());
            for (var column : mapping.getColumns())
                assertTrue(
                        columns.contains(column.getName()),
                        mapping.getName() + "." + column.getName());
        }
        assertEquals(
                "2000",
                scalar(
                        "SELECT character_maximum_length::text FROM information_schema.columns"
                                + " WHERE table_schema='public' AND table_name='p_share' AND"
                                + " column_name='description'"));
        assertFalse(
                scalar(
                                "SELECT col_description('public.p_share'::regclass, attnum) FROM"
                                        + " pg_attribute WHERE attrelid='public.p_share'::regclass AND"
                                        + " attname='description'")
                        .isBlank());
        assertEquals(
                "128",
                scalar(
                        "SELECT character_maximum_length::text FROM information_schema.columns"
                                + " WHERE table_schema='public' AND table_name='s_dimension' AND"
                                + " column_name='name'"));
        assertEquals(
                "64",
                scalar(
                        "SELECT character_maximum_length::text FROM information_schema.columns"
                                + " WHERE table_schema='public' AND table_name='s_autz_setting_info'"
                                + " AND column_name='dimension_target'"));
        var codes =
                new HashSet<>(
                        Set.of(
                                "prototype-hub",
                                "prototype-hub/Project",
                                "prototype-hub/Recycle",
                                "prototype-hub/Statistics",
                                "prototype-hub/License",
                                "prototype-hub/Search",
                                "prototype-hub/Diagnostics",
                                "system",
                                "system/Basis",
                                "system/User",
                                "system/Department",
                                "system/Role",
                                "system/Menu",
                                "system/Permission",
                                "system/Dictionary",
                                "system/Positions",
                                "system/Log",
                                "system/Log/Access",
                                "system/Log/System"));
        for (var provider : context.getBeansOfType(PrototypeContentProvider.class).values()) {
            var menu = provider.menu();
            if (menu != null) assertTrue(codes.add("prototype-hub/" + menu.component()));
            else if ("ui_design".equals(provider.projectType()))
                assertTrue(codes.add("prototype-hub/Design"));
        }
        assertEquals(codes, strings("SELECT code FROM s_menu"));
        for (String table :
                List.of(
                        "p_project",
                        "p_version",
                        "p_revision",
                        "p_share",
                        "p_file_cleanup",
                        "p_creation_receipt",
                        "s_organization",
                        "s_position",
                        "s_dictionary",
                        "s_dictionary_item"))
            assertEquals("0", scalar("SELECT count(*)::text FROM " + table), table);
        assertEquals("1", scalar("SELECT count(*)::text FROM p_installation"));
        for (String table : List.of("p_installation", "p_creation_receipt"))
            assertFalse(
                    scalar("SELECT obj_description('public." + table + "'::regclass)").isBlank());
    }

    @Test
    void oldProjectAndVersionRowsGainNullableDeletionColumnsWithoutLosingData() throws Exception {
        execute("ALTER TABLE p_project DROP COLUMN deleted_time");
        execute("ALTER TABLE p_version DROP COLUMN deleted_time");
        execute(
                "INSERT INTO p_project(id,name,creator_id,create_time,modifier_id,modify_time) VALUES ('old-soft-delete-project','Retained old project','legacy',1,'legacy',1)");
        execute(
                "INSERT INTO p_version(id,project_id,version_name,storage_path,entry_file,preview_key,status,creator_id,create_time) VALUES ('old-soft-delete-version','old-soft-delete-project','Retained old version','projects/old-soft-delete-project/versions/old-soft-delete-version/site','index.html','legacy-key','ready','legacy',1)");
        try {
            synchronize(PrototypeProjectEntity.class);
            synchronize(PrototypeVersionEntity.class);
            for (String table : List.of("p_project", "p_version")) {
                assertEquals(
                        "1",
                        scalar(
                                "SELECT count(*)::text FROM "
                                        + table
                                        + " WHERE id LIKE 'old-soft-delete-%' AND deleted_time IS NULL"));
                assertEquals(
                        "YES",
                        scalar(
                                "SELECT is_nullable FROM information_schema.columns WHERE table_name='"
                                        + table
                                        + "' AND column_name='deleted_time'"));
            }
        } finally {
            execute("DELETE FROM p_version WHERE id='old-soft-delete-version'");
            execute("DELETE FROM p_project WHERE id='old-soft-delete-project'");
        }
    }

    @Test
    void organizationUpgradeKeepsCoverAndExistingDeliveryRows() throws Exception {
        // 保留后续规范包、研究及视频的四张基础表，只回放分类和页面追踪之前的结构。
        execute(
                "DROP TABLE p_component_code_mapping, p_page_relation, p_page_trace_context, p_page_trace_decision");
        execute("DROP TABLE p_project_tag, p_project_favorite");
        execute(
                "ALTER TABLE p_project DROP COLUMN group_name, DROP COLUMN archived_time, DROP COLUMN organization_version");
        execute(
                "INSERT INTO p_project(id,name,cover,creator_id,create_time,modifier_id,modify_time) VALUES ('old-org-project','Existing','/existing-cover.png','legacy',1,'legacy',2)");
        // Fixed legacy sentinels test byte preservation by additive DDL, independent of API
        // authorization.
        execute(
                "INSERT INTO p_element_description(id,project_id,version_id,revision_id,page_id,title,purpose,input_rules,permission_rules,navigation_rules,notes,config_version,created_at,updated_at) VALUES ('old-org-element','old-org-project','legacy-v','legacy-r','page','Title','Purpose','','','','',3,1,2)");
        execute(
                "INSERT INTO p_revision_approval(id,project_id,version_id,revision_id,config_version,action,approved,published,actor_id,actor_name,note,create_time) VALUES ('old-org-approval','old-org-project','legacy-v','legacy-r',4,'approve',true,false,'legacy','Legacy','Preserve',1)");
        execute(
                "INSERT INTO p_demo_script(id,project_id,version_id,revision_id,title,objective,prerequisites,reset_note,steps,share_enabled,config_version,created_at,updated_at) VALUES ('old-org-script','old-org-project','legacy-v','legacy-r','Demo','Objective','','','[]',false,5,1,2)");
        var snapshots = new HashMap<String, String>();
        for (String table :
                List.of("p_element_description", "p_revision_approval", "p_demo_script"))
            snapshots.put(
                    table,
                    scalar(
                            "SELECT row_to_json(t)::text FROM "
                                    + table
                                    + " t WHERE id LIKE 'old-org-%'"));
        try {
            assertTables(
                    49,
                    "p_component_code_mapping",
                    "p_page_relation",
                    "p_page_trace_context",
                    "p_page_trace_decision",
                    "p_project_tag",
                    "p_project_favorite");
            synchronize(PrototypeProjectEntity.class);
            synchronize(PrototypeProjectTagEntity.class);
            synchronize(PrototypeProjectFavoriteEntity.class);
            synchronize(PrototypeProjectEntity.class);
            assertTables(
                    51,
                    "p_component_code_mapping",
                    "p_page_relation",
                    "p_page_trace_context",
                    "p_page_trace_decision");
            assertEquals(
                    "/existing-cover.png|1|2",
                    scalar(
                            "SELECT cover||'|'||create_time||'|'||modify_time FROM p_project WHERE id='old-org-project' AND group_name IS NULL AND archived_time IS NULL AND organization_version IS NULL"));
            for (var entry : snapshots.entrySet())
                assertEquals(
                        entry.getValue(),
                        scalar(
                                "SELECT row_to_json(t)::text FROM "
                                        + entry.getKey()
                                        + " t WHERE id LIKE 'old-org-%'"));
        } finally {
            for (String table :
                    List.of(
                            "p_element_description",
                            "p_revision_approval",
                            "p_demo_script",
                            "p_project"))
                execute("DELETE FROM " + table + " WHERE id LIKE 'old-org-%'");
            synchronize(PrototypeProjectEntity.class);
            synchronize(PrototypeProjectTagEntity.class);
            synchronize(PrototypeProjectFavoriteEntity.class);
            synchronize(PrototypePageRelationEntity.class);
            synchronize(PrototypePageTraceContextEntity.class);
            synchronize(PrototypePageTraceDecisionEntity.class);
            synchronize(PrototypeComponentCodeMappingEntity.class);
        }
    }

    @Test
    void pageTraceabilityUpgradePreservesSourcesAndPersistedMetadata() throws Exception {
        execute(
                "DROP TABLE p_component_code_mapping, p_page_relation, p_page_trace_context, p_page_trace_decision");
        execute(
                "INSERT INTO p_element_description(id,project_id,version_id,revision_id,page_id,title,purpose,input_rules,permission_rules,navigation_rules,notes,config_version,created_at,updated_at) VALUES ('old-trace-source','trace-project','trace-version','trace-revision','trace-page','Retained source','Purpose','','','','',3,1,2)");
        String sourceBefore =
                scalar(
                        "SELECT row_to_json(t)::text FROM p_element_description t WHERE id='old-trace-source'");
        var types =
                List.of(
                        PrototypePageRelationEntity.class,
                        PrototypePageTraceContextEntity.class,
                        PrototypePageTraceDecisionEntity.class);
        try {
            assertTables(
                    51,
                    "p_component_code_mapping",
                    "p_page_relation",
                    "p_page_trace_context",
                    "p_page_trace_decision");
            for (var type : types) synchronize(type);
            assertTables(54, "p_component_code_mapping");
            assertEquals(
                    sourceBefore,
                    scalar(
                            "SELECT row_to_json(t)::text FROM p_element_description t WHERE id='old-trace-source'"));
            execute(
                    "INSERT INTO p_page_relation(id,project_id,version_id,revision_id,from_page_id,to_page_id,label,note,config_version,created_at,updated_at) VALUES ('trace-edge','trace-project','trace-version','trace-revision','trace-page','trace-other','Manual relation','Preserve',2,1,2)");
            execute(
                    "INSERT INTO p_page_trace_context(id,project_id,version_id,revision_id,page_id,entry,source_refs,config_version,created_at,updated_at) VALUES ('trace-context','trace-project','trace-version','trace-revision','trace-page',true,'[{\"kind\":\"description\",\"id\":\"old-trace-source\",\"expectedVersion\":3}]',4,1,2)");
            execute(
                    "INSERT INTO p_page_trace_decision(id,project_id,version_id,revision_id,page_id,title,decision,rationale,author_id,updated_by,config_version,created_at,updated_at) VALUES ('trace-decision','trace-project','trace-version','trace-revision','trace-page','Decision','Proceed','Reviewed','author','editor',3,1,2)");
            var snapshots = new HashMap<String, String>();
            for (String table :
                    List.of("p_page_relation", "p_page_trace_context", "p_page_trace_decision"))
                snapshots.put(table, scalar("SELECT row_to_json(t)::text FROM " + table + " t"));
            for (var type : types) synchronize(type);
            for (var snapshot : snapshots.entrySet())
                assertEquals(
                        snapshot.getValue(),
                        scalar("SELECT row_to_json(t)::text FROM " + snapshot.getKey() + " t"));
            var duplicate =
                    assertThrows(
                            SQLException.class,
                            () ->
                                    execute(
                                            "INSERT INTO p_page_trace_context(id,project_id,version_id,revision_id,page_id,entry,source_refs,config_version,created_at,updated_at) SELECT 'trace-duplicate',project_id,version_id,revision_id,page_id,entry,source_refs,config_version,created_at,updated_at FROM p_page_trace_context WHERE id='trace-context'"));
            assertEquals("23505", duplicate.getSQLState());
        } finally {
            for (var type : types) synchronize(type);
            for (String table :
                    List.of("p_page_relation", "p_page_trace_context", "p_page_trace_decision"))
                execute("DELETE FROM " + table + " WHERE id LIKE 'trace-%'");
            execute("DELETE FROM p_element_description WHERE id='old-trace-source'");
            synchronize(PrototypeComponentCodeMappingEntity.class);
        }
    }

    @Test
    void codeMappingUpgradePreservesSourcesReceiptsAndNonemptyCards() throws Exception {
        execute("DROP TABLE p_component_code_mapping");
        execute(
                "INSERT INTO p_element_description(id,project_id,version_id,revision_id,page_id,title,purpose,input_rules,permission_rules,navigation_rules,notes,config_version,created_at,updated_at) VALUES ('old-code-source','code-project','code-version','code-revision','code-page','Retained description','Purpose','','','','',3,1,2)");
        execute(
                "INSERT INTO p_creation_receipt(id,fingerprint,resource_id,revision_id,create_time) VALUES ('old-code-receipt','original-fingerprint','code-version','code-revision',1)");
        var previous = new HashMap<String, String>();
        for (String table : List.of("p_element_description", "p_creation_receipt"))
            previous.put(
                    table,
                    scalar(
                            "SELECT row_to_json(t)::text FROM "
                                    + table
                                    + " t WHERE id LIKE 'old-code-%'"));
        try {
            assertTables(54, "p_component_code_mapping");
            synchronize(PrototypeComponentCodeMappingEntity.class);
            assertTables(55);
            for (var entry : previous.entrySet())
                assertEquals(
                        entry.getValue(),
                        scalar(
                                "SELECT row_to_json(t)::text FROM "
                                        + entry.getKey()
                                        + " t WHERE id LIKE 'old-code-%'"));
            execute(
                    "INSERT INTO p_component_code_mapping(id,project_id,version_id,revision_id,page_id,alias,repository_path,repository_url,documentation_url,snippet,framework,framework_version,description_id,description_version,config_version,created_at,updated_at) VALUES ('code-card','code-project','code-version','code-revision','code-page','Component','src/Card.vue','https://example.invalid/repo','','<script>\n  text only\n</script>','Vue','3','old-code-source',2,4,1,2)");
            String cardBefore =
                    scalar(
                            "SELECT row_to_json(t)::text FROM p_component_code_mapping t WHERE id='code-card'");
            synchronize(PrototypeComponentCodeMappingEntity.class);
            assertEquals(
                    cardBefore,
                    scalar(
                            "SELECT row_to_json(t)::text FROM p_component_code_mapping t WHERE id='code-card'"));
            assertEquals(
                    "2",
                    scalar(
                            "SELECT count(*)::text FROM pg_indexes WHERE schemaname='public' AND tablename='p_component_code_mapping' AND (indexdef LIKE '%(revision_id, page_id, created_at, id)%' OR indexdef LIKE '%(version_id)%')"));
            // Aliases and paths are labels, not natural keys; explicit new imports may coexist.
            execute(
                    "INSERT INTO p_component_code_mapping SELECT 'code-second',project_id,version_id,revision_id,page_id,alias,repository_path,repository_url,documentation_url,snippet,framework,framework_version,null,null,config_version,created_at,updated_at FROM p_component_code_mapping WHERE id='code-card'");
            assertEquals(
                    "2",
                    scalar(
                            "SELECT count(*)::text FROM p_component_code_mapping WHERE id LIKE 'code-%'"));
        } finally {
            synchronize(PrototypeComponentCodeMappingEntity.class);
            execute("DELETE FROM p_component_code_mapping WHERE id LIKE 'code-%'");
            execute("DELETE FROM p_element_description WHERE id='old-code-source'");
            execute("DELETE FROM p_creation_receipt WHERE id='old-code-receipt'");
        }
    }

    @Test
    void freshAndAddedMenuCodeIndexesKeepPartialUniquenessAndDatabaseDefaults() throws Exception {
        assertPartialMenuIndex();
        assertMenuCodes("fresh-");
        execute("DROP INDEX public.proto_menu_code_idx");
        synchronize(MenuEntity.class);
        assertPartialMenuIndex();
        assertMenuCodes("added-");
        assertEquals(
                "2",
                scalar(
                        "SELECT count(*)::text FROM pg_indexes WHERE schemaname='public' AND"
                                + " tablename='s_dictionary_item' AND indexname IN"
                                + " ('s_dictionary_item_dict_id_value_key','s_dictionary_item_dict_id_ordinal_key')"));
        assertEquals(
                "2",
                scalar(
                        "SELECT count(*)::text FROM pg_index i JOIN pg_class c ON"
                                + " c.oid=i.indexrelid WHERE c.relname IN"
                                + " ('s_dictionary_item_dict_id_value_key','s_dictionary_item_dict_id_ordinal_key')"
                                + " AND i.indisunique"));
    }

    @Test
    void repeatedAutomaticDdlAddsNullableColumnAndIndexWithoutChangingExistingDataOrTypes()
            throws Exception {
        execute(
                "CREATE TABLE public.easyorm_addition_fixture (id varchar(64) PRIMARY KEY, title"
                        + " varchar(512) NOT NULL, legacy_number bigint, extra_value text)");
        execute("CREATE INDEX addition_existing_idx ON public.easyorm_addition_fixture(title)");
        execute(
                "INSERT INTO public.easyorm_addition_fixture VALUES"
                        + " ('retained',repeat('x',400),123,'keep extra')");
        String tableIdentity =
                scalar("SELECT 'public.easyorm_addition_fixture'::regclass::oid::text");
        String indexDefinition =
                scalar(
                        "SELECT indexdef FROM pg_indexes WHERE schemaname='public' AND"
                                + " indexname='addition_existing_idx'");
        synchronize(AdditionFixture.class);
        synchronize(AdditionFixture.class);
        assertEquals(
                tableIdentity,
                scalar("SELECT 'public.easyorm_addition_fixture'::regclass::oid::text"));
        assertEquals(
                "512",
                scalar(
                        "SELECT character_maximum_length::text FROM information_schema.columns"
                                + " WHERE table_schema='public' AND"
                                + " table_name='easyorm_addition_fixture' AND column_name='title'"));
        assertEquals(
                "NO",
                scalar(
                        "SELECT is_nullable FROM information_schema.columns WHERE"
                                + " table_schema='public' AND table_name='easyorm_addition_fixture' AND"
                                + " column_name='title'"));
        assertEquals(
                "bigint",
                scalar(
                        "SELECT data_type FROM information_schema.columns WHERE"
                                + " table_schema='public' AND table_name='easyorm_addition_fixture' AND"
                                + " column_name='legacy_number'"));
        assertEquals(
                "YES",
                scalar(
                        "SELECT is_nullable FROM information_schema.columns WHERE"
                                + " table_schema='public' AND table_name='easyorm_addition_fixture' AND"
                                + " column_name='future_value'"));
        assertEquals(
                "400|123|keep extra|true",
                scalar(
                        "SELECT"
                                + " length(title)||'|'||legacy_number||'|'||extra_value||'|'||(future_value"
                                + " IS NULL)::text FROM public.easyorm_addition_fixture WHERE"
                                + " id='retained'"));
        assertEquals(
                indexDefinition,
                scalar(
                        "SELECT indexdef FROM pg_indexes WHERE schemaname='public' AND"
                                + " indexname='addition_existing_idx'"));
        assertEquals(
                "1",
                scalar(
                        "SELECT count(*)::text FROM pg_indexes WHERE schemaname='public' AND"
                                + " indexname='addition_future_idx'"));
    }

    @Test
    void reviewOverviewIndexAddsIdempotentlyWithoutChangingThreadOrImage() throws Exception {
        execute(
                "INSERT INTO p_review_thread(id,project_id,version_id,revision_id,share_id,page_id,page_name,page_path,guest_id,verification_level,author_name,summary,state,config_version,assignee_id,assignee_name,assignment_version,assignment_updated_at,create_time,public_updated_at,anchor) VALUES ('legacy-overview-thread','p','v','r','s','page','Page','index.html','g','email','Guest','legacy summary','resolved',7,'u','PM',3,4,1,2,'{\"space\":\"root-document-css-px-v1\",\"shape\":\"point\",\"x\":1,\"y\":2,\"width\":0,\"height\":0,\"documentWidth\":10,\"documentHeight\":10,\"viewportWidth\":10,\"viewportHeight\":10}')");
        execute(
                "INSERT INTO p_review_message(id,project_id,version_id,revision_id,thread_id,text,author_type,author_name,visibility,create_time,image_path,image_content_type,image_size,image_sha256,image_width,image_height) VALUES ('legacy-overview-image','p','v','r','legacy-overview-thread','text with image','member','PM','internal',3,'projects/p/review-images/fixture/image','image/png',100,'hash',2,3)");
        try {
            String thread =
                    scalar(
                            "SELECT md5(row_to_json(t)::text) FROM p_review_thread t WHERE id='legacy-overview-thread'");
            String image =
                    scalar(
                            "SELECT md5(row_to_json(t)::text) FROM p_review_message t WHERE id='legacy-overview-image'");
            execute("DROP INDEX idx_review_thread_overview");
            for (int i = 0; i < 2; i++) synchronize(PrototypeReviewThreadEntity.class);
            assertEquals(
                    thread,
                    scalar(
                            "SELECT md5(row_to_json(t)::text) FROM p_review_thread t WHERE id='legacy-overview-thread'"));
            assertEquals(
                    image,
                    scalar(
                            "SELECT md5(row_to_json(t)::text) FROM p_review_message t WHERE id='legacy-overview-image'"));
            assertEquals(
                    "1",
                    scalar(
                            "SELECT count(*)::text FROM pg_indexes WHERE schemaname='public' AND indexname='idx_review_thread_overview'"));
            assertTrue(
                    scalar(
                                    "SELECT indexdef FROM pg_indexes WHERE schemaname='public' AND indexname='idx_review_thread_overview'")
                            .contains("(revision_id, public_updated_at, id)"));
        } finally {
            execute("DELETE FROM p_review_message WHERE id='legacy-overview-image'");
            execute("DELETE FROM p_review_thread WHERE id='legacy-overview-thread'");
        }
    }

    @Test
    void reviewAssignmentOverviewIndexAddsIdempotentlyPreservingAssignedAndNullHistory()
            throws Exception {
        execute(
                "INSERT INTO p_review_thread(id,project_id,version_id,revision_id,share_id,page_id,page_name,page_path,guest_id,verification_level,author_name,summary,state,config_version,assignee_id,assignee_name,assignment_version,assignment_updated_at,create_time,public_updated_at,anchor) VALUES ('legacy-responsibility-assigned','p','v','r','s','page','Page','index.html','g','email','Guest','assigned history','resolved',7,'u','PM',3,4,1,2,'{\"space\":\"root-document-css-px-v1\",\"shape\":\"point\",\"x\":1,\"y\":2,\"width\":0,\"height\":0,\"documentWidth\":10,\"documentHeight\":10,\"viewportWidth\":10,\"viewportHeight\":10}'), ('legacy-responsibility-null','p','v','r','s','page','Page','index.html','g','email','Guest','null history','open',0,NULL,NULL,NULL,NULL,1,2,NULL)");
        execute(
                "INSERT INTO p_review_message(id,project_id,version_id,revision_id,thread_id,text,author_type,author_name,visibility,create_time,image_path,image_content_type,image_size,image_sha256,image_width,image_height) VALUES ('legacy-responsibility-image','p','v','r','legacy-responsibility-assigned','text with image','member','PM','internal',3,'projects/p/review-images/fixture/image','image/png',100,'hash',2,3)");
        try {
            String threads =
                    scalar(
                            "SELECT md5(string_agg(row_to_json(t)::text,'' ORDER BY id)) FROM p_review_thread t WHERE id IN ('legacy-responsibility-assigned','legacy-responsibility-null')");
            String image =
                    scalar(
                            "SELECT md5(row_to_json(t)::text) FROM p_review_message t WHERE id='legacy-responsibility-image'");
            execute("DROP INDEX idx_review_thread_assignment_overview");
            for (int i = 0; i < 2; i++) synchronize(PrototypeReviewThreadEntity.class);
            assertEquals(
                    threads,
                    scalar(
                            "SELECT md5(string_agg(row_to_json(t)::text,'' ORDER BY id)) FROM p_review_thread t WHERE id IN ('legacy-responsibility-assigned','legacy-responsibility-null')"));
            assertEquals(
                    image,
                    scalar(
                            "SELECT md5(row_to_json(t)::text) FROM p_review_message t WHERE id='legacy-responsibility-image'"));
            assertEquals(
                    "1",
                    scalar(
                            "SELECT count(*)::text FROM pg_indexes WHERE schemaname='public' AND indexname='idx_review_thread_assignment_overview'"));
            assertTrue(
                    scalar(
                                    "SELECT indexdef FROM pg_indexes WHERE schemaname='public' AND indexname='idx_review_thread_assignment_overview'")
                            .contains("(revision_id, assignee_id, public_updated_at, id)"));
            assertEquals(
                    "1",
                    scalar(
                            "SELECT count(*)::text FROM pg_indexes WHERE schemaname='public' AND indexname='idx_review_thread_overview'"));
            assertEquals(
                    "1",
                    scalar(
                            "SELECT count(*)::text FROM p_review_thread WHERE id='legacy-responsibility-null' AND assignee_id IS NULL AND assignment_version IS NULL"));
        } finally {
            execute("DELETE FROM p_review_message WHERE id='legacy-responsibility-image'");
            execute(
                    "DELETE FROM p_review_thread WHERE id IN ('legacy-responsibility-assigned','legacy-responsibility-null')");
        }
    }

    @Test
    void reviewAnchorUpgradeKeepsHistoricalThreadAssignmentAndImageAcrossRepeatedSync()
            throws Exception {
        execute(
                "INSERT INTO p_review_thread(id,project_id,version_id,revision_id,share_id,page_id,page_name,page_path,guest_id,verification_level,author_name,summary,state,config_version,assignee_id,assignee_name,assignment_version,assignment_updated_at,create_time,public_updated_at) VALUES ('legacy-anchor-thread','p','v','r','s','page','Page','index.html','g','email','Guest','legacy summary','resolved',7,'u','PM',3,4,1,2)");
        execute(
                "INSERT INTO p_review_message(id,project_id,version_id,revision_id,thread_id,text,author_type,author_name,visibility,create_time,image_path,image_content_type,image_size,image_sha256,image_width,image_height) VALUES ('legacy-anchor-image','p','v','r','legacy-anchor-thread','text with image','member','PM','internal',3,'projects/p/review-images/fixture/image','image/png',100,'hash',2,3)");
        try {
            execute("ALTER TABLE p_review_thread DROP COLUMN anchor");
            for (int i = 0; i < 2; i++) synchronize(PrototypeReviewThreadEntity.class);
            assertEquals(
                    "legacy summary|resolved|7|1|2|u|PM|3|4|true",
                    scalar(
                            "SELECT summary||'|'||state||'|'||config_version||'|'||create_time||'|'||public_updated_at||'|'||assignee_id||'|'||assignee_name||'|'||assignment_version||'|'||assignment_updated_at||'|'||(anchor IS NULL)::text FROM p_review_thread WHERE id='legacy-anchor-thread'"));
            assertEquals(
                    "text with image|internal|image/png|100|2|3",
                    scalar(
                            "SELECT text||'|'||visibility||'|'||image_content_type||'|'||image_size||'|'||image_width||'|'||image_height FROM p_review_message WHERE id='legacy-anchor-image'"));
            assertEquals(
                    "YES|text|true",
                    scalar(
                            "SELECT is_nullable||'|'||data_type||'|'||(coalesce(col_description('p_review_thread'::regclass,ordinal_position),'')<>'')::text FROM information_schema.columns WHERE table_schema='public' AND table_name='p_review_thread' AND column_name='anchor'"));
        } finally {
            execute("DELETE FROM p_review_message WHERE id='legacy-anchor-image'");
            execute("DELETE FROM p_review_thread WHERE id='legacy-anchor-thread'");
        }
    }

    @Test
    void reviewAssignmentUpgradeKeepsLegacyThreadAndImageWithDocumentedNullableColumns()
            throws Exception {
        execute(
                "INSERT INTO p_review_thread(id,project_id,version_id,revision_id,share_id,page_id,page_name,page_path,guest_id,verification_level,author_name,summary,state,config_version,create_time,public_updated_at) VALUES ('legacy-assignment-thread','p','v','r','s','page','Page','index.html','g','email','Guest','legacy summary','resolved',7,1,2)");
        execute(
                "INSERT INTO p_review_message(id,project_id,version_id,revision_id,thread_id,text,author_type,author_name,visibility,create_time,image_path,image_content_type,image_size,image_sha256,image_width,image_height) VALUES ('legacy-assignment-image','p','v','r','legacy-assignment-thread','text with image','member','PM','internal',3,'projects/p/review-images/fixture/image','image/png',100,'hash',2,3)");
        try {
            for (String column :
                    List.of(
                            "assignee_id",
                            "assignee_name",
                            "assignment_version",
                            "assignment_updated_at"))
                execute("ALTER TABLE p_review_thread DROP COLUMN " + column);
            for (int i = 0; i < 2; i++) synchronize(PrototypeReviewThreadEntity.class);
            assertEquals(
                    "legacy summary|resolved|7|1|2|true",
                    scalar(
                            "SELECT summary||'|'||state||'|'||config_version||'|'||create_time||'|'||public_updated_at||'|'||(assignee_id IS NULL AND assignee_name IS NULL AND assignment_version IS NULL AND assignment_updated_at IS NULL)::text FROM p_review_thread WHERE id='legacy-assignment-thread'"));
            assertEquals(
                    "text with image|internal|image/png|100|2|3",
                    scalar(
                            "SELECT text||'|'||visibility||'|'||image_content_type||'|'||image_size||'|'||image_width||'|'||image_height FROM p_review_message WHERE id='legacy-assignment-image'"));
            assertEquals(
                    "4",
                    scalar(
                            "SELECT count(*)::text FROM information_schema.columns WHERE table_schema='public' AND table_name='p_review_thread' AND column_name IN ('assignee_id','assignee_name','assignment_version','assignment_updated_at') AND is_nullable='YES' AND coalesce(col_description('p_review_thread'::regclass,ordinal_position),'')<>''"));
            assertEquals(
                    "1",
                    scalar(
                            "SELECT count(*)::text FROM pg_indexes WHERE schemaname='public' AND indexname='idx_review_thread_assignee'"));
        } finally {
            execute("DELETE FROM p_review_message WHERE id='legacy-assignment-image'");
            execute("DELETE FROM p_review_thread WHERE id='legacy-assignment-thread'");
        }
    }

    @Test
    void reviewImageUpgradePreservesOldTextRowsAndDocumentsNullableColumns() throws Exception {
        execute(
                "INSERT INTO p_review_message(id,project_id,version_id,revision_id,thread_id,text,author_type,author_name,visibility,create_time) VALUES ('legacy-image-message','p','v','r','t','historic text','member','PM','public',1)");
        var columns =
                List.of(
                        "image_path",
                        "image_content_type",
                        "image_size",
                        "image_sha256",
                        "image_width",
                        "image_height");
        try {
            for (String column : columns)
                execute("ALTER TABLE p_review_message DROP COLUMN " + column);
            for (int i = 0; i < 2; i++) synchronize(PrototypeReviewMessageEntity.class);
            assertEquals(
                    "historic text",
                    scalar("SELECT text FROM p_review_message WHERE id='legacy-image-message'"));
            assertEquals(
                    "6",
                    scalar(
                            "SELECT count(*)::text FROM information_schema.columns WHERE table_schema='public' AND table_name='p_review_message' AND column_name LIKE 'image_%' AND is_nullable='YES' AND coalesce(col_description('p_review_message'::regclass,ordinal_position),'')<>''"));
            assertEquals(
                    "true",
                    scalar(
                            "SELECT (image_path IS NULL AND image_content_type IS NULL AND image_size IS NULL AND image_sha256 IS NULL AND image_width IS NULL AND image_height IS NULL)::text FROM p_review_message WHERE id='legacy-image-message'"));
            assertEquals(
                    "1",
                    scalar(
                            "SELECT count(*)::text FROM pg_indexes WHERE schemaname='public' AND indexname='idx_review_message_image'"));
        } finally {
            execute("DELETE FROM p_review_message WHERE id='legacy-image-message'");
        }
    }

    @Test
    void pageReviewUpgradeAddsThreeDocumentedTablesAndKeepsHistoricalPolicyClosed()
            throws Exception {
        execute(
                "INSERT INTO p_share(id,project_id,version_id,token,access_key,creator_id,enabled,create_time) VALUES ('legacy-feedback-share','p','v','legacy-feedback-token','legacy-key','legacy-user',true,1)");
        try {
            execute("DROP TABLE p_review_thread,p_review_message,p_review_event");
            execute("ALTER TABLE p_share DROP COLUMN review_allow_comment");
            for (int attempt = 0; attempt < 2; attempt++) {
                synchronize(PrototypeShareEntity.class);
                synchronize(PrototypeReviewThreadEntity.class);
                synchronize(PrototypeReviewMessageEntity.class);
                synchronize(PrototypeReviewEventEntity.class);
            }
            assertEquals(
                    "true|false",
                    scalar(
                            "SELECT (review_allow_comment IS NULL)::text||'|'||coalesce(review_allow_comment,false)::text FROM p_share WHERE id='legacy-feedback-share'"));
            assertEquals(
                    "YES",
                    scalar(
                            "SELECT is_nullable FROM information_schema.columns WHERE table_schema='public' AND table_name='p_share' AND column_name='review_allow_comment'"));
            assertEquals(
                    "128",
                    scalar(
                            "SELECT character_maximum_length::text FROM information_schema.columns WHERE table_schema='public' AND table_name='p_review_message' AND column_name='author_name'"));
            for (String table : List.of("p_review_thread", "p_review_message", "p_review_event")) {
                assertFalse(scalar("SELECT obj_description('" + table + "'::regclass)").isBlank());
                assertEquals(
                        "0",
                        scalar(
                                "SELECT count(*)::text FROM information_schema.columns WHERE table_schema='public' AND table_name='"
                                        + table
                                        + "' AND coalesce(col_description(('public.'||table_name)::regclass,ordinal_position),'')=''"));
                assertTrue(
                        Integer.parseInt(
                                        scalar(
                                                "SELECT count(*)::text FROM pg_indexes WHERE schemaname='public' AND tablename='"
                                                        + table
                                                        + "'"))
                                >= 3);
                assertEquals("0", scalar("SELECT count(*)::text FROM " + table));
            }
        } finally {
            execute("DELETE FROM p_share WHERE id='legacy-feedback-share'");
        }
    }

    @Test
    void invitationUpgradePreservesOrdinaryChallengesAndAddsDocumentedIndependentTable()
            throws Exception {
        execute(
                "INSERT INTO p_review_challenge(id,project_id,version_id,share_id,revision_id,config_version,share_generation,cookie_hash,email,display_name,code_hash,delivered,attempts,consumed,create_time,expires_at) VALUES ('legacy-invite-challenge','p','v','s','r',0,'generation','cookie','retained@example.invalid','Retained','hash',false,0,false,1,2)");
        try {
            execute("DROP TABLE p_review_invitation");
            execute("ALTER TABLE p_review_challenge DROP COLUMN invitation_id");
            synchronize(PrototypeReviewInvitationEntity.class);
            synchronize(PrototypeReviewChallengeEntity.class);
            synchronize(PrototypeReviewInvitationEntity.class);
            assertEquals(
                    "retained@example.invalid|true",
                    scalar(
                            "SELECT email||'|'||(invitation_id IS NULL)::text FROM p_review_challenge WHERE id='legacy-invite-challenge'"));
            assertEquals(
                    "YES",
                    scalar(
                            "SELECT is_nullable FROM information_schema.columns WHERE table_schema='public' AND table_name='p_review_challenge' AND column_name='invitation_id'"));
            assertFalse(
                    scalar("SELECT obj_description('p_review_invitation'::regclass)").isBlank());
            assertFalse(
                    scalar(
                                    "SELECT col_description('p_review_invitation'::regclass,ordinal_position) FROM information_schema.columns WHERE table_name='p_review_invitation' AND column_name='token_hash'")
                            .isBlank());
            assertEquals(
                    "1",
                    scalar(
                            "SELECT count(*)::text FROM pg_indexes WHERE tablename='p_review_invitation' AND indexname='idx_review_invitation_token' AND indexdef LIKE '%UNIQUE%'"));
        } finally {
            execute("DELETE FROM p_review_challenge WHERE id='legacy-invite-challenge'");
        }
    }

    @Test
    void unverifiedUpgradeAddsIndependentTableAndSessionLevelWithoutRelaxingLegacyEmail()
            throws Exception {
        execute(
                "INSERT INTO p_review_guest(id,project_id,email,display_name,create_time,modify_time) VALUES ('legacy-review-upgrade','legacy-project','retained@example.invalid','Retained',1,1)");
        execute(
                "INSERT INTO p_review_session(id,project_id,version_id,share_id,revision_id,config_version,share_generation,guest_id,create_time,expires_at) VALUES ('legacy-session-upgrade','legacy-project','legacy-version','legacy-share','legacy-revision',0,'generation','legacy-review-upgrade',1,2)");
        try {
            execute("DROP TABLE p_review_unverified_guest");
            execute("ALTER TABLE p_review_session DROP COLUMN verification_level");
            execute("ALTER TABLE p_share DROP COLUMN review_allow_unverified");
            synchronize(PrototypeReviewUnverifiedGuestEntity.class);
            synchronize(PrototypeReviewSessionEntity.class);
            synchronize(PrototypeShareEntity.class);
            synchronize(PrototypeReviewSessionEntity.class);
            assertEquals(
                    "NO",
                    scalar(
                            "SELECT is_nullable FROM information_schema.columns WHERE table_schema='public' AND table_name='p_review_guest' AND column_name='email'"));
            assertEquals(
                    "retained@example.invalid|Retained",
                    scalar(
                            "SELECT email||'|'||display_name FROM p_review_guest WHERE id='legacy-review-upgrade'"));
            assertEquals(
                    "legacy-review-upgrade|email",
                    scalar(
                            "SELECT guest_id||'|'||coalesce(verification_level,'email') FROM p_review_session WHERE id='legacy-session-upgrade'"));
            assertEquals(
                    "YES",
                    scalar(
                            "SELECT is_nullable FROM information_schema.columns WHERE table_schema='public' AND table_name='p_share' AND column_name='review_allow_unverified'"));
            execute(
                    "INSERT INTO p_review_unverified_guest(id,project_id,display_name,enabled,config_version,create_time,modify_time,expires_at) VALUES ('new-independent-guest','legacy-project','Unverified',true,0,1,1,2)");
            assertEquals(
                    "0",
                    scalar(
                            "SELECT count(*)::text FROM information_schema.columns WHERE table_schema='public' AND table_name='p_review_unverified_guest' AND column_name='email'"));
        } finally {
            execute("DELETE FROM p_review_unverified_guest WHERE id='new-independent-guest'");
            execute("DELETE FROM p_review_session WHERE id='legacy-session-upgrade'");
            execute("DELETE FROM p_review_guest WHERE id='legacy-review-upgrade'");
        }
    }

    @Test
    void repeatedInitializationPreservesCredentialsCustomMenusDisabledRolesAndRevokedGrants()
            throws Exception {
        String user = scalar("SELECT row_to_json(u)::text FROM s_user u WHERE username='admin'");
        String role = scalar("SELECT properties FROM s_dimension WHERE id='MEMBER'");
        String revoked =
                scalar(
                        "SELECT row_to_json(s)::text FROM s_autz_setting_info s WHERE"
                                + " dimension_type='role' AND dimension_target='MEMBER' AND"
                                + " permission='prototype-hub-share'");
        String menu = scalar("SELECT name FROM s_menu WHERE id='system-basis'");
        execute("UPDATE s_menu SET name='用户定制菜单' WHERE id='system-basis'");
        execute(
                "UPDATE s_dimension SET"
                        + " properties='{\"state\":\"disabled\",\"groupId\":\"default\",\"custom\":true}'"
                        + " WHERE id='MEMBER'");
        execute(
                "DELETE FROM s_autz_setting_info WHERE dimension_type='role' AND"
                        + " dimension_target='MEMBER' AND permission='prototype-hub-share'");
        Set<String> grants =
                strings(
                        "SELECT row_to_json(s)::text FROM s_autz_setting_info s WHERE"
                                + " dimension_type='role' AND dimension_target='MEMBER'");
        Set<String> menuRows = strings("SELECT row_to_json(m)::text FROM s_menu m");
        try {
            bootstrap.initialize().block(TIMEOUT);
            administrator.run(new DefaultApplicationArguments());
            menus.run(new DefaultApplicationArguments());
            bootstrap.initialize().block(TIMEOUT);
            assertEquals(
                    user,
                    scalar("SELECT row_to_json(u)::text FROM s_user u WHERE username='admin'"));
            assertEquals("用户定制菜单", scalar("SELECT name FROM s_menu WHERE id='system-basis'"));
            assertEquals(
                    "disabled",
                    scalar(
                            "SELECT properties::jsonb->>'state' FROM s_dimension WHERE"
                                    + " id='MEMBER'"));
            assertEquals(
                    grants,
                    strings(
                            "SELECT row_to_json(s)::text FROM s_autz_setting_info s WHERE"
                                    + " dimension_type='role' AND dimension_target='MEMBER'"));
            assertEquals(
                    "0",
                    scalar(
                            "SELECT count(*)::text FROM s_autz_setting_info WHERE"
                                    + " dimension_target='MEMBER' AND"
                                    + " permission='prototype-hub-share'"));
            assertEquals(menuRows, strings("SELECT row_to_json(m)::text FROM s_menu m"));
            assertEquals(
                    "0",
                    scalar(
                            "SELECT count(*)::text FROM s_autz_setting_info WHERE"
                                    + " dimension_target='MEMBER' AND permission IN"
                                    + " ('menu','permission','dictionary','dimension')"));
            assertEquals(
                    "1",
                    scalar(
                            "SELECT count(*)::text FROM s_autz_setting_info WHERE"
                                    + " dimension_target='ADMIN' AND permission='menu' AND state=1 AND"
                                    + " actions::jsonb ? 'save'"));
        } finally {
            try (var connection = connection();
                    var restoreRole =
                            connection.prepareStatement(
                                    "UPDATE s_dimension SET properties=? WHERE id='MEMBER'");
                    var restoreMenu =
                            connection.prepareStatement(
                                    "UPDATE s_menu SET name=? WHERE id='system-basis'");
                    var restoreGrant =
                            connection.prepareStatement(
                                    "INSERT INTO s_autz_setting_info SELECT * FROM"
                                            + " json_populate_record(NULL::s_autz_setting_info,"
                                            + " ?::json)")) {
                restoreRole.setString(1, role);
                restoreRole.executeUpdate();
                restoreMenu.setString(1, menu);
                restoreMenu.executeUpdate();
                restoreGrant.setString(1, revoked);
                restoreGrant.executeUpdate();
            }
        }
    }

    private void assertPartialMenuIndex() throws Exception {
        String definition =
                scalar(
                        "SELECT indexdef FROM pg_indexes WHERE schemaname='public' AND"
                                + " indexname='proto_menu_code_idx'");
        assertTrue(definition.contains("UNIQUE"), definition);
        assertTrue(definition.contains("WHERE"), definition);
        assertTrue(definition.contains("IS NOT NULL"), definition);
    }

    private void assertMenuCodes(String prefix) throws Exception {
        try {
            execute(
                    "INSERT INTO s_menu(id,name,enabled,code) VALUES ('"
                            + prefix
                            + "blank1','空一',true,''),('"
                            + prefix
                            + "blank2','空二',true,''),('"
                            + prefix
                            + "null1','空三',true,NULL),('"
                            + prefix
                            + "null2','空四',true,NULL),('"
                            + prefix
                            + "code','唯一',true,'"
                            + prefix
                            + "unique')");
            assertEquals(
                    "iot|unsupported",
                    scalar(
                            "SELECT owner||'|'||access_support FROM s_menu WHERE id='"
                                    + prefix
                                    + "code'"));
            SQLException conflict =
                    assertThrows(
                            SQLException.class,
                            () ->
                                    execute(
                                            "INSERT INTO s_menu(id,name,enabled,code) VALUES ('"
                                                    + prefix
                                                    + "conflict','冲突',true,'"
                                                    + prefix
                                                    + "unique')"));
            assertEquals("23505", conflict.getSQLState());
        } finally {
            execute("DELETE FROM s_menu WHERE id LIKE '" + prefix + "%'");
        }
    }

    private void synchronize(Class<?> type) {
        AutoDDLProcessor existing = registrations.orderedStream().findFirst().orElseThrow();
        var schema = existing.getOperator().getMetadata().getSchema("public").orElseThrow();
        String tableName = type.getAnnotation(Table.class).name();
        var original = schema.getTable(tableName, false);
        try {
            // 只刷新本次测试的物理表，避免覆盖其他运行中仓库的实体事件映射。
            schema.removeTableOrView(tableName);
            schema.getTableReactive(tableName, true).block(TIMEOUT);
            var processor = new AutoDDLProcessor();
            processor.setEntities(Set.of(new EntityInfo(type, type, String.class, true, false)));
            processor.setOperator(existing.getOperator());
            processor.setProperties(properties);
            processor.setResolver(resolver);
            processor.setEntityFactory(existing.getEntityFactory());
            processor.setEventPublisher(existing.getEventPublisher());
            processor.setReactive(true);
            processor.afterPropertiesSet();
        } finally {
            // 物理 DDL 保持生效，运行中的仓库继续使用原有实体映射。
            schema.removeTableOrView(tableName);
            original.ifPresent(schema::addTable);
        }
    }

    private Connection connection() throws SQLException {
        return DriverManager.getConnection(
                DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
    }

    private void execute(String statement) throws SQLException {
        try (var connection = connection();
                var sql = connection.createStatement()) {
            sql.execute(statement);
        }
    }

    private String scalar(String statement) throws SQLException {
        try (var connection = connection();
                var sql = connection.createStatement();
                var rows = sql.executeQuery(statement)) {
            assertTrue(rows.next(), statement);
            String result = rows.getString(1);
            assertFalse(rows.next(), statement);
            return result;
        }
    }

    private Set<String> strings(String statement) throws SQLException {
        try (var connection = connection();
                var sql = connection.createStatement();
                var rows = sql.executeQuery(statement)) {
            Set<String> result = new HashSet<>();
            while (rows.next()) result.add(rows.getString(1));
            return result;
        }
    }

    @Getter
    @Setter
    @Table(
            name = "easyorm_addition_fixture",
            indexes = {
                @Index(name = "addition_existing_idx", columnList = "future_value"),
                @Index(name = "addition_future_idx", columnList = "future_value")
            })
    @Schema(description = "安全增量测试表")
    public static class AdditionFixture extends GenericEntity<String> {
        @Column(length = 32)
        @Schema(description = "映射缩短不修改已有列")
        private String title;

        @Column(name = "legacy_number", length = 64)
        @Schema(description = "映射类型变化不转换旧数据")
        private String legacyNumber;

        @Column(name = "future_value", length = 128)
        @Schema(description = "自动添加的可空字段")
        private String futureValue;
    }
}
