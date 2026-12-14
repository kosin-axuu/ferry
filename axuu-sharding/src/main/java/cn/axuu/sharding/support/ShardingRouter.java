package cn.axuu.sharding.support;

import cn.axuu.sharding.algorithm.SlotShardingCalculator;
import cn.axuu.sharding.config.AxuuShardingProperties;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 编程式分库分表寻址路由器。
 * <p>
 * 供业务代码、迁移脚本、监控对账随时计算某个业务键（如 {@code courseId}）归属的真实物理库与物理表，
 * 结果与 ShardingSphere SPI 分片算法保持 100% 一致。
 */
public class ShardingRouter {

    private final Map<String, AxuuShardingProperties.TableRuleProps> tableRules;

    public ShardingRouter(AxuuShardingProperties properties) {
        this.tableRules = Collections.unmodifiableMap(properties.getTables());
    }

    public ShardTarget route(String logicTable, Object shardingKey) {
        AxuuShardingProperties.TableRuleProps rule = requireRule(logicTable);
        SlotShardingCalculator.SlotPosition pos = SlotShardingCalculator.calculate(
                shardingKey, rule.getDbCount(), rule.getTablesPerDb(), rule.getSalt());
        return toTarget(logicTable, rule, pos);
    }

    public ShardTarget shardBySlot(String logicTable, int slot) {
        AxuuShardingProperties.TableRuleProps rule = requireRule(logicTable);
        SlotShardingCalculator.SlotPosition pos = SlotShardingCalculator.fromSlot(
                slot, rule.getDbCount(), rule.getTablesPerDb());
        return toTarget(logicTable, rule, pos);
    }

    public int totalShards(String logicTable) {
        AxuuShardingProperties.TableRuleProps rule = requireRule(logicTable);
        return rule.getDbCount() * rule.getTablesPerDb();
    }

    public List<ShardTarget> allShards(String logicTable) {
        AxuuShardingProperties.TableRuleProps rule = requireRule(logicTable);
        int total = rule.getDbCount() * rule.getTablesPerDb();
        List<ShardTarget> result = new ArrayList<>(total);
        for (int slot = 0; slot < total; slot++) {
            result.add(toTarget(logicTable, rule,
                    SlotShardingCalculator.fromSlot(slot, rule.getDbCount(), rule.getTablesPerDb())));
        }
        return result;
    }

    private ShardTarget toTarget(String logicTable, AxuuShardingProperties.TableRuleProps rule,
                                 SlotShardingCalculator.SlotPosition pos) {
        String dbName = SlotShardingCalculator.formatDbName(rule.getDbPrefix(), pos.dbIndex());
        String tableName = SlotShardingCalculator.formatTableName(
                rule.resolvedTablePrefix(logicTable), pos.tableIndex(), rule.getTableIndexWidth());
        return new ShardTarget(logicTable, pos.slot(), pos.dbIndex(), dbName, pos.tableIndex(), tableName);
    }

    private AxuuShardingProperties.TableRuleProps requireRule(String logicTable) {
        AxuuShardingProperties.TableRuleProps rule = tableRules.get(logicTable);
        if (rule == null) {
            throw new IllegalArgumentException("未配置逻辑分片表规则: " + logicTable);
        }
        return rule;
    }
}
