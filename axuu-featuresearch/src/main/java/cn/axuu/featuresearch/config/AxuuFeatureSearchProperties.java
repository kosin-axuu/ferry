package cn.axuu.featuresearch.config;

import cn.axuu.featuresearch.filter.RequestCachingFilter;
import cn.axuu.featuresearch.service.impl.DatabaseFieldMappingResolver;
import cn.axuu.featuresearch.util.FeatureSearchSqlBuilder;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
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
     * 单个 IN / NOT IN / 多值 LIKE 条件允许的最大元素个数，默认 500。
     */
    private int maxInValues = FeatureSearchSqlBuilder.DEFAULT_MAX_IN_VALUES;

    /**
     * 是否强制启用表单字段白名单校验（开启后，指定 tableCode 时仅允许 axuu_form_field_config 中已启用的字段参与检索）。
     */
    private boolean strictFieldWhitelist = false;

    /**
     * 是否在服务端强校验操作符必须在 axuu_form_field_config.operators 允许范围内（默认关闭）。
     */
    private boolean strictFieldOperators = false;

    /**
     * 是否仅在请求携带触发 Header（默认 {@code X-Feature-Search}）时才缓存 JSON 请求体，
     * 生产高并发写接口场景可开启以彻底避免无关请求的请求体内存拷贝（默认关闭，保持零门槛开箱可用）。
     */
    private boolean requireTriggerHeader = false;

    /**
     * 触发请求体缓存的请求头名称（仅当 {@code requireTriggerHeader=true} 时生效）。
     */
    private String triggerHeaderName = RequestCachingFilter.DEFAULT_TRIGGER_HEADER;

    /**
     * 表单元数据本地内存缓存有效期（秒），默认 60 秒；设为 0 或负数关闭缓存。
     */
    private long metadataCacheTtlSeconds = DatabaseFieldMappingResolver.DEFAULT_CACHE_TTL_SECONDS;

    /**
     * RequestCachingFilter 拦截的 Servlet URL 匹配模式（默认 {@code /*}）。
     */
    private List<String> filterUrlPatterns = new ArrayList<>(Collections.singletonList("/*"));

    /**
     * Spring MVC 拦截器生效路径（默认 {@code /**}）。
     */
    private List<String> interceptorPathPatterns = new ArrayList<>(Collections.singletonList("/**"));

    /**
     * Spring MVC 拦截器排除路径。
     */
    private List<String> interceptorExcludePatterns = new ArrayList<>(Arrays.asList("/error", "/actuator/**"));

    /**
     * 是否自动注册元数据管理 Mapper 与 Service（默认开启）。
     */
    private boolean metadataEnabled = true;

    /**
     * 是否自动暴露元数据管理 REST API（默认开启）。
     */
    private boolean metadataApiEnabled = true;

    /**
     * 元数据三表使用的 SqlSessionFactory Bean 名称（多数据源/分库分表共存时可显式指定，留空则优先选 {@code sqlSessionFactory}）。
     */
    private String metadataSqlSessionFactory = "";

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

    public int getMaxInValues() {
        return maxInValues;
    }

    public void setMaxInValues(int maxInValues) {
        this.maxInValues = maxInValues;
    }

    public boolean isStrictFieldWhitelist() {
        return strictFieldWhitelist;
    }

    public void setStrictFieldWhitelist(boolean strictFieldWhitelist) {
        this.strictFieldWhitelist = strictFieldWhitelist;
    }

    public boolean isStrictFieldOperators() {
        return strictFieldOperators;
    }

    public void setStrictFieldOperators(boolean strictFieldOperators) {
        this.strictFieldOperators = strictFieldOperators;
    }

    public boolean isRequireTriggerHeader() {
        return requireTriggerHeader;
    }

    public void setRequireTriggerHeader(boolean requireTriggerHeader) {
        this.requireTriggerHeader = requireTriggerHeader;
    }

    public String getTriggerHeaderName() {
        return triggerHeaderName;
    }

    public void setTriggerHeaderName(String triggerHeaderName) {
        this.triggerHeaderName = triggerHeaderName;
    }

    public long getMetadataCacheTtlSeconds() {
        return metadataCacheTtlSeconds;
    }

    public void setMetadataCacheTtlSeconds(long metadataCacheTtlSeconds) {
        this.metadataCacheTtlSeconds = metadataCacheTtlSeconds;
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

    public String getMetadataSqlSessionFactory() {
        return metadataSqlSessionFactory;
    }

    public void setMetadataSqlSessionFactory(String metadataSqlSessionFactory) {
        this.metadataSqlSessionFactory = metadataSqlSessionFactory;
    }

    public String getMetadataApiPrefix() {
        return metadataApiPrefix;
    }

    public void setMetadataApiPrefix(String metadataApiPrefix) {
        this.metadataApiPrefix = metadataApiPrefix;
    }
}
