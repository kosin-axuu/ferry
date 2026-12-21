package cn.axuu.sharding.config;

import cn.axuu.sharding.gray.OperationRoute;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code axuu.sharding.*} 强类型分库分表配置属性。
 */
@ConfigurationProperties(prefix = "axuu.sharding")
public class AxuuShardingProperties {

    /**
     * 总开关，默认 false；显式设为 true 才装配独立的 ShardingSphere 数据源与 MyBatis 会话模板
     */
    private boolean enabled = false;

    /**
     * 是否打印 ShardingSphere 路由后的真实 SQL（调试期开启）
     */
    private boolean sqlShow = false;

    /**
     * 可选：显式指定数据库方言（MYSQL / MARIADB / POSTGRESQL / SQLSERVER / ORACLE / DM / KINGBASE / OPENGAUSS / H2）；
     * 留空时自动根据首个物理数据源的 jdbcUrl 识别。
     */
    private String databaseType;

    /**
     * 物理数据源集合（key 即逻辑数据源名，如 ds_0、ds_1）
     */
    private Map<String, DataSourceProps> datasources = new LinkedHashMap<>();

    /**
     * 可选：独立老库单表数据源（灰度切流/回滚/双写用）；
     * 留空且 {@code gray.use-primary-as-legacy=true} 时自动复用宿主主库 DataSource。
     */
    private DataSourceProps legacyDatasource;

    /**
     * 逻辑分片表规则集合（key 即逻辑表名，如 statements）
     */
    private Map<String, TableRuleProps> tables = new LinkedHashMap<>();

    /**
     * 细粒度灰度路由与回滚配置（表级、读写/增删改查分离、黑白名单、百分比、双写）
     */
    private GrayProps gray = new GrayProps();

    /**
     * 独立原生 MyBatis 配置
     */
    private MyBatisProps mybatis = new MyBatisProps();

    /**
     * 传递给 ShardingSphere 的额外属性（如 max-connections-size-per-query）
     */
    private Map<String, String> props = new LinkedHashMap<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isSqlShow() {
        return sqlShow;
    }

    public void setSqlShow(boolean sqlShow) {
        this.sqlShow = sqlShow;
    }

    public String getDatabaseType() {
        return databaseType;
    }

    public void setDatabaseType(String databaseType) {
        this.databaseType = databaseType;
    }

    public Map<String, DataSourceProps> getDatasources() {
        return datasources;
    }

    public void setDatasources(Map<String, DataSourceProps> datasources) {
        this.datasources = datasources;
    }

    public DataSourceProps getLegacyDatasource() {
        return legacyDatasource;
    }

    public void setLegacyDatasource(DataSourceProps legacyDatasource) {
        this.legacyDatasource = legacyDatasource;
    }

    public Map<String, TableRuleProps> getTables() {
        return tables;
    }

    public void setTables(Map<String, TableRuleProps> tables) {
        this.tables = tables;
    }

    public GrayProps getGray() {
        return gray;
    }

    public void setGray(GrayProps gray) {
        this.gray = gray;
    }

    public MyBatisProps getMybatis() {
        return mybatis;
    }

    public void setMybatis(MyBatisProps mybatis) {
        this.mybatis = mybatis;
    }

    public Map<String, String> getProps() {
        return props;
    }

    public void setProps(Map<String, String> props) {
        this.props = props;
    }

    public enum StrategyType {
        STANDARD,
        HINT
    }

    public static class DataSourceProps {

        private String jdbcUrl;
        private String username;
        private String password;
        private String driverClassName;
        private int maximumPoolSize = 10;
        private int minimumIdle = 2;
        private long connectionTimeoutMs = 30000L;
        private String poolName;

        public String getJdbcUrl() {
            return jdbcUrl;
        }

        public void setJdbcUrl(String jdbcUrl) {
            this.jdbcUrl = jdbcUrl;
        }

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }

        public String getDriverClassName() {
            return driverClassName;
        }

        public void setDriverClassName(String driverClassName) {
            this.driverClassName = driverClassName;
        }

        public int getMaximumPoolSize() {
            return maximumPoolSize;
        }

        public void setMaximumPoolSize(int maximumPoolSize) {
            this.maximumPoolSize = maximumPoolSize;
        }

        public int getMinimumIdle() {
            return minimumIdle;
        }

        public void setMinimumIdle(int minimumIdle) {
            this.minimumIdle = minimumIdle;
        }

        public long getConnectionTimeoutMs() {
            return connectionTimeoutMs;
        }

        public void setConnectionTimeoutMs(long connectionTimeoutMs) {
            this.connectionTimeoutMs = connectionTimeoutMs;
        }

        public String getPoolName() {
            return poolName;
        }

