package cn.axuu.sharding.support;

import java.util.Objects;

/**
 * 一次分库分表路由寻址的物理目标描述。
 */
public final class ShardTarget {

    private final String logicTable;
    private final int slot;
    private final int dbIndex;
    private final String dbName;
    private final int tableIndex;
    private final String tableName;

    public ShardTarget(String logicTable, int slot, int dbIndex, String dbName, int tableIndex, String tableName) {
        this.logicTable = logicTable;
        this.slot = slot;
        this.dbIndex = dbIndex;
        this.dbName = dbName;
        this.tableIndex = tableIndex;
        this.tableName = tableName;
    }

    /**
     * 逻辑表名（如 {@code statements}）。
     */
    public String logicTable() {
        return logicTable;
    }

    /**
     * 全局逻辑槽位号（如 {@code 0..19}）。
     */
    public int slot() {
        return slot;
    }

    /**
     * 物理库索引（如 {@code 0..1}）。
     */
    public int dbIndex() {
        return dbIndex;
    }

    /**
     * 物理数据源名（如 {@code ds_0}）。
     */
    public String dbName() {
        return dbName;
    }

    /**
     * 库内表索引（如 {@code 0..9}）。
     */
    public int tableIndex() {
        return tableIndex;
    }

    /**
     * 真实物理表名（如 {@code statements_03}）。
     */
    public String tableName() {
        return tableName;
    }

    public String qualifiedName() {
        return dbName + "." + tableName;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ShardTarget)) {
            return false;
        }
        ShardTarget that = (ShardTarget) o;
        return slot == that.slot
                && dbIndex == that.dbIndex
                && tableIndex == that.tableIndex
                && Objects.equals(logicTable, that.logicTable)
                && Objects.equals(dbName, that.dbName)
                && Objects.equals(tableName, that.tableName);
    }

    @Override
    public int hashCode() {
        return Objects.hash(logicTable, slot, dbIndex, dbName, tableIndex, tableName);
    }

    @Override
    public String toString() {
        return "ShardTarget{" +
                "logicTable='" + logicTable + '\'' +
                ", slot=" + slot +
                ", dbIndex=" + dbIndex +
                ", dbName='" + dbName + '\'' +
                ", tableIndex=" + tableIndex +
                ", tableName='" + tableName + '\'' +
                '}';
    }
}
