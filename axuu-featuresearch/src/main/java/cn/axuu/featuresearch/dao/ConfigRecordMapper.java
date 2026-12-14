package cn.axuu.featuresearch.dao;

import cn.axuu.featuresearch.entity.ConfigRecord;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 配置记录表 Mapper（{@code axuu_config_record}）。
 */
public interface ConfigRecordMapper {

    @Select("SELECT id, main_id AS mainId, name, catelog, data, is_default AS isDefault, owner " +
            "FROM axuu_config_record WHERE id = #{id}")
    ConfigRecord selectByPrimaryKey(@Param("id") Integer id);

    @Select("SELECT id, main_id AS mainId, name, catelog, data, is_default AS isDefault, owner " +
            "FROM axuu_config_record WHERE main_id = #{mainId} ORDER BY is_default DESC, id ASC")
    List<ConfigRecord> selectByMainId(@Param("mainId") Integer mainId);

    @Select("SELECT id, main_id AS mainId, name, catelog, data, is_default AS isDefault, owner " +
            "FROM axuu_config_record WHERE main_id = #{mainId} AND catelog = #{catelog} ORDER BY is_default DESC, id ASC")
    List<ConfigRecord> selectByMainIdAndCatelog(@Param("mainId") Integer mainId, @Param("catelog") Integer catelog);

    @Insert("INSERT INTO axuu_config_record (main_id, name, catelog, data, is_default, owner) " +
            "VALUES (#{mainId}, #{name}, #{catelog}, #{data}, #{isDefault}, #{owner})")
    @Options(useGeneratedKeys = true, keyProperty = "id", keyColumn = "id")
    int insert(ConfigRecord record);

    @Update("UPDATE axuu_config_record SET main_id = #{mainId}, name = #{name}, catelog = #{catelog}, " +
            "data = #{data}, is_default = #{isDefault}, owner = #{owner} WHERE id = #{id}")
    int updateByPrimaryKey(ConfigRecord record);

    @Update("UPDATE axuu_config_record SET is_default = 0 WHERE main_id = #{mainId} AND catelog = #{catelog}")
    int clearDefault(@Param("mainId") Integer mainId, @Param("catelog") Integer catelog);

    @Update("UPDATE axuu_config_record SET is_default = 1 WHERE id = #{id}")
    int markAsDefault(@Param("id") Integer id);

    @Delete("DELETE FROM axuu_config_record WHERE id = #{id}")
    int deleteByPrimaryKey(@Param("id") Integer id);

    @Delete("DELETE FROM axuu_config_record WHERE main_id = #{mainId}")
    int deleteByMainId(@Param("mainId") Integer mainId);
}
