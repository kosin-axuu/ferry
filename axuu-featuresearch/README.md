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

## 选型评估：能解决什么、优缺点与影响分析

在把本组件接入生产项目之前，请务必通读以下评估，确认业务场景匹配并了解它会带来的副作用与边界代价。

### 1. 能解决什么问题

| 传统列表搜索痛点 | `axuu-featuresearch` 的解决方式 |
| --- | --- |
| **每新增一个筛选字段都要改 DTO / XML / 重新发版** | 前端按元数据配置直接传字段名、操作符、值，后端拦截器动态改写 SQL，新增可搜字段只需在 `axuu_form_field_config` 加一行配置 |
| **复杂组合条件（多层 AND/OR 括号嵌套）手写 SQL 维护成本爆炸** | 支持无限递归 JSON 条件树（`data` 嵌套），自动编译为带括号的合法 WHERE 子句 |
| **手写动态 SQL 拼接极易埋下 SQL 注入漏洞** | 强制预编译占位符 `?` + 标识符正则校验 + 字段/操作符双白名单 + 深度/条件数/`IN` 长度上限 |
| **不同页面都需要「保存常用筛选方案 / 设默认方案」** | 内置表单配置、表单字段配置、配置记录三张标准表与全套 CRUD + 前端 Schema 聚合接口 |
| **拦截器读过 `HttpServletRequest` 流后，下游 `@RequestBody` 报错或上传文件 OOM** | 内置多 Content-Type 分流缓存：仅缓存受限大小的 JSON，表单/Multipart/GET/二进制/超限报文无损透传 |

### 2. 优点

- **极低业务侵入**：业务 DTO 无需感知 `featureSearch` 字段，Mapper 查询方法仅需加一个 `@RequireComplex` 注解，普通搜索框（含 XML `<foreach>`）与高级搜索天然叠加。
- **开箱即用且可按需裁剪**：Spring Boot 2.7 / JDK 8 自动装配零配置启动；不需要三表元数据管理时可关闭 `metadata-enabled` 仅使用动态搜索。
- **安全性高**：全程参数化绑定，杜绝值注入；开启 `strict-field-whitelist` + `strict-field-operators` 后，前端无法越权探测未配置字段或滥用高危操作符（如对枚举列发 `LIKE`）。
- **深度兼容 PageHelper 与 MyBatis 缓存**：自动置于 `PageInterceptor` 最外层并保护同线程分页上下文，保证 `COUNT` 总数与分页列表一致；改写后重算 `CacheKey`，杜绝缓存串数据。
- **已内置关键性能防护**：元数据本地 TTL 缓存（变更自动失效）、非搜索 JSON 快速子串短路、可选 Header 门控零拷贝、单 `IN` 元素上限保护。

### 3. 缺点与局限性

- **强依赖关系型数据库执行计划，不适合超大表自由组合检索**：外层包装 `SELECT * FROM (<原SQL>) AS axuu_ds WHERE ...` 本质上仍是关系型数据库查询。面对千万级大表、全模糊 `LIKE '%xxx%'` 或跨多列自由 `OR`，即使防住了 SQL 注入，数据库仍可能发生全表扫描或慢查询——这类场景应换用 **Elasticsearch / Doris / ClickHouse**。
- **对原始 SQL 写法有约束**：
  - 原始 SQL 中若使用了列别名（如 `customer_name AS customerName`），外层子查询暴露的是别名而非原列名，必须与 `axuu_form_field_config.attr_code` 保持一致；
  - 原始 SQL 若包含 `GROUP BY`、`DISTINCT`、`UNION`、`LIMIT` 或窗口函数，数据库优化器往往**无法合并派生表**，会先物化临时表再过滤，性能显著下降。
- **不支持跨表关联字段的隐式自动 JOIN**：高级搜索只能过滤**原始 SQL 的 SELECT 输出列**；如果字段不在原始查询结果集里，必须先把该列 `SELECT` 出来（或做好表关联）。
- **不支持跨线程自动透传**：上下文依赖 `ThreadLocal`，若在业务 Service 中把标注 `@RequireComplex` 的查询扔进 `@Async`、`CompletableFuture.supplyAsync` 或自定义线程池，子线程将拿不到 `featureSearch` 上下文（需要手动 `getContext()` / `setContext()` 透传并在 `finally` 中 `clearContext()`）。
- **多实例部署下的本地缓存弱一致性**：`DatabaseFieldMappingResolver` 默认使用单机内存缓存（TTL 60s），在集群环境下修改某台机器的字段配置，其他节点最长会在 60 秒后才自动刷新（如需秒级强一致，需关闭本地缓存或自定义 `FieldMappingResolver` Bean 接入 Redis）。

