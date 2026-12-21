package cn.axuu.featuresearch.model;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 高级搜索 WHERE 子句与参数化绑定列表的编译结果。
 */
public final class SqlBuildResult {

    private static final SqlBuildResult EMPTY = new SqlBuildResult("", Collections.emptyList());

    private final String whereClause;
    private final List<BoundParam> params;

    public SqlBuildResult(String whereClause, List<BoundParam> params) {
        this.whereClause = whereClause == null ? "" : whereClause;
        this.params = params == null ? Collections.emptyList() : Collections.unmodifiableList(params);
    }

    public static SqlBuildResult empty() {
        return EMPTY;
    }

    public boolean isEmpty() {
        return whereClause.trim().isEmpty();
    }

    public String getWhereClause() {
        return whereClause;
    }

    public List<BoundParam> getParams() {
        return params;
    }

    /**
     * 单个预编译占位符参数。
     */
    public static final class BoundParam {

        private final String name;
        private final Object value;

        public BoundParam(String name, Object value) {
            this.name = name;
            this.value = value;
        }

        public String name() {
            return name;
        }

        public Object value() {
            return value;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof BoundParam)) {
                return false;
            }
            BoundParam that = (BoundParam) o;
            return Objects.equals(name, that.name) && Objects.equals(value, that.value);
        }

        @Override
        public int hashCode() {
            return Objects.hash(name, value);
        }

        @Override
        public String toString() {
            return "BoundParam{name='" + name + "', value=" + value + '}';
        }
    }
}
