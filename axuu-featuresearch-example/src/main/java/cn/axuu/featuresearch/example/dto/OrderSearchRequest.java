package cn.axuu.featuresearch.example.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * 订单列表常规搜索入参 DTO。
 * <p>
 * 注意：业务 DTO 完全不需要声明 {@code featureSearch} 字段，只需忽略未知字段即可；
 * {@code featureSearch} 由 {@code axuu-featuresearch} 拦截器从缓存请求体透明提取并自动拼接至 DAO 层 SQL。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class OrderSearchRequest {

    /**
     * 页面顶部普通搜索框：关键词（匹配订单号或客户名称）。
     */
    private String keyword;

    /**
     * 页面顶部普通搜索框：多选业务分类（用于演示 XML {@code <foreach>} 与高级搜索叠加）。
     */
    private List<String> categories;

    private Integer pageNum = 1;
    private Integer pageSize = 10;

    public String getKeyword() {
        return keyword;
    }

    public void setKeyword(String keyword) {
        this.keyword = keyword;
    }

    public List<String> getCategories() {
        return categories;
    }

    public void setCategories(List<String> categories) {
        this.categories = categories;
    }

    public Integer getPageNum() {
        return pageNum == null || pageNum < 1 ? 1 : pageNum;
    }

    public void setPageNum(Integer pageNum) {
        this.pageNum = pageNum;
    }

    public Integer getPageSize() {
        return pageSize == null || pageSize < 1 ? 10 : pageSize;
    }

    public void setPageSize(Integer pageSize) {
        this.pageSize = pageSize;
    }
}
