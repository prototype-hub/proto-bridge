package com.gaiys.proto.prototypehub.service.query;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gaiys.proto.prototypehub.configuration.builder.PrototypeProjectRelationTermFragmentBuilder;
import com.gaiys.proto.prototypehub.exception.PrototypeHubException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.hswebframework.ezorm.core.param.Term;
import org.hswebframework.ezorm.rdb.metadata.RDBColumnMetadata;
import org.hswebframework.ezorm.rdb.metadata.RDBDatabaseMetadata;
import org.hswebframework.ezorm.rdb.metadata.RDBSchemaMetadata;
import org.hswebframework.ezorm.rdb.metadata.RDBTableMetadata;
import org.hswebframework.ezorm.rdb.metadata.dialect.Dialect;
import org.hswebframework.ezorm.rdb.operator.builder.fragments.query.QueryTermsFragmentBuilder;
import org.hswebframework.ezorm.rdb.operator.dml.query.QueryOperatorParameter;
import org.hswebframework.web.api.crud.entity.QueryParamEntity;
import org.junit.jupiter.api.Test;

class PrototypeQueryTermsTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void sharedCasesMatchExactIdsAndEmitTheSameScopedParameterizedSql() throws Exception {
        Map<String, Object> fixture =
                json.readValue(
                        getClass().getResourceAsStream("/prototype-query-ast-fixture.json"),
                        new TypeReference<>() {});
        Map<String, PrototypeQueryTerms.Field> fields = fields(fixture);
        List<Map<String, Object>> rows = (List<Map<String, Object>>) fixture.get("rows");
        var emitted = new ArrayList<Map<String, Object>>();
        for (var test : (List<Map<String, Object>>) fixture.get("cases")) {
            var query = (Map<String, Object>) test.get("query");
            List<Term> terms = json.convertValue(query.get("terms"), new TypeReference<>() {});
            var normalized = PrototypeQueryTerms.normalize(terms, fields);
            var authorized =
                    test.get("authorizedIds") instanceof List<?> ids
                            ? ids
                            : rows.stream().map(row -> row.get("id")).toList();
            assertEquals(
                    test.get("expectedIds"),
                    rows.stream()
                            .filter(row -> authorized.contains(row.get("id")))
                            .filter(row -> PrototypeQueryTerms.matches(normalized, row::get))
                            .map(row -> row.get("id"))
                            .toList(),
                    test.get("id").toString());
            var parameter = QueryParamEntity.newQuery().in("id", authorized).getParam();
            PrototypeQueryTerms.apply(parameter, terms, fields);
            var operator = new QueryOperatorParameter();
            operator.setFromAlias("probe");
            operator.setWhere(parameter.getTerms());
            var fragment = QueryTermsFragmentBuilder.of(table()).createFragments(operator);
            var result = new LinkedHashMap<String, Object>();
            result.put("id", test.get("id"));
            String sql = String.join(" ", fragment.getSql());
            result.put("sql", sql);
            String id = test.get("id").toString();
            if (id.startsWith("isnull")) assertTrue(sql.toLowerCase().contains("is null"), id);
            if (id.startsWith("notnull")
                    || Set.of(
                                    "negative-comparison-does-not-match-null",
                                    "nlike-does-not-match-null",
                                    "nin-null-excluded",
                                    "not-empty-string-null-excluded")
                            .contains(id))
                assertTrue(sql.toLowerCase().contains("is not null"), id);
            result.put("parameters", fragment.getParameters());
            result.put("expectedIds", test.get("expectedIds"));
            emitted.add(result);
        }
        // 留下可重复的真实 EasyORM SQL，集成脚本可将相同预期逐条交给 PostgreSQL 执行。
        Files.createDirectories(Path.of("target"));
        json.writerWithDefaultPrettyPrinter()
                .writeValue(
                        Path.of("target/grouped-query-sql-fixtures.json").toFile(),
                        Map.of("rows", rows, "cases", emitted));
        for (var test : (List<Map<String, Object>>) fixture.get("invalidCases")) {
            var query = (Map<String, Object>) test.get("query");
            List<Term> terms = json.convertValue(query.get("terms"), new TypeReference<>() {});
            var error =
                    assertThrows(
                            PrototypeHubException.class,
                            () -> PrototypeQueryTerms.normalize(terms, fields),
                            test.get("id").toString());
            assertEquals(400, error.getStatus());
        }
    }

    @Test
    void mappingPreservesWholeGroupAndDoesNotMutateCallerOrFixedScope() {
        var first = Term.of("name", "like", "%a%");
        var second = Term.of("name", "eq", "other");
        second.setType(Term.Type.or);
        var source = List.of(first, second);
        var query = QueryParamEntity.newQuery().is("projectId", "authorized").getParam();
        PrototypeQueryTerms.apply(
                query, source, Map.of("name", PrototypeQueryTerms.text("versionName")));
        assertEquals(2, query.getTerms().size());
        assertEquals("projectId", query.getTerms().getFirst().getColumn());
        assertEquals(Term.Type.and, query.getTerms().get(1).getType());
        assertEquals("versionName", query.getTerms().get(1).getTerms().getFirst().getColumn());
        assertEquals(Term.Type.or, query.getTerms().get(1).getTerms().get(1).getType());
        assertEquals("name", first.getColumn());
    }

    @Test
    void rejectsRawEmptyGroupDepthNodeFloodOptionsAndMixedLeaves() {
        var fields = Map.of("name", PrototypeQueryTerms.text("name"));
        var empty = new Term();
        for (int i = 0; i < 8; i++) empty = PrototypeQueryTerms.group(List.of(empty));
        var deep = empty;
        assertThrows(
                PrototypeHubException.class,
                () -> PrototypeQueryTerms.normalize(List.of(deep), fields));
        assertThrows(
                PrototypeHubException.class,
                () ->
                        PrototypeQueryTerms.normalize(
                                java.util.stream.IntStream.range(0, 129)
                                        .mapToObj(i -> new Term())
                                        .toList(),
                                fields));
        var mixed = Term.of("name", "eq", "x");
        mixed.setTerms(List.of(Term.of("name", "eq", "y")));
        assertThrows(
                PrototypeHubException.class,
                () -> PrototypeQueryTerms.normalize(List.of(mixed), fields));
        var option = Term.of("name", "eq", "x", "not");
        assertThrows(
                PrototypeHubException.class,
                () -> PrototypeQueryTerms.normalize(List.of(option), fields));
        var integer =
                Map.of("number", PrototypeQueryTerms.integer("issueNumber", 1, Integer.MAX_VALUE));
        for (Object bad : List.of("2", 1.5, -1, List.of(3, 2))) {
            String op = bad instanceof List<?> ? "btw" : "eq";
            assertThrows(
                    PrototypeHubException.class,
                    () ->
                            PrototypeQueryTerms.normalize(
                                    List.of(Term.of("number", op, bad)), integer));
        }
    }

    @Test
    void rejectsIncompleteLikePatternsNullOperandsAndOversizedTextBeforeSqlOrLocalEvaluation() {
        var fields = Map.of("name", PrototypeQueryTerms.text("name", 100));
        for (var term :
                List.of(
                        Term.of("name", "isnull", "ignored"),
                        Term.of("name", "like", "bad\\"),
                        Term.of("name", "nlike", "bad\\"),
                        Term.of("name", "eq", "x".repeat(101)),
                        Term.of("name", "like", "%" + "x".repeat(101) + "%"),
                        Term.of("name", "eq", "a\u0000b"))) {
            assertEquals(
                    400,
                    assertThrows(
                                    PrototypeHubException.class,
                                    () -> PrototypeQueryTerms.normalize(List.of(term), fields))
                            .getStatus());
        }
        assertEquals(
                1,
                PrototypeQueryTerms.normalize(
                                List.of(Term.of("name", "like", "%" + "x".repeat(100) + "%")),
                                fields)
                        .size());
        assertEquals(
                1,
                PrototypeQueryTerms.normalize(List.of(Term.of("name", "like", "valid\\\\")), fields)
                        .size());
    }

    @Test
    void relationTermsKeepUnrelatedOrRowsAndFavoriteFalseAsNotExists() throws Exception {
        var fields =
                Map.of(
                        "name", PrototypeQueryTerms.text("name", 128),
                        "tag",
                                PrototypeQueryTerms.membership(
                                        32, PrototypeProjectRelationTermFragmentBuilder::tag),
                        "favoriteOnly",
                                PrototypeQueryTerms.bool(
                                        term ->
                                                PrototypeQueryTerms.booleanChoice(
                                                        term,
                                                        PrototypeProjectRelationTermFragmentBuilder
                                                                .favorite("actor", true),
                                                        PrototypeProjectRelationTermFragmentBuilder
                                                                .favorite("actor", false))));
        var cases = new ArrayList<Map<String, Object>>();
        relationCase(
                cases,
                fields,
                "tag-or-name-with-no-tag",
                List.of(Term.of("tag", "eq", "red"), or(Term.of("name", "eq", "gamma"))),
                List.of("a", "c", "d"));
        relationCase(
                cases,
                fields,
                "tag-not-membership",
                List.of(Term.of("tag", "not", "red")),
                List.of("b", "d", "e"));
        relationCase(
                cases,
                fields,
                "tag-in-does-not-multiply",
                List.of(Term.of("tag", "in", List.of("red", "blue"))),
                List.of("a", "c"));
        relationCase(
                cases,
                fields,
                "tag-nin",
                List.of(Term.of("tag", "nin", List.of("red", "blue"))),
                List.of("b", "d", "e"));
        relationCase(
                cases,
                fields,
                "favorite-true",
                List.of(Term.of("favoriteOnly", "eq", true)),
                List.of("a", "e"));
        relationCase(
                cases,
                fields,
                "favorite-false-includes-unbound",
                List.of(Term.of("favoriteOnly", "eq", false)),
                List.of("b", "c", "d"));
        relationCase(
                cases,
                fields,
                "favorite-not-true",
                List.of(Term.of("favoriteOnly", "not", true)),
                List.of("b", "c", "d"));
        relationCase(
                cases,
                fields,
                "favorite-both-domain",
                List.of(Term.of("favoriteOnly", "in", List.of(true, false))),
                List.of("a", "b", "c", "d", "e"));
        relationCase(
                cases,
                fields,
                "favorite-neither-domain",
                List.of(Term.of("favoriteOnly", "nin", List.of(true, false))),
                List.of());
        relationCase(
                cases,
                fields,
                "favorite-or-name-with-no-binding",
                List.of(Term.of("favoriteOnly", "eq", true), or(Term.of("name", "eq", "beta"))),
                List.of("a", "b", "e"));
        json.writerWithDefaultPrettyPrinter()
                .writeValue(
                        Path.of("target/grouped-relation-sql-fixtures.json").toFile(),
                        Map.of("cases", cases));
    }

    private void relationCase(
            List<Map<String, Object>> cases,
            Map<String, PrototypeQueryTerms.Field> fields,
            String name,
            List<Term> terms,
            List<String> expectedIds) {
        var table = table();
        var database = new RDBDatabaseMetadata(Dialect.POSTGRES);
        var schema = new RDBSchemaMetadata("pg_temp");
        database.addSchema(schema);
        table.setSchema(schema);
        table.getColumn("id")
                .orElseThrow()
                .addFeature(PrototypeProjectRelationTermFragmentBuilder.TAG);
        table.getColumn("id")
                .orElseThrow()
                .addFeature(PrototypeProjectRelationTermFragmentBuilder.FAVORITE);
        var operator = new QueryOperatorParameter();
        operator.setFromAlias("probe");
        operator.setWhere(PrototypeQueryTerms.normalize(terms, fields));
        var fragment = QueryTermsFragmentBuilder.of(table).createFragments(operator);
        String sql = String.join(" ", fragment.getSql());
        assertTrue(sql.toLowerCase().contains("exists"), name);
        assertFalse(sql.toLowerCase().contains("inner join"), name);
        if (name.equals("tag-not-membership") || name.equals("favorite-false-includes-unbound"))
            assertTrue(sql.toLowerCase().contains("not exists"), name);
        cases.add(
                Map.of(
                        "id",
                        name,
                        "sql",
                        sql,
                        "parameters",
                        fragment.getParameters(),
                        "expectedIds",
                        expectedIds));
    }

    private static Term or(Term term) {
        term.setType(Term.Type.or);
        return term;
    }

    private Map<String, PrototypeQueryTerms.Field> fields(Map<String, Object> fixture) {
        var result = new LinkedHashMap<String, PrototypeQueryTerms.Field>();
        ((Map<String, Map<String, Object>>) fixture.get("fields"))
                .forEach(
                        (name, field) ->
                                result.put(
                                        name,
                                        new PrototypeQueryTerms.Field(
                                                "text".equals(field.get("type"))
                                                        ? PrototypeQueryTerms.Kind.TEXT
                                                        : PrototypeQueryTerms.Kind.ENUM,
                                                Set.copyOf((List<String>) field.get("operators")),
                                                Set.copyOf(
                                                        (List<String>)
                                                                field.getOrDefault(
                                                                        "values", List.of())),
                                                Long.MIN_VALUE,
                                                Long.MAX_VALUE,
                                                256,
                                                Function.identity())));
        return result;
    }

    private RDBTableMetadata table() {
        var database = new RDBDatabaseMetadata(Dialect.POSTGRES);
        var schema = new RDBSchemaMetadata("public");
        database.addSchema(schema);
        var table = new RDBTableMetadata("probe");
        table.setSchema(schema);
        for (String name : List.of("id", "name", "kind", "state", "note")) {
            var column = new RDBColumnMetadata();
            column.setName(name);
            column.setRealName(name);
            table.addColumn(column);
        }
        return table;
    }
}
