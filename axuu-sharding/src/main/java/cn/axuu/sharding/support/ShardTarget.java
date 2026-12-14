package cn.axuu.sharding.support;

/**
 * 一次分库分表路由寻址的物理目标描述。
 *
 * @param logicTable 逻辑表名（如 {@code statements}）
 * @param slot       全局逻辑槽位号（如 {@code 0..19}）
 * @param dbIndex    物理库索引（如 {@code 0..1}）
 * @param dbName     物理数据源名（如 {@code ds_0}）
 * @param tableIndex 库内表索引（如 {@code 0..9}）
 * @param tableName  真实物理表名（如 {@code statements_03}）
 */
public record ShardTarget(
        String logicTable,
        int slot,
        int dbIndex,
        String dbName,
        int tableIndex,
        String tableName
) {

    public String qualifiedName() {
        return dbName + "." + tableName;
    }
}
