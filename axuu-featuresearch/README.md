# axuu-featuresearch

基于 **Servlet 多类型请求缓存 + Spring MVC 拦截器 + MyBatis 拦截器** 的数据库高级动态搜索组件库（`cn.axuu:axuu-featuresearch`）。

面向平台列表页的高级检索扩展场景：前端只需传入支持**无限递归嵌套**的 `featureSearch` JSON（字段名、比较符、参数值、逻辑连接符、子分组），后端只需在 MyBatis Mapper 查询方法上标注 `@RequireComplex`，即可在不改动业务代码、不重新发布的前提下，动态拼装参数化 WHERE 条件，并配套**表单配置表、表单字段配置表、配置记录表**三张元数据表管理能力。

---

## 整体架构与请求链路

```mermaid
flowchart TD
    A["HTTP 请求（JSON / Form / Multipart / GET Query）"] --> B["RequestCachingFilter<br/>按 Content-Type 分流：仅对受限大小内的 JSON 缓存流<br/>Form/Multipart/GET/二进制/超限体无损透传"]
    B --> C["FeatureSearchHandlerInterceptor.preHandle<br/>提取 featureSearch / tableCode / databaseName / tableName<br/>存入 FeatureSearchThreadLocal"]
    C --> D["业务 Controller（@RequestBody / @RequestParam / MultipartFile 正常读取）"]
    D --> E["业务 Service（可叠加普通查询条件 + PageHelper.startPage）"]
    E --> F["FeatureSearchMyBatisQueryInterceptor（位于 PageHelper 最外层）<br/>校验 @RequireComplex -> 解析白名单映射 -> 编译参数化 WHERE"]
    F --> G["BoundSql 参数化改写（? + additionalParameters）+ CacheKey 重算"]
    G --> H["PageHelper（自动基于改写后的 BoundSql 执行 COUNT 与 LIMIT）"]
    H --> I["FeatureSearchHandlerInterceptor.afterCompletion<br/>强制清理 ThreadLocal 防止线程池复用串扰"]
```

---

## 核心特性

1. **多 Content-Type 安全请求体缓存（防流只能读一次 & 防 OOM）**
   - `application/json` / `application/*+json` / `text/plain`：通过 `RepeatableReadHttpServletRequestWrapper` 在 `maxCacheBytes`（默认 1MB）上限内缓存字节数组，拦截器与 Controller 可无限次重复读取；若流式报文超限则通过拼接流无损透传，既不 OOM 也不截断。
   - `application/x-www-form-urlencoded`：不提前消费 InputStream，保留容器原生参数解析，拦截器从 `getParameter("featureSearch")` 提取。
   - `multipart/form-data`：绝不把上传的二进制文件读入堆内存，直接放行由 `DispatcherServlet` 解析后通过文本参数提取 `featureSearch`，文件流完整留给业务 Controller。
   - `GET / HEAD / OPTIONS` 与 `application/octet-stream` 等二进制流：直接透传不缓存（GET 支持从 Query 参数读取 `featureSearch`）。
2. **无限递归 JSON 条件树与全参数化防 SQL 注入**
   - `FeatureSearchSqlBuilder` 严格校验标识符（正则 + 可选表单字段白名单）、操作符白名单、连接符白名单（`AND` / `OR`），内置最大嵌套深度（默认 16）和最大条件数（默认 100）防护。
   - 所有条件值全部绑定为 MyBatis `BoundSql` 预编译占位符 `?` + `additionalParameters`，彻底杜绝 SQL 注入；同时保留原始 SQL 的 `ParameterMapping` 与 `<foreach>` 参数。
   - 自动忽略空分组与空值条件，绝不生成 `WHERE ()` 或悬空连接符；非法载荷统一抛出 `InvalidFeatureSearchException`（HTTP 400）。
3. **PageHelper 分页与 MyBatis 缓存深度兼容**
   - 自动装配通过 `ContextRefreshedEvent` 确保 `FeatureSearchMyBatisQueryInterceptor` 始终位于 `PageInterceptor` 最外层，使 `COUNT` 总数与 `LIMIT` 分页结果均应用过滤条件。
   - 查询元数据白名单时自动保护当前线程上的 `PageHelper` 上下文，避免元数据 SQL 抢占业务分页指令。
   - 在 SQL 与动态参数改写完成后重新计算 `CacheKey`，彻底杜绝一级/二级缓存碰撞。
