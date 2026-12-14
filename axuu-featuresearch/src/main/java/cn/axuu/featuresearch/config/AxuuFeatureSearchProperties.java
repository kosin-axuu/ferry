package cn.axuu.featuresearch.config;

import cn.axuu.featuresearch.filter.RequestCachingFilter;
import cn.axuu.featuresearch.util.FeatureSearchSqlBuilder;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * 高级搜索组件配置属性（前缀 {@code axuu.featuresearch}）。
 */
@ConfigurationProperties(prefix = "axuu.featuresearch")
public class AxuuFeatureSearchProperties {

    /**
     * 是否启用 axuu-featuresearch 自动装配。
     */
    private boolean enabled = true;

    /**
     * 请求体内存缓存字节上限，默认 1MB（超过此值自动回退透传以防止 OOM）。
     */
    private int maxCacheBytes = RequestCachingFilter.DEFAULT_MAX_CACHE_BYTES;

    /**
     * 递归条件树最大嵌套深度，默认 16。
     */
    private int maxDepth = FeatureSearchSqlBuilder.DEFAULT_MAX_DEPTH;

    /**
     * 单次查询最大条件数量，默认 100。
     */
    private int maxConditions = FeatureSearchSqlBuilder.DEFAULT_MAX_CONDITIONS;

    /**
     * 是否强制启用表单字段白名单校验（开启后，指定 tableCode 时仅允许 axuu_form_field_config 中已启用的字段参与检索）。
     */
    private boolean strictFieldWhitelist = false;

    /**
     * RequestCachingFilter 拦截的 Servlet URL 匹配模式（默认 {@code /*}）。
     */
    private List<String> filterUrlPatterns = new ArrayList<>(List.of("/*"));

    /**
     * Spring MVC 拦截器生效路径（默认 {@code /**}）。
     */
    private List<String> interceptorPathPatterns = new ArrayList<>(List.of("/**"));

    /**
     * Spring MVC 拦截器排除路径。
     */
    private List<String> interceptorExcludePatterns = new ArrayList<>(List.of("/error", "/actuator/**"));

    /**
     * 是否自动注册元数据管理 Mapper 与 Service（默认开启）。
     */
    private boolean metadataEnabled = true;

    /**
     * 是否自动暴露元数据管理 REST API（默认开启）。
     */
    private boolean metadataApiEnabled = true;

    /**
     * 元数据管理 REST API 路径前缀。
     */
    private String metadataApiPrefix = "/axuu/featuresearch";

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getMaxCacheBytes() {
        return maxCacheBytes;
    }

    public void setMaxCacheBytes(int maxCacheBytes) {
        this.maxCacheBytes = maxCacheBytes;
    }

    public int getMaxDepth() {
        return maxDepth;
    }

    public void setMaxDepth(int maxDepth) {
        this.maxDepth = maxDepth;
    }

    public int getMaxConditions() {
        return maxConditions;
    }

    public void setMaxConditions(int maxConditions) {
        this.maxConditions = maxConditions;
    }

    public boolean isStrictFieldWhitelist() {
        return strictFieldWhitelist;
    }

    public void setStrictFieldWhitelist(boolean strictFieldWhitelist) {
        this.strictFieldWhitelist = strictFieldWhitelist;
    }

    public List<String> getFilterUrlPatterns() {
        return filterUrlPatterns;
    }

    public void setFilterUrlPatterns(List<String> filterUrlPatterns) {
        this.filterUrlPatterns = filterUrlPatterns;
    }

    public List<String> getInterceptorPathPatterns() {
        return interceptorPathPatterns;
    }

    public void setInterceptorPathPatterns(List<String> interceptorPathPatterns) {
        this.interceptorPathPatterns = interceptorPathPatterns;
    }

    public List<String> getInterceptorExcludePatterns() {
        return interceptorExcludePatterns;
    }

    public void setInterceptorExcludePatterns(List<String> interceptorExcludePatterns) {
        this.interceptorExcludePatterns = interceptorExcludePatterns;
    }

    public boolean isMetadataEnabled() {
        return metadataEnabled;
    }

    public void setMetadataEnabled(boolean metadataEnabled) {
        this.metadataEnabled = metadataEnabled;
    }

    public boolean isMetadataApiEnabled() {
        return metadataApiEnabled;
    }

    public void setMetadataApiEnabled(boolean metadataApiEnabled) {
        this.metadataApiEnabled = metadataApiEnabled;
    }

    public String getMetadataApiPrefix() {
        return metadataApiPrefix;
    }

    public void setMetadataApiPrefix(String metadataApiPrefix) {
        this.metadataApiPrefix = metadataApiPrefix;
    }
}
