package cn.axuu.sharding.support;

import cn.axuu.sharding.algorithm.DirectHintShardingAlgorithm;
import cn.axuu.sharding.algorithm.Murmur3SlotDatabaseShardingAlgorithm;
import cn.axuu.sharding.algorithm.Murmur3SlotTableShardingAlgorithm;
import cn.axuu.sharding.algorithm.SlotShardingCalculator;
import cn.axuu.sharding.config.AxuuShardingProperties;
import cn.axuu.sharding.dialect.DatabaseDialect;
import cn.axuu.sharding.gray.GrayRoutingManager;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.SQLExceptionOverride;
import org.apache.shardingsphere.driver.api.ShardingSphereDataSourceFactory;
import org.apache.shardingsphere.infra.config.algorithm.AlgorithmConfiguration;
import org.apache.shardingsphere.sharding.api.config.ShardingRuleConfiguration;
import org.apache.shardingsphere.sharding.api.config.rule.ShardingTableRuleConfiguration;
import org.apache.shardingsphere.sharding.api.config.strategy.keygen.KeyGenerateStrategyConfiguration;
import org.apache.shardingsphere.sharding.api.config.strategy.sharding.HintShardingStrategyConfiguration;
import org.apache.shardingsphere.sharding.api.config.strategy.sharding.StandardShardingStrategyConfiguration;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * 纯 Java 零 Spring Boot 依赖的 ShardingSphere 5.4.0 数据源与规则构造工厂。
 * <p>
 * 既供 {@code AxuuShardingAutoConfiguration} 在 Spring Boot 环境下复用，
 * 也可在普通 Spring、CLI 迁移脚本或纯 Java 项目中直接编程式创建分库分表数据源。
 */
public final class AxuuShardingFactory {

    private AxuuShardingFactory() {
    }

    /**
     * 识别当前分片集群的数据库方言（优先读 {@code axuu.sharding.database-type}，否则按首个数据源的 jdbcUrl 自动识别）。
     */
    public static DatabaseDialect resolveDialect(AxuuShardingProperties properties) {
        if (properties == null) {
            return DatabaseDialect.MYSQL;
        }
        String firstUrl = properties.getDatasources().values().stream()
                .map(AxuuShardingProperties.DataSourceProps::getJdbcUrl)
                .filter(url -> !isBlank(url))
                .findFirst()
                .orElse(null);
        return DatabaseDialect.resolve(properties.getDatabaseType(), firstUrl);
    }

    /**
     * 构建单个物理 HikariDataSource（自动按 JDBC URL 推导驱动类并挂载 {@code SQLExceptionOverride}）。
     */
    public static DataSource createHikariDataSource(String name,
                                                    AxuuShardingProperties.DataSourceProps cfg,
                                                    String explicitDatabaseType) {
        if (cfg == null || isBlank(cfg.getJdbcUrl())) {
            throw new IllegalStateException("数据源 [" + name + "] 缺少 jdbcUrl 配置");
        }
        DatabaseDialect dialect = DatabaseDialect.resolve(explicitDatabaseType, cfg.getJdbcUrl());
        HikariConfig hc = new HikariConfig();
        hc.setJdbcUrl(cfg.getJdbcUrl());
        if (!isBlank(cfg.getUsername())) {
            hc.setUsername(cfg.getUsername());
        }
        if (cfg.getPassword() != null) {
            hc.setPassword(cfg.getPassword());
        }
        String driver = !isBlank(cfg.getDriverClassName())
                ? cfg.getDriverClassName().trim()
                : dialect.getDefaultDriverClassName();
        hc.setDriverClassName(driver);
        hc.setMaximumPoolSize(cfg.getMaximumPoolSize());
        hc.setMinimumIdle(cfg.getMinimumIdle());
        hc.setConnectionTimeout(cfg.getConnectionTimeoutMs());
        hc.setPoolName(!isBlank(cfg.getPoolName()) ? cfg.getPoolName() : "axuu-shard-" + name);
        // ShardingSphere 5.4.0 初始化 CachedDatabaseMetaData 时会探测 getRowIdLifetime()，
        // PostgreSQL / SQL Server / Oracle 等驱动会抛出 SQLFeatureNotSupportedException (SQLSTATE 0A000)。
        // ShardingSphere 内部已捕获该异常，但 HikariCP 默认会把 0A000 当作断连并刷大段 WARN + 驱逐连接，
        // 通过 SQLExceptionOverride 声明 DO_NOT_EVICT 消除误判。
        hc.setExceptionOverrideClassName(UnsupportedFeatureNoEvictOverride.class.getName());
        return new HikariDataSource(hc);
    }

