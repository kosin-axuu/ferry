package cn.axuu.sharding.example.controller;

import cn.axuu.sharding.example.entity.ContractOcr;
import cn.axuu.sharding.example.service.ContractOcrService;
import cn.axuu.sharding.support.ShardTarget;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 合同 OCR 分库分表演示接口（2 库 × 10 表 contract_ocr_00..09）。
 */
@RestController
@RequestMapping("/api/contract-ocr")
public class ContractOcrController {

    private final ContractOcrService service;

    public ContractOcrController(ContractOcrService service) {
        this.service = service;
    }

    @PostMapping
    public ContractOcr create(@RequestBody ContractOcr record) {
        return service.create(record);
    }

    @GetMapping("/by-file")
    public List<ContractOcr> listByFile(@RequestParam("fileId") String fileId) {
        return service.listByFileId(fileId);
    }

    @GetMapping("/route")
    public ShardTarget route(@RequestParam("fileId") String fileId) {
        return service.locate(fileId);
    }

    @GetMapping("/stats")
    public Map<String, Long> stats() {
        return service.shardCounts();
    }
}
