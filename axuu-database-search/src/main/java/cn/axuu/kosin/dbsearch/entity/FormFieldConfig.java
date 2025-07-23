package cn.axuu.kosin.dbsearch.entity;

/**
    * 表单字段配置
    */
public class FormFieldConfig {
    /**
    * 主键
    */
    private Integer id;

    /**
    * 表单配置主表ID
    */
    private Integer mainId;

    /**
    * 字段展示编码
    */
    private String attrShowCode;

    /**
    * 数据库字段编码
    */
    private String attrCode;

    /**
    * 字段名称
    */
    private String attrName;

    /**
    * 分类（1:条件; 2:表头; 3:导出）
    */
    private Integer catelog;

    /**
    * 数据类型（文本、日期、数值）
    */
    private String dataType;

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

    public String getAttrShowCode() {
        return attrShowCode;
    }

    public void setAttrShowCode(String attrShowCode) {
        this.attrShowCode = attrShowCode;
    }

    public String getAttrCode() {
        return attrCode;
    }

    public void setAttrCode(String attrCode) {
        this.attrCode = attrCode;
    }

    public String getAttrName() {
        return attrName;
    }

    public void setAttrName(String attrName) {
        this.attrName = attrName;
    }

    public Integer getCatelog() {
        return catelog;
    }

    public void setCatelog(Integer catelog) {
        this.catelog = catelog;
    }

    public String getDataType() {
        return dataType;
    }

    public void setDataType(String dataType) {
        this.dataType = dataType;
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() +
                " [" +
                "Hash = " + hashCode() +
                ", id=" + id +
                ", mainId=" + mainId +
                ", attrShowCode=" + attrShowCode +
                ", attrCode=" + attrCode +
                ", attrName=" + attrName +
                ", catelog=" + catelog +
                ", dataType=" + dataType +
                "]";
    }

    @Override
    public boolean equals(Object that) {
        if (this == that) {
            return true;
        }
        if (that == null) {
            return false;
        }
        if (getClass() != that.getClass()) {
            return false;
        }
        FormFieldConfig other = (FormFieldConfig) that;
        return (this.getId() == null ? other.getId() == null : this.getId().equals(other.getId()))
            && (this.getMainId() == null ? other.getMainId() == null : this.getMainId().equals(other.getMainId()))
            && (this.getAttrShowCode() == null ? other.getAttrShowCode() == null : this.getAttrShowCode().equals(other.getAttrShowCode()))
            && (this.getAttrCode() == null ? other.getAttrCode() == null : this.getAttrCode().equals(other.getAttrCode()))
            && (this.getAttrName() == null ? other.getAttrName() == null : this.getAttrName().equals(other.getAttrName()))
            && (this.getCatelog() == null ? other.getCatelog() == null : this.getCatelog().equals(other.getCatelog()))
            && (this.getDataType() == null ? other.getDataType() == null : this.getDataType().equals(other.getDataType()));
    }

    @Override
    public int hashCode() {
        final int prime = 31;
        int result = 1;
        result = prime * result + ((getId() == null) ? 0 : getId().hashCode());
        result = prime * result + ((getMainId() == null) ? 0 : getMainId().hashCode());
        result = prime * result + ((getAttrShowCode() == null) ? 0 : getAttrShowCode().hashCode());
        result = prime * result + ((getAttrCode() == null) ? 0 : getAttrCode().hashCode());
        result = prime * result + ((getAttrName() == null) ? 0 : getAttrName().hashCode());
        result = prime * result + ((getCatelog() == null) ? 0 : getCatelog().hashCode());
        result = prime * result + ((getDataType() == null) ? 0 : getDataType().hashCode());
        return result;
    }
}