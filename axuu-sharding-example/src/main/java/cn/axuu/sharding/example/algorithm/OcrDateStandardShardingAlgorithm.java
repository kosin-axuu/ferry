package cn.axuu.sharding.example.algorithm;

import org.apache.commons.lang3.StringUtils;
import org.apache.shardingsphere.sharding.api.sharding.standard.PreciseShardingValue;
import org.apache.shardingsphere.sharding.api.sharding.standard.RangeShardingValue;
import org.apache.shardingsphere.sharding.api.sharding.standard.StandardShardingAlgorithm;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Properties;
import java.util.Set;

/**
 * 合同年月交错分组范围分表算法（升级适配 ShardingSphere 5.4.0）。
 * <p>
 * 按年份 + 高峰月错峰分组映射到 {@code contract_ocr_{year}_{1..4}}：
 * <ul>
 *   <li>表 1：1、2、5 月</li>
 *   <li>表 2：3、4、6 月</li>
 *   <li>表 3：7、8、11 月</li>
 *   <li>表 4：9、10、12 月</li>
 * </ul>
 */
public class OcrDateStandardShardingAlgorithm implements StandardShardingAlgorithm<String> {

    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final LocalDate DEFAULT_LOWER_DATE = LocalDate.of(2021, 1, 1);
    private static final LocalDate DEFAULT_UPPER_DATE = LocalDate.of(2030, 12, 31);

    @Override
    public String doSharding(Collection<String> availableTargetNames, PreciseShardingValue<String> shardingValue) {
        return calculateTableName(parseDate(shardingValue.getValue()), availableTargetNames);
    }

    @Override
    public Collection<String> doSharding(Collection<String> availableTargetNames, RangeShardingValue<String> shardingValue) {
        LocalDate lower = shardingValue.getValueRange().hasLowerBound()
                ? parseDate(shardingValue.getValueRange().lowerEndpoint())
                : DEFAULT_LOWER_DATE;
        LocalDate upper = shardingValue.getValueRange().hasUpperBound()
                ? parseDate(shardingValue.getValueRange().upperEndpoint())
                : DEFAULT_UPPER_DATE;
        if (lower.isAfter(upper)) {
            return Collections.emptySet();
        }
        Set<String> result = new LinkedHashSet<>();
        LocalDate current = lower.withDayOfMonth(1);
        LocalDate endMonth = upper.withDayOfMonth(1);
        while (!current.isAfter(endMonth)) {
            result.add(calculateTableName(current, availableTargetNames));
            current = current.plusMonths(1);
        }
        return result;
    }

    private String calculateTableName(LocalDate date, Collection<String> availableTargetNames) {
        int suffix;
        switch (date.getMonthValue()) {
            case 1:
            case 2:
            case 5:
                suffix = 1;
                break;
            case 3:
            case 4:
            case 6:
                suffix = 2;
                break;
            case 7:
            case 8:
            case 11:
                suffix = 3;
                break;
            case 9:
            case 10:
            case 12:
                suffix = 4;
                break;
            default:
                throw new IllegalArgumentException("未知月份: " + date.getMonthValue());
        }
        String tableName = String.format("contract_ocr_%d_%d", date.getYear(), suffix);
        if (!availableTargetNames.contains(tableName)) {
            throw new IllegalArgumentException("目标表不存在: " + tableName);
        }
        return tableName;
    }

    private LocalDate parseDate(String value) {
        if (StringUtils.isBlank(value)) {
            throw new IllegalArgumentException("分片键 date 不能为空");
        }
        String trimmed = value.trim();
        try {
            if (trimmed.length() == 7) {
                return LocalDate.parse(trimmed + "-01", DATE_FORMATTER);
            }
            return LocalDate.parse(trimmed, DATE_FORMATTER);
        } catch (Exception e) {
            throw new IllegalArgumentException("日期格式非法，期望 yyyy-MM 或 yyyy-MM-dd，但传入: " + value, e);
        }
    }

    @Override
    public void init(Properties properties) {
    }

    @Override
    public String getType() {
        return "YEAR_MONTH_RANGE_SHARDING";
    }
}
