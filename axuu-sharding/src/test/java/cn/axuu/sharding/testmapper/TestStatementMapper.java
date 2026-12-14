package cn.axuu.sharding.testmapper;

import org.apache.ibatis.annotations.Param;

import java.util.List;

public interface TestStatementMapper {

    int insert(TestStatement statement);

    List<TestStatement> selectByCourseId(@Param("courseId") String courseId);

    int softDeleteByCourseIdAndId(@Param("courseId") String courseId, @Param("id") String id);

    int insertHintItem(@Param("id") String id, @Param("label") String label);

    List<String> selectHintLabels();
}
