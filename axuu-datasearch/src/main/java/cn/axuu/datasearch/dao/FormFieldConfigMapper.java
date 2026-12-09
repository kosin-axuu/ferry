package cn.axuu.datasearch.dao;

import cn.axuu.datasearch.entity.FormFieldConfig;

public interface FormFieldConfigMapper {
    int deleteByPrimaryKey(Integer id);

    int insert(FormFieldConfig record);

    int insertSelective(FormFieldConfig record);

    FormFieldConfig selectByPrimaryKey(Integer id);

    int updateByPrimaryKeySelective(FormFieldConfig record);

    int updateByPrimaryKey(FormFieldConfig record);
}