package cn.axuu.featuresearch.entity;

import java.util.Objects;

/**
 * 配置记录表实体（{@code axuu_config_record}）。
 * <p>
 * 保存用户在前端配置好的常用高级搜索条件方案 JSON、表头展示方案或导出字段方案，支持一键复用与默认方案切换。
 */
public class ConfigRecord {

    /**
     * 主键 ID。
     */
    private Integer id;

    /**
     * 表单配置主表 ID（关联 {@code axuu_form_config.id}）。
     */
    private Integer mainId;

    /**
     * 方案名称（如 {@code 高金额已支付华东订单}）。
     */
    private String name;

    /**
     * 分类（1:条件; 2:表头; 3:导出）。
     */
    private Integer catelog;

    /**
     * 配置 JSON 内容（分类为 1 时即 {@code featureSearch} 递归条件树 JSON）。
     */
    private String data;

    /**
     * 是否为默认方案（1:是; 0:否）。
     */
    private Integer isDefault;

    /**
     * 创建人 / 归属用户标识（可选）。
     */
    private String owner;

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public Integer getMainId() {
        return mainId;
    }

    public void setMainId(Integer mainId) {
        this.mainId = mainId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public Integer getCatelog() {
        return catelog;
    }

    public void setCatelog(Integer catelog) {
        this.catelog = catelog;
    }

    public String getData() {
        return data;
    }

    public void setData(String data) {
        this.data = data;
    }

    public Integer getIsDefault() {
        return isDefault;
    }

    public void setIsDefault(Integer isDefault) {
        this.isDefault = isDefault;
    }

    public String getOwner() {
        return owner;
    }

    public void setOwner(String owner) {
        this.owner = owner;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ConfigRecord)) {
            return false;
        }
        ConfigRecord that = (ConfigRecord) o;
        return Objects.equals(id, that.id)
                && Objects.equals(mainId, that.mainId)
                && Objects.equals(name, that.name)
                && Objects.equals(catelog, that.catelog)
                && Objects.equals(data, that.data)
                && Objects.equals(isDefault, that.isDefault)
                && Objects.equals(owner, that.owner);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, mainId, name, catelog, data, isDefault, owner);
    }

    @Override
    public String toString() {
        return "ConfigRecord{id=" + id + ", mainId=" + mainId + ", name='" + name
                + "', catelog=" + catelog + ", isDefault=" + isDefault + "}";
    }
}