    /**
     * 根据配置构建所有底层物理数据源（HikariCP）。
     */
    public static Map<String, DataSource> createPhysicalDataSources(AxuuShardingProperties properties) {
        if (properties == null || properties.getDatasources().isEmpty()) {
            throw new IllegalStateException("必须至少配置一个物理分片数据源（axuu.sharding.datasources.*）");
        }
        Map<String, DataSource> map = new LinkedHashMap<>();
        properties.getDatasources().forEach((name, cfg) ->
                map.put(name, createHikariDataSource(name, cfg, properties.getDatabaseType())));
        return map;
    }

    /**
     * 根据配置构建运行时可热更新的 {@link GrayRoutingManager}（支持纯 Java 编程式使用）。
     */
    public static GrayRoutingManager createGrayRoutingManager(AxuuShardingProperties properties) {
        if (properties == null) {
            return new GrayRoutingManager();
        }
        AxuuShardingProperties.GrayProps gray = properties.getGray();
        GrayRoutingManager.GrayTableRule defaultRule = toGrayTableRule(gray == null ? null : gray.getDefaultRule());
        GrayRoutingManager manager = new GrayRoutingManager(defaultRule);

        properties.getTables().forEach((logicTable, rule) -> {
            if (rule != null && !isBlank(rule.getShardingColumn())) {
                manager.registerTableShardingColumn(logicTable, rule.getShardingColumn());
            }
        });
        if (gray != null && gray.getTables() != null) {
            gray.getTables().forEach((logicTable, tableProps) ->
                    manager.updateTableRule(logicTable, toGrayTableRule(tableProps)));
        }
        return manager;
    }

    private static GrayRoutingManager.GrayTableRule toGrayTableRule(AxuuShardingProperties.GrayTableProps props) {
        if (props == null) {
            return GrayRoutingManager.GrayTableRule.shardingOnly();
        }
        return new GrayRoutingManager.GrayTableRule(
                props.getReadRoute(),
                props.getWriteRoute(),
                props.getSelectRoute(),
                props.getInsertRoute(),
                props.getUpdateRoute(),
                props.getDeleteRoute(),
                props.getGrayPercent(),
                props.getWhitelist(),
                props.getBlacklist(),
                props.isDualWriteFailFast()
        );
    }

    /**
     * 基于已有物理数据源构建 ShardingSphere 5.4.0 分片 {@link DataSource}。
     */
    public static DataSource createShardingDataSource(AxuuShardingProperties properties,
                                                      Map<String, DataSource> physicalDataSources) throws SQLException {
        ShardingRuleConfiguration ruleConfig = buildShardingRuleConfig(properties);
        Properties ssProps = new Properties();
        ssProps.setProperty("sql-show", String.valueOf(properties.isSqlShow()));
        properties.getProps().forEach(ssProps::setProperty);

        return ShardingSphereDataSourceFactory.createDataSource(
                physicalDataSources,
                Collections.singleton(ruleConfig),
                ssProps
        );
    }

    /**
     * 一步构建物理数据源与 ShardingSphere 5.4.0 分片数据源（适合非 Spring 纯 Java 场景）。
     */
    public static DataSource createShardingDataSource(AxuuShardingProperties properties) throws SQLException {
        return createShardingDataSource(properties, createPhysicalDataSources(properties));
    }

