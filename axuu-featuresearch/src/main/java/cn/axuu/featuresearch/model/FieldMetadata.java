package cn.axuu.featuresearch.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 单个可检索字段的元数据定义（数据库列名 + 数据类型 + 允许的操作符白名单 + 中文标签到库值映射）。
 */
public final class FieldMetadata {

    private final String dbColumn;
    private final String dataType;
    private final Set<String> allowedOperators;
    private final Map<String, String> labelToValue;

    public FieldMetadata(String dbColumn, Set<String> allowedOperators) {
        this(dbColumn, null, allowedOperators, Collections.emptyMap());
    }

    public FieldMetadata(String dbColumn, String dataType, Set<String> allowedOperators) {
        this(dbColumn, dataType, allowedOperators, Collections.emptyMap());
    }

    public FieldMetadata(String dbColumn,
                         String dataType,
                         Set<String> allowedOperators,
                         Map<String, String> labelToValue) {
        this.dbColumn = dbColumn;
        this.dataType = dataType;
        this.allowedOperators = (allowedOperators == null || allowedOperators.isEmpty())
                ? Collections.emptySet()
                : Collections.unmodifiableSet(allowedOperators);
        this.labelToValue = (labelToValue == null || labelToValue.isEmpty())
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(labelToValue));
    }

    public String getDbColumn() {
        return dbColumn;
    }

    /**
     * 字段数据类型（如 TEXT / NUMBER / INTEGER / DATE / DATETIME / BOOLEAN / ENUM），用于强类型数据库（如 PostgreSQL）参数类型转换。
     */
    public String getDataType() {
        return dataType;
    }

    /**
     * 该字段允许使用的归一化操作符集合（大写，如 {@code =}、{@code IN}、{@code LIKE}）；
     * 为空集合时表示未配置字段级操作符限制。
     */
    public Set<String> getAllowedOperators() {
        return allowedOperators;
    }

    public boolean hasOperatorRestrictions() {
        return !allowedOperators.isEmpty();
    }

    /**
     * 展示汉字到实际库值的映射（{@code option_label -> option_value}）。
     */
    public Map<String, String> getLabelToValue() {
        return labelToValue;
    }

    /**
     * 若入参命中了已配置的中文标签（{@code option_label}），则自动翻译为对应的数据库值（{@code option_value}）；
     * 否则原样返回（保证直接传编码值完全兼容）。
     */
    public Object translateValue(Object raw) {
        if (raw == null || labelToValue.isEmpty()) {
            return raw;
        }
        if (raw instanceof String) {
            String mapped = labelToValue.get(((String) raw).trim());
            return mapped != null ? mapped : raw;
        }
        return raw;
    }
}
