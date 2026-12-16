package cn.axuu.featuresearch.service.impl;

import cn.axuu.featuresearch.dao.ConfigRecordMapper;
import cn.axuu.featuresearch.dao.FormConfigMapper;
import cn.axuu.featuresearch.dao.FormFieldConfigMapper;
import cn.axuu.featuresearch.dao.FormFieldOptionMapper;
import cn.axuu.featuresearch.entity.ConfigRecord;
import cn.axuu.featuresearch.entity.FormConfig;
import cn.axuu.featuresearch.entity.FormFieldConfig;
import cn.axuu.featuresearch.entity.FormFieldOption;
import cn.axuu.featuresearch.exception.InvalidFeatureSearchException;
import cn.axuu.featuresearch.model.FormSchemaVO;
import cn.axuu.featuresearch.service.FeatureSearchMetadataService;
import cn.axuu.featuresearch.service.FieldMappingResolver;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 元数据管理默认实现（直接操作三张元数据表，并在表单/字段变更时主动失效元数据缓存）。
 */
public class FeatureSearchMetadataServiceImpl implements FeatureSearchMetadataService {

    private static final Logger log = LoggerFactory.getLogger(FeatureSearchMetadataServiceImpl.class);

    private final FormConfigMapper formConfigMapper;
    private final FormFieldConfigMapper formFieldConfigMapper;
    private final FormFieldOptionMapper formFieldOptionMapper;
    private final ConfigRecordMapper configRecordMapper;
    private final FieldMappingResolver fieldMappingResolver;

    public FeatureSearchMetadataServiceImpl(FormConfigMapper formConfigMapper,
                                            FormFieldConfigMapper formFieldConfigMapper,
                                            ConfigRecordMapper configRecordMapper) {
        this(formConfigMapper, formFieldConfigMapper, null, configRecordMapper, FieldMappingResolver.NOOP);
    }

    public FeatureSearchMetadataServiceImpl(FormConfigMapper formConfigMapper,
                                            FormFieldConfigMapper formFieldConfigMapper,
                                            ConfigRecordMapper configRecordMapper,
                                            FieldMappingResolver fieldMappingResolver) {
        this(formConfigMapper, formFieldConfigMapper, null, configRecordMapper, fieldMappingResolver);
    }

    public FeatureSearchMetadataServiceImpl(FormConfigMapper formConfigMapper,
                                            FormFieldConfigMapper formFieldConfigMapper,
                                            FormFieldOptionMapper formFieldOptionMapper,
                                            ConfigRecordMapper configRecordMapper,
                                            FieldMappingResolver fieldMappingResolver) {
        this.formConfigMapper = formConfigMapper;
        this.formFieldConfigMapper = formFieldConfigMapper;
        this.formFieldOptionMapper = formFieldOptionMapper;
        this.configRecordMapper = configRecordMapper;
        this.fieldMappingResolver = fieldMappingResolver != null ? fieldMappingResolver : FieldMappingResolver.NOOP;
    }

    @Override
    public List<FormConfig> listForms() {
        return formConfigMapper.selectAll();
    }

    @Override
    public FormConfig getFormById(Integer id) {
        return formConfigMapper.selectByPrimaryKey(id);
    }

    @Override
    public FormConfig getFormByCode(String code) {
        return formConfigMapper.selectByCode(code);
    }

    @Override
    public FormConfig createForm(FormConfig form) {
        if (form == null || StringUtils.isBlank(form.getCode()) || StringUtils.isBlank(form.getName())) {
            throw new InvalidFeatureSearchException("表单编码(code)与名称(name)不能为空");
        }
        if (form.getEnabled() == null) {
            form.setEnabled(1);
        }
        formConfigMapper.insert(form);
        fieldMappingResolver.evict(form.getCode());
        return form;
    }

