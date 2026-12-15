package cn.axuu.sharding.gray;

/**
 * 单个 SQL 操作维度（READ / WRITE / SELECT / INSERT / UPDATE / DELETE）的路由策略。
 */
public enum OperationRoute {
    /** 强制走老库（如灰度止血：关闭新表入库，回切老库） */
    LEGACY,
    /** 强制走新分片库 */
    SHARDING,
    /** 按该表的黑白名单 + 百分比灰度规则动态路由 */
    GRAY,
    /** 双写：老库为主（失败抛异常），新分片库为辅（默认容错记日志） */
    DUAL_LEGACY_PRIMARY,
    /** 双写：新分片库为主（失败抛异常），老库为辅（保留随时无损回滚能力） */
    DUAL_SHARDING_PRIMARY
}
