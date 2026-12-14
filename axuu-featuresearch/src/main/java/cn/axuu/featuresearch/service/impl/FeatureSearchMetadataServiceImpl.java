package cn.axuu.featuresearch.service.impl;

import cn.axuu.featuresearch.dao.ConfigRecordMapper;
import cn.axuu.featuresearch.dao.FormConfigMapper;
import cn.axuu.featuresearch.dao.FormFieldConfigMapper;
import cn.axuu.featuresearch.entity.ConfigRecord;
import cn.axuu.featuresearch.entity.FormConfig;
import cn.axuu.featuresearch.entity.FormFieldConfig;
import cn.axuu.featuresearch.exception.InvalidFeatureSearchException;
import cn.axuu.featuresearch.model.FormSchemaVO;
import cn.axuu.featuresearch.service.FeatureSearchMetadataService;
import cn.axuu.featuresearch.service.FieldMappingResolver;
import org.apache.commons.lang3.StringUtils;

import java.util.Collections;
import java.util.List;

/**
 * 元数据管理默认实现（直接操作三张元数据表，并在表单/字段变更时主动失效元数据缓存）。
 */
public class FeatureSearchMetadataServiceImpl implements FeatureSearchMetadataService {

    private final FormConfigMapper formConfigMapper;
    private final FormFieldConfigMapper formFieldConfigMapper;
    private final ConfigRecordMapper configRecordMapper;
    private final FieldMappingResolver fieldMappingResolver;

    public FeatureSearchMetadataServiceImpl(FormConfigMapper formConfigMapper,
                                            FormFieldConfigMapper formFieldConfigMapper,
                                            ConfigRecordMapper configRecordMapper) {
        this(formConfigMapper, formFieldConfigMapper, configRecordMapper, FieldMappingResolver.NOOP);
    }

    public FeatureSearchMetadataServiceImpl(FormConfigMapper formConfigMapper,
                                            FormFieldConfigMapper formFieldConfigMapper,
                                            ConfigRecordMapper configRecordMapper,
                                            FieldMappingResolver fieldMappingResolver) {
        this.formConfigMapper = formConfigMapper;
        this.formFieldConfigMapper = formFieldConfigMapper;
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
        if (catelog == null) {
            return formFieldConfigMapper.selectByMainId(mainId);
        }
        return formFieldConfigMapper.selectEnabledByMainIdAndCatelog(mainId, catelog);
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
            formFieldConfigMapper.deleteByPrimaryKey(id);
            if (before != null) {
                evictByMainId(before.getMainId());
            } else {
                fieldMappingResolver.evictAll();
            }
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
        List<ConfigRecord> records = configRecordMapper.selectByMainIdAndCatelog(form.getId(), targetCatelog);
        return new FormSchemaVO(form, fields, records);
    }
}
