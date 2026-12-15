# axuu-sharding

基于 **Apache ShardingSphere-JDBC 5.4.0 + 原生 MyBatis** 的双数据源隔离分库分表组件库。

- **不强依赖 Spring Boot**：核心路由算法、`AxuuShardingFactory`、`GrayRoutingManager`、`AxuuRoutingDataSource`、`DatabaseDialect` 均支持纯 Java / 普通 Spring 直接调用；
- **开箱即用的 Spring Boot 自动装配**：通过 `compileOnly` 提供可选自动装配，同时兼容 **Spring Boot 3.x** 与 **Spring Boot 4.x**，且内置 SnakeYAML 2.x 兼容补丁（无需降级宿主 SnakeYAML）；
- **主库零侵入**：所有 Bean 使用 `axuuSharding*` 独立命名且不标 `@Primary`，可与宿主主库的 MyBatis-Plus / JPA 和平共存；
- **细粒度灰度切流与热回滚**：支持**表级独立配置、读写分离、SELECT / INSERT / UPDATE / DELETE 四类 SQL 独立路由、黑白名单、确定性百分比放量、双向双写与运行时零重启一键回滚**；
- **主流多数据库兼容**：内置 **9 种数据库方言** 自动识别（MySQL、MariaDB、PostgreSQL、SQL Server、Oracle、达梦 DM、人大金仓 Kingbase、openGauss、H2）。

---

## 1. 引入依赖

```groovy
repositories {
    mavenLocal()
    mavenCentral()
}

dependencies {
    implementation 'cn.axuu:axuu-sharding:0.0.1-SNAPSHOT'
    // 按实际使用的数据库引入对应 JDBC 驱动（本组件不绑死特定数据库驱动）
    runtimeOnly 'org.postgresql:postgresql'            // PostgreSQL
    // runtimeOnly 'com.mysql:mysql-connector-j'       // MySQL
    // runtimeOnly 'com.microsoft.sqlserver:mssql-jdbc'// SQL Server
    // runtimeOnly 'com.oracle.database.jdbc:ojdbc11'  // Oracle
}
```

> 若宿主项目为 **Spring Boot 4.x** 且使用了 `io.spring.dependency-management` 插件，请在 `build.gradle` 中锁定 `com.sun.xml.bind` 为 `2.3.0`（与 Boot 4 的 `org.glassfish.jaxb:4.x` 坐标与包名完全隔离，零冲突）：
> ```groovy
> configurations.configureEach {
>     resolutionStrategy.eachDependency { details ->
>         if (details.requested.group == 'com.sun.xml.bind'
>                 && (details.requested.name == 'jaxb-impl' || details.requested.name == 'jaxb-core')) {
>             details.useVersion '2.3.0'
>         }
>     }
> }
> ```

---

## 2. 多数据库兼容说明（9 种数据库方言）

组件内置 `cn.axuu.sharding.dialect.DatabaseDialect`，默认根据物理数据源的 `jdbc-url` 自动识别数据库类型并自动推导默认驱动类（省略 `driver-class-name` 也能正常工作），也支持通过 `axuu.sharding.database-type` 显式指定：

| 数据库 | `database-type` 枚举/别名 | 默认驱动类 | 标识符转义 | 分页语法 |
| ---- | ---- | ---- | ---- | ---- |
| **MySQL** | `MYSQL` | `com.mysql.cj.jdbc.Driver` | `` `col` `` | `LIMIT ? OFFSET ?` |
| **MariaDB** | `MARIADB` | `org.mariadb.jdbc.Driver` | `` `col` `` | `LIMIT ? OFFSET ?` |
| **PostgreSQL** | `POSTGRESQL` / `PGSQL` / `PG` | `org.postgresql.Driver` | `"col"` | `LIMIT ? OFFSET ?` |
| **SQL Server** | `SQLSERVER` / `MSSQL` | `com.microsoft.sqlserver.jdbc.SQLServerDriver` | `[col]` | `OFFSET ? ROWS FETCH NEXT ? ROWS ONLY` |
| **Oracle** | `ORACLE` | `oracle.jdbc.OracleDriver` | `"col"` | `OFFSET ? ROWS FETCH NEXT ? ROWS ONLY` |
| **达梦（DM）** | `DM` / `DAMENG` | `dm.jdbc.driver.DmDriver` | `"col"` | `LIMIT ? OFFSET ?` |
| **人大金仓（Kingbase）** | `KINGBASE` / `KINGBASE8` | `com.kingbase8.Driver` | `"col"` | `LIMIT ? OFFSET ?` |
| **openGauss** | `OPENGAUSS` | `org.opengauss.Driver` | `"col"` | `LIMIT ? OFFSET ?` |
| **H2** | `H2` | `org.h2.Driver` | `"col"` | `LIMIT ? OFFSET ?` |