    @Override
    public FormConfig updateForm(FormConfig form) {
        if (form == null || form.getId() == null) {
            throw new InvalidFeatureSearchException("更新表单配置时 id 不能为空");
        }
        if (form.getEnabled() == null) {
            form.setEnabled(1);
        }
        FormConfig before = formConfigMapper.selectByPrimaryKey(form.getId());
        formConfigMapper.updateByPrimaryKey(form);
        if (before != null) {
            fieldMappingResolver.evict(before.getCode());
        }
        fieldMappingResolver.evict(form.getCode());
        return formConfigMapper.selectByPrimaryKey(form.getId());
    }

    @Override
    public void deleteForm(Integer id) {
        if (id == null) {
            return;
        }
        FormConfig before = formConfigMapper.selectByPrimaryKey(id);
        deleteOptionsByMainIdSafely(id);
        formFieldConfigMapper.deleteByMainId(id);
        configRecordMapper.deleteByMainId(id);
        formConfigMapper.deleteByPrimaryKey(id);
        if (before != null) {
            fieldMappingResolver.evict(before.getCode());
        } else {
            fieldMappingResolver.evictAll();
        }
    }

    @Override
    public List<FormFieldConfig> listFields(Integer mainId, Integer catelog) {
        if (mainId == null) {
            return Collections.emptyList();
        }
        List<FormFieldConfig> fields = (catelog == null)
                ? formFieldConfigMapper.selectByMainId(mainId)
                : formFieldConfigMapper.selectEnabledByMainIdAndCatelog(mainId, catelog);
        attachOptions(mainId, fields);
        return fields;
    }

    @Override
    public FormFieldConfig createField(FormFieldConfig field) {
        if (field == null || field.getMainId() == null
                || StringUtils.isBlank(field.getAttrShowCode())
                || StringUtils.isBlank(field.getAttrCode())) {
            throw new InvalidFeatureSearchException("字段配置的 mainId、attrShowCode、attrCode 不能为空");
        }
        if (field.getCatelog() == null) {
            field.setCatelog(1);
        }
        if (StringUtils.isBlank(field.getDataType())) {
            field.setDataType("TEXT");
        }
        if (field.getSortOrder() == null) {
            field.setSortOrder(0);
        }
        if (field.getEnabled() == null) {
            field.setEnabled(1);
        }
        formFieldConfigMapper.insert(field);
        evictByMainId(field.getMainId());
        return field;
    }

    @Override
    public FormFieldConfig updateField(FormFieldConfig field) {
        if (field == null || field.getId() == null) {
            throw new InvalidFeatureSearchException("更新字段配置时 id 不能为空");
        }
        if (field.getEnabled() == null) {
            field.setEnabled(1);
        }
        formFieldConfigMapper.updateByPrimaryKey(field);
        evictByMainId(field.getMainId());
        return formFieldConfigMapper.selectByPrimaryKey(field.getId());
    }

    @Override
    public void deleteField(Integer id) {
        if (id != null) {
            FormFieldConfig before = formFieldConfigMapper.selectByPrimaryKey(id);
            deleteOptionsByFieldIdSafely(id);
            formFieldConfigMapper.deleteByPrimaryKey(id);
            if (before != null) {
                evictByMainId(before.getMainId());
            } else {
                fieldMappingResolver.evictAll();
            }
        }
    }

    // ==================== 字段值选项映射 ====================

    @Override
    public List<FormFieldOption> listOptions(Integer fieldId) {
        if (fieldId == null || formFieldOptionMapper == null) {
            return Collections.emptyList();
        }
        return formFieldOptionMapper.selectByFieldId(fieldId);
    }

    @Override
    public FormFieldOption createOption(FormFieldOption option) {
        requireOptionMapper();
        if (option == null || option.getFieldId() == null
                || StringUtils.isBlank(option.getOptionValue())
                || StringUtils.isBlank(option.getOptionLabel())) {
            throw new InvalidFeatureSearchException("选项映射的 fieldId、optionValue、optionLabel 不能为空");
        }
        option.setOptionValue(option.getOptionValue().trim());
        option.setOptionLabel(option.getOptionLabel().trim());
        if (option.getSortOrder() == null) {
            option.setSortOrder(0);
        }
        if (option.getEnabled() == null) {
            option.setEnabled(1);
        }
        formFieldOptionMapper.insert(option);
        evictByFieldId(option.getFieldId());
        return option;
    }