### 4. 接入后会带来哪些影响（副作用与风险点）

接入本组件后，以下系统行为会发生变化，上线前请逐项评估：

| 影响范围 | 具体影响说明 | 应对 / 配置建议 |
| --- | --- | --- |
| **1. 全局 HTTP 请求链路** | 默认在 `/*` 注册 `RequestCachingFilter`（优先级 `HIGHEST_PRECEDENCE + 10`），对所有 ≤1MB 的 `POST/PUT/PATCH/DELETE` JSON 请求缓存一份 `byte[]` 到堆内存；请求体超过 `max-cache-bytes` 时会自动回退透传（该请求将无法触发高级搜索）。 | 高并发写接口系统建议开启 `require-trigger-header: true`（仅前端带 `X-Feature-Search: 1` 时缓存），或把 `filter-url-patterns` 缩小到 `/api/*/search` 等列表路径。 |
| **2. 与其他 Servlet Filter 的协作** | 若宿主项目已有读取请求体的验签/加解密 Filter 且优先级高于本 Filter，又未自己做可重复读包装，会导致本 Filter 读到空流；反之，若本 Filter 在验签 Filter 之前，验签 Filter 可以正常重复读取流。 | 注意调整 Filter Order：验签/解密如需修改原文应排在本 Filter 之前并输出可重复读 Wrapper；普通只读验签可排在本 Filter 之后。 |
| **3. 同一请求内多个 `@RequireComplex` 查询** | 同一 HTTP 请求线程中，`FeatureSearchThreadLocal` 在整个请求周期内有效。若一个接口内部先后调用了 **2 个不同的 `@RequireComplex` Mapper 方法**（比如主列表 + 另一个关联汇总表），第二个方法也会被同一份 `featureSearch` 改写，可能导致字段不存在报错！ | 保持一个搜索接口只调用一个 `@RequireComplex` 方法；若确需调用第二个，调用前手动 `FeatureSearchThreadLocal.clearContext()`。 |
| **4. MyBatis 拦截器链顺序** | 自动装配会在 `ContextRefreshedEvent` 阶段将 `FeatureSearchMyBatisQueryInterceptor` 移动到 `SqlSessionFactory` 拦截器链**最外层**（先于 `PageInterceptor`）。若宿主还有其他改写 SQL 的 MyBatis 插件（如多租户隔离、行级数据权限拦截器），它们的执行顺序会受此影响。 | 数据权限/多租户拦截器若位于内层，会先改写原始业务 SQL（加上租户条件），本组件在其外层包装用户搜索条件，安全性不受影响；上线前建议对组合插件做集成测试确认最终 SQL。 |
| **5. 数据库索引与慢 SQL 风险** | 赋予前端任意组合字段和操作符的能力后，一次误操作（如大表上多个 `LIKE` + `OR` + 深分页）可能打高数据库 CPU。 | 生产环境**强烈建议同时开启** `strict-field-whitelist: true` 与 `strict-field-operators: true`，在 `axuu_form_field_config` 中仅为带索引或小数据量字段开放 `LIKE` / `BETWEEN`，并配置合理的 `max-in-values` 与 SQL 超时时间。 |
| **6. 异常响应格式** | 组件默认注册了 `FeatureSearchExceptionHandler`（`@RestControllerAdvice`），拦截 `InvalidFeatureSearchException` 并返回 `HTTP 400` + `{"error":"INVALID_FEATURE_SEARCH","message":"..."}`。 | 若宿主项目有统一响应包装（如 `{"code":400,"msg":"...","data":null}`），请自定义一个 `@Bean FeatureSearchExceptionHandler`（`@ConditionalOnMissingBean` 会自动退让）或在宿主全局异常处理器中捕获 `InvalidFeatureSearchException`。 |
| **7. 元数据表与默认暴露接口** | `metadata-api-enabled` 默认开启，会自动暴露 `/axuu/featuresearch/**` 增删改查接口。 | **务必将 `/axuu/featuresearch/**` 纳入宿主的登录鉴权与管理员权限控制**（防止未授权篡改白名单字段），或设为 `metadata-api-enabled: false` 由宿主自行封装带权限注解的 Controller。 |

### 5. 适用场景速查

- **非常适合**：B 端/中后台管理系统（ERP、CRM、OA、运营平台、工单/订单/合同台账）的列表页，单表数据量在万级 ~ 百万级、字段经常变动、用户需要灵活组合筛选并保存常用筛选方案。
- **不适合**：C 端超高并发公开查询、千万~亿级海量数据的任意维度即席分析、全文模糊检索、强依赖复杂 `GROUP BY` 聚合报表的高级筛选（这些场景应使用 Elasticsearch / Doris / 宽表预计算）。

