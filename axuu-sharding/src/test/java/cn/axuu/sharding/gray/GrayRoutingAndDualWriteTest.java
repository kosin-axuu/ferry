package cn.axuu.sharding.gray;

import cn.axuu.sharding.config.AxuuShardingProperties;
import cn.axuu.sharding.dialect.DatabaseDialect;
import cn.axuu.sharding.support.AxuuShardingFactory;
import cn.axuu.sharding.support.ShardingPhysicalTemplate;
import cn.axuu.sharding.support.ShardingRouter;
import cn.axuu.sharding.testmapper.TestStatement;
import cn.axuu.sharding.testmapper.TestStatementMapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.StreamUtils;

import javax.sql.DataSource;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 端到端验证：老库单表 + 新 2 库 × 10 表双轨运行时的细粒度灰度路由、
 * INSERT/SELECT 独立切库、黑白名单、双向双写及运行时热回滚。
 */
class GrayRoutingAndDualWriteTest {

    private Map<String, DataSource> shardPhysicalDs;
    private DataSource legacyDs;
    private JdbcTemplate legacyJdbc;
    private ShardingPhysicalTemplate physicalTemplate;
    private GrayRoutingManager grayManager;
    private TestStatementMapper mapper;

    @BeforeEach
    void setUp() throws Exception {
        String runId = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        AxuuShardingProperties props = new AxuuShardingProperties();
        props.setEnabled(true);
        props.setDatabaseType("H2");

        AxuuShardingProperties.DataSourceProps ds0 = new AxuuShardingProperties.DataSourceProps();
        ds0.setJdbcUrl("jdbc:h2:mem:gray_ds0_" + runId + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        ds0.setUsername("sa");
        ds0.setPassword("");

        AxuuShardingProperties.DataSourceProps ds1 = new AxuuShardingProperties.DataSourceProps();
        ds1.setJdbcUrl("jdbc:h2:mem:gray_ds1_" + runId + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        ds1.setUsername("sa");
        ds1.setPassword("");

        props.getDatasources().put("ds_0", ds0);
        props.getDatasources().put("ds_1", ds1);

        AxuuShardingProperties.TableRuleProps stmtRule = new AxuuShardingProperties.TableRuleProps();
        stmtRule.setShardingColumn("course_id");
        stmtRule.setDbPrefix("ds_");
        stmtRule.setDbCount(2);
        stmtRule.setTablePrefix("statements_");
        stmtRule.setTablesPerDb(10);
        stmtRule.setTableIndexWidth(2);
        props.getTables().put("statements", stmtRule);

        // 独立老库单表
        AxuuShardingProperties.DataSourceProps legacyCfg = new AxuuShardingProperties.DataSourceProps();
        legacyCfg.setJdbcUrl("jdbc:h2:mem:gray_legacy_" + runId + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        legacyCfg.setUsername("sa");
        legacyCfg.setPassword("");
        legacyDs = AxuuShardingFactory.createHikariDataSource("legacy", legacyCfg, "H2");
        legacyJdbc = new JdbcTemplate(legacyDs);
        legacyJdbc.execute("CREATE TABLE statements (id VARCHAR(64) PRIMARY KEY, \"order\" INT NOT NULL, "
                + "chinese VARCHAR(255) NOT NULL, english VARCHAR(255) NOT NULL, "
                + "soundmark VARCHAR(255) NOT NULL, course_id VARCHAR(255) NOT NULL, yn INT NOT NULL DEFAULT 1)");

        // 2 库 × 10 表初始化
        shardPhysicalDs = AxuuShardingFactory.createPhysicalDataSources(props);
        String shardDdl;
        try (java.io.InputStream in = new ClassPathResource("test-shard-schema.sql").getInputStream()) {
            shardDdl = new String(StreamUtils.copyToByteArray(in), java.nio.charset.StandardCharsets.UTF_8);
        }
        for (DataSource ds : shardPhysicalDs.values()) {
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            for (String sql : shardDdl.split(";")) {
                if (!sql.trim().isEmpty()) {
                    jdbc.execute(sql.trim());
                }
            }
        }

        DataSource shardingDs = AxuuShardingFactory.createShardingDataSource(props, shardPhysicalDs);
        AxuuRoutingDataSource routingDs = new AxuuRoutingDataSource(shardingDs, legacyDs);
        grayManager = AxuuShardingFactory.createGrayRoutingManager(props);
        physicalTemplate = new ShardingPhysicalTemplate(new ShardingRouter(props), shardPhysicalDs, DatabaseDialect.H2);

        SqlSessionFactoryBean factoryBean = new SqlSessionFactoryBean();
        factoryBean.setDataSource(routingDs);
        org.apache.ibatis.session.Configuration cfg = new org.apache.ibatis.session.Configuration();
        cfg.setMapUnderscoreToCamelCase(true);
        factoryBean.setConfiguration(cfg);
        factoryBean.setPlugins(new AxuuGrayRoutingInterceptor(grayManager, routingDs));
        factoryBean.setMapperLocations(new ClassPathResource("mapper/TestStatementMapper.xml"));
        SqlSessionFactory sqlSessionFactory = factoryBean.getObject();
        SqlSessionTemplate template = new SqlSessionTemplate(sqlSessionFactory);
        mapper = template.getMapper(TestStatementMapper.class);
    }

    @AfterEach
    void tearDown() throws Exception {
        ShardingGrayContext.clear();
        if (legacyDs instanceof AutoCloseable) {
            ((AutoCloseable) legacyDs).close();
        }
        if (shardPhysicalDs != null) {
            for (DataSource ds : shardPhysicalDs.values()) {
                if (ds instanceof AutoCloseable) {
                    ((AutoCloseable) ds).close();
                }
            }
        }
    }

    private TestStatement stmt(String id, String courseId, String english) {
        TestStatement s = new TestStatement();
        s.setId(id);
        s.setOrder(1);
        s.setChinese("中文");
        s.setEnglish(english);
        s.setSoundmark("/test/");
        s.setCourseId(courseId);
        s.setYn(1);
        return s;
    }

    private long totalShardingRows() {
        return physicalTemplate.sumAcrossShards("statements",
                (jdbc, shard) -> jdbc.queryForObject("SELECT COUNT(*) FROM " + shard.tableName(), Long.class));
    }

    private long totalLegacyRows() {
        Long cnt = legacyJdbc.queryForObject("SELECT COUNT(*) FROM statements", Long.class);
        return cnt == null ? 0L : cnt;
    }

    @Test
    void insertAndSelectCanRouteIndependently_stopNewWritesToShardingImmediately() {
        // 先在新分片库写入一条存量数据
        mapper.insert(stmt("s-1", "course-A", "Hello sharding"));
        assertEquals(1L, totalShardingRows());
        assertEquals(0L, totalLegacyRows());

        // 灰度发现异常：仅关闭新表 INSERT（切回老库），保留 SELECT 仍查新分片库
        grayManager.setOperationRoute("statements", "INSERT", OperationRoute.LEGACY);

        mapper.insert(stmt("s-2", "course-A", "Hello legacy"));
        assertEquals(1L, totalShardingRows(), "INSERT 切回老库后，新分片表不应新增任何数据");
        assertEquals(1L, totalLegacyRows(), "新数据应落入老库");

        // SELECT 仍走新分片库，查到的是 s-1
        List<TestStatement> fromSharding = mapper.selectByCourseId("course-A");
        assertEquals(1, fromSharding.size());
        assertEquals("s-1", fromSharding.get(0).getId());

        // 一键热回滚整表到老库：SELECT 立刻改查老库，查到的是 s-2
        grayManager.rollbackToLegacy("statements");
        List<TestStatement> fromLegacy = mapper.selectByCourseId("course-A");
        assertEquals(1, fromLegacy.size());
        assertEquals("s-2", fromLegacy.get(0).getId());
    }

    @Test
    void whitelistAndBlacklistControlPerKeyGrayRouting() {
        // 0% 放量 + 白名单 course-vip + 黑名单 course-bad
        grayManager.updateTableRule("statements", new GrayRoutingManager.GrayTableRule(
                OperationRoute.GRAY, OperationRoute.GRAY,
                null, null, null, null,
                0, new HashSet<>(Arrays.asList("course-vip", "course-bad")),
                Collections.singleton("course-bad"), false
        ));

        // 1. 白名单课程 → 进新分片库
        mapper.insert(stmt("w-1", "course-vip", "VIP phrase"));
        assertEquals(1L, totalShardingRows());
        assertEquals(0L, totalLegacyRows());

        // 2. 同时在黑白名单 → 黑名单优先，强制进老库
        mapper.insert(stmt("b-1", "course-bad", "Bad phrase"));
        assertEquals(1L, totalShardingRows());
        assertEquals(1L, totalLegacyRows());

        // 3. 普通课程在 0% 灰度下 → 进老库
        mapper.insert(stmt("n-1", "course-normal", "Normal phrase"));
        assertEquals(1L, totalShardingRows());
        assertEquals(2L, totalLegacyRows());

        // 读取同样遵循黑白名单
        assertEquals("w-1", mapper.selectByCourseId("course-vip").get(0).getId());
        assertEquals("b-1", mapper.selectByCourseId("course-bad").get(0).getId());
    }

    @Test
    void dualWriteSyncsBothLegacyAndShardingDatabases() {
        // 灰度双写模式：老库为主，新分片库为辅；读走老库
        grayManager.updateTableRule("statements", new GrayRoutingManager.GrayTableRule(
                OperationRoute.LEGACY, OperationRoute.DUAL_LEGACY_PRIMARY,
                null, null, null, null,
                0, Collections.<String>emptySet(), Collections.<String>emptySet(), true
        ));

        mapper.insert(stmt("d-1", "course-dual", "Dual write"));
        assertEquals(1L, totalLegacyRows(), "老库应有数据");
        assertEquals(1L, totalShardingRows(), "新分片库应同步双写成功");

        // 此时可无损把读切换到新分片库
        grayManager.setOperationRoute("statements", "SELECT", OperationRoute.SHARDING);
        List<TestStatement> readFromNew = mapper.selectByCourseId("course-dual");
        assertEquals(1, readFromNew.size());
        assertEquals("d-1", readFromNew.get(0).getId());

        Map<String, Object> snapshot = grayManager.snapshot();
        assertTrue(snapshot.containsKey("metrics"));
    }
}