    public static ShardingRuleConfiguration buildShardingRuleConfig(AxuuShardingProperties properties) {
        ShardingRuleConfiguration shardingRule = new ShardingRuleConfiguration();
        for (Map.Entry<String, AxuuShardingProperties.TableRuleProps> entry : properties.getTables().entrySet()) {
            String logicTable = entry.getKey();
            AxuuShardingProperties.TableRuleProps rule = entry.getValue();

            String actualNodes = !isBlank(rule.getActualDataNodes())
                    ? rule.getActualDataNodes().trim()
                    : buildActualDataNodes(logicTable, rule);

            ShardingTableRuleConfiguration tableRule = new ShardingTableRuleConfiguration(logicTable, actualNodes);

            String dbAlgName = logicTable + "_db_alg";
            String tblAlgName = logicTable + "_table_alg";

            if (rule.getStrategy() == AxuuShardingProperties.StrategyType.HINT) {
                Properties hintProps = new Properties();
                hintProps.setProperty(SlotShardingCalculator.PROP_TABLE_INDEX_WIDTH, String.valueOf(rule.getTableIndexWidth()));
                shardingRule.getShardingAlgorithms().put(dbAlgName,
                        new AlgorithmConfiguration(DirectHintShardingAlgorithm.TYPE, hintProps));
                shardingRule.getShardingAlgorithms().put(tblAlgName,
                        new AlgorithmConfiguration(DirectHintShardingAlgorithm.TYPE, hintProps));
                tableRule.setDatabaseShardingStrategy(new HintShardingStrategyConfiguration(dbAlgName));
                tableRule.setTableShardingStrategy(new HintShardingStrategyConfiguration(tblAlgName));
            } else {
                if (isBlank(rule.getShardingColumn())) {
                    throw new IllegalStateException("分片表 [" + logicTable + "] 采用 STANDARD 策略时必须配置 sharding-column");
                }
                Properties commonProps = new Properties();
                commonProps.setProperty(SlotShardingCalculator.PROP_DB_COUNT, String.valueOf(rule.getDbCount()));
                commonProps.setProperty(SlotShardingCalculator.PROP_TABLES_PER_DB, String.valueOf(rule.getTablesPerDb()));
                commonProps.setProperty(SlotShardingCalculator.PROP_DB_PREFIX, rule.getDbPrefix());
                commonProps.setProperty(SlotShardingCalculator.PROP_TABLE_PREFIX, rule.resolvedTablePrefix(logicTable));
                commonProps.setProperty(SlotShardingCalculator.PROP_TABLE_INDEX_WIDTH, String.valueOf(rule.getTableIndexWidth()));
                if (!isBlank(rule.getSalt())) {
                    commonProps.setProperty(SlotShardingCalculator.PROP_SALT, rule.getSalt());
                }

                shardingRule.getShardingAlgorithms().put(dbAlgName,
                        new AlgorithmConfiguration(Murmur3SlotDatabaseShardingAlgorithm.TYPE, commonProps));
                shardingRule.getShardingAlgorithms().put(tblAlgName,
                        new AlgorithmConfiguration(Murmur3SlotTableShardingAlgorithm.TYPE, commonProps));

                tableRule.setDatabaseShardingStrategy(
                        new StandardShardingStrategyConfiguration(rule.getShardingColumn(), dbAlgName));
                tableRule.setTableShardingStrategy(
                        new StandardShardingStrategyConfiguration(rule.getShardingColumn(), tblAlgName));
            }

            if (!isBlank(rule.getKeyGenerateColumn())) {
                String keyGenName = logicTable + "_keygen";
                Properties kgProps = new Properties();
                rule.getKeyGeneratorProps().forEach(kgProps::setProperty);
                shardingRule.getKeyGenerators().put(keyGenName,
                        new AlgorithmConfiguration(rule.getKeyGeneratorType(), kgProps));
                tableRule.setKeyGenerateStrategy(
                        new KeyGenerateStrategyConfiguration(rule.getKeyGenerateColumn(), keyGenName));
            }

            shardingRule.getTables().add(tableRule);
        }
        return shardingRule;
    }

    /**
     * 自动展开实际数据节点，天然支持两位补零后缀（如 {@code ds_0.statements_00,...,ds_1.statements_09}）。
     */
    public static String buildActualDataNodes(String logicTable, AxuuShardingProperties.TableRuleProps rule) {
        String tablePrefix = rule.resolvedTablePrefix(logicTable);
        List<String> nodes = new ArrayList<>(rule.getDbCount() * rule.getTablesPerDb());
        for (int db = 0; db < rule.getDbCount(); db++) {
            String dbName = SlotShardingCalculator.formatDbName(rule.getDbPrefix(), db);
            for (int tbl = 0; tbl < rule.getTablesPerDb(); tbl++) {
                String tblName = SlotShardingCalculator.formatTableName(tablePrefix, tbl, rule.getTableIndexWidth());
                nodes.add(dbName + "." + tblName);
            }
        }
        return String.join(",", nodes);
    }

    private static boolean isBlank(String text) {
        return text == null || text.trim().isEmpty();
    }

    /**
     * 防止 HikariCP 把 JDBC 驱动的 {@link SQLFeatureNotSupportedException}（如 PostgreSQL {@code 0A000}）
     * 误判为连接损坏而打印大量 WARN 并驱逐正常连接。
     */
    public static final class UnsupportedFeatureNoEvictOverride implements SQLExceptionOverride {

        @java.lang.Override
        public Override adjudicate(SQLException sqlException) {
            if (sqlException instanceof SQLFeatureNotSupportedException
                    || "0A000".equals(sqlException.getSQLState())) {
                return Override.DO_NOT_EVICT;
            }
            return Override.CONTINUE_EVICT;
        }
    }
}