---

## 核心特性

1. **多 Content-Type 安全请求体缓存与零开销短路**
   - `application/json` / `application/*+json` / `text/plain`：通过 `RepeatableReadHttpServletRequestWrapper` 在 `maxCacheBytes`（默认 1MB）上限内缓存字节数组，拦截器与 Controller 可无限次重复读取；若流式报文超限则通过拼接流无损透传，既不 OOM 也不截断。
   - **JSON 快速子串短路 + 可选 Header 门控**：不含 `"featureSearch"` 的普通 JSON 写请求直接跳过反序列化；高并发写接口还可开启 `require-trigger-header: true`（默认监听 `X-Feature-Search` 请求头），实现无关写请求零拷贝。
   - `application/x-www-form-urlencoded`：不提前消费 InputStream，保留容器原生参数解析，拦截器从 `getParameter("featureSearch")` 提取。
   - `multipart/form-data`：绝不把上传的二进制文件读入堆内存，直接放行由 `DispatcherServlet` 解析后通过文本参数提取 `featureSearch`，文件流完整留给业务 Controller。
   - `GET / HEAD / OPTIONS` 与 `application/octet-stream` 等二进制流：直接透传不缓存（GET 支持从 Query 参数读取 `featureSearch`）。
2. **无限递归 JSON 条件树与全参数化防 SQL 注入**
   - `FeatureSearchSqlBuilder` 严格校验标识符（正则 + 可选表单字段白名单）、操作符白名单（支持基于 `axuu_form_field_config.operators` 的服务端强校验）、连接符白名单（`AND` / `OR`），内置最大嵌套深度（默认 16）、最大条件数（默认 100）与单 `IN` 元素上限（默认 500）防护。
   - 所有条件值全部绑定为 MyBatis `BoundSql` 预编译占位符 `?` + `additionalParameters`，彻底杜绝 SQL 注入；同时保留原始 SQL 的 `ParameterMapping` 与 `<foreach>` 参数。
   - 自动忽略空分组与空值条件，绝不生成 `WHERE ()` 或悬空连接符；非法载荷统一抛出 `InvalidFeatureSearchException`（HTTP 400）。
3. **元数据本地缓存 + PageHelper 与 MyBatis 缓存深度兼容**
   - `DatabaseFieldMappingResolver` 内置带 TTL（默认 60s）的本地缓存，将每次列表搜索原本额外的 2 次元数据 DB 查询降至 0 次；通过元数据管理 API 增删改表单或字段时自动失效缓存。
   - 自动装配通过 `ContextRefreshedEvent` 确保 `FeatureSearchMyBatisQueryInterceptor` 始终位于 `PageInterceptor` 最外层，使 `COUNT` 总数与 `LIMIT` 分页结果均应用过滤条件。
   - 查询元数据白名单时自动保护当前线程上的 `PageHelper` 上下文，避免元数据 SQL 抢占业务分页指令。
   - 在 SQL 与动态参数改写完成后重新计算 `CacheKey`，彻底杜绝一级/二级缓存碰撞。
4. **四张元数据配置表与开箱即用 REST API（纯逻辑关联，不建物理外键）**
   - `axuu_form_config`（表单配置表）：维护前端哪些表单/列表启用高级搜索。
   - `axuu_form_field_config`（表单字段配置表）：维护字段展示编码、数据库列名、数据类型、允许操作符与排序，同时作为后端映射与白名单依据。
   - `axuu_form_field_option`（字段值选项映射表）：维护枚举/字典类字段的「实际值 `option_value` → 展示汉字 `option_label`」映射（通过 `field_id` 逻辑关联字段表，不建物理外键）。`GET /forms/{code}/schema` 会自动将 `options` 聚合到对应字段上；后端 SQL 编译器同时支持将入参中的中文标签自动翻译为数据库值（直接传编码依然原样兼容）。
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
    max-in-values: 500                 # 单个 IN / NOT IN / 多值 LIKE 最大元素个数
    strict-field-whitelist: false      # 开启后强制校验字段必须在 axuu_form_field_config 中已启用
    strict-field-operators: false      # 开启后在服务端强校验操作符必须在字段配置的 operators 范围内
    require-trigger-header: false      # 开启后仅携带触发 Header 才缓存 JSON 请求体，无关写接口零拷贝
    trigger-header-name: X-Feature-Search
    metadata-cache-ttl-seconds: 60     # 表单元数据本地缓存有效期（秒，<=0 关闭缓存）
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