同时：
- 连接池内置 `UnsupportedFeatureNoEvictOverride`（`SQLExceptionOverride`），防止 PostgreSQL / SQL Server / Oracle 等驱动在 ShardingSphere 初始化 `CachedDatabaseMetaData.getRowIdLifetime()` 抛出 `SQLFeatureNotSupportedException (SQLSTATE 0A000)` 时被 HikariCP 误判为断连；
- `ShardingPhysicalTemplate` 暴露 `getDialect()`、`quote(identifier)` 与 `appendPagination(sql, offset, limit)`，便于编写跨数据库兼容的物理分片直连查询。

---

## 3. 细粒度灰度路由、读写分离与热回滚

仅靠 `axuu.sharding.enabled=true/false` 无法满足线上灰度放量与止血回滚需求。本组件在分片 `SqlSessionFactory` 上内置了 **双轨路由数据源（`AxuuRoutingDataSource`）+ MyBatis 灰度拦截器（`AxuuGrayRoutingInterceptor`）+ 运行时规则管理器（`GrayRoutingManager`）**。

### 3.1 路由优先级与能力

1. **老库自动复用**：默认 `axuu.sharding.gray.use-primary-as-legacy=true`，自动复用宿主主库 `DataSource` 作为老库单表目标；也可通过 `axuu.sharding.legacy-datasource.*` 指定独立老库。
2. **表级独立配置**：每张逻辑表（`axuu.sharding.gray.tables.<logicTable>.*`）互不影响，可单独放量、双写或回滚。
3. **读写 / 四类 SQL 独立控制**（`OperationRoute`）：
   - `read-route` / `write-route`：读、写默认策略；
   - `select-route` / `insert-route` / `update-route` / `delete-route`：按具体 SQL 类型精细覆盖！
   - 可选枚举值：
     - `LEGACY`：强制走老库（例如灰度异常时，**仅将 `insert-route=LEGACY`** 即可瞬间停止新表写入任何新数据，全部回切老库）；
     - `SHARDING`：强制走新分片库；
     - `GRAY`：按黑白名单 + 确定性百分比放量决策；
     - `DUAL_LEGACY_PRIMARY`：双写——老库为主（失败抛异常），新分片库为辅（默认 `dual-write-fail-fast=false`，辅库异常仅打 ERROR 日志与计数，不阻断业务）；
     - `DUAL_SHARDING_PRIMARY`：双写——新分片库为主，老库为辅（保留随时无损切回老库的能力）。
4. **黑白名单与确定性百分比（`OperationRoute.GRAY` 时生效）**：
   - 优先级：**线程上下文强制目标（`ShardingGrayContext.forceTarget`） > 黑名单（强制老库） > 白名单（强制新分片库） > 百分比放量（`Murmur3(key + ":" + table) % 100 < grayPercent`）**；
   - 灰度键默认自动从 MyBatis 参数中提取当前表的 `sharding-column`（支持 `@Param` Map、POJO 的 `snake_case` / `camelCase` 属性与单参数），也可通过 `ShardingGrayContext.withRouteKey(tenantOrUserId)` 显式指定租户/用户白名单键。

### 3.2 推荐灰度演进路线

| 阶段 | 配置 | 说明 |
| ---- | ---- | ---- |
| 1. 准备与双写 | `read-route=LEGACY`, `write-route=DUAL_LEGACY_PRIMARY` | 读老库、写双写（老库为主），同步追平历史存量数据并核对一致性 |
| 2. 白名单验证 | `read-route=GRAY`, `write-route=DUAL_LEGACY_PRIMARY`, `gray-percent=0`, `whitelist=[test_course_1]` | 仅白名单测试流量读新库，写入仍以老库为主保底 |
| 3. 百分比放量 | `read-route=GRAY`, `write-route=DUAL_SHARDING_PRIMARY`, `gray-percent=20` → `50` → `100` | 逐步放量；写以新库为主同时双写老库，发现异常随时无损切回 |
| 4. 紧急止血 | 运行时调用 `grayRoutingManager.setOperationRoute("statements", "INSERT", OperationRoute.LEGACY)` 或 `rollbackToLegacy("statements")` | **无需重启**，毫秒级停止新表入库或整表回滚老库 |
| 5. 全量稳定 | `read-route=SHARDING`, `write-route=SHARDING` | 100% 走新分片库，下线老库双写 |

