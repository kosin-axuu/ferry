package cn.axuu.sharding.gray;

/**
 * 线程级灰度路由上下文：
 * <ul>
 *   <li>业务侧可显式设置灰度 key（如租户 ID、用户 ID、课程 ID）或强制目标库；</li>
 *   <li>内部供 {@link AxuuGrayRoutingInterceptor} 与 {@link AxuuRoutingDataSource} 传递本次 SQL 的目标库。</li>
 * </ul>
 */
public final class ShardingGrayContext {

    private static final ThreadLocal<String> ROUTE_KEY = new ThreadLocal<>();
    private static final ThreadLocal<RouteTarget> FORCED_TARGET = new ThreadLocal<>();
    private static final ThreadLocal<RouteTarget> ACTIVE_TARGET = new ThreadLocal<>();

    private ShardingGrayContext() {
    }

    public static void setRouteKey(String key) {
        if (key == null || key.trim().isEmpty()) {
            ROUTE_KEY.remove();
        } else {
            ROUTE_KEY.set(key.trim());
        }
    }

    public static String getRouteKey() {
        return ROUTE_KEY.get();
    }

    public static void forceTarget(RouteTarget target) {
        if (target == null) {
            FORCED_TARGET.remove();
        } else {
            FORCED_TARGET.set(target);
        }
    }

    public static RouteTarget getForcedTarget() {
        return FORCED_TARGET.get();
    }

    static RouteTarget setActiveTarget(RouteTarget target) {
        RouteTarget prev = ACTIVE_TARGET.get();
        if (target == null) {
            ACTIVE_TARGET.remove();
        } else {
            ACTIVE_TARGET.set(target);
        }
        return prev;
    }

    public static RouteTarget getActiveTarget() {
        return ACTIVE_TARGET.get();
    }

    public static void clear() {
        ROUTE_KEY.remove();
        FORCED_TARGET.remove();
        ACTIVE_TARGET.remove();
    }

    /**
     * 便携作用域：配合 try-with-resources 使用，确保退出后自动还原上下文，防止线程池串号。
     */
    public static Scope withRouteKey(String key) {
        String prevKey = ROUTE_KEY.get();
        RouteTarget prevForce = FORCED_TARGET.get();
        setRouteKey(key);
        return () -> {
            setRouteKey(prevKey);
            forceTarget(prevForce);
        };
    }

    public static Scope withForcedTarget(RouteTarget target) {
        String prevKey = ROUTE_KEY.get();
        RouteTarget prevForce = FORCED_TARGET.get();
        forceTarget(target);
        return () -> {
            setRouteKey(prevKey);
            forceTarget(prevForce);
        };
    }

    @FunctionalInterface
    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }
}
