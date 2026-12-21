package cn.axuu.featuresearch.util;

import cn.axuu.featuresearch.exception.InvalidFeatureSearchException;
import cn.axuu.featuresearch.model.FeatureSearchNode;
import cn.axuu.featuresearch.model.FieldMetadata;
import cn.axuu.featuresearch.model.SqlBuildResult;
import cn.axuu.featuresearch.model.SqlBuildResult.BoundParam;
import org.apache.commons.lang3.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 无限递归高级搜索条件 SQL 编译器。
 * <p>
 * 特性：
 * <ul>
 *     <li>全参数化占位符（{@code ?}），杜绝 SQL 注入；</li>
 *     <li>字段名与别名严格通过白名单映射 + 正则校验；</li>
 *     <li>操作符与逻辑连接符严格白名单校验，并支持按字段级 {@code operators} 配置做服务端强校验；</li>
 *     <li>支持任意层级嵌套分组，内置最大递归深度、最大条件数与单 {@code IN} 元素个数上限防护；</li>
 *     <li>自动忽略空条件/空分组，绝不产生 {@code WHERE ()} 或悬空 {@code AND/OR}。</li>
 * </ul>
 */
public class FeatureSearchSqlBuilder {

    public static final String PARAM_PREFIX = "__axuu_ds_p";
    public static final int DEFAULT_MAX_DEPTH = 16;
    public static final int DEFAULT_MAX_CONDITIONS = 100;
    public static final int DEFAULT_MAX_IN_VALUES = 500;

    private static final Pattern SAFE_IDENTIFIER = Pattern.compile("^[a-zA-Z_][a-zA-Z0-9_]*$");

    private final int maxDepth;
    private final int maxConditions;
    private final int maxInValues;
    private final boolean strictFieldWhitelist;
    private final boolean strictFieldOperators;

    public FeatureSearchSqlBuilder() {
        this(DEFAULT_MAX_DEPTH, DEFAULT_MAX_CONDITIONS, DEFAULT_MAX_IN_VALUES, false, false);
    }

    public FeatureSearchSqlBuilder(int maxDepth, int maxConditions, boolean strictFieldWhitelist) {
        this(maxDepth, maxConditions, DEFAULT_MAX_IN_VALUES, strictFieldWhitelist, false);
    }

    public FeatureSearchSqlBuilder(int maxDepth,
                                   int maxConditions,
                                   int maxInValues,
                                   boolean strictFieldWhitelist,
                                   boolean strictFieldOperators) {
        this.maxDepth = maxDepth > 0 ? maxDepth : DEFAULT_MAX_DEPTH;
        this.maxConditions = maxConditions > 0 ? maxConditions : DEFAULT_MAX_CONDITIONS;
        this.maxInValues = maxInValues > 0 ? maxInValues : DEFAULT_MAX_IN_VALUES;
        this.strictFieldWhitelist = strictFieldWhitelist;
        this.strictFieldOperators = strictFieldOperators;
    }

    /**
     * 使用字段元数据映射（含字段级允许操作符）编译条件树。
     */
    public SqlBuildResult buildWithMetadata(List<FeatureSearchNode> nodes,
                                            String alias,
                                            Map<String, FieldMetadata> fieldMetadata,
                                            boolean enforceWhitelist,
                                            boolean enforceOperators) {
        if (nodes == null || nodes.isEmpty()) {
            return SqlBuildResult.empty();
        }
        String safeAlias = validateIdentifier(StringUtils.defaultIfBlank(alias, "axuu_ds"), "子查询别名");
        Map<String, FieldMetadata> metaMap = fieldMetadata == null ? Collections.emptyMap() : fieldMetadata;
        BuildContext ctx = new BuildContext(
                safeAlias,
                metaMap,
                enforceWhitelist || strictFieldWhitelist,
                enforceOperators || strictFieldOperators
        );
        String clause = buildGroup(nodes, 1, ctx);
        if (StringUtils.isBlank(clause)) {
            return SqlBuildResult.empty();
        }
        return new SqlBuildResult(clause, ctx.params);
    }

