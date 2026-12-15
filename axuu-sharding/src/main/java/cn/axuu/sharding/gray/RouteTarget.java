package cn.axuu.sharding.gray;

/**
 * 物理执行目标：老库单表（LEGACY）或新分库分表（SHARDING）。
 */
public enum RouteTarget {
    LEGACY,
    SHARDING
}
