package cn.axuu.featuresearch.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标记需要启用高级动态搜索的 MyBatis Mapper 查询方法。
 * <p>
 * 当请求上下文（{@code FeatureSearchThreadLocal}）中存在有效的 {@code featureSearch} 条件树时，
 * MyBatis 拦截器会自动将原始查询包装为子查询，并以参数化占位符的方式追加 WHERE 条件。
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RequireComplex {

    /**
     * 保留兼容属性：条件参数位置标识（可选）。
     */
    String position() default "";

    /**
     * 关联的表单配置编码（对应 {@code axuu_form_config.code}）。
     * <p>
     * 当请求未显式传入 {@code tableCode} 时作为兜底编码，用于字段映射与白名单校验。
     */
    String tableCode() default "";

    /**
     * 外层包装子查询的别名，默认 {@code axuu_ds}。
     */
    String alias() default "axuu_ds";
}
