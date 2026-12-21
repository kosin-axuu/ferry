package cn.axuu.featuresearch.interceptor;

import cn.axuu.featuresearch.abs.FeatureSearchThreadLocal;
import cn.axuu.featuresearch.annotation.RequireComplex;
import cn.axuu.featuresearch.model.FeatureSearchContext;
import cn.axuu.featuresearch.model.FieldMetadata;
import cn.axuu.featuresearch.model.SqlBuildResult;
import cn.axuu.featuresearch.model.SqlBuildResult.BoundParam;
import cn.axuu.featuresearch.service.FieldMappingResolver;
import cn.axuu.featuresearch.util.FeatureSearchSqlBuilder;
import org.apache.commons.lang3.StringUtils;
import org.apache.ibatis.cache.CacheKey;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.mapping.ParameterMapping;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 自定义 MyBatis 高级搜索拦截器。
 * <p>
 * 拦截 {@link Executor#query}（4 参与 6 参）：
 * <ol>
 *     <li>通过缓存查找 Mapper 方法上的 {@link RequireComplex} 注解（兼容 PageHelper 合成的 {@code *_COUNT} 语句）；</li>
 *     <li>从 {@link FeatureSearchThreadLocal} 读取条件上下文并调用 {@link FeatureSearchSqlBuilder} 编译参数化 WHERE 条件；</li>
 *     <li>构造新的 {@link BoundSql}，保留原始 {@link ParameterMapping} 与 {@code additionalParameters}（如 {@code <foreach>}），
 *         并追加高级搜索参数映射，全程零字符串拼接参数值；</li>
 *     <li>基于改写后的 {@link BoundSql} 与动态参数值重新计算 {@link CacheKey}，彻底避免一级/二级缓存命中串数据；</li>
 *     <li>位于 {@code PageInterceptor} 外层时，PageHelper 会自动基于改写后的 {@link BoundSql} 同时执行过滤后的 COUNT 与 LIMIT 查询。</li>
 * </ol>
 */
@Intercepts({
        @Signature(type = Executor.class, method = "query",
                args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class}),
        @Signature(type = Executor.class, method = "query",
                args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class, CacheKey.class, BoundSql.class})
})
public class FeatureSearchMyBatisQueryInterceptor extends FeatureSearchThreadLocal implements Interceptor {

    private static final Logger log = LoggerFactory.getLogger(FeatureSearchMyBatisQueryInterceptor.class);

    private static final String REWRITTEN_MARKER = "__axuu_ds_rewritten";
    private static final String COUNT_SUFFIX = "_COUNT";

    private static final Field ADDITIONAL_PARAMETERS_FIELD = resolveAdditionalParametersField();
    private static final ThreadLocal<?> PAGE_HELPER_LOCAL_PAGE = resolvePageHelperLocalPage();

    private final FeatureSearchSqlBuilder sqlBuilder;
    private final FieldMappingResolver fieldMappingResolver;
    private final boolean strictFieldWhitelist;
    private final boolean strictFieldOperators;
    private final ConcurrentHashMap<String, Optional<RequireComplex>> annotationCache = new ConcurrentHashMap<>();

    public FeatureSearchMyBatisQueryInterceptor() {
        this(new FeatureSearchSqlBuilder(), FieldMappingResolver.NOOP, false, false);
    }

    public FeatureSearchMyBatisQueryInterceptor(FeatureSearchSqlBuilder sqlBuilder,
                                                FieldMappingResolver fieldMappingResolver,
                                                boolean strictFieldWhitelist) {
        this(sqlBuilder, fieldMappingResolver, strictFieldWhitelist, false);
    }

