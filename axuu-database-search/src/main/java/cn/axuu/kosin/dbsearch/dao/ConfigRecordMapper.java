package cn.axuu.kosin.dbsearch.dao;

import cn.axuu.kosin.dbsearch.entity.ConfigRecord;

public interface ConfigRecordMapper {
    int deleteByPrimaryKey(Integer id);

    int insert(ConfigRecord record);

    int insertSelective(ConfigRecord record);

    ConfigRecord selectByPrimaryKey(Integer id);

    int updateByPrimaryKeySelective(ConfigRecord record);

    int updateByPrimaryKey(ConfigRecord record);
}