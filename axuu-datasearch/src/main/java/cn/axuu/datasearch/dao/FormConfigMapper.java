package cn.axuu.datasearch.dao;

import cn.axuu.datasearch.entity.FormConfig;

public interface FormConfigMapper {
    int deleteByPrimaryKey(Integer id);

    int insert(FormConfig record);

    int insertSelective(FormConfig record);

    FormConfig selectByPrimaryKey(Integer id);

    int updateByPrimaryKeySelective(FormConfig record);

    int updateByPrimaryKey(FormConfig record);
}