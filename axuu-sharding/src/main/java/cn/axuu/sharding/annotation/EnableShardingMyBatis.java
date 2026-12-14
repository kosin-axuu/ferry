package cn.axuu.sharding.annotation;

import cn.axuu.sharding.config.AxuuShardingBeanNames;
import cn.axuu.sharding.config.ShardingMyBatisRegistrar;
import org.springframework.context.annotation.Import;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 声明式绑定原生 MyBatis Mapper 包到 ShardingSphere 隔离分片数据源。
 * <p>
 * 仅扫描指定包下的分片 Mapper 并注入 {@code axuuShardingSqlSessionTemplate}，
 * 完全不干扰宿主应用原有的 JPA 或 MyBatis-Plus 主库配置。
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Import(ShardingMyBatisRegistrar.class)
public @interface EnableShardingMyBatis {

    /**
     * 等同于 {@link #basePackages()}
     */
    String[] value() default {};

    /**
     * 分片原生 MyBatis Mapper 所在包路径
     */
    String[] basePackages() default {};

    /**
     * 类型安全的方式指定 Mapper 扫描基包
     */
    Class<?>[] basePackageClasses() default {};

    /**
     * 目标 SqlSessionTemplate Bean 名称，默认指向 Starter 装配的隔离分片模板
     */
    String sqlSessionTemplateRef() default AxuuShardingBeanNames.SQL_SESSION_TEMPLATE;
}
