package cn.axuu.featuresearch.config;

import cn.axuu.featuresearch.controller.FeatureSearchMetadataController;
import cn.axuu.featuresearch.dao.ConfigRecordMapper;
import cn.axuu.featuresearch.dao.FormConfigMapper;
import cn.axuu.featuresearch.dao.FormFieldConfigMapper;
import cn.axuu.featuresearch.dao.FormFieldOptionMapper;
import cn.axuu.featuresearch.filter.RequestCachingFilter;
import cn.axuu.featuresearch.interceptor.FeatureSearchHandlerInterceptor;
import cn.axuu.featuresearch.interceptor.FeatureSearchMyBatisQueryInterceptor;
import cn.axuu.featuresearch.model.FieldMetadata;
import cn.axuu.featuresearch.service.FeatureSearchMetadataService;
import cn.axuu.featuresearch.service.FieldMappingResolver;
import cn.axuu.featuresearch.service.impl.FeatureSearchMetadataServiceImpl;
import cn.axuu.featuresearch.service.impl.DatabaseFieldMappingResolver;
import cn.axuu.featuresearch.util.FeatureSearchSqlBuilder;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.InterceptorChain;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperFactoryBean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.core.Ordered;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;

/**
 * {@code axuu-featuresearch} Spring Boot 自动装配入口（兼容 Spring Boot 3.x / 4.x）。
 */
