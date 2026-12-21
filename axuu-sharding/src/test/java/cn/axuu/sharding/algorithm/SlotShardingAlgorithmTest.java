package cn.axuu.sharding.algorithm;

import cn.axuu.sharding.config.AxuuShardingProperties;
import cn.axuu.sharding.support.ShardTarget;
import cn.axuu.sharding.support.ShardingRouter;
import org.apache.shardingsphere.infra.datanode.DataNodeInfo;
import org.apache.shardingsphere.sharding.api.sharding.hint.HintShardingValue;
import org.apache.shardingsphere.sharding.api.sharding.standard.PreciseShardingValue;
import org.apache.shardingsphere.sharding.api.sharding.standard.RangeShardingValue;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SlotShardingAlgorithmTest {

    private static final List<String> DBS = Collections.unmodifiableList(Arrays.asList("ds_0", "ds_1"));
    private static final List<String> TABLES = Collections.unmodifiableList(Arrays.asList(
            "statements_00", "statements_01", "statements_02", "statements_03", "statements_04",
            "statements_05", "statements_06", "statements_07", "statements_08", "statements_09"
    ));

    @Test
    void murmur3And2Db10TablesShouldDistributeEvenlyWithoutSkew() {
        Properties props = new Properties();
        props.setProperty("db-count", "2");
        props.setProperty("tables-per-db", "10");
        props.setProperty("db-prefix", "ds_");
        props.setProperty("table-prefix", "statements_");
        props.setProperty("table-index-width", "2");

        Murmur3SlotDatabaseShardingAlgorithm dbAlg = new Murmur3SlotDatabaseShardingAlgorithm();
        dbAlg.init(props);

        Murmur3SlotTableShardingAlgorithm tblAlg = new Murmur3SlotTableShardingAlgorithm();
        tblAlg.init(props);

        AxuuShardingProperties shardingProps = new AxuuShardingProperties();
        AxuuShardingProperties.TableRuleProps rule = new AxuuShardingProperties.TableRuleProps();
        rule.setDbCount(2);
        rule.setTablesPerDb(10);
        rule.setTableIndexWidth(2);
        rule.setShardingColumn("course_id");
        shardingProps.getTables().put("statements", rule);
        ShardingRouter router = new ShardingRouter(shardingProps);

        DataNodeInfo dbNodeInfo = new DataNodeInfo("ds_", 1, '0');
        DataNodeInfo tblNodeInfo = new DataNodeInfo("statements_", 2, '0');
        Map<String, Integer> nodeHits = new HashMap<>();
        int sampleSize = 10_000;
        for (int i = 0; i < sampleSize; i++) {
            String courseId = "course-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
            String db = dbAlg.doSharding(DBS, new PreciseShardingValue<>("statements", "course_id", dbNodeInfo, courseId));
            String tbl = tblAlg.doSharding(TABLES, new PreciseShardingValue<>("statements", "course_id", tblNodeInfo, courseId));

            ShardTarget target = router.route("statements", courseId);
            assertEquals(db, target.dbName());
            assertEquals(tbl, target.tableName());

            nodeHits.merge(db + "." + tbl, 1, Integer::sum);
        }

        // 必须命中全部 20 张物理表（无同模倾斜、无空表）
        assertEquals(20, nodeHits.size(), "2库×10表必须全部命中 20 张物理表: " + nodeHits);
        // 理论均值 500，每张表应在 [380, 620] 合理区间内
        nodeHits.forEach((node, count) ->
                assertTrue(count >= 380 && count <= 620,
                        "物理节点 " + node + " 分布异常: count=" + count));
    }

    @Test
    void rangeQueryShouldBeRejectedForHashAlgorithms() {
        Murmur3SlotDatabaseShardingAlgorithm dbAlg = new Murmur3SlotDatabaseShardingAlgorithm();
        dbAlg.init(new Properties());
        Murmur3SlotTableShardingAlgorithm tblAlg = new Murmur3SlotTableShardingAlgorithm();
        tblAlg.init(new Properties());

        DataNodeInfo tblNodeInfo = new DataNodeInfo("statements_", 2, '0');
        RangeShardingValue<Comparable<?>> range = new RangeShardingValue<>("statements", "course_id", tblNodeInfo, null);
        assertThrows(UnsupportedOperationException.class, () -> dbAlg.doSharding(DBS, range));
        assertThrows(UnsupportedOperationException.class, () -> tblAlg.doSharding(TABLES, range));
    }

    @Test
    void directHintAlgorithmShouldMatchBothExactNameAndPaddedIndex() {
        DirectHintShardingAlgorithm hintAlg = new DirectHintShardingAlgorithm();
        Properties props = new Properties();
        props.setProperty("table-index-width", "2");
        hintAlg.init(props);

        Collection<String> byExact = hintAlg.doSharding(TABLES,
                new HintShardingValue<>("statements", "course_id", Collections.singletonList("statements_07")));
        assertEquals(Collections.singletonList("statements_07"), new ArrayList<>(byExact));

        Collection<String> byIndex = hintAlg.doSharding(TABLES,
                new HintShardingValue<>("statements", "course_id", Collections.singletonList(3)));
        assertEquals(Collections.singletonList("statements_03"), new ArrayList<>(byIndex));

        Collection<String> dbByIndex = hintAlg.doSharding(DBS,
                new HintShardingValue<>("statements", "course_id", Collections.singletonList(1)));
        assertEquals(Collections.singletonList("ds_1"), new ArrayList<>(dbByIndex));
    }
}
