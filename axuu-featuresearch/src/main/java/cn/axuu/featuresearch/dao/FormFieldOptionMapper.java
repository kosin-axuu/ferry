package cn.axuu.featuresearch.dao;

import cn.axuu.featuresearch.entity.FormFieldOption;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 表单字段值选项映射表 Mapper（{@code axuu_form_field_option}，逻辑关联 {@code axuu_form_field_config.id}）。
 */
public interface FormFieldOptionMapper {

    @Select("SELECT id, field_id AS fieldId, option_value AS optionValue, option_label AS optionLabel, " +
            "sort_order AS sortOrder, enabled FROM axuu_form_field_option WHERE id = #{id}")
    FormFieldOption selectByPrimaryKey(@Param("id") Integer id);

    @Select("SELECT id, field_id AS fieldId, option_value AS optionValue, option_label AS optionLabel, " +
            "sort_order AS sortOrder, enabled FROM axuu_form_field_option " +
            "WHERE field_id = #{fieldId} ORDER BY sort_order ASC, id ASC")
    List<FormFieldOption> selectByFieldId(@Param("fieldId") Integer fieldId);

    @Select("SELECT id, field_id AS fieldId, option_value AS optionValue, option_label AS optionLabel, " +
            "sort_order AS sortOrder, enabled FROM axuu_form_field_option " +
            "WHERE field_id = #{fieldId} AND enabled = 1 ORDER BY sort_order ASC, id ASC")
    List<FormFieldOption> selectEnabledByFieldId(@Param("fieldId") Integer fieldId);

    @Select("SELECT o.id, o.field_id AS fieldId, o.option_value AS optionValue, o.option_label AS optionLabel, " +
            "o.sort_order AS sortOrder, o.enabled " +
            "FROM axuu_form_field_option o " +
            "INNER JOIN axuu_form_field_config f ON f.id = o.field_id " +
            "WHERE f.main_id = #{mainId} AND o.enabled = 1 " +
            "ORDER BY o.sort_order ASC, o.id ASC")
    List<FormFieldOption> selectEnabledByMainId(@Param("mainId") Integer mainId);

    @Insert("INSERT INTO axuu_form_field_option (field_id, option_value, option_label, sort_order, enabled) " +
            "VALUES (#{fieldId}, #{optionValue}, #{optionLabel}, #{sortOrder}, #{enabled})")
    @Options(useGeneratedKeys = true, keyProperty = "id", keyColumn = "id")
    int insert(FormFieldOption record);

    @Update("UPDATE axuu_form_field_option SET field_id = #{fieldId}, option_value = #{optionValue}, " +
            "option_label = #{optionLabel}, sort_order = #{sortOrder}, enabled = #{enabled} WHERE id = #{id}")
    int updateByPrimaryKey(FormFieldOption record);

    @Delete("DELETE FROM axuu_form_field_option WHERE id = #{id}")
    int deleteByPrimaryKey(@Param("id") Integer id);

    @Delete("DELETE FROM axuu_form_field_option WHERE field_id = #{fieldId}")
    int deleteByFieldId(@Param("fieldId") Integer fieldId);

    @Delete("DELETE FROM axuu_form_field_option WHERE field_id IN " +
            "(SELECT id FROM axuu_form_field_config WHERE main_id = #{mainId})")
    int deleteByMainId(@Param("mainId") Integer mainId);
}