@AutoConfiguration(afterName = {
        "org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration",
        "com.github.pagehelper.autoconfigure.PageHelperAutoConfiguration"
})
@EnableConfigurationProperties(AxuuFeatureSearchProperties.class)
@ConditionalOnProperty(prefix = "axuu.featuresearch", name = "enabled", havingValue = "true", matchIfMissing = true)
public class AxuuFeatureSearchAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(AxuuFeatureSearchAutoConfiguration.class);

    @Bean
    @ConditionalOnMissingBean
    public FeatureSearchSqlBuilder featureSearchSqlBuilder(AxuuFeatureSearchProperties properties) {
        return new FeatureSearchSqlBuilder(
                properties.getMaxDepth(),
                properties.getMaxConditions(),
                properties.getMaxInValues(),
                properties.isStrictFieldWhitelist(),
                properties.isStrictFieldOperators()
        );
    }

    /**
     * Web 层自动装配：请求体缓存过滤器 + MVC 拦截器 + 异常映射。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnClass(WebMvcConfigurer.class)
    static class WebMvcFeatureSearchConfiguration {

        @Bean
        @ConditionalOnMissingBean(name = "axuuFeatureSearchRequestCachingFilter")
        public FilterRegistrationBean<RequestCachingFilter> axuuFeatureSearchRequestCachingFilter(
                AxuuFeatureSearchProperties properties) {
            FilterRegistrationBean<RequestCachingFilter> registration = new FilterRegistrationBean<>();
            registration.setFilter(new RequestCachingFilter(
                    properties.getMaxCacheBytes(),
                    properties.isRequireTriggerHeader(),
                    properties.getTriggerHeaderName()
            ));
            List<String> patterns = properties.getFilterUrlPatterns();
            if (patterns == null || patterns.isEmpty()) {
                registration.addUrlPatterns("/*");
            } else {
                registration.addUrlPatterns(patterns.toArray(String[]::new));
            }
            registration.setName("axuuFeatureSearchRequestCachingFilter");
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
            return registration;
        }

        @Bean
        @ConditionalOnMissingBean
        public FeatureSearchHandlerInterceptor featureSearchHandlerInterceptor(ObjectProvider<ObjectMapper> mapperProvider) {
            ObjectMapper mapper = mapperProvider.getIfAvailable(ObjectMapper::new);
            return new FeatureSearchHandlerInterceptor(mapper);
        }

        @Bean
        public WebMvcConfigurer axuuFeatureSearchWebMvcConfigurer(FeatureSearchHandlerInterceptor interceptor,
                                                               AxuuFeatureSearchProperties properties) {
            return new WebMvcConfigurer() {
                @Override
                public void addInterceptors(InterceptorRegistry registry) {
                    var registration = registry.addInterceptor(interceptor);
                    List<String> includes = properties.getInterceptorPathPatterns();
                    if (includes != null && !includes.isEmpty()) {
                        registration.addPathPatterns(includes);
                    } else {
                        registration.addPathPatterns("/**");
                    }
                    List<String> excludes = properties.getInterceptorExcludePatterns();
                    if (excludes != null && !excludes.isEmpty()) {
                        registration.excludePathPatterns(excludes);
                    }
                }
            };
        }

        @Bean
        @ConditionalOnMissingBean
        public FeatureSearchExceptionHandler featureSearchExceptionHandler() {
            return new FeatureSearchExceptionHandler();
        }
    }

    /**
     * MyBatis 层自动装配：在所有 {@link SqlSessionFactory} 上挂载高级搜索拦截器（位于 PageHelper 外层）。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(SqlSessionFactory.class)
    static class MyBatisFeatureSearchConfiguration {

        @Bean
        @ConditionalOnMissingBean
        public FeatureSearchMyBatisQueryInterceptor featureSearchMyBatisQueryInterceptor(
                FeatureSearchSqlBuilder sqlBuilder,
                ObjectProvider<FieldMappingResolver> resolverProvider,
                AxuuFeatureSearchProperties properties) {
            // 通过延迟代理完整透传 resolveFieldMetadata / evict，避免 SqlSessionFactory <-> Mapper <-> Interceptor 循环依赖
            FieldMappingResolver lazyResolver = new FieldMappingResolver() {
                @Override
                public Map<String, String> resolveFieldMapping(String tableCode) {
                    FieldMappingResolver delegate = resolverProvider.getIfAvailable();
                    return delegate != null
                            ? delegate.resolveFieldMapping(tableCode)
                            : FieldMappingResolver.NOOP.resolveFieldMapping(tableCode);
                }

                @Override
                public Map<String, FieldMetadata> resolveFieldMetadata(String tableCode) {
                    FieldMappingResolver delegate = resolverProvider.getIfAvailable();
                    return delegate != null
                            ? delegate.resolveFieldMetadata(tableCode)
                            : FieldMappingResolver.NOOP.resolveFieldMetadata(tableCode);
                }

                @Override
                public void evict(String tableCode) {
                    FieldMappingResolver delegate = resolverProvider.getIfAvailable();
                    if (delegate != null) {
                        delegate.evict(tableCode);
                    }
                }

                @Override
                public void evictAll() {
                    FieldMappingResolver delegate = resolverProvider.getIfAvailable();
                    if (delegate != null) {
                        delegate.evictAll();
                    }
                }
            };
            return new FeatureSearchMyBatisQueryInterceptor(
                    sqlBuilder,
                    lazyResolver,
                    properties.isStrictFieldWhitelist(),
                    properties.isStrictFieldOperators()
            );
        }

        @Bean
        public ApplicationListener<ContextRefreshedEvent> axuuFeatureSearchMyBatisRegistrar(
                ObjectProvider<SqlSessionFactory> sqlSessionFactories,
                FeatureSearchMyBatisQueryInterceptor interceptor) {
            return event -> {
                for (SqlSessionFactory factory : sqlSessionFactories) {
                    org.apache.ibatis.session.Configuration configuration = factory.getConfiguration();
                    ensureOutermostInterceptor(configuration, interceptor);
                }
            };
        }

        /**
         * 确保 {@link FeatureSearchMyBatisQueryInterceptor} 位于 MyBatis 拦截器链末尾（即运行时最外层，
         * 先于 PageHelper 执行 SQL 改写），从而保证分页总数 COUNT 与分页结果集都应用相同的高级搜索条件。
         */
        @SuppressWarnings("unchecked")
        private static void ensureOutermostInterceptor(org.apache.ibatis.session.Configuration configuration,
                                                       FeatureSearchMyBatisQueryInterceptor interceptor) {
            List<Interceptor> existing = configuration.getInterceptors();
            boolean present = existing.stream().anyMatch(i -> i instanceof FeatureSearchMyBatisQueryInterceptor);
            if (!present) {
                configuration.addInterceptor(interceptor);
                log.info("已向 SqlSessionFactory 注册 FeatureSearchMyBatisQueryInterceptor（位于拦截器链最外层）");
                return;
            }
            if (!existing.isEmpty() && existing.get(existing.size() - 1) instanceof FeatureSearchMyBatisQueryInterceptor) {
                return;
            }
            try {
                Field chainField = org.apache.ibatis.session.Configuration.class.getDeclaredField("interceptorChain");
                chainField.setAccessible(true);
                InterceptorChain chain = (InterceptorChain) chainField.get(configuration);
                Field listField = InterceptorChain.class.getDeclaredField("interceptors");
                listField.setAccessible(true);
                List<Interceptor> mutable = (List<Interceptor>) listField.get(chain);
                mutable.removeIf(i -> i instanceof FeatureSearchMyBatisQueryInterceptor);
                mutable.add(interceptor);
                log.info("已将 FeatureSearchMyBatisQueryInterceptor 调整至 SqlSessionFactory 拦截器链最外层");
            } catch (Exception e) {
                log.warn("调整 FeatureSearchMyBatisQueryInterceptor 拦截器顺序失败: {}", e.getMessage());
            }
        }
    }

    /**
     * 三表元数据持久化与管理 API 自动装配（表单配置、表单字段配置、配置记录）。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass({SqlSessionFactory.class, MapperFactoryBean.class})
    @ConditionalOnBean(SqlSessionFactory.class)
    @ConditionalOnProperty(prefix = "axuu.featuresearch", name = "metadata-enabled", havingValue = "true", matchIfMissing = true)
    static class MetadataFeatureSearchConfiguration {

        @Bean
        @ConditionalOnMissingBean
        public MapperFactoryBean<FormConfigMapper> axuuFormConfigMapper(ListableBeanFactory beanFactory,
                                                                        AxuuFeatureSearchProperties properties) {
            return createMapperFactoryBean(FormConfigMapper.class, resolveMetadataSqlSessionFactory(beanFactory, properties));
        }

        @Bean
        @ConditionalOnMissingBean
        public MapperFactoryBean<FormFieldConfigMapper> axuuFormFieldConfigMapper(ListableBeanFactory beanFactory,
                                                                                  AxuuFeatureSearchProperties properties) {
            return createMapperFactoryBean(FormFieldConfigMapper.class, resolveMetadataSqlSessionFactory(beanFactory, properties));
        }

        @Bean
        @ConditionalOnMissingBean
        public MapperFactoryBean<FormFieldOptionMapper> axuuFormFieldOptionMapper(ListableBeanFactory beanFactory,
                                                                                  AxuuFeatureSearchProperties properties) {
            return createMapperFactoryBean(FormFieldOptionMapper.class, resolveMetadataSqlSessionFactory(beanFactory, properties));
        }

        @Bean
        @ConditionalOnMissingBean
        public MapperFactoryBean<ConfigRecordMapper> axuuConfigRecordMapper(ListableBeanFactory beanFactory,
                                                                            AxuuFeatureSearchProperties properties) {
            return createMapperFactoryBean(ConfigRecordMapper.class, resolveMetadataSqlSessionFactory(beanFactory, properties));
        }

        @Bean
        @ConditionalOnMissingBean
        public FieldMappingResolver databaseFieldMappingResolver(FormConfigMapper formConfigMapper,
                                                                 FormFieldConfigMapper formFieldConfigMapper,
                                                                 FormFieldOptionMapper formFieldOptionMapper,
                                                                 AxuuFeatureSearchProperties properties) {
            return new DatabaseFieldMappingResolver(
                    formConfigMapper,
                    formFieldConfigMapper,
                    formFieldOptionMapper,
                    properties.isStrictFieldWhitelist(),
                    properties.getMetadataCacheTtlSeconds()
            );
        }

        @Bean
        @ConditionalOnMissingBean
        public FeatureSearchMetadataService featureSearchMetadataService(FormConfigMapper formConfigMapper,
                                                                         FormFieldConfigMapper formFieldConfigMapper,
                                                                         FormFieldOptionMapper formFieldOptionMapper,
                                                                         ConfigRecordMapper configRecordMapper,
                                                                         ObjectProvider<FieldMappingResolver> resolverProvider) {
            return new FeatureSearchMetadataServiceImpl(
                    formConfigMapper,
                    formFieldConfigMapper,
                    formFieldOptionMapper,
                    configRecordMapper,
                    resolverProvider.getIfAvailable(() -> FieldMappingResolver.NOOP)
            );
        }

        @Bean
        @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
        @ConditionalOnMissingBean
        @ConditionalOnProperty(prefix = "axuu.featuresearch", name = "metadata-api-enabled", havingValue = "true", matchIfMissing = true)
        public FeatureSearchMetadataController featureSearchMetadataController(FeatureSearchMetadataService metadataService) {
            return new FeatureSearchMetadataController(metadataService);
        }

        private SqlSessionFactory resolveMetadataSqlSessionFactory(ListableBeanFactory beanFactory,
                                                                   AxuuFeatureSearchProperties properties) {
            Map<String, SqlSessionFactory> factories = beanFactory.getBeansOfType(SqlSessionFactory.class);
            if (factories.isEmpty()) {
                throw new IllegalStateException("未找到可用的 SqlSessionFactory，无法装配 axuu-featuresearch 元数据 Mapper");
            }
            String preferred = properties.getMetadataSqlSessionFactory();
            if (preferred != null && !preferred.isBlank()) {
                SqlSessionFactory hit = factories.get(preferred.trim());
                if (hit == null) {
                    throw new IllegalStateException("未找到指定的元数据 SqlSessionFactory Bean: " + preferred);
                }
                return hit;
            }
            if (factories.containsKey("sqlSessionFactory")) {
                return factories.get("sqlSessionFactory");
            }
            return factories.values().iterator().next();
        }

        private <T> MapperFactoryBean<T> createMapperFactoryBean(Class<T> mapperInterface, SqlSessionFactory sqlSessionFactory) {
            org.apache.ibatis.session.Configuration config = sqlSessionFactory.getConfiguration();
            if (!config.hasMapper(mapperInterface)) {
                config.addMapper(mapperInterface);
            }
            MapperFactoryBean<T> factoryBean = new MapperFactoryBean<>(mapperInterface);
            factoryBean.setSqlSessionFactory(sqlSessionFactory);
            return factoryBean;
        }
    }
}
