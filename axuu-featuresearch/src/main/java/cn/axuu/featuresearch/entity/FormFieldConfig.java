package cn.axuu.featuresearch.entity;

import java.util.List;
import java.util.Objects;

/**
 * 表单字段配置表实体（{@code axuu_form_field_config}）。
 * <p>
 * 维护某个表单支持高级搜索/表头展示/导出的字段清单、字段类型、允许的操作符与排序，
 * 同时作为后端字段映射（{@code attrShowCode -> attrCode}）和白名单防注入的数据源。
 */
public class FormFieldConfig {

    /**
     * 主键 ID。
     */
    private Integer id;

    /**
     * 表单配置主表 ID（关联 {@code axuu_form_config.id}）。
     */
    private Integer mainId;

    /**
     * 前端字段展示编码（如驼峰名 {@code customerName}）。
     */
    private String attrShowCode;

    /**
     * 数据库字段编码（如下划线列名 {@code customer_name}）。
     */
    private String attrCode;

    /**
     * 字段中文名称（如 {@code 客户名称}）。
     */
    private String attrName;

    /**
     * 分类（1:条件; 2:表头; 3:导出）。
     */
    private Integer catelog;

    /**
     * 数据类型（TEXT / NUMBER / DATE / ENUM / BOOLEAN 等）。
     */
    private String dataType;

    /**
     * 允许的操作符清单，逗号分隔（如 {@code =,!=,LIKE,IN}，供前端下拉框渲染）。
     */
    private String operators;

    /**
     * 排序序号（升序）。
     */
    private Integer sortOrder;

    /**
     * 是否启用（1:启用; 0:禁用）。
     */
    private Integer enabled;

    /**
     * 字段值选项映射清单（非持久化聚合字段，由 Schema / 字段查询按 {@code axuu_form_field_option} 装配）。
     */
    private List<FormFieldOption> options;

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public Integer getMainId() {
        return mainId;
    }

    public void setMainId(Integer mainId) {
        this.mainId = mainId;
    }

    public String getAttrShowCode() {
        return attrShowCode;
    }

    public void setAttrShowCode(String attrShowCode) {
        this.attrShowCode = attrShowCode;
    }

    public String getAttrCode() {
        return attrCode;
    }

    public void setAttrCode(String attrCode) {
        this.attrCode = attrCode;
    }

    public String getAttrName() {
        return attrName;
    }

    public void setAttrName(String attrName) {
        this.attrName = attrName;
    }

    public Integer getCatelog() {
        return catelog;
    }

    public void setCatelog(Integer catelog) {
        this.catelog = catelog;
    }

    public String getDataType() {
        return dataType;
    }

    public void setDataType(String dataType) {
        this.dataType = dataType;
    }

    public String getOperators() {
        return operators;
    }

    public void setOperators(String operators) {
        this.operators = operators;
    }

    public Integer getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(Integer sortOrder) {
        this.sortOrder = sortOrder;
    }

    public Integer getEnabled() {
        return enabled;
    }

    public void setEnabled(Integer enabled) {
        this.enabled = enabled;
    }

    public List<FormFieldOption> getOptions() {
        return options;
    }

    public void setOptions(List<FormFieldOption> options) {
        this.options = options;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof FormFieldConfig)) {
            return false;
        }
        FormFieldConfig that = (FormFieldConfig) o;
        return Objects.equals(id, that.id)
                && Objects.equals(mainId, that.mainId)
                && Objects.equals(attrShowCode, that.attrShowCode)
                && Objects.equals(attrCode, that.attrCode)
                && Objects.equals(attrName, that.attrName)
                && Objects.equals(catelog, that.catelog)
                && Objects.equals(dataType, that.dataType)
                && Objects.equals(operators, that.operators)
                && Objects.equals(sortOrder, that.sortOrder)
                && Objects.equals(enabled, that.enabled);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, mainId, attrShowCode, attrCode, attrName, catelog, dataType, operators, sortOrder, enabled);
    }

    @Override
    public String toString() {
        return "FormFieldConfig{id=" + id + ", mainId=" + mainId + ", attrShowCode='" + attrShowCode
                + "', attrCode='" + attrCode + "', attrName='" + attrName + "', catelog=" + catelog + "}";
    }
}
