package cn.axuu.dbsearch.dao;

import cn.axuu.dbsearch.entity.ConfigRecord;

public interface ConfigRecordMapper {
    int deleteByPrimaryKey(Integer id);

    int insert(ConfigRecord record);

    int insertSelective(ConfigRecord record);

    ConfigRecord selectByPrimaryKey(Integer id);

    int updateByPrimaryKeySelective(ConfigRecord record);

    int updateByPrimaryKey(ConfigRecord record);
}