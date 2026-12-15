package cn.axuu.sharding.config;

/**
 * Starter 注册的 Bean 名称常量。
 * <p>
 * 刻意使用 {@code axuuSharding*} 独立前缀且均不标 {@code @Primary}，
 * 以便与宿主应用默认的主库 DataSource / JPA EntityManagerFactory / MyBatis-Plus 彻底物理隔离、和平共存。
 */
public final class AxuuShardingBeanNames {

    public static final String PHYSICAL_DATA_SOURCES = "axuuShardingPhysicalDataSources";
    public static final String DATA_SOURCE = "axuuShardingDataSource";
    public static final String SQL_SESSION_FACTORY = "axuuShardingSqlSessionFactory";
    public static final String SQL_SESSION_TEMPLATE = "axuuShardingSqlSessionTemplate";
    public static final String TRANSACTION_MANAGER = "axuuShardingTransactionManager";
    public static final String ROUTER = "axuuShardingRouter";
    public static final String PHYSICAL_TEMPLATE = "axuuShardingPhysicalTemplate";
    public static final String DATABASE_DIALECT = "axuuShardingDatabaseDialect";
    public static final String GRAY_ROUTING_MANAGER = "axuuShardingGrayRoutingManager";
    public static final String ROUTING_DATA_SOURCE = "axuuShardingRoutingDataSource";

    private AxuuShardingBeanNames() {
    }
}
