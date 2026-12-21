package cn.axuu.sharding.gray;

import cn.axuu.sharding.algorithm.Murmur3Hash;
import org.apache.ibatis.mapping.SqlCommandType;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 运行时可热更新的细粒度灰度路由管理器。
 * <p>
 * 支持：
 * <ul>
 *   <li>表级独立路由规则（每个逻辑表可独立灰度、切新库或回滚老库）；</li>
 *   <li>读写分离与四类 SQL（SELECT / INSERT / UPDATE / DELETE）独立路由；</li>
 *   <li>黑名单（强制老库，优先级最高）&gt; 白名单（强制新库）&gt; 确定性百分比放量（0~100%）；</li>
 *   <li>老库为主 / 新库为主双向双写；</li>
 *   <li>运行期热修改与一键回滚，无需重启应用。</li>
 * </ul>
 */
public class GrayRoutingManager {

    /**
     * 单张逻辑表的不可变灰度规则快照（热更新时整对象替换，保证并发读无锁且一致）。
     */
    public static final class GrayTableRule {

        private final OperationRoute readRoute;
        private final OperationRoute writeRoute;
        private final OperationRoute selectRoute;
        private final OperationRoute insertRoute;
        private final OperationRoute updateRoute;
        private final OperationRoute deleteRoute;
        private final int grayPercent;
        private final Set<String> whitelist;
        private final Set<String> blacklist;
        private final boolean dualWriteFailFast;

        public GrayTableRule(OperationRoute readRoute,
                             OperationRoute writeRoute,
                             OperationRoute selectRoute,
                             OperationRoute insertRoute,
                             OperationRoute updateRoute,
                             OperationRoute deleteRoute,
                             int grayPercent,
                             Collection<String> whitelist,
                             Collection<String> blacklist,
                             boolean dualWriteFailFast) {
            this.readRoute = readRoute == null ? OperationRoute.SHARDING : readRoute;
            this.writeRoute = writeRoute == null ? OperationRoute.SHARDING : writeRoute;
            this.selectRoute = selectRoute;
            this.insertRoute = insertRoute;
            this.updateRoute = updateRoute;
            this.deleteRoute = deleteRoute;
            this.grayPercent = Math.max(0, Math.min(100, grayPercent));
            this.whitelist = immutableCleanSet(whitelist);
            this.blacklist = immutableCleanSet(blacklist);
            this.dualWriteFailFast = dualWriteFailFast;
        }

        public static GrayTableRule shardingOnly() {
            return new GrayTableRule(OperationRoute.SHARDING, OperationRoute.SHARDING,
                    null, null, null, null, 100, Collections.<String>emptySet(), Collections.<String>emptySet(), false);
        }

        public static GrayTableRule legacyOnly() {
            return new GrayTableRule(OperationRoute.LEGACY, OperationRoute.LEGACY,
                    null, null, null, null, 0, Collections.<String>emptySet(), Collections.<String>emptySet(), false);
        }

        public OperationRoute getReadRoute() {
            return readRoute;
        }

        public OperationRoute getWriteRoute() {
            return writeRoute;
        }

        public OperationRoute getSelectRoute() {
            return selectRoute;
        }

        public OperationRoute getInsertRoute() {
            return insertRoute;
        }

        public OperationRoute getUpdateRoute() {
            return updateRoute;
        }

        public OperationRoute getDeleteRoute() {
            return deleteRoute;
        }

        public int getGrayPercent() {
            return grayPercent;
        }

        public Set<String> getWhitelist() {
            return whitelist;
        }

        public Set<String> getBlacklist() {
            return blacklist;
        }

        public boolean isDualWriteFailFast() {
            return dualWriteFailFast;
        }

        public OperationRoute resolveFor(SqlCommandType commandType) {
            if (commandType == SqlCommandType.SELECT) {
                return selectRoute != null ? selectRoute : readRoute;
            }
            if (commandType == SqlCommandType.INSERT) {
                return insertRoute != null ? insertRoute : writeRoute;
            }
            if (commandType == SqlCommandType.UPDATE) {
                return updateRoute != null ? updateRoute : writeRoute;
            }
            if (commandType == SqlCommandType.DELETE) {
                return deleteRoute != null ? deleteRoute : writeRoute;
            }
            return readRoute;
        }

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("readRoute", readRoute.name());
            map.put("writeRoute", writeRoute.name());
            map.put("selectRoute", selectRoute != null ? selectRoute.name() : null);
            map.put("insertRoute", insertRoute != null ? insertRoute.name() : null);
            map.put("updateRoute", updateRoute != null ? updateRoute.name() : null);
            map.put("deleteRoute", deleteRoute != null ? deleteRoute.name() : null);
            map.put("grayPercent", grayPercent);
            map.put("whitelist", whitelist);
            map.put("blacklist", blacklist);
            map.put("dualWriteFailFast", dualWriteFailFast);
            return map;
        }

