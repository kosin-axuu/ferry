package cn.axuu.sharding.config;

import cn.axuu.sharding.aop.ShardingHintAspect;
import cn.axuu.sharding.support.AxuuShardingFactory;
import cn.axuu.sharding.support.ShardingPhysicalTemplate;
import cn.axuu.sharding.support.ShardingRouter;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.util.StringUtils;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code axuu-sharding} 可选 Spring Boot 自动装配入口。
 * <p>
 * 底层复用纯 Java 工厂 {@link AxuuShardingFactory}，所有注册 Bean 均使用 {@code axuuSharding*}
 * 独立名称且不标注 {@code @Primary}，与宿主应用主库 JPA / MyBatis-Plus 彻底物理隔离，同时兼容 Spring Boot 3.x 与 4.x。
 */
@AutoConfiguration(afterName = {
        "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration",
        "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration"
})
@EnableConfigurationProperties(AxuuShardingProperties.class)
@ConditionalOnProperty(prefix = "axuu.sharding", name = "enabled", havingValue = "true")
public class AxuuShardingAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(AxuuShardingAutoConfiguration.class);

    @Bean(name = AxuuShardingBeanNames.ROUTER)
    @ConditionalOnMissingBean(name = AxuuShardingBeanNames.ROUTER)
    public ShardingRouter axuuShardingRouter(AxuuShardingProperties properties) {
        return new ShardingRouter(properties);
    }

    @Bean(name = AxuuShardingBeanNames.PHYSICAL_DATA_SOURCES)
    @ConditionalOnMissingBean(name = AxuuShardingBeanNames.PHYSICAL_DATA_SOURCES)
    public PhysicalDataSourceRegistry axuuShardingPhysicalDataSources(AxuuShardingProperties properties) {
        Map<String, DataSource> map = AxuuShardingFactory.createPhysicalDataSources(properties);
        log.info("axuu-sharding 已初始化 {} 个物理分片数据源: {}", map.size(), map.keySet());
        return new PhysicalDataSourceRegistry(map);
    }

    @Bean(name = AxuuShardingBeanNames.DATA_SOURCE)
    @ConditionalOnMissingBean(name = AxuuShardingBeanNames.DATA_SOURCE)
    public DataSource axuuShardingDataSource(
            AxuuShardingProperties properties,
            @Qualifier(AxuuShardingBeanNames.PHYSICAL_DATA_SOURCES) PhysicalDataSourceRegistry registry) throws SQLException {
        log.info("axuu-sharding 正在构建 ShardingSphere 5.4.0 数据源，逻辑分片表: {}", properties.getTables().keySet());
        return AxuuShardingFactory.createShardingDataSource(properties, registry.getDataSources());
    }

    @Bean(name = AxuuShardingBeanNames.PHYSICAL_TEMPLATE)
    @ConditionalOnMissingBean(name = AxuuShardingBeanNames.PHYSICAL_TEMPLATE)
    public ShardingPhysicalTemplate axuuShardingPhysicalTemplate(
            @Qualifier(AxuuShardingBeanNames.ROUTER) ShardingRouter router,
            @Qualifier(AxuuShardingBeanNames.PHYSICAL_DATA_SOURCES) PhysicalDataSourceRegistry registry) {
        return new ShardingPhysicalTemplate(router, registry.getDataSources());
    }

    @Bean(name = AxuuShardingBeanNames.TRANSACTION_MANAGER)
    @ConditionalOnMissingBean(name = AxuuShardingBeanNames.TRANSACTION_MANAGER)
    public PlatformTransactionManager axuuShardingTransactionManager(
            @Qualifier(AxuuShardingBeanNames.DATA_SOURCE) DataSource shardingDataSource) {
        return new DataSourceTransactionManager(shardingDataSource);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass({SqlSessionFactoryBean.class, SqlSessionTemplate.class})
    static class MyBatisConfiguration {

        @Bean(name = AxuuShardingBeanNames.SQL_SESSION_FACTORY)
        @ConditionalOnMissingBean(name = AxuuShardingBeanNames.SQL_SESSION_FACTORY)
        public SqlSessionFactory axuuShardingSqlSessionFactory(
                @Qualifier(AxuuShardingBeanNames.DATA_SOURCE) DataSource shardingDataSource,
                AxuuShardingProperties properties) throws Exception {
            SqlSessionFactoryBean factoryBean = new SqlSessionFactoryBean();
            factoryBean.setDataSource(shardingDataSource);

            AxuuShardingProperties.MyBatisProps mb = properties.getMybatis();
            org.apache.ibatis.session.Configuration mybatisConfig = new org.apache.ibatis.session.Configuration();
            mybatisConfig.setMapUnderscoreToCamelCase(mb.isMapUnderscoreToCamelCase());
            factoryBean.setConfiguration(mybatisConfig);

            if (StringUtils.hasText(mb.getTypeAliasesPackage())) {
                factoryBean.setTypeAliasesPackage(mb.getTypeAliasesPackage());
            }
            if (mb.getMapperLocations() != null && !mb.getMapperLocations().isEmpty()) {
                PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
                List<Resource> resources = new ArrayList<>();
                for (String location : mb.getMapperLocations()) {
                    if (StringUtils.hasText(location)) {
                        resources.addAll(Arrays.asList(resolver.getResources(location.trim())));
                    }
                }
                if (!resources.isEmpty()) {
                    factoryBean.setMapperLocations(resources.toArray(new Resource[0]));
                }
            }
            return factoryBean.getObject();
        }

        @Bean(name = AxuuShardingBeanNames.SQL_SESSION_TEMPLATE)
        @ConditionalOnMissingBean(name = AxuuShardingBeanNames.SQL_SESSION_TEMPLATE)
        public SqlSessionTemplate axuuShardingSqlSessionTemplate(
                @Qualifier(AxuuShardingBeanNames.SQL_SESSION_FACTORY) SqlSessionFactory sqlSessionFactory) {
            return new SqlSessionTemplate(sqlSessionFactory);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.aspectj.lang.annotation.Aspect")
    static class HintAopConfiguration {

        @Bean
        @ConditionalOnMissingBean
        public ShardingHintAspect axuuShardingHintAspect(
                @Qualifier(AxuuShardingBeanNames.ROUTER) ShardingRouter router) {
            return new ShardingHintAspect(router);
        }
    }

    /**
     * 物理数据源注册表，容器关闭时自动释放所有 HikariCP 连接池。
     */
    public static class PhysicalDataSourceRegistry implements DisposableBean {

        private final Map<String, DataSource> dataSources;

        public PhysicalDataSourceRegistry(Map<String, DataSource> dataSources) {
            this.dataSources = Collections.unmodifiableMap(new LinkedHashMap<>(dataSources));
        }

        public Map<String, DataSource> getDataSources() {
            return dataSources;
        }

        @Override
        public void destroy() {
            dataSources.forEach((name, ds) -> {
                if (ds instanceof AutoCloseable closeable) {
                    try {
                        closeable.close();
                    } catch (Exception e) {
                        log.warn("关闭物理分片数据源 [{}] 失败: {}", name, e.getMessage());
                    }
                }
            });
        }
    }
}
