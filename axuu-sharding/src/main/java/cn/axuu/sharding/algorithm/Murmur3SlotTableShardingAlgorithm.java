package cn.axuu.sharding.algorithm;

import org.apache.shardingsphere.sharding.api.sharding.standard.PreciseShardingValue;
import org.apache.shardingsphere.sharding.api.sharding.standard.RangeShardingValue;
import org.apache.shardingsphere.sharding.api.sharding.standard.StandardShardingAlgorithm;

import java.util.Collection;
import java.util.Properties;

/**
 * ShardingSphere 5.4.0 自定义分表算法（MurmurHash3 二维槽位 + 支持两位补零 _00~_09）。
 * <p>
 * 槽位计算：{@code slot = unsigned(murmur3(key + salt)) % (dbCount * tablesPerDb)}，
 * 分表编号 {@code tableIndex = slot % tablesPerDb}。
 */
public class Murmur3SlotTableShardingAlgorithm implements StandardShardingAlgorithm<Comparable<?>> {

    public static final String TYPE = "AXUU_MURMUR3_SLOT_TABLE";

    private int dbCount = 2;
    private int tablesPerDb = 10;
    private String tablePrefix = "";
    private int tableIndexWidth = 2;
    private String salt = "";

    @Override
    public void init(Properties props) {
        this.dbCount = SlotShardingCalculator.getIntProp(props, SlotShardingCalculator.PROP_DB_COUNT, 2);
        this.tablesPerDb = SlotShardingCalculator.getIntProp(props, SlotShardingCalculator.PROP_TABLES_PER_DB, 10);
        this.tablePrefix = SlotShardingCalculator.getStringProp(props, SlotShardingCalculator.PROP_TABLE_PREFIX, "");
        this.tableIndexWidth = SlotShardingCalculator.getIntProp(props, SlotShardingCalculator.PROP_TABLE_INDEX_WIDTH, 2);
        this.salt = SlotShardingCalculator.getStringProp(props, SlotShardingCalculator.PROP_SALT, "");
        if (dbCount <= 0 || tablesPerDb <= 0) {
            throw new IllegalArgumentException("db-count 和 tables-per-db 必须大于 0");
        }
    }

    @Override
    public String doSharding(Collection<String> availableTargetNames, PreciseShardingValue<Comparable<?>> shardingValue) {
        SlotShardingCalculator.SlotPosition pos =
                SlotShardingCalculator.calculate(shardingValue.getValue(), dbCount, tablesPerDb, salt);
        String prefix = (tablePrefix != null && !tablePrefix.trim().isEmpty())
                ? tablePrefix
                : shardingValue.getLogicTableName() + "_";
        String expected = SlotShardingCalculator.formatTableName(prefix, pos.tableIndex(), tableIndexWidth);
        for (String target : availableTargetNames) {
            if (target.equals(expected)) {
                return target;
            }
        }
        String suffix = "_" + SlotShardingCalculator.formatTableSuffix(pos.tableIndex(), tableIndexWidth);
        for (String target : availableTargetNames) {
            if (target.endsWith(suffix)) {
                return target;
            }
        }
        throw new IllegalArgumentException(
                "未匹配到目标物理表: expected=" + expected + ", available=" + availableTargetNames
                        + ", shardingValue=" + shardingValue.getValue());
    }

    @Override
    public Collection<String> doSharding(Collection<String> availableTargetNames, RangeShardingValue<Comparable<?>> shardingValue) {
        throw new UnsupportedOperationException(
                "AXUU_MURMUR3_SLOT_TABLE 为哈希分表算法，不支持范围条件查询（列=" + shardingValue.getColumnName() + "）");
    }

    @Override
    public String getType() {
        return TYPE;
    }
}
