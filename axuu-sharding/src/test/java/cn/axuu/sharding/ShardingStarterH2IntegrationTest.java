package cn.axuu.sharding;

import cn.axuu.sharding.annotation.EnableShardingMyBatis;
import cn.axuu.sharding.annotation.ShardingHint;
import cn.axuu.sharding.config.AxuuShardingAutoConfiguration;
import cn.axuu.sharding.support.ShardTarget;
import cn.axuu.sharding.support.ShardingPhysicalTemplate;
import cn.axuu.sharding.support.ShardingRouter;
import cn.axuu.sharding.testmapper.TestStatement;
import cn.axuu.sharding.testmapper.TestStatementMapper;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.test.context.TestPropertySource;

import javax.sql.DataSource;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 端到端离线集成测试：验证 ShardingSphere-JDBC 5.4.0 + 原生 MyBatis + H2(PostgreSQL 模式)
 * 在 2 库 × 10 表（statements_00 ~ statements_09）下的精准路由、主库隔离、物理分片遍历与 @ShardingHint 切面。
 */
@SpringBootTest(classes = ShardingStarterH2IntegrationTest.TestAppConfig.class)
@TestPropertySource(properties = {
        "axuu.sharding.enabled=true",
        "axuu.sharding.sql-show=false",
        "axuu.sharding.datasources.ds_0.jdbc-url=jdbc:h2:mem:shard_ds_0;DB_CLOSE_DELAY=-1;INIT=RUNSCRIPT FROM 'classpath:test-shard-schema.sql'",
        "axuu.sharding.datasources.ds_0.username=sa",
        "axuu.sharding.datasources.ds_0.password=",
        "axuu.sharding.datasources.ds_0.driver-class-name=org.h2.Driver",
        "axuu.sharding.datasources.ds_1.jdbc-url=jdbc:h2:mem:shard_ds_1;DB_CLOSE_DELAY=-1;INIT=RUNSCRIPT FROM 'classpath:test-shard-schema.sql'",
        "axuu.sharding.datasources.ds_1.username=sa",
        "axuu.sharding.datasources.ds_1.password=",
        "axuu.sharding.datasources.ds_1.driver-class-name=org.h2.Driver",
        "axuu.sharding.mybatis.mapper-locations[0]=classpath*:mapper/*.xml",
        "axuu.sharding.tables.statements.sharding-column=course_id",
        "axuu.sharding.tables.statements.db-prefix=ds_",
        "axuu.sharding.tables.statements.db-count=2",
        "axuu.sharding.tables.statements.table-prefix=statements_",
        "axuu.sharding.tables.statements.tables-per-db=10",
        "axuu.sharding.tables.statements.table-index-width=2",
        "axuu.sharding.tables.hint_items.strategy=HINT",
        "axuu.sharding.tables.hint_items.db-prefix=ds_",
        "axuu.sharding.tables.hint_items.db-count=2",
        "axuu.sharding.tables.hint_items.table-prefix=hint_items_",
        "axuu.sharding.tables.hint_items.tables-per-db=2",
        "axuu.sharding.tables.hint_items.table-index-width=2"
})
class ShardingStarterH2IntegrationTest {

    @Configuration
    @EnableAspectJAutoProxy
    @ImportAutoConfiguration(AxuuShardingAutoConfiguration.class)
    @EnableShardingMyBatis(basePackageClasses = TestStatementMapper.class)
    static class TestAppConfig {

        /**
         * 模拟宿主应用原有的 @Primary 主库数据源，验证分片数据源绝不抢占或污染主库。
         */
        @Bean(destroyMethod = "close")
        @Primary
        public DataSource primaryDataSource() {
            HikariConfig hc = new HikariConfig();
            hc.setJdbcUrl("jdbc:h2:mem:primary_main_db;DB_CLOSE_DELAY=-1");
            hc.setUsername("sa");
            hc.setPassword("");
            hc.setDriverClassName("org.h2.Driver");
            return new HikariDataSource(hc);
        }

        @Bean
        public HintTestService hintTestService(TestStatementMapper mapper) {
            return new HintTestService(mapper);
        }
    }

    @Service
    static class HintTestService {
        private final TestStatementMapper mapper;

        HintTestService(TestStatementMapper mapper) {
            this.mapper = mapper;
        }

        @ShardingHint(table = "hint_items", slot = "#slot")
        public void saveInSlot(int slot, String id, String label) {
            mapper.insertHintItem(id, label);
        }

