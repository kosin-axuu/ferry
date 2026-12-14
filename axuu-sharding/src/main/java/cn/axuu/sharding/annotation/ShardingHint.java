package cn.axuu.sharding.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 基于 ShardingSphere {@code HintManager} 的声明式强制路由注解（配合 {@code strategy=HINT} 的逻辑表使用）。
 * <p>
 * 支持 SpEL 表达式从方法参数提取路由值，AOP 切面会在方法执行前后自动创建并关闭 {@code HintManager}，防止线程污染。
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface ShardingHint {

    /**
     * 逻辑表名（如 statements）
     */
    String table();

    /**
     * 逻辑槽位号 SpEL（如 {@code "#slot"}，范围 {@code 0..dbCount*tablesPerDb-1}）；
     * 指定后会自动拆分为对应的库索引与表索引
     */
    String slot() default "";

    /**
     * 分库路由值 SpEL（如 {@code "#dbIndex"} 或 {@code "'ds_0'"}）
     */
    String dbValue() default "";

    /**
     * 分表路由值 SpEL（如 {@code "#tableIndex"} 或 {@code "'statements_03'"}）
     */
    String tableValue() default "";

    /**
     * 是否仅路由数据源（对应 {@code HintManager.setDataSourceName}）
     */
    boolean databaseOnly() default false;
}
