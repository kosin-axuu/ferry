package cn.axuu.sharding.support;

import cn.axuu.sharding.dialect.DatabaseDialect;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;

/**
 * 物理分片直连模板。
 * <p>
 * 专为不携带分片键的离线运维与抽样场景设计（例如每日一句单分片抽样、20 张物理表逐表预热、迁移后各分片行数对账）：
 * 直接定位单个物理库的 {@link JdbcTemplate} 与真实物理表名（如 {@code statements_03}），
 * 避免无分片键全表广播引发的跨库归并与 OOM。
 */
public class ShardingPhysicalTemplate {

    private final ShardingRouter router;
    private final Map<String, DataSource> physicalDataSources;
    private final Map<String, JdbcTemplate> jdbcTemplates;
    private final DatabaseDialect dialect;

    public ShardingPhysicalTemplate(ShardingRouter router, Map<String, DataSource> physicalDataSources) {
        this(router, physicalDataSources, DatabaseDialect.MYSQL);
    }

    public ShardingPhysicalTemplate(ShardingRouter router,
                                    Map<String, DataSource> physicalDataSources,
                                    DatabaseDialect dialect) {
        this.router = router;
        this.physicalDataSources = Collections.unmodifiableMap(new LinkedHashMap<>(physicalDataSources));
        Map<String, JdbcTemplate> templates = new LinkedHashMap<>();
        physicalDataSources.forEach((name, ds) -> templates.put(name, new JdbcTemplate(ds)));
        this.jdbcTemplates = Collections.unmodifiableMap(templates);
        this.dialect = dialect == null ? DatabaseDialect.MYSQL : dialect;
    }

    public DatabaseDialect getDialect() {
        return dialect;
    }

    public String quote(String identifier) {
        return dialect.quoteIdentifier(identifier);
    }

    public String appendPagination(String baseSelectSql, long offset, int limit) {
        return dialect.appendPagination(baseSelectSql, offset, limit);
    }

    public ShardingRouter getRouter() {
        return router;
    }

    public DataSource getPhysicalDataSource(String dbName) {
        DataSource ds = physicalDataSources.get(dbName);
        if (ds == null) {
            throw new IllegalArgumentException("未知的物理数据源: " + dbName + ", 可用=" + physicalDataSources.keySet());
        }
        return ds;
    }

    public JdbcTemplate getJdbcTemplate(String dbName) {
        JdbcTemplate tpl = jdbcTemplates.get(dbName);
        if (tpl == null) {
            throw new IllegalArgumentException("未知的物理数据源: " + dbName + ", 可用=" + jdbcTemplates.keySet());
        }
        return tpl;
    }

    /**
     * 在指定槽位对应的单个物理分片上执行只读/写操作。
     */
    public <T> T executeOnSlot(String logicTable, int slot, BiFunction<JdbcTemplate, ShardTarget, T> action) {
        ShardTarget target = router.shardBySlot(logicTable, slot);
        return action.apply(getJdbcTemplate(target.dbName()), target);
    }

    /**
     * 在指定业务分片键命中的单个物理分片上执行操作。
     */
    public <T> T executeOnKey(String logicTable, Object shardingKey, BiFunction<JdbcTemplate, ShardTarget, T> action) {
        ShardTarget target = router.route(logicTable, shardingKey);
        return action.apply(getJdbcTemplate(target.dbName()), target);
    }

    /**
     * 按槽位顺序逐一遍历逻辑表的全部物理分片（如 2 库 × 10 表 = 20 张物理表），每次仅操作 1 张物理表。
     */
    public void forEachShard(String logicTable, BiConsumer<JdbcTemplate, ShardTarget> consumer) {
        List<ShardTarget> shards = router.allShards(logicTable);
        for (ShardTarget target : shards) {
            consumer.accept(getJdbcTemplate(target.dbName()), target);
        }
    }

    /**
     * 汇总全部分片的数值统计（如全库行数对账）。
     */
    public long sumAcrossShards(String logicTable, BiFunction<JdbcTemplate, ShardTarget, Long> counter) {
        long sum = 0L;
        for (ShardTarget target : router.allShards(logicTable)) {
            Long part = counter.apply(getJdbcTemplate(target.dbName()), target);
            if (part != null) {
                sum += part;
            }
        }
        return sum;
    }
}
