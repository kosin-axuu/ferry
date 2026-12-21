package cn.axuu.featuresearch.entity;

import java.util.Objects;

/**
 * 表单字段值选项映射表实体（{@code axuu_form_field_option}）。
 * <p>
 * 维护枚举/字典类字段的「数据库值 → 展示汉字」映射关系，通过 {@code fieldId} 逻辑关联
 * {@code axuu_form_field_config.id}（数据库层不建物理外键）：
 * <ul>
 *     <li>前端下拉框/多选标签直接展示 {@code optionLabel}（纯汉字），提交 {@code optionValue}；</li>
 *     <li>后端 SQL 编译时支持将传入的 {@code optionLabel} 自动翻译为 {@code optionValue}，兼顾 Apifox 手写中文查询。</li>
 * </ul>
 */
public class FormFieldOption {

    /**
     * 主键 ID。
     */
    private Integer id;

    /**
     * 所属字段 ID（逻辑关联 {@code axuu_form_field_config.id}，不建外键）。
     */
    private Integer fieldId;

    /**
     * 实际存储/检索值（如 {@code UNUSED}、{@code DELIVERED}、{@code pro_month}）。
     */
    private String optionValue;

    /**
     * 展示给用户的中文标签（如 {@code 未使用}、{@code 已开通}、{@code 会员 · 月付}）。
     */
    private String optionLabel;

    /**
     * 排序序号（升序）。
     */
    private Integer sortOrder;

    /**
     * 是否启用（1:启用; 0:禁用）。
     */
    private Integer enabled;

    public FormFieldOption() {
    }

    public FormFieldOption(Integer fieldId, String optionValue, String optionLabel, Integer sortOrder) {
        this.fieldId = fieldId;
        this.optionValue = optionValue;
        this.optionLabel = optionLabel;
        this.sortOrder = sortOrder;
        this.enabled = 1;
    }

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public Integer getFieldId() {
        return fieldId;
    }

    public void setFieldId(Integer fieldId) {
        this.fieldId = fieldId;
    }

    public String getOptionValue() {
        return optionValue;
    }

    public void setOptionValue(String optionValue) {
        this.optionValue = optionValue;
    }

    public String getOptionLabel() {
        return optionLabel;
    }

    public void setOptionLabel(String optionLabel) {
        this.optionLabel = optionLabel;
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

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof FormFieldOption)) {
            return false;
        }
        FormFieldOption that = (FormFieldOption) o;
        return Objects.equals(id, that.id)
                && Objects.equals(fieldId, that.fieldId)
                && Objects.equals(optionValue, that.optionValue)
                && Objects.equals(optionLabel, that.optionLabel)
                && Objects.equals(sortOrder, that.sortOrder)
                && Objects.equals(enabled, that.enabled);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, fieldId, optionValue, optionLabel, sortOrder, enabled);
    }

    @Override
    public String toString() {
        return "FormFieldOption{id=" + id + ", fieldId=" + fieldId
                + ", optionValue='" + optionValue + "', optionLabel='" + optionLabel + "'}";
    }
}
