package com.gaiys.proto.prototypehub.service.query;

import com.gaiys.proto.prototypehub.exception.PrototypeHubException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.hswebframework.ezorm.core.Conditional;
import org.hswebframework.ezorm.core.param.Term;
import org.hswebframework.web.api.crud.entity.QueryParamEntity;

/**
 * 查询入口共用的有界 Term 校验与字段映射；每次调用复制输入，不持有身份或查询状态。 服务仍拥有固定权限与范围；本类只将完整用户条件作为一个 AND 组追加，不替换查询。 完整授权
 * manifest 的本地过滤复用同一条件语义，不用于过滤数据库分页结果。
 */
public final class PrototypeQueryTerms {
    private PrototypeQueryTerms() {}

    public enum Kind {
        TEXT,
        ENUM,
        BOOLEAN,
        INTEGER,
        NUMBER
    }

    public record Field(
            Kind kind,
            Set<String> operators,
            Set<String> values,
            long min,
            long max,
            int maxLength,
            Function<Term, Term> mapper) {}

    private static final Set<String> TEXT =
            Set.of("like", "nlike", "eq", "not", "in", "nin", "isnull", "notnull");
    private static final Set<String> SELECT = Set.of("eq", "not", "in", "nin");
    private static final Set<String> NUMBER =
            Set.of("eq", "not", "gt", "gte", "lt", "lte", "btw", "nbtw", "isnull", "notnull");

    public static Field text(String column) {
        return text(column, 256);
    }

    public static Field text(String column, int maxLength) {
        return new Field(
                Kind.TEXT,
                TEXT,
                Set.of(),
                Long.MIN_VALUE,
                Long.MAX_VALUE,
                maxLength,
                t -> rename(t, column));
    }

    public static Field membership(int maxLength, Function<Term, Term> mapper) {
        return new Field(
                Kind.TEXT, SELECT, Set.of(), Long.MIN_VALUE, Long.MAX_VALUE, maxLength, mapper);
    }

    public static Field like(int maxLength, Function<Term, Term> mapper) {
        return new Field(
                Kind.TEXT,
                Set.of("like"),
                Set.of(),
                Long.MIN_VALUE,
                Long.MAX_VALUE,
                maxLength,
                mapper);
    }

    public static Field enumeration(String column, String... values) {
        return enumeration(t -> rename(t, column), values);
    }

    public static Field enumeration(Function<Term, Term> mapper, String... values) {
        return field(Kind.ENUM, SELECT, Set.of(values), mapper);
    }

    public static Field bool(Function<Term, Term> mapper) {
        return field(Kind.BOOLEAN, SELECT, Set.of(), mapper);
    }

    public static Field integer(String column, long min, long max) {
        return new Field(Kind.INTEGER, NUMBER, Set.of(), min, max, 0, t -> rename(t, column));
    }

    private static Field field(
            Kind kind, Set<String> operators, Set<String> values, Function<Term, Term> mapper) {
        return new Field(kind, operators, values, Long.MIN_VALUE, Long.MAX_VALUE, 256, mapper);
    }

    /** 校验原始树的节点/深度后剪空组；字段映射仅接收已校验副本。 */
    public static List<Term> normalize(List<Term> terms, Map<String, Field> fields) {
        return normalize(terms, fields, 1, new int[2]);
    }

    private static List<Term> normalize(
            List<Term> terms, Map<String, Field> fields, int depth, int[] count) {
        if (terms == null) return List.of();
        var result = new ArrayList<Term>();
        for (var term : terms) {
            if (term == null
                    || depth > 8
                    || ++count[0] > 128
                    || term.getType() == null
                    || (term.getOptions() != null && !term.getOptions().isEmpty())) throw invalid();
            boolean children = term.getTerms() != null && !term.getTerms().isEmpty();
            Term mapped;
            if (term.getColumn() == null) {
                if (term.getValue() != null || !"eq".equals(term.getTermType())) throw invalid();
                var nested = normalize(term.getTerms(), fields, depth + 1, count);
                if (nested.isEmpty()) continue;
                mapped = group(nested);
            } else {
                if (children || ++count[1] > 64) throw invalid();
                var field = fields.get(term.getColumn());
                if (field == null || !field.operators().contains(term.getTermType()))
                    throw invalid();
                validateValue(term, field);
                var copy =
                        Term.of(term.getColumn(), term.getTermType(), copyValue(term.getValue()));
                mapped = databaseSemantics(field.mapper().apply(copy));
            }
            mapped.setType(result.isEmpty() ? Term.Type.and : term.getType());
            result.add(mapped);
        }
        return result;
    }

