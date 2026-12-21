# axuu-sharding-example

`axuu-sharding` 的官方演示宿主应用（原 `SpringBoot-Complex` 演示工程迁入并适配 **Java 8 + Spring Boot 2.7.18 + ShardingSphere 5.4.0 + 原生 MyBatis**）。

## 1. 演示内容

- **2 库 × 10 表（`contract_ocr_00` ~ `contract_ocr_09`）开箱即用**：通过 `application.yml` + `@EnableShardingMyBatis` 零代码侵入完成分库分表路由与雪花主键回填。
- **三大自定义业务分片算法参考**（位于 `cn.axuu.sharding.example.algorithm`）：
  - `OcrComplexShardingAlgorithm`：`contract_code + file_id` 复合分片键哈希分表算法；
  - `OcrDateStandardShardingAlgorithm`：合同年月交错分组范围分表算法（兼容 `yyyy-MM` / `yyyy-MM-dd`）。
- **离线验证**：内置 H2 2 库 20 表端到端测试 `ShardingExampleH2IntegrationTest` 与算法单测 `OcrShardingAlgorithmTest`。

## 2. 快速运行

```bash
# 在 ferry 根目录离线运行测试
.\gradlew.bat :axuu-sharding-example:test --no-daemon

# 如需连接真实 PostgreSQL，先在 complex_shard_0 / complex_shard_1 分别执行 sql/init-sharding-tables.sql，然后启动：
.\gradlew.bat :axuu-sharding-example:bootRun
```

## 3. REST 接口

| 方法与路径 | 说明 |
| :--- | :--- |
| `POST /api/contract-ocr` | 新增 OCR 记录（按 `fileId` 路由 2 库 20 表并生成雪花 ID） |
| `GET /api/contract-ocr/by-file?fileId=...` | 按 `fileId` 精准单库单表查询 |
| `GET /api/contract-ocr/route?fileId=...` | 查看 `fileId` 计算出的真实物理库表（如 `ds_1.contract_ocr_04`） |
| `GET /api/contract-ocr/stats` | 汇总 2 库 × 10 表各自的行数分布 |
