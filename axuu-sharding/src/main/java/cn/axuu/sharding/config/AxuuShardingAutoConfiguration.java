package cn.axuu.sharding.config;

import cn.axuu.sharding.aop.ShardingHintAspect;
import cn.axuu.sharding.dialect.DatabaseDialect;
import cn.axuu.sharding.gray.AxuuGrayRoutingInterceptor;
import cn.axuu.sharding.gray.AxuuRoutingDataSource;
import cn.axuu.sharding.gray.GrayRoutingManager;
import cn.axuu.sharding.support.AxuuShardingFactory;
import cn.axuu.sharding.support.ShardingPhysicalTemplate;
import cn.axuu.sharding.support.ShardingRouter;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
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
 * 独立名称且不标注 {@code @Primary}，与宿主应用主库 MyBatis-Plus / JPA 彻底物理隔离，同时兼容 Spring Boot 2.7 / JDK 8。
 * <p>
 * 支持：
 * <ul>
 *   <li>9 种主流数据库方言自动识别（MySQL / MariaDB / PostgreSQL / SQL Server / Oracle / 达梦 / 金仓 / openGauss / H2）；</li>
 *   <li>细粒度灰度与读写分离路由（{@link GrayRoutingManager} + {@link AxuuRoutingDataSource} + {@link AxuuGrayRoutingInterceptor}）。</li>
 * </ul>
 */
