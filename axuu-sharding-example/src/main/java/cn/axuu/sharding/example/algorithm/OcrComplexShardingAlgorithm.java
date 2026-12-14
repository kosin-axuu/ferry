package cn.axuu.sharding.example.algorithm;

import com.google.common.collect.Range;
import org.apache.commons.lang3.StringUtils;
import org.apache.shardingsphere.sharding.api.sharding.complex.ComplexKeysShardingAlgorithm;
import org.apache.shardingsphere.sharding.api.sharding.complex.ComplexKeysShardingValue;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/**
 * contract_code + file_id 复合分片键哈希分表算法（升级适配 ShardingSphere 5.4.0）。
 */
public class OcrComplexShardingAlgorithm implements ComplexKeysShardingAlgorithm<String> {

    private int shardCount = 64;
    private String salt = "_salt";

    @Override
    public Collection<String> doSharding(Collection<String> availableTargetNames,
                                         ComplexKeysShardingValue<String> shardingValue) {
        Map<String, Range<String>> rangeValuesMap = shardingValue.getColumnNameAndRangeValuesMap();
        if (rangeValuesMap != null && !rangeValuesMap.isEmpty()) {
            throw new UnsupportedOperationException("复合哈希分片算法不支持范围查询（BETWEEN / > / <）");
        }
        Collection<String> contractCodes = getColumnValues(shardingValue, "contract_code");
        Collection<String> fileIds = getColumnValues(shardingValue, "file_id");
        if (contractCodes.isEmpty() || fileIds.isEmpty()) {
            throw new UnsupportedOperationException("必须同时提供 contract_code 与 file_id 作为复合分片键");
        }
        Set<String> matched = new LinkedHashSet<>();
        for (String fileId : fileIds) {
            if (StringUtils.isBlank(fileId)) {
                throw new IllegalArgumentException("分片键 file_id 不能为空");
            }
            for (String contractCode : contractCodes) {
                if (StringUtils.isBlank(contractCode)) {
                    throw new IllegalArgumentException("分片键 contract_code 不能为空");
                }
                int index = calculateShardIndex(fileId, contractCode);
                String suffix = "_" + index;
                boolean found = false;
                for (String target : availableTargetNames) {
                    if (target.endsWith(suffix)) {
                        matched.add(target);
                        found = true;
                    }
                }
                if (!found) {
                    throw new IllegalArgumentException("未找到匹配的目标分片表，期望后缀: " + suffix);
                }
            }
        }
        return matched;
    }

    public int calculateShardIndex(String fileId, String contractCode) {
        String hashKey = fileId + contractCode + salt;
        int hash = hashKey.hashCode();
        int nonNegative = (hash == Integer.MIN_VALUE) ? 0 : Math.abs(hash);
        return (nonNegative % shardCount) + 1;
    }

    private Collection<String> getColumnValues(ComplexKeysShardingValue<String> value, String column) {
        Map<String, Collection<String>> map = value.getColumnNameAndShardingValuesMap();
        if (map == null) {
            return Collections.emptyList();
        }
        Collection<String> values = map.get(column);
        return values != null ? values : Collections.emptyList();
    }

    @Override
    public void init(Properties properties) {
        if (properties == null) {
            return;
        }
        String countProp = properties.getProperty("shard-count");
        if (StringUtils.isNotBlank(countProp)) {
            int parsed = Integer.parseInt(countProp.trim());
            if (parsed <= 0) {
                throw new IllegalArgumentException("shard-count 必须大于 0: " + parsed);
            }
            this.shardCount = parsed;
        }
        String saltProp = properties.getProperty("salt");
        if (saltProp != null) {
            this.salt = saltProp;
        }
    }

    @Override
    public String getType() {
        return "COMPLEX_CONTRACT_OCR_SHARDING";
    }
}
