package cn.axuu.featuresearch.model;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 随线程透传至 DAO / MyBatis 拦截器的高级搜索上下文。
 */
public class FeatureSearchContext {

    /**
     * 表单编码（对应 {@code axuu_form_config.code}）。
     */
    private String tableCode;

    /**
     * 可选：目标数据库名元数据。
     */
    private String databaseName;

    /**
     * 可选：目标物理表名元数据。
     */
    private String tableName;

    /**
     * 顶层递归条件节点列表。
     */
    private List<FeatureSearchNode> featureSearch;

    /**
     * 可选：扩展透传参数（如租户、数据源标识等）。
     */
    private Map<String, Object> extras;

    public FeatureSearchContext() {
    }

    public FeatureSearchContext(String tableCode,
                                String databaseName,
                                String tableName,
                                List<FeatureSearchNode> featureSearch,
                                Map<String, Object> extras) {
        this.tableCode = tableCode;
        this.databaseName = databaseName;
        this.tableName = tableName;
        this.featureSearch = featureSearch;
        this.extras = extras;
    }

    public boolean hasConditions() {
        return featureSearch != null && !featureSearch.isEmpty();
    }

    public String getTableCode() {
        return tableCode;
    }

    public void setTableCode(String tableCode) {
        this.tableCode = tableCode;
    }

    public String getDatabaseName() {
        return databaseName;
    }

    public void setDatabaseName(String databaseName) {
        this.databaseName = databaseName;
    }

    public String getTableName() {
        return tableName;
    }

    public void setTableName(String tableName) {
        this.tableName = tableName;
    }

    public List<FeatureSearchNode> getFeatureSearch() {
        return featureSearch;
    }

    public void setFeatureSearch(List<FeatureSearchNode> featureSearch) {
        this.featureSearch = featureSearch;
    }

    public Map<String, Object> getExtras() {
        return extras == null ? Collections.emptyMap() : extras;
    }

    public void setExtras(Map<String, Object> extras) {
        this.extras = extras;
    }
}
