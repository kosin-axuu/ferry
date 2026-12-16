package cn.axuu.featuresearch.service;

import cn.axuu.featuresearch.entity.ConfigRecord;
import cn.axuu.featuresearch.entity.FormConfig;
import cn.axuu.featuresearch.entity.FormFieldConfig;
import cn.axuu.featuresearch.entity.FormFieldOption;
import cn.axuu.featuresearch.model.FormSchemaVO;

import java.util.List;

/**
 * 高级搜索三表元数据管理服务（表单配置、表单字段配置、配置记录）。
 */
public interface FeatureSearchMetadataService {

    // --- 表单配置 ---
    List<FormConfig> listForms();

    FormConfig getFormById(Integer id);

    FormConfig getFormByCode(String code);

    FormConfig createForm(FormConfig form);

    FormConfig updateForm(FormConfig form);

    void deleteForm(Integer id);

    // --- 表单字段配置 ---
    List<FormFieldConfig> listFields(Integer mainId, Integer catelog);

    FormFieldConfig createField(FormFieldConfig field);

    FormFieldConfig updateField(FormFieldConfig field);

    void deleteField(Integer id);

    // --- 字段值选项映射 ---
    List<FormFieldOption> listOptions(Integer fieldId);

    FormFieldOption createOption(FormFieldOption option);

    FormFieldOption updateOption(FormFieldOption option);

    void deleteOption(Integer id);

    /**
     * 幂等全量替换某个字段下的所有选项映射（常用于启动初始化同步字典或套餐）。
     */
    List<FormFieldOption> replaceFieldOptions(Integer fieldId, List<FormFieldOption> options);

    // --- 配置记录 ---
    List<ConfigRecord> listRecords(Integer mainId, Integer catelog);

    ConfigRecord createRecord(ConfigRecord record);

    ConfigRecord updateRecord(ConfigRecord record);

    void deleteRecord(Integer id);

    void setDefaultRecord(Integer id);

    // --- 前端初始化聚合接口 ---
    FormSchemaVO getFormSchema(String formCode, Integer catelog);
}