        public void setPoolName(String poolName) {
            this.poolName = poolName;
        }
    }

    public static class TableRuleProps {

        /**
         * ShardingSphere 实际数据节点表达式，留空时自动按 dbPrefix/dbCount/tablePrefix/tablesPerDb/tableIndexWidth 推导。
         * 例如 2 库 × 10 表两位补零自动生成 {@code ds_$->{0..1}.statements_0$->{0..9}}。
         */
        private String actualDataNodes;

        /**
         * 分片列名（STANDARD 策略必填，如 course_id）
         */
        private String shardingColumn;

        /**
         * 物理库前缀（如 ds_）
         */
        private String dbPrefix = "ds_";

        /**
         * 物理库数量（默认 2）
         */
        private int dbCount = 2;

        /**
         * 物理表前缀（留空默认 {@code <logicTable>_}，如 statements_）
         */
        private String tablePrefix;

        /**
         * 每库物理表数量（默认 10）
         */
        private int tablesPerDb = 10;

        /**
         * 表后缀数字宽度（2 表示两位补零 00~09；1 表示不补零 0~9）
         */
        private int tableIndexWidth = 2;

        /**
         * 哈希盐值（可选，默认空串）
         */
        private String salt = "";

        /**
         * 路由策略类型：STANDARD（SQL 列自动路由，默认）或 HINT（强制 Hint 注解路由）
         */
        private StrategyType strategy = StrategyType.STANDARD;

        /**
         * 可选：分布式主键列名与生成器类型（如 SNOWFLAKE）
         */
        private String keyGenerateColumn;
        private String keyGeneratorType = "SNOWFLAKE";
        private Map<String, String> keyGeneratorProps = new LinkedHashMap<>();

        public String getActualDataNodes() {
            return actualDataNodes;
        }

        public void setActualDataNodes(String actualDataNodes) {
            this.actualDataNodes = actualDataNodes;
        }

        public String getShardingColumn() {
            return shardingColumn;
        }

        public void setShardingColumn(String shardingColumn) {
            this.shardingColumn = shardingColumn;
        }

        public String getDbPrefix() {
            return dbPrefix;
        }

        public void setDbPrefix(String dbPrefix) {
            this.dbPrefix = dbPrefix;
        }

        public int getDbCount() {
            return dbCount;
        }

        public void setDbCount(int dbCount) {
            this.dbCount = dbCount;
        }

        public String getTablePrefix() {
            return tablePrefix;
        }

        public void setTablePrefix(String tablePrefix) {
            this.tablePrefix = tablePrefix;
        }

        public int getTablesPerDb() {
            return tablesPerDb;
        }

        public void setTablesPerDb(int tablesPerDb) {
            this.tablesPerDb = tablesPerDb;
        }

        public int getTableIndexWidth() {
            return tableIndexWidth;
        }

        public void setTableIndexWidth(int tableIndexWidth) {
            this.tableIndexWidth = tableIndexWidth;
        }

        public String getSalt() {
            return salt;
        }

        public void setSalt(String salt) {
            this.salt = salt;
        }

        public StrategyType getStrategy() {
            return strategy;
        }

        public void setStrategy(StrategyType strategy) {
            this.strategy = strategy;
        }

        public String getKeyGenerateColumn() {
            return keyGenerateColumn;
        }

        public void setKeyGenerateColumn(String keyGenerateColumn) {
            this.keyGenerateColumn = keyGenerateColumn;
        }

        public String getKeyGeneratorType() {
            return keyGeneratorType;
        }

        public void setKeyGeneratorType(String keyGeneratorType) {
            this.keyGeneratorType = keyGeneratorType;
        }

        public Map<String, String> getKeyGeneratorProps() {
            return keyGeneratorProps;
        }

        public void setKeyGeneratorProps(Map<String, String> keyGeneratorProps) {
            this.keyGeneratorProps = keyGeneratorProps;
        }

        public String resolvedTablePrefix(String logicTable) {
            return (tablePrefix == null || tablePrefix.trim().isEmpty()) ? logicTable + "_" : tablePrefix;
        }
    }

    public static class MyBatisProps {

        private List<String> mapperLocations = new ArrayList<>();
        private String typeAliasesPackage;
        private boolean mapUnderscoreToCamelCase = true;

        public List<String> getMapperLocations() {
            return mapperLocations;
        }

        public void setMapperLocations(List<String> mapperLocations) {
            this.mapperLocations = mapperLocations;
        }

        public String getTypeAliasesPackage() {
            return typeAliasesPackage;
        }

        public void setTypeAliasesPackage(String typeAliasesPackage) {
            this.typeAliasesPackage = typeAliasesPackage;
        }

        public boolean isMapUnderscoreToCamelCase() {
            return mapUnderscoreToCamelCase;
        }

        public void setMapUnderscoreToCamelCase(boolean mapUnderscoreToCamelCase) {
            this.mapUnderscoreToCamelCase = mapUnderscoreToCamelCase;
        }
    }

    /**
     * 细粒度灰度切流与回滚配置（{@code axuu.sharding.gray.*}）。
     */
    public static class GrayProps {

        /**
         * 是否启用细粒度灰度路由拦截器（默认 true，默认路由规则仍为 SHARDING，零侵入兼容旧配置）
         */
        private boolean enabled = true;

        /**
         * 当未显式配置 {@code axuu.sharding.legacy-datasource} 时，是否自动复用宿主应用的主库 {@code DataSource} 作为老库目标
         */
        private boolean usePrimaryAsLegacy = true;

        /**
         * 全局默认规则（表级未覆盖时生效）
         */
        private GrayTableProps defaultRule = new GrayTableProps();

        /**
         * 按逻辑表名配置的独立灰度规则（如 {@code axuu.sharding.gray.tables.statements.*}）
         */
        private Map<String, GrayTableProps> tables = new LinkedHashMap<>();

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public boolean isUsePrimaryAsLegacy() {
            return usePrimaryAsLegacy;
        }

        public void setUsePrimaryAsLegacy(boolean usePrimaryAsLegacy) {
            this.usePrimaryAsLegacy = usePrimaryAsLegacy;
        }

        public GrayTableProps getDefaultRule() {
            return defaultRule;
        }

        public void setDefaultRule(GrayTableProps defaultRule) {
            this.defaultRule = defaultRule;
        }

        public Map<String, GrayTableProps> getTables() {
            return tables;
        }

        public void setTables(Map<String, GrayTableProps> tables) {
            this.tables = tables;
        }
    }

    public static class GrayTableProps {

        /** 读操作默认路由（LEGACY / SHARDING / GRAY），默认 SHARDING */
        private OperationRoute readRoute = OperationRoute.SHARDING;

        /** 写操作默认路由（LEGACY / SHARDING / GRAY / DUAL_LEGACY_PRIMARY / DUAL_SHARDING_PRIMARY），默认 SHARDING */
        private OperationRoute writeRoute = OperationRoute.SHARDING;

        /** 可选：单独覆盖 SELECT 路由 */
        private OperationRoute selectRoute;

        /** 可选：单独覆盖 INSERT 路由（紧急止血时可仅设为 LEGACY，停止新表入库） */
        private OperationRoute insertRoute;

        /** 可选：单独覆盖 UPDATE 路由 */
        private OperationRoute updateRoute;

        /** 可选：单独覆盖 DELETE 路由 */
        private OperationRoute deleteRoute;

        /** 灰度放量百分比（0~100，仅在路由为 GRAY 时生效） */
        private int grayPercent = 100;

        /** 白名单（命中强制走新分片库，如测试课程 ID / 租户 ID） */
        private List<String> whitelist = new ArrayList<>();

        /** 黑名单（命中强制走老库，优先级高于白名单与百分比） */
        private List<String> blacklist = new ArrayList<>();

        /** 双写模式下辅库写入失败是否抛异常中止主流程（默认 false：仅记 ERROR 日志与指标） */
        private boolean dualWriteFailFast = false;

        public OperationRoute getReadRoute() {
            return readRoute;
        }

        public void setReadRoute(OperationRoute readRoute) {
            this.readRoute = readRoute;
        }

        public OperationRoute getWriteRoute() {
            return writeRoute;
        }

        public void setWriteRoute(OperationRoute writeRoute) {
            this.writeRoute = writeRoute;
        }

        public OperationRoute getSelectRoute() {
            return selectRoute;
        }

        public void setSelectRoute(OperationRoute selectRoute) {
            this.selectRoute = selectRoute;
        }

        public OperationRoute getInsertRoute() {
            return insertRoute;
        }

        public void setInsertRoute(OperationRoute insertRoute) {
            this.insertRoute = insertRoute;
        }

        public OperationRoute getUpdateRoute() {
            return updateRoute;
        }

        public void setUpdateRoute(OperationRoute updateRoute) {
            this.updateRoute = updateRoute;
        }

        public OperationRoute getDeleteRoute() {
            return deleteRoute;
        }

        public void setDeleteRoute(OperationRoute deleteRoute) {
            this.deleteRoute = deleteRoute;
        }

        public int getGrayPercent() {
            return grayPercent;
        }

        public void setGrayPercent(int grayPercent) {
            this.grayPercent = grayPercent;
        }

        public List<String> getWhitelist() {
            return whitelist;
        }

        public void setWhitelist(List<String> whitelist) {
            this.whitelist = whitelist;
        }

        public List<String> getBlacklist() {
            return blacklist;
        }

        public void setBlacklist(List<String> blacklist) {
            this.blacklist = blacklist;
        }

        public boolean isDualWriteFailFast() {
            return dualWriteFailFast;
        }

        public void setDualWriteFailFast(boolean dualWriteFailFast) {
            this.dualWriteFailFast = dualWriteFailFast;
        }
    }
}
