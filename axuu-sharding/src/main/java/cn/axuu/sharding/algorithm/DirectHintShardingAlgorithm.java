package cn.axuu.sharding.algorithm;

import org.apache.shardingsphere.sharding.api.sharding.hint.HintShardingAlgorithm;
import org.apache.shardingsphere.sharding.api.sharding.hint.HintShardingValue;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Properties;
import java.util.Set;

/**
 * ShardingSphere 5.4.0 Hint 强制路由算法。
 * <p>
 * 配合 {@code @ShardingHint} 或 {@code HintManager} 使用，支持直接传入：
 * <ul>
 *   <li>完整物理库名 / 表名（如 {@code ds_1}、{@code statements_03}）；</li>
 *   <li>整型索引（如 {@code 0}、{@code 3}，按配置的 {@code table-index-width} 自动补零匹配）。</li>
 * </ul>
 */
public class DirectHintShardingAlgorithm implements HintShardingAlgorithm<Comparable<?>> {

    public static final String TYPE = "AXUU_DIRECT_HINT";

    private int tableIndexWidth = 2;

    @Override
    public void init(Properties props) {
        this.tableIndexWidth = SlotShardingCalculator.getIntProp(props, SlotShardingCalculator.PROP_TABLE_INDEX_WIDTH, 2);
    }

    @Override
    public Collection<String> doSharding(Collection<String> availableTargetNames, HintShardingValue<Comparable<?>> shardingValue) {
        Collection<Comparable<?>> values = shardingValue.getValues();
        if (values == null || values.isEmpty()) {
            return availableTargetNames;
        }
        Set<String> matched = new LinkedHashSet<>();
        for (Comparable<?> val : values) {
            if (val == null) {
                continue;
            }
            String text = String.valueOf(val).trim();
            boolean exactHit = false;
            for (String target : availableTargetNames) {
                if (target.equals(text)) {
                    matched.add(target);
                    exactHit = true;
                }
            }
            if (exactHit) {
                continue;
            }
            String suffixPlain = "_" + text;
            String suffixPadded = text.matches("\\d+")
                    ? "_" + SlotShardingCalculator.formatTableSuffix(Integer.parseInt(text), tableIndexWidth)
                    : suffixPlain;
            for (String target : availableTargetNames) {
                if (target.endsWith(suffixPadded) || target.endsWith(suffixPlain)) {
                    matched.add(target);
                }
            }
        }
        if (matched.isEmpty()) {
            throw new IllegalArgumentException(
                    "Hint 路由未匹配到目标节点: values=" + values + ", available=" + availableTargetNames);
        }
        return matched;
    }

    @Override
    public String getType() {
        return TYPE;
    }
}
