package cn.axuu.featuresearch.model;

import java.util.Collections;
import java.util.Set;

/**
 * 单个可检索字段的元数据定义（数据库列名 + 允许的操作符白名单）。
 */
public final class FieldMetadata {

    private final String dbColumn;
    private final String dataType;
    private final Set<String> allowedOperators;

    public FieldMetadata(String dbColumn, Set<String> allowedOperators) {
        this(dbColumn, null, allowedOperators);
    }

    public FieldMetadata(String dbColumn, String dataType, Set<String> allowedOperators) {
        this.dbColumn = dbColumn;
        this.dataType = dataType;
        this.allowedOperators = (allowedOperators == null || allowedOperators.isEmpty())
                ? Collections.emptySet()
                : Collections.unmodifiableSet(allowedOperators);
    }

    public String getDbColumn() {
        return dbColumn;
    }

    /**
     * 字段数据类型（如 TEXT / NUMBER / INTEGER / DATE / DATETIME / BOOLEAN），用于强类型数据库（如 PostgreSQL）参数类型转换。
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
}
