package cn.axuu.sharding.example;

import cn.axuu.sharding.example.entity.ContractOcr;
import cn.axuu.sharding.example.service.ContractOcrService;
import cn.axuu.sharding.support.ShardTarget;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * axuu-sharding-example 端到端离线集成测试（Java 8 + Spring Boot 2.7 + axuu-sharding + H2 2 库 × 10 表）。
 */
@SpringBootTest(classes = AxuuShardingExampleApplication.class)
@TestPropertySource(properties = {
        "axuu.sharding.enabled=true",
        "axuu.sharding.sql-show=false",
        "axuu.sharding.datasources.ds_0.jdbc-url=jdbc:h2:mem:ocr_shard_0;DB_CLOSE_DELAY=-1;INIT=RUNSCRIPT FROM 'classpath:test-ocr-shard-schema.sql'",
        "axuu.sharding.datasources.ds_0.username=sa",
        "axuu.sharding.datasources.ds_0.password=",
        "axuu.sharding.datasources.ds_0.driver-class-name=org.h2.Driver",
        "axuu.sharding.datasources.ds_1.jdbc-url=jdbc:h2:mem:ocr_shard_1;DB_CLOSE_DELAY=-1;INIT=RUNSCRIPT FROM 'classpath:test-ocr-shard-schema.sql'",
        "axuu.sharding.datasources.ds_1.username=sa",
        "axuu.sharding.datasources.ds_1.password=",
        "axuu.sharding.datasources.ds_1.driver-class-name=org.h2.Driver"
})
class ShardingExampleH2IntegrationTest {

    @Autowired
    private ContractOcrService service;

    @Test
    void shouldPersistAndRouteContractOcrAcross2Db20TablesWithSnowflakeKey() {
        Set<String> hitDbs = new HashSet<>();
        for (int i = 0; i < 30; i++) {
            ContractOcr record = new ContractOcr();
            record.setContractCode("CT2026_" + i);
            record.setFileId("file-uuid-" + i);
            record.setName("合同金额");
            record.setValue((1000 + i) + "元");
            record.setContractDate("2026-12");

            ContractOcr saved = service.create(record);
            assertNotNull(saved.getId(), "ShardingSphere 雪花主键应自动生成并回填");

            List<ContractOcr> found = service.listByFileId(record.getFileId());
            assertEquals(1, found.size());
            assertEquals(saved.getId(), found.get(0).getId());

            ShardTarget target = service.locate(record.getFileId());
            hitDbs.add(target.dbName());
        }

        assertEquals(new HashSet<>(Arrays.asList("ds_0", "ds_1")), hitDbs);
        Map<String, Long> stats = service.shardCounts();
        assertEquals(20, stats.size());
        assertEquals(30L, stats.values().stream().mapToLong(Long::longValue).sum());
    }
}