@AutoConfiguration(afterName = {
        "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration",
        "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration"
})
@EnableConfigurationProperties(AxuuShardingProperties.class)
@ConditionalOnProperty(prefix = "axuu.sharding", name = "enabled", havingValue = "true")
public class AxuuShardingAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(AxuuShardingAutoConfiguration.class);

    @Bean(name = AxuuShardingBeanNames.DATABASE_DIALECT)
    @ConditionalOnMissingBean(name = AxuuShardingBeanNames.DATABASE_DIALECT)
    public DatabaseDialect axuuShardingDatabaseDialect(AxuuShardingProperties properties) {
        DatabaseDialect dialect = AxuuShardingFactory.resolveDialect(properties);
        log.info("axuu-sharding 识别数据库方言: {}", dialect);
        return dialect;
    }

    @Bean(name = AxuuShardingBeanNames.ROUTER)
    @ConditionalOnMissingBean(name = AxuuShardingBeanNames.ROUTER)
    public ShardingRouter axuuShardingRouter(AxuuShardingProperties properties) {
        return new ShardingRouter(properties);
    }

    @Bean(name = AxuuShardingBeanNames.GRAY_ROUTING_MANAGER)
    @ConditionalOnMissingBean(name = AxuuShardingBeanNames.GRAY_ROUTING_MANAGER)
    public GrayRoutingManager axuuShardingGrayRoutingManager(AxuuShardingProperties properties) {
        return AxuuShardingFactory.createGrayRoutingManager(properties);
    }

    @Bean(name = AxuuShardingBeanNames.PHYSICAL_DATA_SOURCES)
    @ConditionalOnMissingBean(name = AxuuShardingBeanNames.PHYSICAL_DATA_SOURCES)
    public PhysicalDataSourceRegistry axuuShardingPhysicalDataSources(AxuuShardingProperties properties) {
        Map<String, DataSource> map = AxuuShardingFactory.createPhysicalDataSources(properties);
        DataSource dedicatedLegacy = null;
        if (properties.getLegacyDatasource() != null
                && StringUtils.hasText(properties.getLegacyDatasource().getJdbcUrl())) {
            dedicatedLegacy = AxuuShardingFactory.createHikariDataSource(
                    "legacy", properties.getLegacyDatasource(), properties.getDatabaseType());
            log.info("axuu-sharding 已初始化独立老库数据源 [legacy]");
        }
        log.info("axuu-sharding 已初始化 {} 个物理分片数据源: {}", map.size(), map.keySet());
        return new PhysicalDataSourceRegistry(map, dedicatedLegacy);
    }

    @Bean(name = AxuuShardingBeanNames.DATA_SOURCE)
    @ConditionalOnMissingBean(name = AxuuShardingBeanNames.DATA_SOURCE)
    public DataSource axuuShardingDataSource(
            AxuuShardingProperties properties,
            @Qualifier(AxuuShardingBeanNames.PHYSICAL_DATA_SOURCES) PhysicalDataSourceRegistry registry) throws SQLException {
        log.info("axuu-sharding 正在构建 ShardingSphere 5.4.0 数据源，逻辑分片表: {}", properties.getTables().keySet());
        return AxuuShardingFactory.createShardingDataSource(properties, registry.getDataSources());
    }

    @Bean(name = AxuuShardingBeanNames.ROUTING_DATA_SOURCE)
    @ConditionalOnMissingBean(name = AxuuShardingBeanNames.ROUTING_DATA_SOURCE)
    public AxuuRoutingDataSource axuuShardingRoutingDataSource(
            AxuuShardingProperties properties,
            @Qualifier(AxuuShardingBeanNames.DATA_SOURCE) DataSource shardingDataSource,
            @Qualifier(AxuuShardingBeanNames.PHYSICAL_DATA_SOURCES) PhysicalDataSourceRegistry registry,
            ObjectProvider<DataSource> primaryDataSourceProvider) {
        DataSource legacyDs = registry.getDedicatedLegacyDataSource();
        if (legacyDs == null && properties.getGray() != null && properties.getGray().isUsePrimaryAsLegacy()) {
            DataSource candidate = primaryDataSourceProvider.getIfAvailable();
            if (candidate != null && candidate != shardingDataSource && !(candidate instanceof AxuuRoutingDataSource)) {
                legacyDs = candidate;
            }
        }
        log.info("axuu-sharding 双轨路由数据源就绪: hasLegacyDataSource={}, grayEnabled={}",
                legacyDs != null, properties.getGray() != null && properties.getGray().isEnabled());
        return new AxuuRoutingDataSource(shardingDataSource, legacyDs);
    }

    @Bean(name = AxuuShardingBeanNames.PHYSICAL_TEMPLATE)
    @ConditionalOnMissingBean(name = AxuuShardingBeanNames.PHYSICAL_TEMPLATE)
    public ShardingPhysicalTemplate axuuShardingPhysicalTemplate(
            @Qualifier(AxuuShardingBeanNames.ROUTER) ShardingRouter router,
            @Qualifier(AxuuShardingBeanNames.PHYSICAL_DATA_SOURCES) PhysicalDataSourceRegistry registry,
            @Qualifier(AxuuShardingBeanNames.DATABASE_DIALECT) DatabaseDialect dialect) {
        return new ShardingPhysicalTemplate(router, registry.getDataSources(), dialect);
    }

    @Bean(name = AxuuShardingBeanNames.TRANSACTION_MANAGER)
    @ConditionalOnMissingBean(name = AxuuShardingBeanNames.TRANSACTION_MANAGER)
    public PlatformTransactionManager axuuShardingTransactionManager(
            @Qualifier(AxuuShardingBeanNames.ROUTING_DATA_SOURCE) AxuuRoutingDataSource routingDataSource) {
        return new DataSourceTransactionManager(routingDataSource);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass({SqlSessionFactoryBean.class, SqlSessionTemplate.class})
    static class MyBatisConfiguration {

        @Bean(name = AxuuShardingBeanNames.SQL_SESSION_FACTORY)
        @ConditionalOnMissingBean(name = AxuuShardingBeanNames.SQL_SESSION_FACTORY)
        public SqlSessionFactory axuuShardingSqlSessionFactory(
                @Qualifier(AxuuShardingBeanNames.ROUTING_DATA_SOURCE) AxuuRoutingDataSource routingDataSource,
                @Qualifier(AxuuShardingBeanNames.GRAY_ROUTING_MANAGER) GrayRoutingManager grayRoutingManager,
                AxuuShardingProperties properties) throws Exception {
            SqlSessionFactoryBean factoryBean = new SqlSessionFactoryBean();
            factoryBean.setDataSource(routingDataSource);

            AxuuShardingProperties.MyBatisProps mb = properties.getMybatis();
            org.apache.ibatis.session.Configuration mybatisConfig = new org.apache.ibatis.session.Configuration();
            mybatisConfig.setMapUnderscoreToCamelCase(mb.isMapUnderscoreToCamelCase());
            factoryBean.setConfiguration(mybatisConfig);

            if (properties.getGray() != null && properties.getGray().isEnabled()) {
                factoryBean.setPlugins(new AxuuGrayRoutingInterceptor(grayRoutingManager, routingDataSource));
            }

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
     * 物理数据源注册表，容器关闭时自动释放所有 HikariCP 连接池（含可选独立老库池）。
     */
    public static class PhysicalDataSourceRegistry implements DisposableBean {

        private final Map<String, DataSource> dataSources;
        private final DataSource dedicatedLegacyDataSource;

        public PhysicalDataSourceRegistry(Map<String, DataSource> dataSources) {
            this(dataSources, null);
        }

        public PhysicalDataSourceRegistry(Map<String, DataSource> dataSources, DataSource dedicatedLegacyDataSource) {
            this.dataSources = Collections.unmodifiableMap(new LinkedHashMap<>(dataSources));
            this.dedicatedLegacyDataSource = dedicatedLegacyDataSource;
        }

        public Map<String, DataSource> getDataSources() {
            return dataSources;
        }

        public DataSource getDedicatedLegacyDataSource() {
            return dedicatedLegacyDataSource;
        }

        @Override
        public void destroy() {
            dataSources.forEach((name, ds) -> closeQuietly(name, ds));
            if (dedicatedLegacyDataSource != null) {
                closeQuietly("legacy", dedicatedLegacyDataSource);
            }
        }

        private void closeQuietly(String name, DataSource ds) {
            if (ds instanceof AutoCloseable) {
                try {
                    ((AutoCloseable) ds).close();
                } catch (Exception e) {
                    log.warn("关闭物理分片数据源 [{}] 失败: {}", name, e.getMessage());
                }
            }
        }
    }
}