    @Override
    public FormFieldOption updateOption(FormFieldOption option) {
        requireOptionMapper();
        if (option == null || option.getId() == null) {
            throw new InvalidFeatureSearchException("更新选项映射时 id 不能为空");
        }
        if (option.getOptionValue() != null) {
            option.setOptionValue(option.getOptionValue().trim());
        }
        if (option.getOptionLabel() != null) {
            option.setOptionLabel(option.getOptionLabel().trim());
        }
        if (option.getEnabled() == null) {
            option.setEnabled(1);
        }
        formFieldOptionMapper.updateByPrimaryKey(option);
        evictByFieldId(option.getFieldId());
        return formFieldOptionMapper.selectByPrimaryKey(option.getId());
    }

    @Override
    public void deleteOption(Integer id) {
        if (id == null || formFieldOptionMapper == null) {
            return;
        }
        FormFieldOption before = formFieldOptionMapper.selectByPrimaryKey(id);
        formFieldOptionMapper.deleteByPrimaryKey(id);
        if (before != null) {
            evictByFieldId(before.getFieldId());
        } else {
            fieldMappingResolver.evictAll();
        }
    }

    @Override
    public List<FormFieldOption> replaceFieldOptions(Integer fieldId, List<FormFieldOption> options) {
        requireOptionMapper();
        if (fieldId == null) {
            throw new InvalidFeatureSearchException("批量替换字段选项时 fieldId 不能为空");
        }
        formFieldOptionMapper.deleteByFieldId(fieldId);
        List<FormFieldOption> saved = new ArrayList<>();
        if (options != null) {
            int idx = 1;
            for (FormFieldOption item : options) {
                if (item == null || StringUtils.isBlank(item.getOptionValue())
                        || StringUtils.isBlank(item.getOptionLabel())) {
                    continue;
                }
                FormFieldOption entity = new FormFieldOption();
                entity.setFieldId(fieldId);
                entity.setOptionValue(item.getOptionValue().trim());
                entity.setOptionLabel(item.getOptionLabel().trim());
                entity.setSortOrder(item.getSortOrder() != null ? item.getSortOrder() : idx);
                entity.setEnabled(item.getEnabled() != null ? item.getEnabled() : 1);
                formFieldOptionMapper.insert(entity);
                saved.add(entity);
                idx++;
            }
        }
        evictByFieldId(fieldId);
        return saved;
    }

    private void requireOptionMapper() {
        if (formFieldOptionMapper == null) {
            throw new InvalidFeatureSearchException("当前未装配 FormFieldOptionMapper，无法操作字段值选项表");
        }
    }

    private void evictByFieldId(Integer fieldId) {
        if (fieldId == null) {
            fieldMappingResolver.evictAll();
            return;
        }
        FormFieldConfig field = formFieldConfigMapper.selectByPrimaryKey(fieldId);
        if (field != null) {
            evictByMainId(field.getMainId());
        } else {
            fieldMappingResolver.evictAll();
        }
    }

    private void attachOptions(Integer mainId, List<FormFieldConfig> fields) {
        if (formFieldOptionMapper == null || mainId == null || fields == null || fields.isEmpty()) {
            return;
        }
        try {
            List<FormFieldOption> all = formFieldOptionMapper.selectEnabledByMainId(mainId);
            if (all == null || all.isEmpty()) {
                return;
            }
            Map<Integer, List<FormFieldOption>> grouped = new LinkedHashMap<>();
            for (FormFieldOption opt : all) {
                if (opt.getFieldId() != null) {
                    grouped.computeIfAbsent(opt.getFieldId(), k -> new ArrayList<>()).add(opt);
                }
            }
            for (FormFieldConfig field : fields) {
                List<FormFieldOption> opts = grouped.get(field.getId());
                if (opts != null && !opts.isEmpty()) {
                    field.setOptions(opts);
                }
            }
        } catch (Exception e) {
            log.debug("加载 axuu_form_field_option 失败，忽略选项装配: {}", e.getMessage());
        }
    }

