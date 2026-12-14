package cn.axuu.featuresearch.service;

import cn.axuu.featuresearch.model.FieldMetadata;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 表单字段映射与白名单解析器。
 * <p>
 * 根据表单编码（{@code tableCode}）返回「前端展示字段编码 / 数据库字段编码 -> 数据库真实列名及允许操作符」的元数据映射。
 * 宿主可自定义实现（例如接入 Redis 或权限过滤）；默认实现直接读取 {@code axuu_form_config} 与 {@code axuu_form_field_config} 并带本地缓存。
 */
@FunctionalInterface
public interface FieldMappingResolver {

    /**
     * 无映射解析器（直接回退为驼峰转下划线）。
     */
    FieldMappingResolver NOOP = tableCode -> Collections.emptyMap();

    /**
     * 根据表单编码解析允许检索的字段映射表（key 为前端传入的 column，value 为对应的数据库列名）。
     *
     * @param tableCode 表单编码
     * @return 字段映射表；若未配置表单则返回空 Map
     */
    Map<String, String> resolveFieldMapping(String tableCode);

    /**
     * 根据表单编码解析完整字段元数据（含数据库列名与允许操作符白名单）。
     *
     * @param tableCode 表单编码
     * @return 字段元数据映射表
     */
    default Map<String, FieldMetadata> resolveFieldMetadata(String tableCode) {
        Map<String, String> simple = resolveFieldMapping(tableCode);
        if (simple == null || simple.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, FieldMetadata> result = new LinkedHashMap<>(simple.size());
        simple.forEach((k, v) -> result.put(k, new FieldMetadata(v, Collections.emptySet())));
        return result;
    }

    /**
     * 失效指定表单编码的元数据缓存（无缓存实现可忽略）。
     */
    default void evict(String tableCode) {
    }

    /**
     * 清空全部表单元数据缓存（无缓存实现可忽略）。
     */
    default void evictAll() {
    }
}
