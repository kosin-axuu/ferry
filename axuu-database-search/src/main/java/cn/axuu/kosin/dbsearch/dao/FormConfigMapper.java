package cn.axuu.kosin.dbsearch.dao;

import cn.axuu.kosin.dbsearch.entity.FormConfig;

public interface FormConfigMapper {
    int deleteByPrimaryKey(Integer id);

    int insert(FormConfig record);

    int insertSelective(FormConfig record);

    FormConfig selectByPrimaryKey(Integer id);

    int updateByPrimaryKeySelective(FormConfig record);

    int updateByPrimaryKey(FormConfig record);
}