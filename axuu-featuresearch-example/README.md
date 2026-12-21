# axuu-featuresearch-example

`axuu-featuresearch` 示例宿主应用（Java 8 + Spring Boot 2.7.18 + MyBatis + PageHelper + 内置 H2 开箱即用）。

演示如何以**零侵入**方式引入 `project(':axuu-featuresearch')`，为平台订单列表（`demo_order`）提供无限递归高级动态搜索、普通搜索框叠加、多类型请求体缓存以及三张元数据配置表的完整管理能力。

---

## 启动方式

### 1. 默认模式（内置 H2，零外部依赖直接跑）

在仓库根目录执行：

```bash
gradlew.bat :axuu-featuresearch-example:bootRun
```

默认端口 **`9082`**，启动后自动初始化三张元数据表（`axuu_form_config`、`axuu_form_field_config`、`axuu_config_record`）及 `demo_order` 表与 10 条示例订单数据。

### 2. 切换 MySQL 模式

先在 MySQL 中依次执行：
1. `axuu-featuresearch/src/main/resources/sql/init-featuresearch-metadata.sql`
2. `axuu-featuresearch-example/src/main/resources/sql/schema-demo.sql`
3. `axuu-featuresearch-example/src/main/resources/sql/data-demo.sql`

再启动：

```bash
set DB_HOST=127.0.0.1
set DB_NAME=axuu_featuresearch
set DB_USERNAME=root
set DB_PASSWORD=your_password
gradlew.bat :axuu-featuresearch-example:bootRun --args="--spring.profiles.active=mysql"
```

---

## 演示接口与请求示例

### 1. 前端初始化拉取表单高级搜索元数据（表单 + 9 个字段 + 2 条预设方案）

```bash
curl http://127.0.0.1:9082/axuu/featuresearch/forms/demo_order/schema
```

### 2. POST JSON：普通搜索框（含 `<foreach>`）+ 无限递归 `featureSearch` + PageHelper 分页

```bash
curl -X POST http://127.0.0.1:9082/api/orders/search \
  -H "Content-Type: application/json" \
  -d '{
    "pageNum": 1,
    "pageSize": 5,
    "categories": ["SAAS", "SERVICE"],
    "tableCode": "demo_order",
    "featureSearch": [
      { "column": "status", "operator": "IN", "inputValue1": ["PAID", "SHIPPED"], "associationCondition": "AND" },
      {
        "data": [
          {
            "associationCondition": "OR",
            "data": [
              { "column": "region", "operator": "=", "inputValue1": "华东", "associationCondition": "AND" },
              { "column": "totalAmount", "operator": ">=", "inputValue1": 1500 }
            ]
          },
          {
            "data": [
              { "column": "region", "operator": "=", "inputValue1": "华南", "associationCondition": "AND" },
              { "column": "quantity", "operator": ">=", "inputValue1": 5 }
            ]
          }
        ]
      }
    ]
  }'
```

### 3. GET Query / Form 表单 / Multipart 文件上传 + 高级搜索

- `GET  /api/orders/search?tableCode=demo_order&featureSearch=[...]`
- `POST /api/orders/search-form`（`application/x-www-form-urlencoded`）
- `POST /api/orders/upload-with-search`（`multipart/form-data`，同时传 `file` 与 `featureSearch`）

---

## 离线端到端测试

```bash
gradlew.bat :axuu-featuresearch-example:test
```

`FeatureSearchExampleE2ETest` 完整覆盖：
- POST JSON 无限递归条件树 + 普通搜索 `<foreach>` + PageHelper 分页总数一致性（`DemoOrderMapper.xml` 刻意不在子查询内层写 `ORDER BY`，统一由外层 `PageHelper` 排序，演示避免派生表双重排序的最佳实践）；
- GET Query、`application/x-www-form-urlencoded`、`multipart/form-data`（带文件上传）多类型请求体透传验证；
- SQL 注入载荷、未在白名单中配置的字段、以及字段在白名单内但使用了未授权操作符（如对 `region` 传 `LIKE`）均返回 HTTP 400；
- 三张元数据配置表（表单、字段、配置记录 + 设默认方案）全流程 CRUD。

> 关于本组件的**优缺点、适用边界、接入影响与生产避坑指南**，请详见核心组件文档：[axuu-featuresearch/README.md](../axuu-featuresearch/README.md#选型评估能解决什么优缺点与影响分析)。
