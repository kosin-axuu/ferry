package cn.axuu.featuresearch.util;

import cn.axuu.featuresearch.exception.InvalidFeatureSearchException;
import cn.axuu.featuresearch.model.FeatureSearchNode;
import cn.axuu.featuresearch.model.FieldMetadata;
import cn.axuu.featuresearch.model.SqlBuildResult;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FeatureSearchSqlBuilderTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final FeatureSearchSqlBuilder builder = new FeatureSearchSqlBuilder();

    @Test
    void build_supportsDeeplyNestedRecursiveTreeAndAllOperators() throws Exception {
        String json = String.join("\n",
        "[",
        "  {",
        "    \"column\": \"status\",",
        "    \"operator\": \"=\",",
        "    \"inputValue1\": [\"PAID\", \"SHIPPED\"],",
        "    \"associationCondition\": \"AND\"",
        "  },",
        "  {",
        "    \"associationCondition\": \"OR\",",
        "    \"data\": [",
        "      {",
        "        \"column\": \"totalAmount\",",
        "        \"operator\": \"BETWEEN\",",
        "        \"inputValue1\": 100,",
        "        \"inputValue2\": 500,",
        "        \"associationCondition\": \"AND\"",
        "      },",
        "      {",
        "        \"data\": [",
        "          {",
        "            \"column\": \"customerName\",",
        "            \"operator\": \"LIKE\",",
        "            \"inputValue1\": [\"科技\", \"贸易\"],",
        "            \"associationCondition\": \"AND\"",
        "          },",
        "          {",
        "            \"column\": \"remark\",",
        "            \"operator\": \"IS NOT NULL\"",
        "          }",
        "        ]",
        "      }",
        "    ]",
        "  },",
        "  {",
        "    \"column\": \"quantity\",",
        "    \"operator\": \"IN\",",
        "    \"inputValue1\": [1, 2, 3]",
        "  }",
        "]"
);
        List<FeatureSearchNode> nodes = mapper.readValue(json, new TypeReference<List<FeatureSearchNode>>() {});
        SqlBuildResult result = builder.build(nodes, "axuu_ds", map());

        assertThat(result.isEmpty()).isFalse();
        assertThat(result.getWhereClause()).isEqualTo(
                "(axuu_ds.status IN (?, ?)) AND " +
                "((axuu_ds.total_amount BETWEEN ? AND ?) AND " +
                "(((axuu_ds.customer_name LIKE ? OR axuu_ds.customer_name LIKE ?)) AND (axuu_ds.remark IS NOT NULL))) OR " +
                "(axuu_ds.quantity IN (?, ?, ?))"
        );
        assertThat(result.getParams()).extracting(SqlBuildResult.BoundParam::value)
                .containsExactly("PAID", "SHIPPED", 100, 500, "%科技%", "%贸易%", 1, 2, 3);
    }

    @Test
    void build_skipsBlankGroupsAndProducesNoDanglingParens() throws Exception {
        String json = String.join("\n",
        "[",
        "  { \"column\": \"status\", \"operator\": \"=\", \"inputValue1\": \"  \", \"associationCondition\": \"AND\" },",
        "  { \"data\": [ { \"column\": \"region\", \"operator\": \"=\", \"inputValue1\": \"\" } ], \"associationCondition\": \"OR\" },",
        "  { \"column\": \"region\", \"operator\": \"=\", \"inputValue1\": \"华东\" }",
        "]"
);
        List<FeatureSearchNode> nodes = mapper.readValue(json, new TypeReference<List<FeatureSearchNode>>() {});
        SqlBuildResult result = builder.build(nodes, "axuu_ds", map());

        assertThat(result.getWhereClause()).isEqualTo("(axuu_ds.region = ?)");
        assertThat(result.getParams()).extracting(SqlBuildResult.BoundParam::value).containsExactly("华东");
    }

    @Test
    void build_rejectsSqlInjectionPayloadsAndEnforcesWhitelist() {
        FeatureSearchNode badColumn = new FeatureSearchNode();
        badColumn.setColumn("status; DROP TABLE demo_order --");
        badColumn.setOperator("=");
        badColumn.setInputValue1("PAID");
        assertThatThrownBy(() -> builder.build(list(badColumn), "axuu_ds", map()))
                .isInstanceOf(InvalidFeatureSearchException.class);

        FeatureSearchNode badOp = new FeatureSearchNode();
        badOp.setColumn("status");
        badOp.setOperator("= 'PAID' OR 1=1 --");
        badOp.setInputValue1("X");
        assertThatThrownBy(() -> builder.build(list(badOp), "axuu_ds", map()))
                .isInstanceOf(InvalidFeatureSearchException.class);

        FeatureSearchNode badConn1 = new FeatureSearchNode();
        badConn1.setColumn("status");
        badConn1.setOperator("=");
        badConn1.setInputValue1("PAID");
        badConn1.setAssociationCondition("AND 1=1 UNION SELECT * FROM users --");
        FeatureSearchNode badConn2 = new FeatureSearchNode();
        badConn2.setColumn("region");
        badConn2.setOperator("=");
        badConn2.setInputValue1("华东");
        assertThatThrownBy(() -> builder.build(list(badConn1, badConn2), "axuu_ds", map()))
                .isInstanceOf(InvalidFeatureSearchException.class);

        // 严格白名单校验
        FeatureSearchNode unwhitelisted = new FeatureSearchNode();
        unwhitelisted.setColumn("secretToken");
        unwhitelisted.setOperator("=");
        unwhitelisted.setInputValue1("abc");
        assertThatThrownBy(() -> builder.build(list(unwhitelisted), "axuu_ds", map("status", "status"), true))
                .isInstanceOf(InvalidFeatureSearchException.class)
                .hasMessageContaining("白名单");
    }

    @Test
    void build_enforcesMaxDepthLimit() {
        FeatureSearchSqlBuilder shallowBuilder = new FeatureSearchSqlBuilder(2, 10, false);
        FeatureSearchNode leaf = new FeatureSearchNode();
        leaf.setColumn("status");
        leaf.setOperator("=");
        leaf.setInputValue1("PAID");

        FeatureSearchNode level2 = new FeatureSearchNode();
        level2.setData(list(leaf));

        FeatureSearchNode level1 = new FeatureSearchNode();
        level1.setData(list(level2));

        assertThatThrownBy(() -> shallowBuilder.build(list(level1), "axuu_ds", map()))
                .isInstanceOf(InvalidFeatureSearchException.class)
                .hasMessageContaining("嵌套层级");
    }

    @Test
    void build_enforcesMaxInValuesAndFieldLevelOperators() {
        FeatureSearchSqlBuilder strictBuilder = new FeatureSearchSqlBuilder(16, 100, 3, true, true);
        Map<String, FieldMetadata> meta = map(
                "region", new FieldMetadata("region", set("=", "!=", "IN", "NOT IN"))
        );

        // 1. 允许的操作符 IN 且数量 <= 3 -> 通过
        FeatureSearchNode okNode = new FeatureSearchNode();
        okNode.setColumn("region");
        okNode.setOperator("IN");
        okNode.setInputValue1(list("华东", "华南", "华北"));
        SqlBuildResult okResult = strictBuilder.buildWithMetadata(list(okNode), "axuu_ds", meta, true, true);
        assertThat(okResult.getWhereClause()).isEqualTo("(axuu_ds.region IN (?, ?, ?))");

        // 2. IN 数量超过上限 3 -> 拦截
        FeatureSearchNode tooManyIn = new FeatureSearchNode();
        tooManyIn.setColumn("region");
        tooManyIn.setOperator("IN");
        tooManyIn.setInputValue1(list("华东", "华南", "华北", "西南"));
        assertThatThrownBy(() -> strictBuilder.buildWithMetadata(list(tooManyIn), "axuu_ds", meta, true, true))
                .isInstanceOf(InvalidFeatureSearchException.class)
                .hasMessageContaining("元素数量超过上限");

        // 3. 字段在白名单中，但使用了未授权的操作符 LIKE -> 拦截
        FeatureSearchNode disallowedOp = new FeatureSearchNode();
        disallowedOp.setColumn("region");
        disallowedOp.setOperator("LIKE");
        disallowedOp.setInputValue1("华");
        assertThatThrownBy(() -> strictBuilder.buildWithMetadata(list(disallowedOp), "axuu_ds", meta, true, true))
                .isInstanceOf(InvalidFeatureSearchException.class)
                .hasMessageContaining("不允许使用操作符");
    }

    @Test
    void build_translatesChineseOptionLabelToDbValueAndKeepsRawCode() {
        Map<String, String> labelToValue = map(
                "未使用", "UNUSED",
                "已使用", "USED",
                "已作废", "VOID"
        );
        Map<String, FieldMetadata> meta = map(
                "status", new FieldMetadata("status", "ENUM", set("=", "!=", "IN", "NOT IN"), labelToValue)
        );

        // 1. 单值传汉字 -> 自动翻译为 UNUSED
        FeatureSearchNode eqCn = new FeatureSearchNode();
        eqCn.setColumn("status");
        eqCn.setOperator("=");
        eqCn.setInputValue1("未使用");
        SqlBuildResult r1 = builder.buildWithMetadata(list(eqCn), "axuu_ds", meta, true, true);
        assertThat(r1.getWhereClause()).isEqualTo("(axuu_ds.status = ?)");
        assertThat(r1.getParams()).extracting(SqlBuildResult.BoundParam::value).containsExactly("UNUSED");

        // 2. IN 传中英混排列表 -> 汉字翻译、原编码透传
        FeatureSearchNode inMixed = new FeatureSearchNode();
        inMixed.setColumn("status");
        inMixed.setOperator("IN");
        inMixed.setInputValue1(list("未使用", "VOID"));
        SqlBuildResult r2 = builder.buildWithMetadata(list(inMixed), "axuu_ds", meta, true, true);
        assertThat(r2.getWhereClause()).isEqualTo("(axuu_ds.status IN (?, ?))");
        assertThat(r2.getParams()).extracting(SqlBuildResult.BoundParam::value).containsExactly("UNUSED", "VOID");

        // 3. IN 传逗号分隔汉字字符串 -> 同样逐项翻译
        FeatureSearchNode inCsv = new FeatureSearchNode();
        inCsv.setColumn("status");
        inCsv.setOperator("IN");
        inCsv.setInputValue1("已使用, 已作废");
        SqlBuildResult r3 = builder.buildWithMetadata(list(inCsv), "axuu_ds", meta, true, true);
        assertThat(r3.getParams()).extracting(SqlBuildResult.BoundParam::value).containsExactly("USED", "VOID");
    }

    @SafeVarargs
    private static <T> List<T> list(T... values) {
        return Arrays.asList(values);
    }

    @SafeVarargs
    private static <T> Set<T> set(T... values) {
        return new LinkedHashSet<>(Arrays.asList(values));
    }

    @SuppressWarnings("unchecked")
    private static <K, V> Map<K, V> map(Object... entries) {
        if (entries.length % 2 != 0) {
            throw new IllegalArgumentException("map entries 必须成对");
        }
        Map<K, V> result = new LinkedHashMap<>();
        for (int i = 0; i < entries.length; i += 2) {
            result.put((K) entries[i], (V) entries[i + 1]);
        }
        return result;
    }
}