4. **三张元数据配置表与开箱即用 REST API**
   - `axuu_form_config`（表单配置表）：维护前端哪些表单/列表启用高级搜索。
   - `axuu_form_field_config`（表单字段配置表）：维护字段展示编码、数据库列名、数据类型、允许操作符与排序，同时作为后端映射与白名单依据。
   - `axuu_config_record`（配置记录表）：保存用户常用高级搜索方案 JSON、表头/导出配置与默认方案标记。
   - 标准 DDL 位于 `src/main/resources/sql/init-featuresearch-metadata.sql`。

---

## 快速接入

### 1. 引入依赖

同仓库模块使用：

```groovy
implementation project(':axuu-featuresearch')
```

独立项目引用本地/私服构件：

```groovy
implementation 'cn.axuu:axuu-featuresearch:0.0.1-SNAPSHOT'
```

### 2. 在业务 Mapper 方法上标注 `@RequireComplex`

```java
public interface DemoOrderMapper {

    @RequireComplex(tableCode = "demo_order")
    List<DemoOrder> selectOrderList(@Param("req") OrderSearchRequest req);
}
```

### 3. 配置项（`application.yml`）

```yaml
axuu:
  featuresearch:
    enabled: true                      # 总开关，默认 true
    max-cache-bytes: 1048576           # 请求体内存缓存上限（默认 1MB）
    max-depth: 16                      # 递归条件树最大深度
    max-conditions: 100                # 单次查询最大条件数
    strict-field-whitelist: false      # 开启后强制校验字段必须在 axuu_form_field_config 中已启用
    metadata-enabled: true             # 是否自动注册三表 Mapper 与 Service
    metadata-api-enabled: true         # 是否自动暴露三表管理 REST API
    metadata-api-prefix: /axuu/featuresearch
```

---

## 无限递归 `featureSearch` 协议示例

```json
{
  "pageNum": 1,
  "pageSize": 10,
  "keyword": "普通搜索框条件",
  "tableCode": "demo_order",
  "databaseName": "axuu_featuresearch_demo",
  "tableName": "demo_order",
  "featureSearch": [
    {
      "column": "status",
      "operator": "IN",
      "inputValue1": ["PAID", "SHIPPED"],
      "associationCondition": "AND"
    },
    {
      "data": [
        {
          "column": "totalAmount",
          "operator": "BETWEEN",
          "inputValue1": 500,
          "inputValue2": 5000,
          "associationCondition": "OR"
        },
        {
          "column": "customerName",
          "operator": "LIKE",
          "inputValue1": ["科技", "云计算"]
        }
      ]
    }
  ]
}
```

支持的操作符：`=`、`!=`、`<>`、`>`、`>=`、`&lt;`、`&lt;=`、`LIKE`、`NOT LIKE`、`LEFT LIKE`、`RIGHT LIKE`、`IN`、`NOT IN`、`BETWEEN`、`NOT BETWEEN`、`IS NULL`、`IS NOT NULL`（兼容 `IS` + `NULL`/`NOT NULL`，以及 `=`/`!=` 搭配数组自动转 `IN`/`NOT IN`）。

---

## 元数据管理 REST API

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| `GET` | `/axuu/featuresearch/forms` | 查询全部表单配置 |
| `GET` | `/axuu/featuresearch/forms/{code}/schema` | 前端一键拉取某表单的高级搜索完整元数据（表单 + 字段 + 预设方案） |
| `POST / PUT / DELETE` | `/axuu/featuresearch/forms[/{id}]` | 表单配置增删改 |
| `GET` | `/axuu/featuresearch/forms/{mainId}/fields` | 查询表单字段配置清单 |
| `POST / PUT / DELETE` | `/axuu/featuresearch/fields[/{id}]` | 表单字段配置增删改 |
| `GET` | `/axuu/featuresearch/forms/{mainId}/records` | 查询已保存的配置记录 |
| `POST / PUT / DELETE` | `/axuu/featuresearch/records[/{id}]` | 配置记录增删改 |
| `PUT` | `/axuu/featuresearch/records/{id}/default` | 切换默认配置方案 |

---

## 最佳实践与注意事项

1. **原始 SQL 列名与映射**：MyBatis XML 中推荐直接查数据库列名（配合 `map-underscore-to-camel-case: true`），这样子查询外层 `axuu_ds.<attr_code>` 与 `axuu_form_field_config.attr_code` 天然一致。
2. **分页确定性排序**：由于高级搜索会将原始 SQL 包装为子查询，搭配 PageHelper 分页时建议通过 `PageHelper.startPage(pageNum, pageSize, "id ASC")` 在最外层指定排序列，保证跨数据库分页顺序完全稳定。

## 构建与测试

```bash
gradlew.bat :axuu-featuresearch:test                 # 单元测试 + H2/MyBatis/PageHelper 离线集成测试
gradlew.bat :axuu-featuresearch:publishToMavenLocal  # 发布到本地 ~/.m2
```
