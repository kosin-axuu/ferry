package cn.axuu.featuresearch.integration;

import cn.axuu.featuresearch.abs.FeatureSearchThreadLocal;
import cn.axuu.featuresearch.annotation.RequireComplex;
import cn.axuu.featuresearch.dao.ConfigRecordMapper;
import cn.axuu.featuresearch.dao.FormConfigMapper;
import cn.axuu.featuresearch.dao.FormFieldConfigMapper;
import cn.axuu.featuresearch.entity.ConfigRecord;
import cn.axuu.featuresearch.entity.FormConfig;
import cn.axuu.featuresearch.entity.FormFieldConfig;
import cn.axuu.featuresearch.exception.InvalidFeatureSearchException;
import cn.axuu.featuresearch.interceptor.FeatureSearchMyBatisQueryInterceptor;
import cn.axuu.featuresearch.model.FeatureSearchContext;
import cn.axuu.featuresearch.model.FeatureSearchNode;
import cn.axuu.featuresearch.model.FieldMetadata;
import cn.axuu.featuresearch.model.FormSchemaVO;
import cn.axuu.featuresearch.service.FeatureSearchMetadataService;
import cn.axuu.featuresearch.service.impl.FeatureSearchMetadataServiceImpl;
import cn.axuu.featuresearch.service.impl.DatabaseFieldMappingResolver;
import cn.axuu.featuresearch.util.FeatureSearchSqlBuilder;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import com.github.pagehelper.PageInterceptor;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MyBatisPageHelperIntegrationTest {

    private static SqlSessionFactory sqlSessionFactory;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public interface TestOrderMapper {
        @RequireComplex(tableCode = "test_order")
        @Select("SELECT id, order_no, customer_name, region, status, total_amount " +
                "FROM test_order WHERE (#{regionPrefix} IS NULL OR region LIKE CONCAT(#{regionPrefix}, '%')) ORDER BY id ASC")
        List<Map<String, Object>> selectOrders(@Param("regionPrefix") String regionPrefix);
    }

    @BeforeAll
    static void setUpDatabase() throws Exception {
        UnpooledDataSource ds = new UnpooledDataSource(
                "org.h2.Driver",
                "jdbc:h2:mem:featuresearch_it;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa",
                ""
        );

        try (Connection conn = ds.getConnection(); Statement st = conn.createStatement()) {
            ScriptUtils.executeSqlScript(conn, new ClassPathResource("sql/init-featuresearch-metadata.sql"));
            st.execute(String.join("\n",
        "CREATE TABLE IF NOT EXISTS test_order (",
        "    id INT PRIMARY KEY,",
        "    order_no VARCHAR(32),",
        "    customer_name VARCHAR(64),",
        "    region VARCHAR(32),",
        "    status VARCHAR(32),",
        "    total_amount DECIMAL(12,2)",
        ")"
));
            st.execute("DELETE FROM test_order");
            st.execute("INSERT INTO test_order VALUES (1, 'ORD-001', '星辰科技', '华东', 'PAID', 1200.00)");
            st.execute("INSERT INTO test_order VALUES (2, 'ORD-002', '远航贸易', '华东', 'PAID', 350.00)");
            st.execute("INSERT INTO test_order VALUES (3, 'ORD-003', '云帆科技', '华南', 'SHIPPED', 890.00)");
            st.execute("INSERT INTO test_order VALUES (4, 'ORD-004', '晨曦物流', '华北', 'CANCELLED', 1500.00)");
            st.execute("INSERT INTO test_order VALUES (5, 'ORD-005', '极光科技', '华东', 'SHIPPED', 2600.00)");
        }

        Configuration config = new Configuration(new Environment("test", new JdbcTransactionFactory(), ds));
        config.addMapper(TestOrderMapper.class);
        config.addMapper(FormConfigMapper.class);
        config.addMapper(FormFieldConfigMapper.class);
        config.addMapper(ConfigRecordMapper.class);

        // 先加 PageInterceptor，再加 FeatureSearchMyBatisQueryInterceptor（使其位于外层）
        PageInterceptor pageInterceptor = new PageInterceptor();
        Properties props = new Properties();
        props.setProperty("helperDialect", "h2");
        pageInterceptor.setProperties(props);
        config.addInterceptor(pageInterceptor);

        SqlSessionFactory tempFactory = new SqlSessionFactoryBuilder().build(config);
        sqlSessionFactory = tempFactory;

        // 挂载带严格白名单解析器的高级搜索拦截器
        FeatureSearchMyBatisQueryInterceptor dsInterceptor = new FeatureSearchMyBatisQueryInterceptor(
                new FeatureSearchSqlBuilder(16, 100, true),
                tableCode -> {
                    try (SqlSession s = sqlSessionFactory.openSession()) {
                        DatabaseFieldMappingResolver resolver = new DatabaseFieldMappingResolver(
                                s.getMapper(FormConfigMapper.class),
                                s.getMapper(FormFieldConfigMapper.class),
                                true
                        );
                        return resolver.resolveFieldMapping(tableCode);
                    }
                },
                true
        );
        config.addInterceptor(dsInterceptor);

        // 初始化元数据表（表单配置 + 字段白名单 + 配置记录）
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            FeatureSearchMetadataService meta = new FeatureSearchMetadataServiceImpl(
                    session.getMapper(FormConfigMapper.class),
                    session.getMapper(FormFieldConfigMapper.class),
                    session.getMapper(ConfigRecordMapper.class)
            );
            FormConfig form = new FormConfig();
            form.setCode("test_order");
            form.setName("测试订单表");
            form.setTableName("test_order");
            meta.createForm(form);

            addField(meta, form.getId(), "customerName", "customer_name", "客户名称", "TEXT");
            addField(meta, form.getId(), "region", "region", "大区", "TEXT");
            addField(meta, form.getId(), "status", "status", "状态", "ENUM");
            addField(meta, form.getId(), "totalAmount", "total_amount", "总金额", "NUMBER");

            ConfigRecord rec = new ConfigRecord();
            rec.setMainId(form.getId());
            rec.setName("高金额科技客户");
            rec.setCatelog(1);
            rec.setIsDefault(1);
            rec.setData("[{\"column\":\"totalAmount\",\"operator\":\">=\",\"inputValue1\":800}]");
            meta.createRecord(rec);
        }
    }

    private static void addField(FeatureSearchMetadataService meta, Integer mainId,
                                 String showCode, String dbCode, String name, String type) {
        FormFieldConfig f = new FormFieldConfig();
        f.setMainId(mainId);
        f.setAttrShowCode(showCode);
        f.setAttrCode(dbCode);
        f.setAttrName(name);
        f.setCatelog(1);
        f.setDataType(type);
        meta.createField(f);
    }

    @AfterEach
    void cleanup() {
        FeatureSearchThreadLocal.clearContext();
        PageHelper.clearPage();
    }

    @Test
    void recursiveSearchWithPageHelper_filtersBothTotalCountAndPageItems() throws Exception {
        // 条件：(status IN ('PAID', 'SHIPPED')) AND (totalAmount >= 800 OR customerName LIKE '%贸易%')
        // 命中记录应为 ID 1 (PAID,1200), ID 2 (PAID,贸易), ID 3 (SHIPPED,890), ID 5 (SHIPPED,2600) 共 4 条
        String json = String.join("\n",
        "[",
        "  { \"column\": \"status\", \"operator\": \"IN\", \"inputValue1\": [\"PAID\", \"SHIPPED\"], \"associationCondition\": \"AND\" },",
        "  {",
        "    \"data\": [",
        "      { \"column\": \"totalAmount\", \"operator\": \">=\", \"inputValue1\": 800, \"associationCondition\": \"OR\" },",
        "      { \"column\": \"customerName\", \"operator\": \"LIKE\", \"inputValue1\": \"贸易\" }",
        "    ]",
        "  }",
        "]"
);
        List<FeatureSearchNode> nodes = MAPPER.readValue(json, new TypeReference<List<FeatureSearchNode>>() {});
        FeatureSearchThreadLocal.setContext(new FeatureSearchContext("test_order", null, null, nodes, null));

        try (SqlSession session = sqlSessionFactory.openSession()) {
            TestOrderMapper mapper = session.getMapper(TestOrderMapper.class);
            PageHelper.startPage(1, 2);
            List<Map<String, Object>> page1 = mapper.selectOrders(null);
            PageInfo<Map<String, Object>> pageInfo = new PageInfo<>(page1);

            assertThat(pageInfo.getTotal()).isEqualTo(4L);
            assertThat(pageInfo.getList()).hasSize(2);
            assertThat(pageInfo.getList().get(0).get("order_no")).isEqualTo("ORD-001");
            assertThat(pageInfo.getList().get(1).get("order_no")).isEqualTo("ORD-002");
        }
    }

    @Test
    void sameSqlSession_differentFeatureSearchConditions_doNotCollideInCache() throws Exception {
        try (SqlSession session = sqlSessionFactory.openSession()) {
            TestOrderMapper mapper = session.getMapper(TestOrderMapper.class);

            // 第一次查华东（命中 1, 2, 5）
            List<FeatureSearchNode> east = MAPPER.readValue(
                    "[{\"column\":\"region\",\"operator\":\"=\",\"inputValue1\":\"华东\"}]",
                    new TypeReference<List<FeatureSearchNode>>() {}
            );
            FeatureSearchThreadLocal.setContext(new FeatureSearchContext("test_order", null, null, east, null));
            List<Map<String, Object>> eastRows = mapper.selectOrders(null);
            assertThat(eastRows).hasSize(3);

            // 同一 SqlSession 下第二次改查华南（若 CacheKey 未重算会错误命中上面 3 条缓存！）
            List<FeatureSearchNode> south = MAPPER.readValue(
                    "[{\"column\":\"region\",\"operator\":\"=\",\"inputValue1\":\"华南\"}]",
                    new TypeReference<List<FeatureSearchNode>>() {}
            );
            FeatureSearchThreadLocal.setContext(new FeatureSearchContext("test_order", null, null, south, null));
            List<Map<String, Object>> southRows = mapper.selectOrders(null);
            assertThat(southRows).hasSize(1);
            assertThat(southRows.get(0).get("order_no")).isEqualTo("ORD-003");
        }
    }

    @Test
    void metadataSchemaAndStrictWhitelist_workTogether() throws Exception {
        try (SqlSession session = sqlSessionFactory.openSession()) {
            FeatureSearchMetadataService meta = new FeatureSearchMetadataServiceImpl(
                    session.getMapper(FormConfigMapper.class),
                    session.getMapper(FormFieldConfigMapper.class),
                    session.getMapper(ConfigRecordMapper.class)
            );
            FormSchemaVO schema = meta.getFormSchema("test_order", 1);
            assertThat(schema).isNotNull();
            assertThat(schema.getForm().getCode()).isEqualTo("test_order");
            assertThat(schema.getFields()).hasSize(4);
            assertThat(schema.getRecords()).hasSize(1);

            // 尝试查询未在白名单中配置的 orderNo 字段，应被拦截
            List<FeatureSearchNode> forbidden = MAPPER.readValue(
                    "[{\"column\":\"orderNo\",\"operator\":\"=\",\"inputValue1\":\"ORD-001\"}]",
                    new TypeReference<List<FeatureSearchNode>>() {}
            );
            FeatureSearchThreadLocal.setContext(new FeatureSearchContext("test_order", null, null, forbidden, null));
            TestOrderMapper mapper = session.getMapper(TestOrderMapper.class);
            assertThatThrownBy(() -> mapper.selectOrders(null))
                    .hasRootCauseInstanceOf(InvalidFeatureSearchException.class);
        }
    }

    @Test
    void databaseFieldMappingResolver_cachesMetadataAndEvictsOnMutation() {
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            FormConfigMapper realFormMapper = session.getMapper(FormConfigMapper.class);
            FormFieldConfigMapper realFieldMapper = session.getMapper(FormFieldConfigMapper.class);
            ConfigRecordMapper realRecordMapper = session.getMapper(ConfigRecordMapper.class);

            AtomicInteger selectByCodeCalls = new AtomicInteger();
            FormConfigMapper countingFormMapper = new FormConfigMapper() {
                @Override
                public FormConfig selectByPrimaryKey(Integer id) {
                    return realFormMapper.selectByPrimaryKey(id);
                }

                @Override
                public FormConfig selectByCode(String code) {
                    selectByCodeCalls.incrementAndGet();
                    return realFormMapper.selectByCode(code);
                }

                @Override
                public List<FormConfig> selectAll() {
                    return realFormMapper.selectAll();
                }

                @Override
                public int insert(FormConfig record) {
                    return realFormMapper.insert(record);
                }

                @Override
                public int updateByPrimaryKey(FormConfig record) {
                    return realFormMapper.updateByPrimaryKey(record);
                }

                @Override
                public int deleteByPrimaryKey(Integer id) {
                    return realFormMapper.deleteByPrimaryKey(id);
                }
            };

            DatabaseFieldMappingResolver resolver = new DatabaseFieldMappingResolver(
                    countingFormMapper, realFieldMapper, true, 60
            );
            FeatureSearchMetadataService metaService = new FeatureSearchMetadataServiceImpl(
                    countingFormMapper, realFieldMapper, realRecordMapper, resolver
            );

            // 连续读取 3 次，只查数据库 1 次（后 2 次命中本地缓存）
            assertThat(resolver.resolveFieldMetadata("test_order")).containsKey("customerName");
            assertThat(resolver.resolveFieldMetadata("test_order")).containsKey("region");
            assertThat(resolver.resolveFieldMetadata("test_order")).containsKey("status");
            assertThat(selectByCodeCalls.get()).isEqualTo(1);

            // 通过元数据服务新增字段 -> 自动失效缓存 -> 下次查询重新回源并立即看到新字段
            FormConfig form = realFormMapper.selectByCode("test_order");
            FormFieldConfig extra = new FormFieldConfig();
            extra.setMainId(form.getId());
            extra.setAttrShowCode("orderNoTmp");
            extra.setAttrCode("order_no");
            extra.setAttrName("临时订单号");
            extra.setCatelog(1);
            extra.setDataType("TEXT");
            extra.setOperators("=,LIKE");
            metaService.createField(extra);

            try {
                Map<String, FieldMetadata> refreshed = resolver.resolveFieldMetadata("test_order");
                assertThat(selectByCodeCalls.get()).isEqualTo(2);
                assertThat(refreshed).containsKey("orderNoTmp");
                assertThat(refreshed.get("orderNoTmp").getAllowedOperators()).containsExactlyInAnyOrder("=", "LIKE");
            } finally {
                metaService.deleteField(extra.getId());
            }
        }
    }
}
