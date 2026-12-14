package cn.axuu.sharding.config;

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
     * 物理数据源集合（key 即逻辑数据源名，如 ds_0、ds_1）
     */
    private Map<String, DataSourceProps> datasources = new LinkedHashMap<>();

    /**
     * 逻辑分片表规则集合（key 即逻辑表名，如 statements）
     */
    private Map<String, TableRuleProps> tables = new LinkedHashMap<>();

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

    public Map<String, DataSourceProps> getDatasources() {
        return datasources;
    }

    public void setDatasources(Map<String, DataSourceProps> datasources) {
        this.datasources = datasources;
    }

    public Map<String, TableRuleProps> getTables() {
        return tables;
    }

    public void setTables(Map<String, TableRuleProps> tables) {
        this.tables = tables;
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
            return (tablePrefix == null || tablePrefix.isBlank()) ? logicTable + "_" : tablePrefix;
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
}
