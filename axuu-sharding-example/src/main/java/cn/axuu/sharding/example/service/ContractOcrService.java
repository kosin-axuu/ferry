package cn.axuu.sharding.example.service;

import cn.axuu.sharding.example.entity.ContractOcr;
import cn.axuu.sharding.example.mapper.ContractOcrMapper;
import cn.axuu.sharding.support.ShardTarget;
import cn.axuu.sharding.support.ShardingPhysicalTemplate;
import cn.axuu.sharding.support.ShardingRouter;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 合同 OCR 分库分表演示服务。
 */
@Service
public class ContractOcrService {

    public static final String LOGIC_TABLE = "contract_ocr";

    private final ContractOcrMapper mapper;
    private final ShardingRouter router;
    private final ShardingPhysicalTemplate physicalTemplate;

    public ContractOcrService(ContractOcrMapper mapper,
                              ShardingRouter router,
                              ShardingPhysicalTemplate physicalTemplate) {
        this.mapper = mapper;
        this.router = router;
        this.physicalTemplate = physicalTemplate;
    }

    public ContractOcr create(ContractOcr record) {
        if (record.getCreatedTs() == null) {
            record.setCreatedTs(LocalDateTime.now());
        }
        mapper.insert(record);
        return record;
    }

    public List<ContractOcr> listByFileId(String fileId) {
        return mapper.selectByFileId(fileId);
    }

    public ShardTarget locate(String fileId) {
        return router.route(LOGIC_TABLE, fileId);
    }

    public Map<String, Long> shardCounts() {
        Map<String, Long> counts = new LinkedHashMap<>();
        physicalTemplate.forEachShard(LOGIC_TABLE, (jdbc, shard) -> {
            Long cnt = jdbc.queryForObject("SELECT COUNT(*) FROM " + shard.tableName(), Long.class);
            counts.put(shard.qualifiedName(), cnt == null ? 0L : cnt);
        });
        return counts;
    }
}