        private static Set<String> immutableCleanSet(Collection<String> raw) {
            if (raw == null || raw.isEmpty()) {
                return Collections.emptySet();
            }
            Set<String> clean = new LinkedHashSet<>();
            for (String item : raw) {
                if (item != null && !item.trim().isEmpty()) {
                    clean.add(item.trim());
                }
            }
            return Collections.unmodifiableSet(clean);
        }
    }

    public static final class RouteDecision {

        private final RouteTarget primary;
        private final RouteTarget secondary;
        private final boolean dualWriteFailFast;
        private final String reason;

        public RouteDecision(RouteTarget primary, RouteTarget secondary, boolean dualWriteFailFast, String reason) {
            this.primary = primary;
            this.secondary = secondary;
            this.dualWriteFailFast = dualWriteFailFast;
            this.reason = reason;
        }

        public RouteTarget primary() {
            return primary;
        }

        public RouteTarget secondary() {
            return secondary;
        }

        public boolean dualWriteFailFast() {
            return dualWriteFailFast;
        }

        public String reason() {
            return reason;
        }

        public boolean isDualWrite() {
            return secondary != null && secondary != primary;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof RouteDecision)) {
                return false;
            }
            RouteDecision that = (RouteDecision) o;
            return dualWriteFailFast == that.dualWriteFailFast
                    && primary == that.primary
                    && secondary == that.secondary
                    && Objects.equals(reason, that.reason);
        }

        @Override
        public int hashCode() {
            return Objects.hash(primary, secondary, dualWriteFailFast, reason);
        }

        @Override
        public String toString() {
            return "RouteDecision{" +
                    "primary=" + primary +
                    ", secondary=" + secondary +
                    ", dualWriteFailFast=" + dualWriteFailFast +
                    ", reason='" + reason + '\'' +
                    '}';
        }
    }

    private volatile GrayTableRule defaultRule;
    private final Map<String, GrayTableRule> tableRules = new ConcurrentHashMap<>();
    private final Map<String, String> tableShardingColumns = new ConcurrentHashMap<>();

    private final AtomicLong shardingHits = new AtomicLong();
    private final AtomicLong legacyHits = new AtomicLong();
    private final AtomicLong dualWriteHits = new AtomicLong();
    private final AtomicLong dualWriteSecondaryErrors = new AtomicLong();

    public GrayRoutingManager() {
        this(GrayTableRule.shardingOnly());
    }

    public GrayRoutingManager(GrayTableRule defaultRule) {
        this.defaultRule = defaultRule == null ? GrayTableRule.shardingOnly() : defaultRule;
    }

    public void registerTableShardingColumn(String logicTable, String shardingColumn) {
        if (logicTable != null && !logicTable.trim().isEmpty() && shardingColumn != null && !shardingColumn.trim().isEmpty()) {
            tableShardingColumns.put(normalizeTable(logicTable), shardingColumn.trim());
        }
    }

    public String getShardingColumn(String logicTable) {
        if (logicTable == null || logicTable.trim().isEmpty()) {
            return null;
        }
        return tableShardingColumns.get(normalizeTable(logicTable));
    }

    public GrayTableRule getDefaultRule() {
        return defaultRule;
    }

    public void setDefaultRule(GrayTableRule rule) {
        this.defaultRule = rule == null ? GrayTableRule.shardingOnly() : rule;
    }

    public GrayTableRule getRule(String logicTable) {
        if (logicTable == null || logicTable.trim().isEmpty()) {
            return defaultRule;
        }
        GrayTableRule specific = tableRules.get(normalizeTable(logicTable));
        return specific != null ? specific : defaultRule;
    }

    public void updateTableRule(String logicTable, GrayTableRule rule) {
        if (logicTable == null || logicTable.trim().isEmpty()) {
            setDefaultRule(rule);
            return;
        }
        if (rule == null) {
            tableRules.remove(normalizeTable(logicTable));
        } else {
            tableRules.put(normalizeTable(logicTable), rule);
        }
    }

    /**
     * 一键回滚指定逻辑表到老库（读写全部强制走 LEGACY）。
     */
    public void rollbackToLegacy(String logicTable) {
        GrayTableRule current = getRule(logicTable);
        updateTableRule(logicTable, new GrayTableRule(
                OperationRoute.LEGACY, OperationRoute.LEGACY,
                null, null, null, null,
                0, current.getWhitelist(), current.getBlacklist(), current.isDualWriteFailFast()));
    }

    /**
     * 运行期修改单个操作维度的路由（如把 INSERT 紧急切回 LEGACY 停止新表入库）。
     */
    public void setOperationRoute(String logicTable, String operation, OperationRoute route) {
        GrayTableRule cur = getRule(logicTable);
        String op = operation == null ? "" : operation.trim().toUpperCase(Locale.ROOT);
        OperationRoute read = cur.getReadRoute();
        OperationRoute write = cur.getWriteRoute();
        OperationRoute sel = cur.getSelectRoute();
        OperationRoute ins = cur.getInsertRoute();
        OperationRoute upd = cur.getUpdateRoute();
        OperationRoute del = cur.getDeleteRoute();
        switch (op) {
            case "READ":
                read = route;
                sel = null;
                break;
            case "WRITE":
                write = route;
                ins = null;
                upd = null;
                del = null;
                break;
            case "SELECT":
                sel = route;
                break;
            case "INSERT":
                ins = route;
                break;
            case "UPDATE":
                upd = route;
                break;
            case "DELETE":
                del = route;
                break;
            default:
                throw new IllegalArgumentException("不支持的操作维度: " + operation
                        + "（可选: READ, WRITE, SELECT, INSERT, UPDATE, DELETE）");
        }
        updateTableRule(logicTable, new GrayTableRule(
                read, write, sel, ins, upd, del,
                cur.getGrayPercent(), cur.getWhitelist(), cur.getBlacklist(), cur.isDualWriteFailFast()));
    }

    public void setGrayPercent(String logicTable, int percent) {
        GrayTableRule cur = getRule(logicTable);
        updateTableRule(logicTable, new GrayTableRule(
                cur.getReadRoute(), cur.getWriteRoute(),
                cur.getSelectRoute(), cur.getInsertRoute(), cur.getUpdateRoute(), cur.getDeleteRoute(),
                percent, cur.getWhitelist(), cur.getBlacklist(), cur.isDualWriteFailFast()));
    }

    public void addWhitelist(String logicTable, Collection<String> keys) {
        GrayTableRule cur = getRule(logicTable);
        Set<String> merged = new LinkedHashSet<>(cur.getWhitelist());
        if (keys != null) {
            merged.addAll(keys);
        }
        updateTableRule(logicTable, new GrayTableRule(
                cur.getReadRoute(), cur.getWriteRoute(),
                cur.getSelectRoute(), cur.getInsertRoute(), cur.getUpdateRoute(), cur.getDeleteRoute(),
                cur.getGrayPercent(), merged, cur.getBlacklist(), cur.isDualWriteFailFast()));
    }

    public void removeWhitelist(String logicTable, Collection<String> keys) {
        GrayTableRule cur = getRule(logicTable);
        Set<String> merged = new LinkedHashSet<>(cur.getWhitelist());
        if (keys != null) {
            merged.removeAll(keys);
        }
        updateTableRule(logicTable, new GrayTableRule(
                cur.getReadRoute(), cur.getWriteRoute(),
                cur.getSelectRoute(), cur.getInsertRoute(), cur.getUpdateRoute(), cur.getDeleteRoute(),
                cur.getGrayPercent(), merged, cur.getBlacklist(), cur.isDualWriteFailFast()));
    }

    public void addBlacklist(String logicTable, Collection<String> keys) {
        GrayTableRule cur = getRule(logicTable);
        Set<String> merged = new LinkedHashSet<>(cur.getBlacklist());
        if (keys != null) {
            merged.addAll(keys);
        }
        updateTableRule(logicTable, new GrayTableRule(
                cur.getReadRoute(), cur.getWriteRoute(),
                cur.getSelectRoute(), cur.getInsertRoute(), cur.getUpdateRoute(), cur.getDeleteRoute(),
                cur.getGrayPercent(), cur.getWhitelist(), merged, cur.isDualWriteFailFast()));
    }

    public void removeBlacklist(String logicTable, Collection<String> keys) {
        GrayTableRule cur = getRule(logicTable);
        Set<String> merged = new LinkedHashSet<>(cur.getBlacklist());
        if (keys != null) {
            merged.removeAll(keys);
        }
        updateTableRule(logicTable, new GrayTableRule(
                cur.getReadRoute(), cur.getWriteRoute(),
                cur.getSelectRoute(), cur.getInsertRoute(), cur.getUpdateRoute(), cur.getDeleteRoute(),
                cur.getGrayPercent(), cur.getWhitelist(), merged, cur.isDualWriteFailFast()));
    }

    /**
     * 核心路由决策：根据表名、SQL 类型与分片键/上下文决定主目标（及可选双写辅目标）。
     */
    public RouteDecision decide(String logicTable, SqlCommandType commandType, String extractedKey) {
        RouteTarget forced = ShardingGrayContext.getForcedTarget();
        if (forced != null) {
            recordHit(forced, false);
            return new RouteDecision(forced, null, false, "context-forced");
        }

        GrayTableRule rule = getRule(logicTable);
        OperationRoute opRoute = rule.resolveFor(commandType);

        if (opRoute == OperationRoute.LEGACY) {
            recordHit(RouteTarget.LEGACY, false);
            return new RouteDecision(RouteTarget.LEGACY, null, false, "op-legacy");
        }
        if (opRoute == OperationRoute.SHARDING) {
            recordHit(RouteTarget.SHARDING, false);
            return new RouteDecision(RouteTarget.SHARDING, null, false, "op-sharding");
        }
        if (opRoute == OperationRoute.DUAL_LEGACY_PRIMARY) {
            if (commandType == SqlCommandType.SELECT) {
                recordHit(RouteTarget.LEGACY, false);
                return new RouteDecision(RouteTarget.LEGACY, null, false, "dual-select-legacy");
            }
            recordHit(RouteTarget.LEGACY, true);
            return new RouteDecision(RouteTarget.LEGACY, RouteTarget.SHARDING,
                    rule.isDualWriteFailFast(), "dual-legacy-primary");
        }
        if (opRoute == OperationRoute.DUAL_SHARDING_PRIMARY) {
            if (commandType == SqlCommandType.SELECT) {
                recordHit(RouteTarget.SHARDING, false);
                return new RouteDecision(RouteTarget.SHARDING, null, false, "dual-select-sharding");
            }
            recordHit(RouteTarget.SHARDING, true);
            return new RouteDecision(RouteTarget.SHARDING, RouteTarget.LEGACY,
                    rule.isDualWriteFailFast(), "dual-sharding-primary");
        }

        // OperationRoute.GRAY：黑名单 > 白名单 > 确定性百分比放量
        String contextKey = ShardingGrayContext.getRouteKey();
        String effectiveKey = (contextKey != null && !contextKey.trim().isEmpty()) ? contextKey : extractedKey;

        if (effectiveKey != null && rule.getBlacklist().contains(effectiveKey)) {
            recordHit(RouteTarget.LEGACY, false);
            return new RouteDecision(RouteTarget.LEGACY, null, false, "blacklist");
        }
        if (effectiveKey != null && rule.getWhitelist().contains(effectiveKey)) {
            recordHit(RouteTarget.SHARDING, false);
            return new RouteDecision(RouteTarget.SHARDING, null, false, "whitelist");
        }
        int pct = rule.getGrayPercent();
        if (pct <= 0) {
            recordHit(RouteTarget.LEGACY, false);
            return new RouteDecision(RouteTarget.LEGACY, null, false, "percent-0");
        }
        if (pct >= 100) {
            recordHit(RouteTarget.SHARDING, false);
            return new RouteDecision(RouteTarget.SHARDING, null, false, "percent-100");
        }
        if (effectiveKey == null || effectiveKey.trim().isEmpty()) {
            // 无法提取灰度键时默认回落老库，宁可保守不误切
            recordHit(RouteTarget.LEGACY, false);
            return new RouteDecision(RouteTarget.LEGACY, null, false, "missing-key-fallback-legacy");
        }
        String tablePart = logicTable == null ? "" : normalizeTable(logicTable);
        int bucket = (int) (Integer.toUnsignedLong(Murmur3Hash.hash32(effectiveKey + ":" + tablePart)) % 100L);
        if (bucket < pct) {
            recordHit(RouteTarget.SHARDING, false);
            return new RouteDecision(RouteTarget.SHARDING, null, false, "percent-hit-" + bucket);
        }
        recordHit(RouteTarget.LEGACY, false);
        return new RouteDecision(RouteTarget.LEGACY, null, false, "percent-miss-" + bucket);
    }

    public void recordDualWriteSecondaryError() {
        dualWriteSecondaryErrors.incrementAndGet();
    }

    private void recordHit(RouteTarget primary, boolean dualWrite) {
        if (primary == RouteTarget.SHARDING) {
            shardingHits.incrementAndGet();
        } else {
            legacyHits.incrementAndGet();
        }
        if (dualWrite) {
            dualWriteHits.incrementAndGet();
        }
    }

    public Map<String, Object> snapshot() {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("defaultRule", defaultRule.toMap());
        Map<String, Object> tablesMap = new LinkedHashMap<>();
        tableRules.forEach((tbl, rule) -> tablesMap.put(tbl, rule.toMap()));
        root.put("tables", tablesMap);

        Map<String, Long> metrics = new LinkedHashMap<>();
        metrics.put("shardingHits", shardingHits.get());
        metrics.put("legacyHits", legacyHits.get());
        metrics.put("dualWriteHits", dualWriteHits.get());
        metrics.put("dualWriteSecondaryErrors", dualWriteSecondaryErrors.get());
        root.put("metrics", metrics);
        return root;
    }

    private static String normalizeTable(String logicTable) {
        return logicTable.trim().toLowerCase(Locale.ROOT);
    }
}
