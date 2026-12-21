package cn.axuu.sharding.gray;

import org.apache.ibatis.cache.CacheKey;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.executor.parameter.ParameterHandler;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.mapping.SqlCommandType;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Plugin;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.reflection.MetaObject;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * MyBatis 灰度与读写分离路由拦截器（仅挂载在 {@code axuuShardingSqlSessionFactory} 上，零影响主库）。
 * <p>
 * 每次执行 SQL 前：
 * <ol>
 *   <li>识别逻辑表名（按 {@code MappedStatement.id} 缓存，热路径零正则开销）；</li>
 *   <li>提取当前表分片键值（支持 {@code @Param} Map、POJO 的 snake_case / camelCase 属性及单参数）；</li>
 *   <li>交由 {@link GrayRoutingManager} 决策本次 SQL 走老库、新分片库或双写；</li>
 *   <li>通过 {@link ShardingGrayContext} 驱动 {@link AxuuRoutingDataSource} 精准切库，并在双写时自动同步辅库。</li>
 * </ol>
 */
@Intercepts({
        @Signature(type = Executor.class, method = "update", args = {MappedStatement.class, Object.class}),
        @Signature(type = Executor.class, method = "query",
                args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class}),
        @Signature(type = Executor.class, method = "query",
                args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class, CacheKey.class, BoundSql.class})
})
public class AxuuGrayRoutingInterceptor implements Interceptor {

    private static final Logger log = LoggerFactory.getLogger(AxuuGrayRoutingInterceptor.class);

    private static final Pattern TABLE_PATTERN = Pattern.compile(
            "(?i)\\b(?:FROM|INTO|UPDATE)\\s+[`\"\\[]?(?:[a-zA-Z0-9_]+\\.)?([a-zA-Z0-9_]+)[`\"\\]]?");

    private final GrayRoutingManager routingManager;
    private final AxuuRoutingDataSource routingDataSource;
    private final Map<String, String> tableCache = new ConcurrentHashMap<>();

    public AxuuGrayRoutingInterceptor(GrayRoutingManager routingManager,
                                      AxuuRoutingDataSource routingDataSource) {
        this.routingManager = routingManager;
        this.routingDataSource = routingDataSource;
    }

    @Override
    public Object intercept(Invocation invocation) throws Throwable {
        Object[] args = invocation.getArgs();
        MappedStatement ms = (MappedStatement) args[0];
        Object parameter = args[1];
        BoundSql boundSql = args.length >= 6 && args[5] instanceof BoundSql
                ? (BoundSql) args[5]
                : ms.getBoundSql(parameter);

        String logicTable = resolveLogicTable(ms, boundSql);
        String shardingCol = routingManager.getShardingColumn(logicTable);
        String extractedKey = extractShardingKey(ms, parameter, shardingCol);

        GrayRoutingManager.RouteDecision decision =
                routingManager.decide(logicTable, ms.getSqlCommandType(), extractedKey);

        // 若未配置老库数据源，无法回退或双写老库，兜底走新分片库
        RouteTarget effectivePrimary = (decision.primary() == RouteTarget.LEGACY && !routingDataSource.hasLegacyDataSource())
                ? RouteTarget.SHARDING
                : decision.primary();

        RouteTarget prev = ShardingGrayContext.setActiveTarget(effectivePrimary);
        Object result;
        try {
            result = invocation.proceed();
        } finally {
            ShardingGrayContext.setActiveTarget(prev);
        }

        if (decision.isDualWrite()
                && ms.getSqlCommandType() != SqlCommandType.SELECT
                && routingDataSource.hasLegacyDataSource()) {
            executeSecondaryWrite(ms, parameter, boundSql, decision.secondary(), decision.dualWriteFailFast(), logicTable);
        }
        return result;
    }

    private void executeSecondaryWrite(MappedStatement ms,
                                       Object parameter,
                                       BoundSql boundSql,
                                       RouteTarget secondaryTarget,
                                       boolean failFast,
                                       String logicTable) {
        DataSource secondaryDs = routingDataSource.resolveDataSource(secondaryTarget);
        try (Connection conn = secondaryDs.getConnection();
             PreparedStatement ps = conn.prepareStatement(boundSql.getSql())) {
            ParameterHandler parameterHandler = ms.getConfiguration()
                    .newParameterHandler(ms, parameter, boundSql);
            parameterHandler.setParameters(ps);
            ps.executeUpdate();
        } catch (Exception e) {
            routingManager.recordDualWriteSecondaryError();
            log.error("axuu-sharding 双写辅库失败: table={}, secondary={}, sqlId={}, err={}",
                    logicTable, secondaryTarget, ms.getId(), e.getMessage(), e);
            if (failFast) {
                throw new IllegalStateException("双写辅库失败 (" + secondaryTarget + "): " + e.getMessage(), e);
            }
        }
    }

    private String resolveLogicTable(MappedStatement ms, BoundSql boundSql) {
        return tableCache.computeIfAbsent(ms.getId(), id -> {
            String sql = boundSql == null ? "" : boundSql.getSql();
            Matcher m = TABLE_PATTERN.matcher(sql);
            if (m.find()) {
                return m.group(1).toLowerCase(Locale.ROOT);
            }
            return "";
        });
    }

    private String extractShardingKey(MappedStatement ms, Object parameter, String shardingColumn) {
        if (parameter == null) {
            return null;
        }
        if (parameter instanceof CharSequence || parameter instanceof Number) {
            return String.valueOf(parameter);
        }
        if (shardingColumn == null || shardingColumn.trim().isEmpty()) {
            return null;
        }
        String camel = toCamelCase(shardingColumn);
        if (parameter instanceof Map<?, ?>) {
            Object val = lookupMap((Map<?, ?>) parameter, shardingColumn, camel);
            return val == null ? null : String.valueOf(val);
        }
        try {
            MetaObject meta = ms.getConfiguration().newMetaObject(parameter);
            if (meta.hasGetter(camel)) {
                Object val = meta.getValue(camel);
                return val == null ? null : String.valueOf(val);
            }
            if (meta.hasGetter(shardingColumn)) {
                Object val = meta.getValue(shardingColumn);
                return val == null ? null : String.valueOf(val);
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static Object lookupMap(Map<?, ?> map, String snake, String camel) {
        if (map.containsKey(camel)) {
            return map.get(camel);
        }
        if (map.containsKey(snake)) {
            return map.get(snake);
        }
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            Object k = entry.getKey();
            if (k instanceof String) {
                String ks = (String) k;
                if (!ks.equalsIgnoreCase(camel) && !ks.equalsIgnoreCase(snake)) {
                    continue;
                }
                return entry.getValue();
            }
        }
        return null;
    }

    private static String toCamelCase(String snake) {
        if (snake == null || !snake.contains("_")) {
            return snake;
        }
        StringBuilder sb = new StringBuilder(snake.length());
        boolean upperNext = false;
        for (int i = 0; i < snake.length(); i++) {
            char c = snake.charAt(i);
            if (c == '_') {
                upperNext = true;
            } else if (upperNext) {
                sb.append(Character.toUpperCase(c));
                upperNext = false;
            } else {
                sb.append(Character.toLowerCase(c));
            }
        }
        return sb.toString();
    }

    @Override
    public Object plugin(Object target) {
        return Plugin.wrap(target, this);
    }

    @Override
    public void setProperties(Properties properties) {
    }
}
