package cn.axuu.featuresearch.model;

import cn.axuu.featuresearch.entity.ConfigRecord;
import cn.axuu.featuresearch.entity.FormConfig;
import cn.axuu.featuresearch.entity.FormFieldConfig;

import java.util.Collections;
import java.util.List;

/**
 * 前端高级搜索弹窗初始化聚合视图：表单配置 + 字段配置清单 + 已保存的配置记录。
 */
public class FormSchemaVO {

    private FormConfig form;
    private List<FormFieldConfig> fields;
    private List<ConfigRecord> records;

    public FormSchemaVO() {
    }

    public FormSchemaVO(FormConfig form, List<FormFieldConfig> fields, List<ConfigRecord> records) {
        this.form = form;
        this.fields = fields == null ? Collections.emptyList() : fields;
        this.records = records == null ? Collections.emptyList() : records;
    }

    public FormConfig getForm() {
        return form;
    }

    public void setForm(FormConfig form) {
        this.form = form;
    }

    public List<FormFieldConfig> getFields() {
        return fields;
    }

    public void setFields(List<FormFieldConfig> fields) {
        this.fields = fields;
    }

    public List<ConfigRecord> getRecords() {
        return records;
    }

    public void setRecords(List<ConfigRecord> records) {
        this.records = records;
    }
}