    public FeatureSearchMyBatisQueryInterceptor(FeatureSearchSqlBuilder sqlBuilder,
                                                FieldMappingResolver fieldMappingResolver,
                                                boolean strictFieldWhitelist,
                                                boolean strictFieldOperators) {
        this.sqlBuilder = sqlBuilder != null ? sqlBuilder : new FeatureSearchSqlBuilder();
        this.fieldMappingResolver = fieldMappingResolver != null ? fieldMappingResolver : FieldMappingResolver.NOOP;
        this.strictFieldWhitelist = strictFieldWhitelist;
        this.strictFieldOperators = strictFieldOperators;
    }

    @Override
    public Object intercept(Invocation invocation) throws Throwable {
        FeatureSearchContext context = getData();
        if (context == null || !context.hasConditions()) {
            return invocation.proceed();
        }

        Object[] args = invocation.getArgs();
        MappedStatement ms = (MappedStatement) args[0];
        if (ms.getId() != null && ms.getId().endsWith(COUNT_SUFFIX)) {
            return invocation.proceed();
        }
        Optional<RequireComplex> annotationOpt = findRequireComplex(ms.getId());
        if (!annotationOpt.isPresent()) {
            return invocation.proceed();
        }

        Object parameter = args[1];
        RowBounds rowBounds = (RowBounds) args[2];
        ResultHandler<?> resultHandler = (ResultHandler<?>) args[3];
        Executor executor = (Executor) invocation.getTarget();

        BoundSql originBoundSql = (args.length == 4) ? ms.getBoundSql(parameter) : (BoundSql) args[5];
        if (originBoundSql.hasAdditionalParameter(REWRITTEN_MARKER)) {
            return invocation.proceed();
        }

        RequireComplex annotation = annotationOpt.get();
        String effectiveTableCode = StringUtils.defaultIfBlank(context.getTableCode(), annotation.tableCode());
        Map<String, FieldMetadata> fieldMetadata = resolveFieldMetadataSafely(effectiveTableCode);
        boolean enforceWhitelist = strictFieldWhitelist && StringUtils.isNotBlank(effectiveTableCode);
        boolean enforceOperators = strictFieldOperators && StringUtils.isNotBlank(effectiveTableCode);

        SqlBuildResult buildResult = sqlBuilder.buildWithMetadata(
                context.getFeatureSearch(),
                annotation.alias(),
                fieldMetadata,
                enforceWhitelist,
                enforceOperators
        );
        if (buildResult.isEmpty()) {
            return invocation.proceed();
        }

        String rewrittenSql = sqlBuilder.wrapSql(originBoundSql.getSql(), annotation.alias(), buildResult.getWhereClause());
        BoundSql newBoundSql = buildRewrittenBoundSql(ms.getConfiguration(), originBoundSql, rewrittenSql, buildResult.getParams());

        // 必须在 SQL 与参数改写完成后再计算 CacheKey，并把动态参数值加入 CacheKey，防止缓存碰撞
        CacheKey cacheKey = executor.createCacheKey(ms, parameter, rowBounds, newBoundSql);
        for (BoundParam bp : buildResult.getParams()) {
            cacheKey.update(bp.name());
            cacheKey.update(bp.value());
        }

        log.debug("高级搜索已改写 SQL [msId={}]: {}", ms.getId(), rewrittenSql);
        return executor.query(ms, parameter, rowBounds, resultHandler, cacheKey, newBoundSql);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private Map<String, FieldMetadata> resolveFieldMetadataSafely(String tableCode) {
        if (StringUtils.isBlank(tableCode)) {
            return Collections.emptyMap();
        }
        // 保护当前线程上的 PageHelper 分页上下文：避免内部查询元数据表时把业务方法的 PageHelper.startPage(...) 提前消费掉
        ThreadLocal rawLocal = PAGE_HELPER_LOCAL_PAGE;
        Object savedPage = (rawLocal != null) ? rawLocal.get() : null;
        if (savedPage != null) {
            rawLocal.remove();
        }
        try {
            Map<String, FieldMetadata> metadata = fieldMappingResolver.resolveFieldMetadata(tableCode);
            return metadata == null ? Collections.emptyMap() : metadata;
        } finally {
            if (savedPage != null) {
                rawLocal.set(savedPage);
            }
        }
    }

    private BoundSql buildRewrittenBoundSql(Configuration configuration,
                                            BoundSql originBoundSql,
                                            String rewrittenSql,
                                            List<BoundParam> extraParams) {
        List<ParameterMapping> mergedMappings = new ArrayList<>();
        if (originBoundSql.getParameterMappings() != null) {
            mergedMappings.addAll(originBoundSql.getParameterMappings());
        }
        for (BoundParam bp : extraParams) {
            Class<?> javaType = bp.value() != null ? bp.value().getClass() : Object.class;
            ParameterMapping pm = new ParameterMapping.Builder(configuration, bp.name(), javaType).build();
            mergedMappings.add(pm);
        }

        BoundSql newBoundSql = new BoundSql(
                configuration,
                rewrittenSql,
                mergedMappings,
                originBoundSql.getParameterObject()
        );

        // 复制原有 additionalParameters（确保 <foreach> 等动态标签参数不丢失）
        copyAdditionalParameters(originBoundSql, newBoundSql);

        for (BoundParam bp : extraParams) {
            newBoundSql.setAdditionalParameter(bp.name(), bp.value());
        }
        newBoundSql.setAdditionalParameter(REWRITTEN_MARKER, Boolean.TRUE);
        return newBoundSql;
    }

    @SuppressWarnings("unchecked")
    private void copyAdditionalParameters(BoundSql source, BoundSql target) {
        if (ADDITIONAL_PARAMETERS_FIELD == null) {
            return;
        }
        try {
            Object raw = ADDITIONAL_PARAMETERS_FIELD.get(source);
            if (raw instanceof Map<?, ?>) {
                Map<?, ?> map = (Map<?, ?>) raw;
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    if (entry.getKey() instanceof String) {
                        target.setAdditionalParameter((String) entry.getKey(), entry.getValue());
                    }
                }
            }
        } catch (IllegalAccessException e) {
            log.warn("复制 BoundSql additionalParameters 失败: {}", e.getMessage());
        }
    }

