package cn.axuu.sharding.algorithm;

import java.util.Properties;
import java.util.Objects;

/**
 * 二维槽位防倾斜分片计算器。
 * <p>
 * 将分片键先通过 MurmurHash3 映射到统一逻辑槽位 {@code slot ∈ [0, dbCount * tablesPerDb - 1]}，再拆分为：
 * <ul>
 *   <li>库编号：{@code dbIndex = slot / tablesPerDb}</li>
 *   <li>表编号：{@code tableIndex = slot % tablesPerDb}</li>
 * </ul>
 * 从而彻底杜绝分库分表同模倾斜（例如 2 库 × 10 表 = 20 槽位，严格均匀落入 ds_0/ds_1 的 _00~_09）。
 */
public final class SlotShardingCalculator {

    public static final String PROP_DB_COUNT = "db-count";
    public static final String PROP_TABLES_PER_DB = "tables-per-db";
    public static final String PROP_DB_PREFIX = "db-prefix";
    public static final String PROP_TABLE_PREFIX = "table-prefix";
    public static final String PROP_TABLE_INDEX_WIDTH = "table-index-width";
    public static final String PROP_SALT = "salt";

    private SlotShardingCalculator() {
    }

    public static final class SlotPosition {

        private final int slot;
        private final int dbIndex;
        private final int tableIndex;

        public SlotPosition(int slot, int dbIndex, int tableIndex) {
            this.slot = slot;
            this.dbIndex = dbIndex;
            this.tableIndex = tableIndex;
        }

        public int slot() {
            return slot;
        }

        public int dbIndex() {
            return dbIndex;
        }

        public int tableIndex() {
            return tableIndex;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof SlotPosition)) {
                return false;
            }
            SlotPosition that = (SlotPosition) o;
            return slot == that.slot && dbIndex == that.dbIndex && tableIndex == that.tableIndex;
        }

        @Override
        public int hashCode() {
            return Objects.hash(slot, dbIndex, tableIndex);
        }

        @Override
        public String toString() {
            return "SlotPosition{" +
                    "slot=" + slot +
                    ", dbIndex=" + dbIndex +
                    ", tableIndex=" + tableIndex +
                    '}';
        }
    }

    public static SlotPosition calculate(Object shardingKey, int dbCount, int tablesPerDb, String salt) {
        if (shardingKey == null) {
            throw new IllegalArgumentException("分片键值不能为空");
        }
        if (dbCount <= 0 || tablesPerDb <= 0) {
            throw new IllegalArgumentException("dbCount 与 tablesPerDb 必须大于 0: dbCount=" + dbCount + ", tablesPerDb=" + tablesPerDb);
        }
        String raw = String.valueOf(shardingKey) + (salt == null ? "" : salt);
        long unsignedHash = Integer.toUnsignedLong(Murmur3Hash.hash32(raw));
        long totalSlots = (long) dbCount * tablesPerDb;
        int slot = (int) (unsignedHash % totalSlots);
        return fromSlot(slot, dbCount, tablesPerDb);
    }

    public static SlotPosition fromSlot(int slot, int dbCount, int tablesPerDb) {
        int totalSlots = dbCount * tablesPerDb;
        if (slot < 0 || slot >= totalSlots) {
            throw new IllegalArgumentException("槽位越界: slot=" + slot + ", 合法范围=[0, " + (totalSlots - 1) + "]");
        }
        int dbIndex = slot / tablesPerDb;
        int tableIndex = slot % tablesPerDb;
        return new SlotPosition(slot, dbIndex, tableIndex);
    }

    public static String formatDbName(String dbPrefix, int dbIndex) {
        String prefix = (dbPrefix == null || dbPrefix.trim().isEmpty()) ? "ds_" : dbPrefix;
        return prefix + dbIndex;
    }

    public static String formatTableSuffix(int tableIndex, int indexWidth) {
        if (indexWidth > 1) {
            return String.format("%0" + indexWidth + "d", tableIndex);
        }
        return String.valueOf(tableIndex);
    }

    public static String formatTableName(String tablePrefix, int tableIndex, int indexWidth) {
        if (tablePrefix == null || tablePrefix.trim().isEmpty()) {
            throw new IllegalArgumentException("tablePrefix 不能为空");
        }
        return tablePrefix + formatTableSuffix(tableIndex, indexWidth);
    }

    public static int getIntProp(Properties props, String key, int defaultValue) {
        if (props == null) {
            return defaultValue;
        }
        String value = props.getProperty(key);
        if (value == null || value.trim().isEmpty()) {
            return defaultValue;
        }
        return Integer.parseInt(value.trim());
    }

    public static String getStringProp(Properties props, String key, String defaultValue) {
        if (props == null) {
            return defaultValue;
        }
        String value = props.getProperty(key);
        return (value == null || value.trim().isEmpty()) ? defaultValue : value.trim();
    }
}
