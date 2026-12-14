package cn.axuu.featuresearch.model;

import java.util.Collections;
import java.util.List;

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
        return whereClause.isBlank();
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
    public record BoundParam(String name, Object value) {
    }
}
