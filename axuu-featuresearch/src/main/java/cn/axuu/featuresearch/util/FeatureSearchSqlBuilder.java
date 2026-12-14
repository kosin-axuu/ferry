package cn.axuu.featuresearch.util;

import cn.axuu.featuresearch.exception.InvalidFeatureSearchException;
import cn.axuu.featuresearch.model.FeatureSearchNode;
import cn.axuu.featuresearch.model.SqlBuildResult;
import cn.axuu.featuresearch.model.SqlBuildResult.BoundParam;
import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 无限递归高级搜索条件 SQL 编译器。
 * <p>
 * 特性：
 * <ul>
 *     <li>全参数化占位符（{@code ?}），杜绝 SQL 注入；</li>
 *     <li>字段名与别名严格通过白名单映射 + 正则校验；</li>
 *     <li>操作符与逻辑连接符严格白名单校验；</li>
 *     <li>支持任意层级嵌套分组，内置最大递归深度与最大条件数防护；</li>
 *     <li>自动忽略空条件/空分组，绝不产生 {@code WHERE ()} 或悬空 {@code AND/OR}。</li>
 * </ul>
 */
public class FeatureSearchSqlBuilder {

    public static final String PARAM_PREFIX = "__axuu_ds_p";
    public static final int DEFAULT_MAX_DEPTH = 16;
    public static final int DEFAULT_MAX_CONDITIONS = 100;

    private static final Pattern SAFE_IDENTIFIER = Pattern.compile("^[a-zA-Z_][a-zA-Z0-9_]*$");

    private final int maxDepth;
    private final int maxConditions;
    private final boolean strictFieldWhitelist;

    public FeatureSearchSqlBuilder() {
        this(DEFAULT_MAX_DEPTH, DEFAULT_MAX_CONDITIONS, false);
    }

    public FeatureSearchSqlBuilder(int maxDepth, int maxConditions, boolean strictFieldWhitelist) {
        this.maxDepth = maxDepth > 0 ? maxDepth : DEFAULT_MAX_DEPTH;
        this.maxConditions = maxConditions > 0 ? maxConditions : DEFAULT_MAX_CONDITIONS;
        this.strictFieldWhitelist = strictFieldWhitelist;
    }

    /**
     * 编译递归条件树为 WHERE 子句与参数列表。
     *
     * @param nodes        顶层条件节点列表
     * @param alias        子查询外层别名（如 {@code axuu_ds}）
     * @param fieldMapping 字段映射/白名单表（key: 前端传入 column，value: 数据库列名），可为 null 或空
     * @param enforceWhitelist 是否对本次查询启用白名单校验（通常在存在 tableCode 且开启严格模式时为 true）
     * @return 编译结果；若无有效条件则返回 {@link SqlBuildResult#empty()}
     */
    public SqlBuildResult build(List<FeatureSearchNode> nodes,
                                String alias,
                                Map<String, String> fieldMapping,
                                boolean enforceWhitelist) {
        if (nodes == null || nodes.isEmpty()) {
            return SqlBuildResult.empty();
        }
        String safeAlias = validateIdentifier(StringUtils.defaultIfBlank(alias, "axuu_ds"), "子查询别名");
        Map<String, String> mapping = fieldMapping == null ? Collections.emptyMap() : fieldMapping;
        BuildContext ctx = new BuildContext(safeAlias, mapping, enforceWhitelist || strictFieldWhitelist);
        String clause = buildGroup(nodes, 1, ctx);
        if (StringUtils.isBlank(clause)) {
            return SqlBuildResult.empty();
        }
        return new SqlBuildResult(clause, ctx.params);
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
        String colExpr = ctx.alias + "." + resolveColumn(rawColumn, ctx);

        // 1. 空值判断（兼容 operator="IS" + inputValue1="NULL"/"NOT NULL"）
        if ("IS NULL".equals(op) || "IS NOT NULL".equals(op)) {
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
                ctx.incrementConditionCount(maxConditions);
                return colExpr + " IS " + normalizedVal;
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
            ctx.incrementConditionCount(maxConditions);
            ctx.addParam(v1);
            ctx.addParam(v2);
            return colExpr + " " + op + " ? AND ?";
        }

        // 3. 集合判断 IN / NOT IN（并兼容 "=" + List -> IN、"!=" / "<>" + List -> NOT IN）
        if ("IN".equals(op) || "NOT IN".equals(op)
                || (node.getInputValue1() instanceof Collection<?> && ("=".equals(op) || "!=".equals(op) || "<>".equals(op)))) {
            List<Object> items = extractListValues(node.getInputValue1());
            if (items.isEmpty()) {
                return "";
            }
            String effectiveOp = ("NOT IN".equals(op) || "!=".equals(op) || "<>".equals(op)) ? "NOT IN" : "IN";
            ctx.incrementConditionCount(maxConditions);
            StringBuilder placeholders = new StringBuilder();
            for (int i = 0; i < items.size(); i++) {
                if (i > 0) {
                    placeholders.append(", ");
                }
                placeholders.append('?');
                ctx.addParam(items.get(i));
            }
            return colExpr + " " + effectiveOp + " (" + placeholders + ")";
        }

        // 4. 模糊匹配 LIKE / NOT LIKE / LEFT LIKE / RIGHT LIKE
        if ("LIKE".equals(op) || "NOT LIKE".equals(op) || "LEFT LIKE".equals(op) || "RIGHT LIKE".equals(op)) {
            String sqlOp = "NOT LIKE".equals(op) ? "NOT LIKE" : "LIKE";
            if (node.getInputValue1() instanceof Collection<?> rawList) {
                List<String> items = extractStringList(rawList);
                if (items.isEmpty()) {
                    return "";
                }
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
            ctx.incrementConditionCount(maxConditions);
            ctx.addParam(val);
            return colExpr + " " + op + " ?";
        }

        throw new InvalidFeatureSearchException("不支持的高级搜索操作符: " + rawOperator);
    }

    private String resolveColumn(String rawColumn, BuildContext ctx) {
        String mapped = null;
        if (!ctx.fieldMapping.isEmpty()) {
            mapped = ctx.fieldMapping.get(rawColumn);
            if (mapped == null) {
                mapped = ctx.fieldMapping.get(FieldUtil.humpToUnderline(rawColumn));
            }
            if (mapped == null) {
                mapped = ctx.fieldMapping.get(FieldUtil.underlineToHump(rawColumn));
            }
        }
        if (mapped != null) {
            return validateIdentifier(mapped.trim(), "映射数据库字段");
        }
        if (ctx.enforceWhitelist) {
            throw new InvalidFeatureSearchException("字段未在表单配置白名单中允许检索: " + rawColumn);
        }
        String converted = FieldUtil.humpToUnderline(rawColumn);
        return validateIdentifier(converted, "检索字段");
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

    private Object normalizeScalar(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof String s) {
            return s.isBlank() ? null : s.trim();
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
        if (raw instanceof Collection<?> col) {
            for (Object item : col) {
                Object normalized = normalizeScalar(item);
                if (normalized != null) {
                    result.add(normalized);
                }
            }
            return result;
        }
        if (raw instanceof String s) {
            for (String part : s.split(",")) {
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

    private static final class BuildContext {
        final String alias;
        final Map<String, String> fieldMapping;
        final boolean enforceWhitelist;
        final List<BoundParam> params = new ArrayList<>();
        int conditionCount = 0;

        BuildContext(String alias, Map<String, String> fieldMapping, boolean enforceWhitelist) {
            this.alias = alias;
            this.fieldMapping = fieldMapping;
            this.enforceWhitelist = enforceWhitelist;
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
