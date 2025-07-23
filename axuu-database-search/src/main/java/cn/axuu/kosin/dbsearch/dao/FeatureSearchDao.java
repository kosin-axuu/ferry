package cn.axuu.kosin.dbsearch.dao;

import cn.axuu.kosin.dbsearch.annotation.RequireComplex;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;
import java.util.Map;

@Mapper
public interface FeatureSearchDao {

    @RequireComplex(position = "where")
    List<Map> search(Integer userStatus);

}