---

## 4. Spring Boot 声明式配置示例（2 库 × 10 表 `statements_00` ~ `statements_09`）

```properties
axuu.sharding.enabled=true
axuu.sharding.sql-show=false
# 可选：留空时自动按 jdbc-url 识别（支持 MYSQL / POSTGRESQL / SQLSERVER / ORACLE / DM / KINGBASE / OPENGAUSS / MARIADB / H2）
# axuu.sharding.database-type=POSTGRESQL

axuu.sharding.datasources.ds_0.jdbc-url=jdbc:postgresql://127.0.0.1:5432/sentencecraft_00
axuu.sharding.datasources.ds_0.username=sentencecraft
axuu.sharding.datasources.ds_0.password=${SHARD_DB0_PASSWORD}
# driver-class-name 可省略，自动按方言推导
axuu.sharding.datasources.ds_1.jdbc-url=jdbc:postgresql://127.0.0.1:5432/sentencecraft_01
axuu.sharding.datasources.ds_1.username=sentencecraft
axuu.sharding.datasources.ds_1.password=${SHARD_DB1_PASSWORD}

axuu.sharding.mybatis.mapper-locations[0]=classpath*:sharding-mapper/*.xml
axuu.sharding.tables.statements.sharding-column=course_id
axuu.sharding.tables.statements.db-prefix=ds_
axuu.sharding.tables.statements.db-count=2
axuu.sharding.tables.statements.table-prefix=statements_
axuu.sharding.tables.statements.tables-per-db=10
axuu.sharding.tables.statements.table-index-width=2

# --- 细粒度灰度配置示例（表级 + 读写/INSERT 独立控制 + 黑白名单）---
axuu.sharding.gray.enabled=true
axuu.sharding.gray.use-primary-as-legacy=true
axuu.sharding.gray.tables.statements.read-route=GRAY
axuu.sharding.gray.tables.statements.write-route=DUAL_LEGACY_PRIMARY
# 紧急止血时可单独覆盖 INSERT：
# axuu.sharding.gray.tables.statements.insert-route=LEGACY
axuu.sharding.gray.tables.statements.gray-percent=10
axuu.sharding.gray.tables.statements.whitelist[0]=course_test_001
axuu.sharding.gray.tables.statements.blacklist[0]=course_legacy_only_999
axuu.sharding.gray.tables.statements.dual-write-fail-fast=false
```

---

## 5. 注解与编程式用法

```java
// 1. 绑定原生 MyBatis Mapper 到隔离双轨数据源（与主库 MyBatis-Plus / JPA 物理隔离）
@Configuration
@EnableShardingMyBatis(basePackageClasses = StatementMapper.class)
public class StatementShardingConfig {
}

// 2. 运行时热切换（无需重启）：例如仅把 statements 的 INSERT 切回老库停止新表入库
grayRoutingManager.setOperationRoute("statements", "INSERT", OperationRoute.LEGACY);
// 或一键整表回滚老库
grayRoutingManager.rollbackToLegacy("statements");
// 动态增删白名单 / 调整放量百分比 / 查看实时命中指标
grayRoutingManager.addWhitelist("statements", List.of("course_vip_01"));
grayRoutingManager.setGrayPercent("statements", 50);
Map<String, Object> snapshot = grayRoutingManager.snapshot();

// 3. 线程级临时指定灰度键或强制目标库（自动清理，防线程池串号）
try (ShardingGrayContext.Scope ignored = ShardingGrayContext.withRouteKey(tenantId)) {
    statementMapper.selectByCourseId(courseId);
}

// 4. 计算任意分片键落点（与 ShardingSphere SPI 完全一致）
ShardTarget target = shardingRouter.route("statements", courseId); // 例如 ds_1.statements_04

// 5. 跨数据库方言的物理分片直连模板（避免无分片键 20 表全量广播 OOM）
shardingPhysicalTemplate.forEachShard("statements", (jdbc, shard) -> {
    String sql = shardingPhysicalTemplate.appendPagination(
            "SELECT id FROM " + shard.tableName() + " ORDER BY id ASC", 0, 20);
    // MySQL/PG 生成 LIMIT 20 OFFSET 0；SQL Server/Oracle 自动生成 OFFSET 0 ROWS FETCH NEXT 20 ROWS ONLY
});

// 6. HINT 策略表声明式强制路由（自动创建与回收 HintManager）
@ShardingHint(table = "hint_items", slot = "#slot")
public List<String> listInSlot(int slot) { ... }
```
