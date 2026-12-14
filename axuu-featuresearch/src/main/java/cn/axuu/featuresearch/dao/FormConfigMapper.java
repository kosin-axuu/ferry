package cn.axuu.featuresearch.dao;

import cn.axuu.featuresearch.entity.FormConfig;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 表单配置表 Mapper（{@code axuu_form_config}）。
 */
public interface FormConfigMapper {

    @Select("SELECT id, code, name, database_name AS databaseName, table_name AS tableName, enabled, remark " +
            "FROM axuu_form_config WHERE id = #{id}")
    FormConfig selectByPrimaryKey(@Param("id") Integer id);

    @Select("SELECT id, code, name, database_name AS databaseName, table_name AS tableName, enabled, remark " +
            "FROM axuu_form_config WHERE code = #{code}")
    FormConfig selectByCode(@Param("code") String code);

    @Select("SELECT id, code, name, database_name AS databaseName, table_name AS tableName, enabled, remark " +
            "FROM axuu_form_config ORDER BY id ASC")
    List<FormConfig> selectAll();

    @Insert("INSERT INTO axuu_form_config (code, name, database_name, table_name, enabled, remark) " +
            "VALUES (#{code}, #{name}, #{databaseName}, #{tableName}, #{enabled}, #{remark})")
    @Options(useGeneratedKeys = true, keyProperty = "id", keyColumn = "id")
    int insert(FormConfig record);

    @Update("UPDATE axuu_form_config SET code = #{code}, name = #{name}, database_name = #{databaseName}, " +
            "table_name = #{tableName}, enabled = #{enabled}, remark = #{remark} WHERE id = #{id}")
    int updateByPrimaryKey(FormConfig record);

    @Delete("DELETE FROM axuu_form_config WHERE id = #{id}")
    int deleteByPrimaryKey(@Param("id") Integer id);
}
