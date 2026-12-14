package cn.axuu.featuresearch.dao;

import cn.axuu.featuresearch.entity.FormFieldConfig;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 表单字段配置表 Mapper（{@code axuu_form_field_config}）。
 */
public interface FormFieldConfigMapper {

    @Select("SELECT id, main_id AS mainId, attr_show_code AS attrShowCode, attr_code AS attrCode, " +
            "attr_name AS attrName, catelog, data_type AS dataType, operators, sort_order AS sortOrder, enabled " +
            "FROM axuu_form_field_config WHERE id = #{id}")
    FormFieldConfig selectByPrimaryKey(@Param("id") Integer id);

    @Select("SELECT id, main_id AS mainId, attr_show_code AS attrShowCode, attr_code AS attrCode, " +
            "attr_name AS attrName, catelog, data_type AS dataType, operators, sort_order AS sortOrder, enabled " +
            "FROM axuu_form_field_config WHERE main_id = #{mainId} ORDER BY sort_order ASC, id ASC")
    List<FormFieldConfig> selectByMainId(@Param("mainId") Integer mainId);

    @Select("SELECT id, main_id AS mainId, attr_show_code AS attrShowCode, attr_code AS attrCode, " +
            "attr_name AS attrName, catelog, data_type AS dataType, operators, sort_order AS sortOrder, enabled " +
            "FROM axuu_form_field_config WHERE main_id = #{mainId} AND catelog = #{catelog} AND enabled = 1 " +
            "ORDER BY sort_order ASC, id ASC")
    List<FormFieldConfig> selectEnabledByMainIdAndCatelog(@Param("mainId") Integer mainId, @Param("catelog") Integer catelog);

    @Insert("INSERT INTO axuu_form_field_config (main_id, attr_show_code, attr_code, attr_name, catelog, data_type, operators, sort_order, enabled) " +
            "VALUES (#{mainId}, #{attrShowCode}, #{attrCode}, #{attrName}, #{catelog}, #{dataType}, #{operators}, #{sortOrder}, #{enabled})")
    @Options(useGeneratedKeys = true, keyProperty = "id", keyColumn = "id")
    int insert(FormFieldConfig record);

    @Update("UPDATE axuu_form_field_config SET main_id = #{mainId}, attr_show_code = #{attrShowCode}, attr_code = #{attrCode}, " +
            "attr_name = #{attrName}, catelog = #{catelog}, data_type = #{dataType}, operators = #{operators}, " +
            "sort_order = #{sortOrder}, enabled = #{enabled} WHERE id = #{id}")
    int updateByPrimaryKey(FormFieldConfig record);

    @Delete("DELETE FROM axuu_form_field_config WHERE id = #{id}")
    int deleteByPrimaryKey(@Param("id") Integer id);

    @Delete("DELETE FROM axuu_form_field_config WHERE main_id = #{mainId}")
    int deleteByMainId(@Param("mainId") Integer mainId);
}
