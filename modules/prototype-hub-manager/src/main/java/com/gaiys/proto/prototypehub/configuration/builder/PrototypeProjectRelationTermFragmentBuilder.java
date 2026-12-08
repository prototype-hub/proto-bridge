package com.gaiys.proto.prototypehub.configuration.builder;

import com.gaiys.proto.prototypehub.entity.PrototypeProjectFavoriteEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeProjectTagEntity;
import java.util.Arrays;
import java.util.List;
import javax.persistence.Table;
import org.hswebframework.ezorm.core.param.Term;
import org.hswebframework.ezorm.rdb.metadata.RDBColumnMetadata;
import org.hswebframework.ezorm.rdb.operator.builder.fragments.PrepareSqlFragments;
import org.hswebframework.ezorm.rdb.operator.builder.fragments.SqlFragments;
import org.hswebframework.ezorm.rdb.operator.builder.fragments.term.AbstractTermFragmentBuilder;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;

/** 项目标签/本人收藏的相关 EXISTS 条件，作为官方列级 Term 扩展注册一次。 服务只传已校验的内部条件；本类不接受外部 SQL、不读取身份或缓存数据，全部值由 jOOQ 绑定。 */
public final class PrototypeProjectRelationTermFragmentBuilder extends AbstractTermFragmentBuilder {
    public static final PrototypeProjectRelationTermFragmentBuilder TAG =
            new PrototypeProjectRelationTermFragmentBuilder(
                    "prototype-project-tag", PrototypeProjectTagEntity.class);
    public static final PrototypeProjectRelationTermFragmentBuilder FAVORITE =
            new PrototypeProjectRelationTermFragmentBuilder(
                    "prototype-project-favorite", PrototypeProjectFavoriteEntity.class);
    private final String table;
    private final boolean favorite;

    private PrototypeProjectRelationTermFragmentBuilder(String type, Class<?> entity) {
        super(type, type);
        table = entity.getAnnotation(Table.class).name();
        favorite = entity == PrototypeProjectFavoriteEntity.class;
    }

    public static Term tag(Term input) {
        var values = input.getValue() instanceof List<?> list ? list : List.of(input.getValue());
        return Term.of(
                "id",
                TAG.getTermType(),
                new Filter(values, null, List.of("not", "nin").contains(input.getTermType())));
    }

    public static Term favorite(String actor, boolean value) {
        return Term.of("id", FAVORITE.getTermType(), new Filter(List.of(), actor, !value));
    }

    private record Filter(List<?> values, String actor, boolean negate) {}

    /** 框架在查询/计数时同步构造谓词；元数据拥有列名及方言，不执行数据库操作。 */
    @Override
    public SqlFragments createFragments(
            String columnFullName, RDBColumnMetadata column, Term term) {
        var dialect =
                switch (column.getDialect().getId()) {
                    case "PostgreSQL" -> SQLDialect.POSTGRES;
                    case "h2database" -> SQLDialect.H2;
                    default ->
                            throw new UnsupportedOperationException(
                                    "Unsupported project relation dialect: "
                                            + column.getDialect().getId());
                };
        var context = DSL.using(dialect);
        var identifier =
                Arrays.stream(columnFullName.split("\\."))
                        .map(part -> parsePlainName(part, column.getDialect()))
                        .toArray(String[]::new);
        var filter = (Filter) term.getValue();
        var relation =
                DSL.table(DSL.name(column.getOwner().getSchema().getName(), table))
                        .as("project_relation");
        var condition =
                DSL.field(DSL.name("project_relation", "project_id"), String.class)
                        .eq(DSL.field(DSL.name(identifier), String.class));
        if (favorite)
            condition =
                    condition
                            .and(
                                    DSL.field(DSL.name("project_relation", "user_id"), String.class)
                                            .eq(filter.actor()))
                            .and(
                                    DSL.field(
                                                    DSL.name("project_relation", "favorite"),
                                                    Boolean.class)
                                            .eq(true));
        else
            condition =
                    condition.and(
                            DSL.field(DSL.name("project_relation", "tag_name"), String.class)
                                    .in(filter.values().stream().map(String.class::cast).toList()));
        var query = context.selectOne().from(relation).where(condition);
        var predicate = filter.negate() ? DSL.notExists(query) : DSL.exists(query);
        return PrepareSqlFragments.of(
                List.of(context.render(predicate)), context.extractBindValues(predicate));
    }
}
