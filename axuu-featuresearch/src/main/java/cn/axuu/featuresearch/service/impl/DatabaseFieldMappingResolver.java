package cn.axuu.featuresearch.service.impl;

import cn.axuu.featuresearch.dao.FormConfigMapper;
import cn.axuu.featuresearch.dao.FormFieldConfigMapper;
import cn.axuu.featuresearch.dao.FormFieldOptionMapper;
import cn.axuu.featuresearch.entity.FormConfig;
import cn.axuu.featuresearch.entity.FormFieldConfig;
import cn.axuu.featuresearch.entity.FormFieldOption;
import cn.axuu.featuresearch.model.FieldMetadata;
import cn.axuu.featuresearch.service.FieldMappingResolver;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 基于数据库元数据表（{@code axuu_form_config} + {@code axuu_form_field_config}）的字段映射解析器，
 * 内置带 TTL 的本地内存缓存以消除每次列表查询重复查库开销，并支持元数据变更时主动失效。
 */
public class DatabaseFieldMappingResolver implements FieldMappingResolver {

    public static final long DEFAULT_CACHE_TTL_SECONDS = 60L;

    private static final Logger log = LoggerFactory.getLogger(DatabaseFieldMappingResolver.class);
    private static final int CATELOG_CONDITION = 1;

    private final FormConfigMapper formConfigMapper;
    private final FormFieldConfigMapper formFieldConfigMapper;
    private final FormFieldOptionMapper formFieldOptionMapper;
    private final boolean strictFieldWhitelist;
    private final long cacheTtlMillis;
    private final ConcurrentHashMap<String, CacheEntry> cache = new ConcurrentHashMap<>();

    public DatabaseFieldMappingResolver(FormConfigMapper formConfigMapper,
                                        FormFieldConfigMapper formFieldConfigMapper,
                                        boolean strictFieldWhitelist) {
        this(formConfigMapper, formFieldConfigMapper, null, strictFieldWhitelist, DEFAULT_CACHE_TTL_SECONDS);
    }

    public DatabaseFieldMappingResolver(FormConfigMapper formConfigMapper,
                                        FormFieldConfigMapper formFieldConfigMapper,
                                        boolean strictFieldWhitelist,
                                        long cacheTtlSeconds) {
        this(formConfigMapper, formFieldConfigMapper, null, strictFieldWhitelist, cacheTtlSeconds);
    }

    public DatabaseFieldMappingResolver(FormConfigMapper formConfigMapper,
                                        FormFieldConfigMapper formFieldConfigMapper,
                                        FormFieldOptionMapper formFieldOptionMapper,
                                        boolean strictFieldWhitelist,
                                        long cacheTtlSeconds) {
        this.formConfigMapper = formConfigMapper;
        this.formFieldConfigMapper = formFieldConfigMapper;
        this.formFieldOptionMapper = formFieldOptionMapper;
        this.strictFieldWhitelist = strictFieldWhitelist;
        this.cacheTtlMillis = cacheTtlSeconds > 0 ? cacheTtlSeconds * 1000L : 0L;
    }