    private Optional<RequireComplex> findRequireComplex(String msId) {
        if (StringUtils.isBlank(msId)) {
            return Optional.empty();
        }
        return annotationCache.computeIfAbsent(msId, this::lookupRequireComplex);
    }

    private Optional<RequireComplex> lookupRequireComplex(String msId) {
        int lastDot = msId.lastIndexOf('.');
        if (lastDot <= 0 || lastDot >= msId.length() - 1) {
            return Optional.empty();
        }
        String className = msId.substring(0, lastDot);
        String methodName = msId.substring(lastDot + 1);
        if (methodName.endsWith(COUNT_SUFFIX)) {
            methodName = methodName.substring(0, methodName.length() - COUNT_SUFFIX.length());
        }
        try {
            Class<?> mapperClass = Class.forName(className);
            for (Method method : mapperClass.getMethods()) {
                if (method.getName().equals(methodName) && method.isAnnotationPresent(RequireComplex.class)) {
                    return Optional.of(method.getAnnotation(RequireComplex.class));
                }
            }
        } catch (ClassNotFoundException ignored) {
            return Optional.empty();
        }
        return Optional.empty();
    }

    private static Field resolveAdditionalParametersField() {
        try {
            Field field = BoundSql.class.getDeclaredField("additionalParameters");
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException e) {
            return null;
        }
    }

    private static ThreadLocal<?> resolvePageHelperLocalPage() {
        try {
            Class<?> pageMethodClass = Class.forName("com.github.pagehelper.page.PageMethod");
            Field localPageField = pageMethodClass.getDeclaredField("LOCAL_PAGE");
            localPageField.setAccessible(true);
            Object val = localPageField.get(null);
            return val instanceof ThreadLocal<?> ? (ThreadLocal<?>) val : null;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
