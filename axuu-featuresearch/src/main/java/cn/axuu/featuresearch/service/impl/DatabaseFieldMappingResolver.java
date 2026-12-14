package cn.axuu.featuresearch.service.impl;

import cn.axuu.featuresearch.dao.FormConfigMapper;
import cn.axuu.featuresearch.dao.FormFieldConfigMapper;
import cn.axuu.featuresearch.entity.FormConfig;
import cn.axuu.featuresearch.entity.FormFieldConfig;
import cn.axuu.featuresearch.service.FieldMappingResolver;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 基于数据库元数据表（{@code axuu_form_config} + {@code axuu_form_field_config}）的字段映射解析器。
 * <p>
 * 仅在请求或注解显式指定 {@code tableCode} 时触发查询；若宿主尚未初始化元数据表且未开启严格白名单，
 * 会降级为空映射并回退到驼峰转下划线，保证基础高级搜索开箱可用。
 */
public class DatabaseFieldMappingResolver implements FieldMappingResolver {

    private static final Logger log = LoggerFactory.getLogger(DatabaseFieldMappingResolver.class);
    private static final int CATELOG_CONDITION = 1;

    private final FormConfigMapper formConfigMapper;
    private final FormFieldConfigMapper formFieldConfigMapper;
    private final boolean strictFieldWhitelist;

    public DatabaseFieldMappingResolver(FormConfigMapper formConfigMapper,
                                        FormFieldConfigMapper formFieldConfigMapper,
                                        boolean strictFieldWhitelist) {
        this.formConfigMapper = formConfigMapper;
        this.formFieldConfigMapper = formFieldConfigMapper;
        this.strictFieldWhitelist = strictFieldWhitelist;
    }

    @Override
    public Map<String, String> resolveFieldMapping(String tableCode) {
        if (StringUtils.isBlank(tableCode)) {
            return Collections.emptyMap();
        }
        try {
            FormConfig form = formConfigMapper.selectByCode(tableCode);
            if (form == null || !Integer.valueOf(1).equals(form.getEnabled())) {
                return Collections.emptyMap();
            }
            List<FormFieldConfig> fields = formFieldConfigMapper.selectEnabledByMainIdAndCatelog(form.getId(), CATELOG_CONDITION);
            if (fields == null || fields.isEmpty()) {
                return Collections.emptyMap();
            }
            Map<String, String> mapping = new LinkedHashMap<>();
            for (FormFieldConfig field : fields) {
                if (StringUtils.isNotBlank(field.getAttrCode())) {
                    String dbCol = field.getAttrCode().trim();
                    mapping.put(dbCol, dbCol);
                    if (StringUtils.isNotBlank(field.getAttrShowCode())) {
                        mapping.put(field.getAttrShowCode().trim(), dbCol);
                    }
                }
            }
            return mapping;
        } catch (Exception e) {
            if (strictFieldWhitelist) {
                throw new IllegalStateException("严格白名单模式下读取高级搜索元数据表失败: " + e.getMessage(), e);
            }
            log.debug("读取高级搜索元数据表失败，回退默认字段转换: {}", e.getMessage());
            return Collections.emptyMap();
        }
    }
}