    // EasyORM跳过null操作数，且负比较默认包含NULL；显式哨兵/非空guard维持SQL三值约定。
    private static Term databaseSemantics(Term term) {
        if (!term.getTerms().isEmpty()) {
            term.setTerms(
                    term.getTerms().stream().map(PrototypeQueryTerms::databaseSemantics).toList());
        } else if (Set.of("isnull", "notnull").contains(term.getTermType())) {
            term.setValue(1);
        } else if (Set.of("not", "nlike", "nin", "nbtw").contains(term.getTermType())) {
            var type = term.getType();
            term.setType(Term.Type.and);
            var guarded = group(List.of(Term.of(term.getColumn(), "notnull", 1), term));
            guarded.setType(type);
            return guarded;
        }
        return term;
    }

    private static void validateValue(Term term, Field field) {
        String operator = term.getTermType();
        Object value = term.getValue();
        if (Set.of("isnull", "notnull").contains(operator)) {
            if (value != null) throw invalid();
            return;
        }
        if (Set.of("in", "nin", "btw", "nbtw").contains(operator)) {
            if (!(value instanceof List<?> list) || list.isEmpty() || list.size() > 64)
                throw invalid();
            for (Object item : list) validateScalar(item, field);
            if (Set.of("btw", "nbtw").contains(operator)
                    && (list.size() != 2 || number(list.get(0)).compareTo(number(list.get(1))) > 0))
                throw invalid();
        } else {
            validateScalar(value, field, Set.of("like", "nlike").contains(operator) ? 2 : 0);
            if (Set.of("like", "nlike").contains(operator)) {
                String pattern = (String) value;
                int escapes = 0;
                for (int i = pattern.length() - 1; i >= 0 && pattern.charAt(i) == '\\'; i--)
                    escapes++;
                if (escapes % 2 != 0) throw invalid();
            }
        }
    }

    private static void validateScalar(Object value, Field field) {
        validateScalar(value, field, 0);
    }

    private static void validateScalar(Object value, Field field, int patternMargin) {
        boolean valid =
                switch (field.kind()) {
                    case TEXT ->
                            value instanceof String text
                                    && text.length() <= field.maxLength() + patternMargin
                                    && text.codePoints()
                                            .noneMatch(c -> c == 0 || c >= 0xd800 && c <= 0xdfff);
                    case ENUM -> value instanceof String text && field.values().contains(text);
                    case BOOLEAN -> value instanceof Boolean;
                    case INTEGER ->
                            value instanceof Number n
                                    && finite(n)
                                    && number(n).stripTrailingZeros().scale() <= 0
                                    && number(n).compareTo(BigDecimal.valueOf(field.min())) >= 0
                                    && number(n).compareTo(BigDecimal.valueOf(field.max())) <= 0;
                    case NUMBER -> value instanceof Number n && finite(n);
                };
        if (!valid) throw invalid();
    }

    private static boolean finite(Number n) {
        return !(n instanceof Double d && !Double.isFinite(d))
                && !(n instanceof Float f && !Float.isFinite(f));
    }

    private static BigDecimal number(Object value) {
        return new BigDecimal(value.toString());
    }

    private static Object copyValue(Object value) {
        return value instanceof List<?> list ? List.copyOf(list) : value;
    }

    public static QueryParamEntity apply(
            QueryParamEntity query, List<Term> terms, Map<String, Field> fields) {
        var normalized = normalize(terms, fields);
        if (!normalized.isEmpty()) query.getTerms().add(group(normalized));
        return query;
    }

    /** 将已校验映射的整组追加到官方 DSL；列由主表元数据或已选择的关联列别名解析。 */
    public static void append(Conditional<?> query, List<Term> terms) {
        if (!terms.isEmpty()) query.accept(group(terms));
    }

    public static Term group(List<Term> terms) {
        var group = new Term();
        group.setTerms(new ArrayList<>(terms));
        return group;
    }

    public static Term rename(Term term, String column) {
        return Term.of(column, term.getTermType(), term.getValue());
    }

    public static Term mapValues(Term term, String column, Function<Object, Object> mapper) {
        Object value = term.getValue();
        return Term.of(
                column,
                term.getTermType(),
                value instanceof List<?> list
                        ? list.stream().map(mapper).toList()
                        : mapper.apply(value));
    }