        @ShardingHint(table = "hint_items", slot = "#slot")
        public List<String> listInSlot(int slot) {
            return mapper.selectHintLabels();
        }
    }

    @Autowired
    private TestStatementMapper statementMapper;

    @Autowired
    private ShardingRouter router;

    @Autowired
    private ShardingPhysicalTemplate physicalTemplate;

    @Autowired
    private DataSource primaryDataSource;

    @Autowired
    private HintTestService hintTestService;

    @Test
    void shouldRoute2Db10TablesAccuratelyAndIsolateFromPrimaryDb() {
        int courseCount = 40;
        Set<String> hitDbs = new HashSet<>();
        Set<String> hitPhysicalNodes = new HashSet<>();

        for (int c = 0; c < courseCount; c++) {
            String courseId = "course_pack_1_lesson_" + c;
            statementMapper.insert(new TestStatement("st-" + c + "-2", 2, "第二句", "Second sentence " + c, "/s2/", courseId));
            statementMapper.insert(new TestStatement("st-" + c + "-1", 1, "第一句", "First sentence " + c, "/s1/", courseId));

            // 1) 通过原生 MyBatis 查询（按 "order" 升序）
            List<TestStatement> queried = statementMapper.selectByCourseId(courseId);
            assertEquals(2, queried.size());
            assertEquals(1, queried.get(0).getOrder());
            assertEquals(2, queried.get(1).getOrder());

            // 2) 直接查物理库表验证落点与 ShardingRouter 计算完全一致
            ShardTarget target = router.route("statements", courseId);
            hitDbs.add(target.dbName());
            hitPhysicalNodes.add(target.qualifiedName());

            Long physicalCount = physicalTemplate.executeOnSlot("statements", target.slot(),
                    (jdbc, shard) -> jdbc.queryForObject(
                            "SELECT COUNT(*) FROM " + shard.tableName() + " WHERE course_id = ? AND yn = 1",
                            Long.class, courseId));
            assertEquals(2L, physicalCount, "数据必须精准落在 " + target.qualifiedName());
        }

        // 3) 2 个库都必须命中，且物理表总行数 = 80
        assertEquals(new HashSet<>(Arrays.asList("ds_0", "ds_1")), hitDbs);
        assertTrue(hitPhysicalNodes.size() >= 12, "40 门课应分散落入多张物理表: " + hitPhysicalNodes);

        long totalPhysicalRows = physicalTemplate.sumAcrossShards("statements",
                (jdbc, shard) -> jdbc.queryForObject("SELECT COUNT(*) FROM " + shard.tableName() + " WHERE yn = 1", Long.class));
        assertEquals(courseCount * 2L, totalPhysicalRows);

        // 4) 验证软删除（带 course_id 精准单表更新）
        String sampleCourse = "course_pack_1_lesson_0";
        assertEquals(1, statementMapper.softDeleteByCourseIdAndId(sampleCourse, "st-0-1"));
        List<TestStatement> afterDelete = statementMapper.selectByCourseId(sampleCourse);
        assertEquals(1, afterDelete.size());
        assertEquals("st-0-2", afterDelete.get(0).getId());

        // 5) 验证主库 @Primary DataSource 未被污染（未建任何 statements_* 表）
        JdbcTemplate primaryJdbc = new JdbcTemplate(primaryDataSource);
        Integer primaryTables = primaryJdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) LIKE 'statements%'",
                Integer.class);
        assertEquals(0, primaryTables);
    }

    @Test
    void shardingHintAnnotationShouldRouteAndAutoCleanHintManager() {
        // slot=3 对应 ds_1.hint_items_01（2库 × 每库2表）
        hintTestService.saveInSlot(3, "h-3", "only-in-slot-3");
        hintTestService.saveInSlot(0, "h-0", "only-in-slot-0");

        assertEquals(Collections.singletonList("only-in-slot-3"), hintTestService.listInSlot(3));
        assertEquals(Collections.singletonList("only-in-slot-0"), hintTestService.listInSlot(0));

        // 物理核对：slot=3 确实只写入 ds_1.hint_items_01
        Long countInDs1Tbl01 = physicalTemplate.executeOnSlot("hint_items", 3,
                (jdbc, shard) -> jdbc.queryForObject("SELECT COUNT(*) FROM " + shard.tableName(), Long.class));
        assertEquals(1L, countInDs1Tbl01);
    }
}
