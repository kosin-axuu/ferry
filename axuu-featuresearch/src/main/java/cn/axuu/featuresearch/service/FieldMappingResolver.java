package cn.axuu.featuresearch.service;

import java.util.Collections;
import java.util.Map;

/**
 * 表单字段映射与白名单解析器。
 * <p>
 * 根据表单编码（{@code tableCode}）返回「前端展示字段编码 / 数据库字段编码 -> 数据库真实列名」的映射关系。
 * 宿主可自定义实现（例如接入缓存或权限过滤）；默认实现直接读取 {@code axuu_form_config} 与 {@code axuu_form_field_config}。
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
}