    public static Term alternatives(Term term, String... columns) {
        var children = new ArrayList<Term>();
        for (String column : columns) {
            var child = rename(term, column);
            child.setType(Term.Type.or);
            children.add(child);
        }
        return group(children);
    }

    /** 虚拟布尔字段仍在数据库执行；两个互斥谓词同时覆盖完整值域。 */
    public static Term booleanChoice(Term term, Term whenTrue, Term whenFalse) {
        boolean positive = compare(true, term);
        boolean negative = compare(false, term);
        if (positive != negative) return positive ? whenTrue : whenFalse;
        whenFalse.setType(positive ? Term.Type.or : Term.Type.and);
        return group(List.of(whenTrue, whenFalse));
    }

    public static Term enumPredicates(
            Term term, Function<String, Term> positive, Function<String, Term> negative) {
        boolean negated = Set.of("not", "nin").contains(term.getTermType());
        var values = term.getValue() instanceof List<?> list ? list : List.of(term.getValue());
        var children = new ArrayList<Term>();
        for (Object value : values) {
            var child = (negated ? negative : positive).apply((String) value);
            child.setType(negated ? Term.Type.and : Term.Type.or);
            children.add(child);
        }
        return group(children);
    }

    /** 仅用于完整、不可变且已授权的 manifest；同层 AND 优先，空组已由 normalize 剪除。 */
    public static boolean matches(List<Term> terms, Function<String, Object> value) {
        if (terms.isEmpty()) return true;
        boolean disjunction = false;
        boolean conjunction = true;
        for (int i = 0; i < terms.size(); i++) {
            var term = terms.get(i);
            boolean match =
                    term.getTerms().isEmpty()
                            ? compare(value.apply(term.getColumn()), term)
                            : matches(term.getTerms(), value);
            if (i > 0 && term.getType() == Term.Type.or) {
                disjunction |= conjunction;
                conjunction = match;
            } else conjunction &= match;
        }
        return disjunction || conjunction;
    }

    private static boolean compare(Object row, Term term) {
        String operator = term.getTermType();
        Object value = term.getValue();
        if ("isnull".equals(operator)) return row == null;
        if ("notnull".equals(operator)) return row != null;
        if (row == null) return false;
        return switch (operator) {
            case "eq" -> equal(row, value);
            case "not" -> !equal(row, value);
            case "in" -> ((Collection<?>) value).stream().anyMatch(item -> equal(row, item));
            case "nin" -> ((Collection<?>) value).stream().noneMatch(item -> equal(row, item));
            case "like" -> like((String) row, (String) value);
            case "nlike" -> !like((String) row, (String) value);
            case "gt" -> number(row).compareTo(number(value)) > 0;
            case "gte" -> number(row).compareTo(number(value)) >= 0;
            case "lt" -> number(row).compareTo(number(value)) < 0;
            case "lte" -> number(row).compareTo(number(value)) <= 0;
            case "btw", "nbtw" -> {
                var range = (List<?>) value;
                boolean inside =
                        number(row).compareTo(number(range.get(0))) >= 0
                                && number(row).compareTo(number(range.get(1))) <= 0;
                yield "btw".equals(operator) == inside;
            }
            default -> throw invalid();
        };
    }

    private static boolean equal(Object left, Object right) {
        return left instanceof Number && right instanceof Number
                ? number(left).compareTo(number(right)) == 0
                : left.equals(right);
    }

    // 动态规划避免用户提供多个通配符造成正则回溯；下划线按 Unicode 字符匹配。
    private static boolean like(String text, String pattern) {
        int[] characters = text.codePoints().toArray();
        int[] tokens = pattern.codePoints().toArray();
        boolean[] matched = new boolean[characters.length + 1];
        matched[0] = true;
        for (int i = 0; i < tokens.length; i++) {
            int token = tokens[i];
            boolean escaped = token == '\\';
            if (escaped) {
                if (++i == tokens.length) throw invalid();
                token = tokens[i];
            }
            if (!escaped && token == '%') {
                for (int j = 1; j < matched.length; j++) matched[j] |= matched[j - 1];
            } else {
                var next = new boolean[matched.length];
                for (int j = 1; j < next.length; j++)
                    next[j] =
                            matched[j - 1]
                                    && ((!escaped && token == '_') || token == characters[j - 1]);
                matched = next;
            }
        }
        return matched[characters.length];
    }

    private static PrototypeHubException invalid() {
        return PrototypeHubException.badRequest(
                "error.prototype-hub.query_invalid", "PROTOTYPE_HUB_QUERY_INVALID");
    }
}