    @Override
    public Map<String, String> resolveFieldMapping(String tableCode) {
        Map<String, FieldMetadata> metadata = resolveFieldMetadata(tableCode);
        if (metadata.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> result = new LinkedHashMap<>(metadata.size());
        metadata.forEach((k, v) -> result.put(k, v.getDbColumn()));
        return result;
    }

    @Override
    public Map<String, FieldMetadata> resolveFieldMetadata(String tableCode) {
        if (StringUtils.isBlank(tableCode)) {
            return Collections.emptyMap();
        }
        String key = tableCode.trim();
        if (cacheTtlMillis > 0) {
            CacheEntry cached = cache.get(key);
            if (cached != null && !cached.isExpired(System.currentTimeMillis())) {
                return cached.metadata;
            }
        }
        Map<String, FieldMetadata> loaded = loadFromDatabase(key);
        if (cacheTtlMillis > 0) {
            cache.put(key, new CacheEntry(loaded, System.currentTimeMillis() + cacheTtlMillis));
        }
        return loaded;
    }

    @Override
    public void evict(String tableCode) {
        if (StringUtils.isNotBlank(tableCode)) {
            cache.remove(tableCode.trim());
        }
    }

    @Override
    public void evictAll() {
        cache.clear();
    }

    private Map<String, FieldMetadata> loadFromDatabase(String tableCode) {
        try {
            FormConfig form = formConfigMapper.selectByCode(tableCode);
            if (form == null || !Integer.valueOf(1).equals(form.getEnabled())) {
                return Collections.emptyMap();
            }
            List<FormFieldConfig> fields = formFieldConfigMapper.selectEnabledByMainIdAndCatelog(form.getId(), CATELOG_CONDITION);
            if (fields == null || fields.isEmpty()) {
                return Collections.emptyMap();
            }
            Map<Integer, Map<String, String>> labelToValueByField = loadLabelToValueMap(form.getId());
            Map<String, FieldMetadata> mapping = new LinkedHashMap<>();
            for (FormFieldConfig field : fields) {
                if (StringUtils.isNotBlank(field.getAttrCode())) {
                    String dbCol = field.getAttrCode().trim();
                    Set<String> allowedOps = parseAllowedOperators(field.getOperators());
                    Map<String, String> labelToValue = field.getId() != null
                            ? labelToValueByField.getOrDefault(field.getId(), Collections.emptyMap())
                            : Collections.emptyMap();
                    FieldMetadata meta = new FieldMetadata(dbCol, field.getDataType(), allowedOps, labelToValue);
                    mapping.put(dbCol, meta);
                    if (StringUtils.isNotBlank(field.getAttrShowCode())) {
                        mapping.put(field.getAttrShowCode().trim(), meta);
                    }
                }
            }
            return Collections.unmodifiableMap(mapping);
        } catch (Exception e) {
            if (strictFieldWhitelist) {
                throw new IllegalStateException("严格白名单模式下读取高级搜索元数据表失败: " + e.getMessage(), e);
            }
            log.debug("读取高级搜索元数据表失败，回退默认字段转换: {}", e.getMessage());
            return Collections.emptyMap();
        }
    }

    private Map<Integer, Map<String, String>> loadLabelToValueMap(Integer mainId) {
        if (formFieldOptionMapper == null || mainId == null) {
            return Collections.emptyMap();
        }
        try {
            List<FormFieldOption> options = formFieldOptionMapper.selectEnabledByMainId(mainId);
            if (options == null || options.isEmpty()) {
                return Collections.emptyMap();
            }
            Map<Integer, Map<String, String>> grouped = new LinkedHashMap<>();
            for (FormFieldOption opt : options) {
                if (opt.getFieldId() != null
                        && StringUtils.isNotBlank(opt.getOptionLabel())
                        && StringUtils.isNotBlank(opt.getOptionValue())) {
                    grouped.computeIfAbsent(opt.getFieldId(), k -> new LinkedHashMap<>())
                            .put(opt.getOptionLabel().trim(), opt.getOptionValue().trim());
                }
            }
            return grouped;
        } catch (Exception e) {
            // 兼容尚未建 axuu_form_field_option 表的旧接入方
            log.debug("读取 axuu_form_field_option 失败，跳过字段中文标签映射: {}", e.getMessage());
            return Collections.emptyMap();
        }
    }

    private Set<String> parseAllowedOperators(String operators) {
        if (StringUtils.isBlank(operators)) {
            return Collections.emptySet();
        }
        Set<String> set = new LinkedHashSet<>();
        for (String part : operators.split(",")) {
            String normalized = part.trim().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
            if (!normalized.isEmpty()) {
                set.add(normalized);
            }
        }
        return set;
    }

    private static final class CacheEntry {

        private final Map<String, FieldMetadata> metadata;
        private final long expireAtMillis;

        private CacheEntry(Map<String, FieldMetadata> metadata, long expireAtMillis) {
            this.metadata = metadata;
            this.expireAtMillis = expireAtMillis;
        }

        Map<String, FieldMetadata> metadata() {
            return metadata;
        }

        boolean isExpired(long now) {
            return now >= expireAtMillis;
        }
    }
}