    private void deleteOptionsByFieldIdSafely(Integer fieldId) {
        if (formFieldOptionMapper == null || fieldId == null) {
            return;
        }
        try {
            formFieldOptionMapper.deleteByFieldId(fieldId);
        } catch (Exception e) {
            log.debug("清理字段选项映射失败(fieldId={}): {}", fieldId, e.getMessage());
        }
    }

    private void deleteOptionsByMainIdSafely(Integer mainId) {
        if (formFieldOptionMapper == null || mainId == null) {
            return;
        }
        try {
            formFieldOptionMapper.deleteByMainId(mainId);
        } catch (Exception e) {
            log.debug("清理表单选项映射失败(mainId={}): {}", mainId, e.getMessage());
        }
    }

    private void evictByMainId(Integer mainId) {
        if (mainId == null) {
            fieldMappingResolver.evictAll();
            return;
        }
        FormConfig form = formConfigMapper.selectByPrimaryKey(mainId);
        if (form != null) {
            fieldMappingResolver.evict(form.getCode());
        } else {
            fieldMappingResolver.evictAll();
        }
    }

    @Override
    public List<ConfigRecord> listRecords(Integer mainId, Integer catelog) {
        if (mainId == null) {
            return Collections.emptyList();
        }
        if (catelog == null) {
            return configRecordMapper.selectByMainId(mainId);
        }
        return configRecordMapper.selectByMainIdAndCatelog(mainId, catelog);
    }

    @Override
    public ConfigRecord createRecord(ConfigRecord record) {
        if (record == null || record.getMainId() == null
                || StringUtils.isBlank(record.getName())
                || StringUtils.isBlank(record.getData())) {
            throw new InvalidFeatureSearchException("配置记录的 mainId、name、data 不能为空");
        }
        if (record.getCatelog() == null) {
            record.setCatelog(1);
        }
        if (record.getIsDefault() == null) {
            record.setIsDefault(0);
        }
        if (Integer.valueOf(1).equals(record.getIsDefault())) {
            configRecordMapper.clearDefault(record.getMainId(), record.getCatelog());
        }
        configRecordMapper.insert(record);
        return record;
    }

    @Override
    public ConfigRecord updateRecord(ConfigRecord record) {
        if (record == null || record.getId() == null) {
            throw new InvalidFeatureSearchException("更新配置记录时 id 不能为空");
        }
        if (Integer.valueOf(1).equals(record.getIsDefault()) && record.getMainId() != null && record.getCatelog() != null) {
            configRecordMapper.clearDefault(record.getMainId(), record.getCatelog());
        }
        configRecordMapper.updateByPrimaryKey(record);
        return configRecordMapper.selectByPrimaryKey(record.getId());
    }

    @Override
    public void deleteRecord(Integer id) {
        if (id != null) {
            configRecordMapper.deleteByPrimaryKey(id);
        }
    }

    @Override
    public void setDefaultRecord(Integer id) {
        ConfigRecord existing = configRecordMapper.selectByPrimaryKey(id);
        if (existing == null) {
            throw new InvalidFeatureSearchException("未找到对应的配置记录: id=" + id);
        }
        configRecordMapper.clearDefault(existing.getMainId(), existing.getCatelog());
        configRecordMapper.markAsDefault(id);
    }

    @Override
    public FormSchemaVO getFormSchema(String formCode, Integer catelog) {
        FormConfig form = formConfigMapper.selectByCode(formCode);
        if (form == null) {
            return null;
        }
        int targetCatelog = catelog != null ? catelog : 1;
        List<FormFieldConfig> fields = formFieldConfigMapper.selectEnabledByMainIdAndCatelog(form.getId(), targetCatelog);
        attachOptions(form.getId(), fields);
        List<ConfigRecord> records = configRecordMapper.selectByMainIdAndCatelog(form.getId(), targetCatelog);
        return new FormSchemaVO(form, fields, records);
    }
}
