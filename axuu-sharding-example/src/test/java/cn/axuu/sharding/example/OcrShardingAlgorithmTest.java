package cn.axuu.sharding.example;

import cn.axuu.sharding.example.algorithm.OcrComplexShardingAlgorithm;
import cn.axuu.sharding.example.algorithm.OcrDateStandardShardingAlgorithm;
import com.google.common.collect.Range;
import org.apache.shardingsphere.infra.datanode.DataNodeInfo;
import org.apache.shardingsphere.sharding.api.sharding.complex.ComplexKeysShardingValue;
import org.apache.shardingsphere.sharding.api.sharding.standard.PreciseShardingValue;
import org.apache.shardingsphere.sharding.api.sharding.standard.RangeShardingValue;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class OcrShardingAlgorithmTest {

    @Test
    void complexAlgorithmRoutesPreciseAndRejectsRange() {
        OcrComplexShardingAlgorithm alg = new OcrComplexShardingAlgorithm();
        Properties p = new Properties();
        p.setProperty("shard-count", "8");
        alg.init(p);

        List<String> tables = IntStream.rangeClosed(1, 8)
                .mapToObj(i -> "contract_ocr_" + i)
                .collect(Collectors.toList());
        Map<String, Collection<String>> preciseValues = new LinkedHashMap<>();
        preciseValues.put("contract_code", Collections.singletonList("CT001"));
        preciseValues.put("file_id", Arrays.asList("F001", "F002"));
        ComplexKeysShardingValue<String> val = new ComplexKeysShardingValue<>(
                "contract_ocr",
                preciseValues,
                Collections.emptyMap()
        );
        Collection<String> targets = alg.doSharding(tables, val);
        assertFalse(targets.isEmpty());
        assertTrue(targets.size() <= 2);

        Map<String, Range<String>> rangeValues = Collections.singletonMap("file_id", Range.closed("A", "Z"));
        ComplexKeysShardingValue<String> rangeVal = new ComplexKeysShardingValue<>(
                "contract_ocr", Collections.emptyMap(), rangeValues
        );
        assertThrows(UnsupportedOperationException.class, () -> alg.doSharding(tables, rangeVal));
    }

    @Test
    void dateAlgorithmRoutesStaggeredMonthsAndRanges() {
        OcrDateStandardShardingAlgorithm alg = new OcrDateStandardShardingAlgorithm();
        alg.init(new Properties());
        List<String> tables = Arrays.asList(
                "contract_ocr_2025_1", "contract_ocr_2025_2",
                "contract_ocr_2025_3", "contract_ocr_2025_4"
        );
        DataNodeInfo info = new DataNodeInfo("contract_ocr_", 1, '0');
        assertEquals("contract_ocr_2025_1",
                alg.doSharding(tables, new PreciseShardingValue<>("contract_ocr", "date", info, "2025-05")));
        assertEquals("contract_ocr_2025_2",
                alg.doSharding(tables, new PreciseShardingValue<>("contract_ocr", "date", info, "2025-06-15")));

        Collection<String> range = alg.doSharding(tables,
                new RangeShardingValue<>("contract_ocr", "date", info, Range.closed("2025-01", "2025-06")));
        assertEquals(Arrays.asList("contract_ocr_2025_1", "contract_ocr_2025_2"), new ArrayList<>(range));
    }
}
