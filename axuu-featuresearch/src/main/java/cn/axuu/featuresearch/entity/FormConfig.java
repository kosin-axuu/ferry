package cn.axuu.featuresearch.entity;

import java.util.Objects;

/**
 * 表单配置表实体（{@code axuu_form_config}）。
 * <p>
 * 维护前端哪些列表页面/表单开启了高级搜索能力，以及其对应的库名/表名元数据。
 */
public class FormConfig {

    /**
     * 主键 ID。
     */
    private Integer id;

    /**
     * 表单唯一编码（与前端请求体中的 {@code tableCode} 对应，如 {@code demo_order} 或 {@code 1001}）。
     */
    private String code;

    /**
     * 表单中文名称（如 {@code 订单列表}）。
     */
    private String name;

    /**
     * 关联数据库名（可选元数据）。
     */
    private String databaseName;

    /**
     * 关联物理表名（可选元数据）。
     */
    private String tableName;

    /**
     * 是否启用（1:启用; 0:禁用）。
     */
    private Integer enabled;

    /**
     * 备注说明。
     */
    private String remark;

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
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

    public Integer getEnabled() {
        return enabled;
    }

    public void setEnabled(Integer enabled) {
        this.enabled = enabled;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof FormConfig)) {
            return false;
        }
        FormConfig that = (FormConfig) o;
        return Objects.equals(id, that.id)
                && Objects.equals(code, that.code)
                && Objects.equals(name, that.name)
                && Objects.equals(databaseName, that.databaseName)
                && Objects.equals(tableName, that.tableName)
                && Objects.equals(enabled, that.enabled)
                && Objects.equals(remark, that.remark);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, code, name, databaseName, tableName, enabled, remark);
    }

    @Override
    public String toString() {
        return "FormConfig{id=" + id + ", code='" + code + "', name='" + name
                + "', databaseName='" + databaseName + "', tableName='" + tableName
                + "', enabled=" + enabled + "}";
    }
}
