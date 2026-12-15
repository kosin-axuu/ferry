package cn.axuu.sharding.gray;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.Objects;
import java.util.logging.Logger;

/**
 * 纯 Java 零 Spring 依赖的双轨路由数据源：
 * 根据 {@link ShardingGrayContext#getActiveTarget()} 动态在「老库单表」与「新分库分表」之间切换连接。
 * <p>
 * 未配置老库数据源时自动始终路由到新分片库，完全兼容纯新库场景。
 */
public class AxuuRoutingDataSource implements DataSource {

    private final DataSource shardingDataSource;
    private final DataSource legacyDataSource;

    public AxuuRoutingDataSource(DataSource shardingDataSource, DataSource legacyDataSource) {
        this.shardingDataSource = Objects.requireNonNull(shardingDataSource, "shardingDataSource 不能为空");
        this.legacyDataSource = legacyDataSource;
    }

    public DataSource getShardingDataSource() {
        return shardingDataSource;
    }

    public DataSource getLegacyDataSource() {
        return legacyDataSource;
    }

    public boolean hasLegacyDataSource() {
        return legacyDataSource != null;
    }

    public DataSource resolveDataSource(RouteTarget target) {
        if (target == RouteTarget.LEGACY && legacyDataSource != null) {
            return legacyDataSource;
        }
        return shardingDataSource;
    }

    private DataSource currentTarget() {
        RouteTarget target = ShardingGrayContext.getActiveTarget();
        return resolveDataSource(target == null ? RouteTarget.SHARDING : target);
    }

    @Override
    public Connection getConnection() throws SQLException {
        return currentTarget().getConnection();
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        return currentTarget().getConnection(username, password);
    }

    @Override
    public PrintWriter getLogWriter() throws SQLException {
        return currentTarget().getLogWriter();
    }

    @Override
    public void setLogWriter(PrintWriter out) throws SQLException {
        currentTarget().setLogWriter(out);
    }

    @Override
    public void setLoginTimeout(int seconds) throws SQLException {
        currentTarget().setLoginTimeout(seconds);
    }

    @Override
    public int getLoginTimeout() throws SQLException {
        return currentTarget().getLoginTimeout();
    }

    @Override
    public Logger getParentLogger() throws SQLFeatureNotSupportedException {
        return currentTarget().getParentLogger();
    }

    @Override
    public <T> T unwrap(Class<T> iface) throws SQLException {
        if (iface.isInstance(this)) {
            return iface.cast(this);
        }
        return currentTarget().unwrap(iface);
    }

    @Override
    public boolean isWrapperFor(Class<?> iface) throws SQLException {
        return iface.isInstance(this) || currentTarget().isWrapperFor(iface);
    }
}