    /**
     * 编译递归条件树为 WHERE 子句与参数列表（简化列名映射重载）。
     */
    public SqlBuildResult build(List<FeatureSearchNode> nodes,
                                String alias,
                                Map<String, String> fieldMapping,
                                boolean enforceWhitelist) {
        Map<String, FieldMetadata> metaMap = toMetadataMap(fieldMapping);
        return buildWithMetadata(nodes, alias, metaMap, enforceWhitelist, false);
    }

    /**
     * 使用默认白名单策略编译条件树。
     */
    public SqlBuildResult build(List<FeatureSearchNode> nodes, String alias, Map<String, String> fieldMapping) {
        return build(nodes, alias, fieldMapping, strictFieldWhitelist);
    }

    /**
     * 将原始 SQL 包装为带高级搜索过滤条件的子查询。
     */
    public String wrapSql(String originSql, String alias, String whereClause) {
        String safeAlias = validateIdentifier(StringUtils.defaultIfBlank(alias, "axuu_ds"), "子查询别名");
        String trimmed = originSql == null ? "" : originSql.trim();
        while (trimmed.endsWith(";")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1).trim();
        }
        return "SELECT * FROM (" + trimmed + ") AS " + safeAlias + " WHERE " + whereClause;
    }

    private String buildGroup(List<FeatureSearchNode> nodes, int depth, BuildContext ctx) {
        if (depth > maxDepth) {
            throw new InvalidFeatureSearchException("高级搜索条件嵌套层级超过上限: " + maxDepth);
        }
        if (nodes == null || nodes.isEmpty()) {
            return "";
        }

        StringBuilder sb = new StringBuilder();
        String pendingConnector = null;
        int validCount = 0;

        for (FeatureSearchNode node : nodes) {
            if (node == null) {
                continue;
            }
            String fragment;
            if (node.getData() != null && !node.getData().isEmpty()) {
                fragment = buildGroup(node.getData(), depth + 1, ctx);
            } else {
                fragment = buildLeaf(node, ctx);
            }

            if (StringUtils.isNotBlank(fragment)) {
                if (validCount > 0) {
                    sb.append(' ').append(pendingConnector).append(' ');
                }
                sb.append('(').append(fragment).append(')');
                validCount++;
                pendingConnector = normalizeConnector(node.getAssociationCondition());
            }
        }
        return sb.toString();
    }

    private String buildLeaf(FeatureSearchNode node, BuildContext ctx) {
        String rawColumn = StringUtils.trimToNull(node.getColumn());
        String rawOperator = StringUtils.trimToNull(node.getOperator());
        if (rawColumn == null || rawOperator == null) {
            return "";
        }

        String op = normalizeOperator(rawOperator);
        ResolvedField resolved = resolveField(rawColumn, ctx);
        String colExpr = ctx.alias + "." + resolved.dbColumn;

        // 1. 空值判断（兼容 operator="IS" + inputValue1="NULL"/"NOT NULL"）
        if ("IS NULL".equals(op) || "IS NOT NULL".equals(op)) {
            checkFieldOperatorAllowed(rawColumn, op, resolved.metadata, ctx);
            ctx.incrementConditionCount(maxConditions);
            return colExpr + " " + op;
        }
        if ("IS".equals(op)) {
            String val = asTrimmedString(node.getInputValue1());
            if (val == null) {
                return "";
            }
            String normalizedVal = collapseSpaces(val).toUpperCase(Locale.ROOT);
            if ("NULL".equals(normalizedVal) || "NOT NULL".equals(normalizedVal)) {
                String effectiveOp = "IS " + normalizedVal;
                checkFieldOperatorAllowed(rawColumn, effectiveOp, resolved.metadata, ctx);
                ctx.incrementConditionCount(maxConditions);
                return colExpr + " " + effectiveOp;
            }
            throw new InvalidFeatureSearchException("IS 操作符仅支持 NULL 或 NOT NULL，当前值: " + val);
        }

        // 2. 区间判断 BETWEEN / NOT BETWEEN
        if ("BETWEEN".equals(op) || "NOT BETWEEN".equals(op)) {
            Object v1 = normalizeScalar(node.getInputValue1());
            Object v2 = normalizeScalar(node.getInputValue2());
            if (v1 == null && v2 == null) {
                return "";
            }
            if (v1 == null || v2 == null) {
                throw new InvalidFeatureSearchException(op + " 操作符必须同时提供 inputValue1 和 inputValue2");
            }
            checkFieldOperatorAllowed(rawColumn, op, resolved.metadata, ctx);
            ctx.incrementConditionCount(maxConditions);
            ctx.addParam(coerceValue(v1, resolved.metadata, false));
            ctx.addParam(coerceValue(v2, resolved.metadata, true));
            return colExpr + " " + op + " ? AND ?";
        }

        // 3. 集合判断 IN / NOT IN（并兼容 "=" + List -> IN、"!=" / "<>" + List -> NOT IN）
        if ("IN".equals(op) || "NOT IN".equals(op)
                || (node.getInputValue1() instanceof Collection<?> && ("=".equals(op) || "!=".equals(op) || "<>".equals(op)))) {
            List<Object> items = extractListValues(node.getInputValue1());
            if (items.isEmpty()) {
                return "";
            }
            if (items.size() > maxInValues) {
                throw new InvalidFeatureSearchException("IN / NOT IN 条件元素数量超过上限: " + maxInValues);
            }
            String effectiveOp = ("NOT IN".equals(op) || "!=".equals(op) || "<>".equals(op)) ? "NOT IN" : "IN";
            checkFieldOperatorAllowed(rawColumn, effectiveOp, resolved.metadata, ctx);
            ctx.incrementConditionCount(maxConditions);
            StringBuilder placeholders = new StringBuilder();
            for (int i = 0; i < items.size(); i++) {
                if (i > 0) {
                    placeholders.append(", ");
                }
                placeholders.append('?');
                ctx.addParam(coerceValue(items.get(i), resolved.metadata, false));
            }
            return colExpr + " " + effectiveOp + " (" + placeholders + ")";
        }

        // 4. 模糊匹配 LIKE / NOT LIKE / LEFT LIKE / RIGHT LIKE
        if ("LIKE".equals(op) || "NOT LIKE".equals(op) || "LEFT LIKE".equals(op) || "RIGHT LIKE".equals(op)) {
            String sqlOp = "NOT LIKE".equals(op) ? "NOT LIKE" : "LIKE";
            if (node.getInputValue1() instanceof Collection<?>) {
                List<String> items = extractStringList((Collection<?>) node.getInputValue1());
                if (items.isEmpty()) {
                    return "";
                }
                if (items.size() > maxInValues) {
                    throw new InvalidFeatureSearchException("多值 LIKE 条件元素数量超过上限: " + maxInValues);
                }
                checkFieldOperatorAllowed(rawColumn, op, resolved.metadata, ctx);
                ctx.incrementConditionCount(maxConditions);
                String joiner = "NOT LIKE".equals(op) ? " AND " : " OR ";
                StringBuilder likeGroup = new StringBuilder();
                for (int i = 0; i < items.size(); i++) {
                    if (i > 0) {
                        likeGroup.append(joiner);
                    }
                    likeGroup.append(colExpr).append(' ').append(sqlOp).append(" ?");
                    ctx.addParam(wrapLikePattern(op, items.get(i)));
                }
                return items.size() > 1 ? "(" + likeGroup + ")" : likeGroup.toString();
            }
            String val = asTrimmedString(node.getInputValue1());
            if (val == null) {
                return "";
            }
            checkFieldOperatorAllowed(rawColumn, op, resolved.metadata, ctx);
            ctx.incrementConditionCount(maxConditions);
            ctx.addParam(wrapLikePattern(op, val));
            return colExpr + " " + sqlOp + " ?";
        }

        // 5. 普通标量比较操作符
        if (isScalarComparisonOperator(op)) {
            Object val = normalizeScalar(node.getInputValue1());
            if (val == null) {
                return "";
            }
            checkFieldOperatorAllowed(rawColumn, op, resolved.metadata, ctx);
            ctx.incrementConditionCount(maxConditions);
            boolean endOfDay = "<=".equals(op);
            ctx.addParam(coerceValue(val, resolved.metadata, endOfDay));
            return colExpr + " " + op + " ?";
        }

        throw new InvalidFeatureSearchException("不支持的高级搜索操作符: " + rawOperator);
    }

    private ResolvedField resolveField(String rawColumn, BuildContext ctx) {
        FieldMetadata meta = null;
        if (!ctx.fieldMetadata.isEmpty()) {
            meta = ctx.fieldMetadata.get(rawColumn);
            if (meta == null) {
                meta = ctx.fieldMetadata.get(FieldUtil.humpToUnderline(rawColumn));
            }
            if (meta == null) {
                meta = ctx.fieldMetadata.get(FieldUtil.underlineToHump(rawColumn));
            }
        }
        if (meta != null) {
            String dbCol = validateIdentifier(meta.getDbColumn().trim(), "映射数据库字段");
            return new ResolvedField(dbCol, meta);
        }
        if (ctx.enforceWhitelist) {
            throw new InvalidFeatureSearchException("字段未在表单配置白名单中允许检索: " + rawColumn);
        }
        String converted = FieldUtil.humpToUnderline(rawColumn);
        return new ResolvedField(validateIdentifier(converted, "检索字段"), null);
    }

    private void checkFieldOperatorAllowed(String rawColumn,
                                           String effectiveOp,
                                           FieldMetadata metadata,
                                           BuildContext ctx) {
        if (!ctx.enforceOperators || metadata == null || !metadata.hasOperatorRestrictions()) {
            return;
        }
        Set<String> allowed = metadata.getAllowedOperators();
        if (allowed.contains(effectiveOp)) {
            return;
        }
        // 兼容 != 与 <> 等价
        if ("!=".equals(effectiveOp) && allowed.contains("<>")) {
            return;
        }
        if ("<>".equals(effectiveOp) && allowed.contains("!=")) {
            return;
        }
        throw new InvalidFeatureSearchException("字段 [" + rawColumn + "] 不允许使用操作符: " + effectiveOp);
    }

    private Map<String, FieldMetadata> toMetadataMap(Map<String, String> fieldMapping) {
        if (fieldMapping == null || fieldMapping.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, FieldMetadata> map = new LinkedHashMap<>(fieldMapping.size());
        fieldMapping.forEach((k, v) -> map.put(k, new FieldMetadata(v, Collections.emptySet())));
        return map;
    }

    private String validateIdentifier(String identifier, String label) {
        if (StringUtils.isBlank(identifier) || !SAFE_IDENTIFIER.matcher(identifier).matches()) {
            throw new InvalidFeatureSearchException("非法的" + label + ": " + identifier);
        }
        return identifier;
    }

    private String normalizeConnector(String raw) {
        if (StringUtils.isBlank(raw)) {
            return "AND";
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if ("AND".equals(normalized) || "OR".equals(normalized)) {
            return normalized;
        }
        throw new InvalidFeatureSearchException("非法的逻辑连接符（仅支持 AND / OR）: " + raw);
    }

    private String normalizeOperator(String raw) {
        return collapseSpaces(raw).toUpperCase(Locale.ROOT);
    }

    private String collapseSpaces(String str) {
        return str.trim().replaceAll("\\s+", " ");
    }

    private boolean isScalarComparisonOperator(String op) {
        return "=".equals(op)
                || "!=".equals(op)
                || "<>".equals(op)
                || ">".equals(op)
                || ">=".equals(op)
                || "<".equals(op)
                || "<=".equals(op);
    }

    private String wrapLikePattern(String op, String value) {
        if ("LEFT LIKE".equals(op)) {
            return "%" + value;
        }
        if ("RIGHT LIKE".equals(op)) {
            return value + "%";
        }
        return "%" + value + "%";
    }

    private Object coerceValue(Object raw, FieldMetadata metadata, boolean endOfDayIfDateOnly) {
        if (raw == null || metadata == null) {
            return raw;
        }
        // 支持入参传中文标签（option_label）时自动翻译为数据库值（option_value），直接传编码则原样透传
        Object effective = metadata.translateValue(raw);
        if (effective == null || StringUtils.isBlank(metadata.getDataType())) {
            return effective;
        }
        String type = metadata.getDataType().trim().toUpperCase(Locale.ROOT);
        String text = effective.toString().trim();
        try {
            switch (type) {
                case "NUMBER":
                case "DECIMAL":
                case "NUMERIC":
                    return effective instanceof BigDecimal ? (BigDecimal) effective : new BigDecimal(text);
                case "INT":
                case "INTEGER":
                    return effective instanceof Integer
                            ? effective
                            : Integer.valueOf(new BigDecimal(text).intValueExact());
                case "LONG":
                case "BIGINT":
                    return effective instanceof Long
                            ? effective
                            : Long.valueOf(new BigDecimal(text).longValueExact());
                case "DATETIME":
                case "TIMESTAMP":
                    return parseDateTime(effective, text, endOfDayIfDateOnly);
                case "DATE":
                    return effective instanceof LocalDate
                            ? (LocalDate) effective
                            : LocalDate.parse(text.substring(0, Math.min(text.length(), 10)));
                case "BOOLEAN":
                case "BOOL":
                    return effective instanceof Boolean ? effective : Boolean.valueOf(text);
                default:
                    return effective;
            }
        } catch (Exception e) {
            throw new InvalidFeatureSearchException("字段参数值 [" + text + "] 无法转换为目标类型 " + type, e);
        }
    }

    private LocalDateTime parseDateTime(Object raw, String text, boolean endOfDayIfDateOnly) {
        if (raw instanceof LocalDateTime) {
            return (LocalDateTime) raw;
        }
        if (text.length() == 10) {
            LocalDate date = LocalDate.parse(text);
            return endOfDayIfDateOnly ? date.atTime(LocalTime.of(23, 59, 59)) : date.atStartOfDay();
        }
        String normalized = text.replace(' ', 'T');
        if (normalized.length() == 16) {
            normalized = normalized + ":00";
        }
        return LocalDateTime.parse(normalized, DateTimeFormatter.ISO_LOCAL_DATE_TIME);
    }

    private Object normalizeScalar(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof String) {
            String text = ((String) raw).trim();
            return text.isEmpty() ? null : text;
        }
        if (raw instanceof Number || raw instanceof Boolean) {
            return raw;
        }
        String text = raw.toString().trim();
        return text.isEmpty() ? null : text;
    }

    private String asTrimmedString(Object raw) {
        if (raw == null) {
            return null;
        }
        String text = raw.toString().trim();
        return text.isEmpty() ? null : text;
    }

    private List<Object> extractListValues(Object raw) {
        if (raw == null) {
            return Collections.emptyList();
        }
        List<Object> result = new ArrayList<>();
        if (raw instanceof Collection<?>) {
            for (Object item : (Collection<?>) raw) {
                Object normalized = normalizeScalar(item);
                if (normalized != null) {
                    result.add(normalized);
                }
            }
            return result;
        }
        if (raw instanceof String) {
            for (String part : ((String) raw).split(",")) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) {
                    result.add(trimmed);
                }
            }
            return result;
        }
        Object scalar = normalizeScalar(raw);
        if (scalar != null) {
            result.add(scalar);
        }
        return result;
    }

    private List<String> extractStringList(Collection<?> rawList) {
        List<String> result = new ArrayList<>();
        for (Object item : rawList) {
            String str = asTrimmedString(item);
            if (str != null) {
                result.add(str);
            }
        }
        return result;
    }

    private static final class ResolvedField {

        private final String dbColumn;
        private final FieldMetadata metadata;

        private ResolvedField(String dbColumn, FieldMetadata metadata) {
            this.dbColumn = dbColumn;
            this.metadata = metadata;
        }

        String dbColumn() {
            return dbColumn;
        }

        FieldMetadata metadata() {
            return metadata;
        }
    }

    private static final class BuildContext {
        final String alias;
        final Map<String, FieldMetadata> fieldMetadata;
        final boolean enforceWhitelist;
        final boolean enforceOperators;
        final List<BoundParam> params = new ArrayList<>();
        int conditionCount = 0;

        BuildContext(String alias,
                     Map<String, FieldMetadata> fieldMetadata,
                     boolean enforceWhitelist,
                     boolean enforceOperators) {
            this.alias = alias;
            this.fieldMetadata = fieldMetadata;
            this.enforceWhitelist = enforceWhitelist;
            this.enforceOperators = enforceOperators;
        }

        void incrementConditionCount(int limit) {
            conditionCount++;
            if (conditionCount > limit) {
                throw new InvalidFeatureSearchException("高级搜索条件数量超过上限: " + limit);
            }
        }

        void addParam(Object value) {
            String name = PARAM_PREFIX + params.size();
            params.add(new BoundParam(name, value));
        }
    }
}
