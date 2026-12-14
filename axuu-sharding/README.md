# axuu-sharding

基于 **Apache ShardingSphere-JDBC 5.4.0 + 原生 MyBatis** 的双数据源隔离分库分表组件库。

- **不强依赖 Spring Boot**：核心路由算法与 `AxuuShardingFactory` 支持纯 Java / 普通 Spring 直接调用；
- **开箱即用的 Spring Boot 自动装配**：通过 `compileOnly` 提供可选自动装配，同时兼容 **Spring Boot 3.x** 与 **Spring Boot 4.x**，且内置 SnakeYAML 2.x 兼容补丁（无需降级宿主 SnakeYAML）；
- **主库零侵入**：所有 Bean 使用 `axuuSharding*` 独立命名且不标 `@Primary`，可与宿主主库的 JPA、MyBatis-Plus 和平共存。

## 1. 引入依赖

```groovy
repositories {
    mavenLocal()
    mavenCentral()
}

dependencies {
    implementation 'cn.axuu:axuu-sharding:0.0.1-SNAPSHOT'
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

## 2. Spring Boot 声明式配置示例（2 库 × 10 表 `statements_00` ~ `statements_09`）

```properties
axuu.sharding.enabled=true
axuu.sharding.sql-show=false
axuu.sharding.datasources.ds_0.jdbc-url=jdbc:postgresql://127.0.0.1:5432/sentence_shard_0
axuu.sharding.datasources.ds_0.username=postgres
axuu.sharding.datasources.ds_0.password=${SHARD_DB0_PASSWORD}
axuu.sharding.datasources.ds_0.driver-class-name=org.postgresql.Driver
axuu.sharding.datasources.ds_1.jdbc-url=jdbc:postgresql://127.0.0.1:5432/sentence_shard_1
axuu.sharding.datasources.ds_1.username=postgres
axuu.sharding.datasources.ds_1.password=${SHARD_DB1_PASSWORD}
axuu.sharding.datasources.ds_1.driver-class-name=org.postgresql.Driver
axuu.sharding.mybatis.mapper-locations[0]=classpath*:sharding-mapper/*.xml
axuu.sharding.tables.statements.sharding-column=course_id
axuu.sharding.tables.statements.db-prefix=ds_
axuu.sharding.tables.statements.db-count=2
axuu.sharding.tables.statements.table-prefix=statements_
axuu.sharding.tables.statements.tables-per-db=10
axuu.sharding.tables.statements.table-index-width=2
```

## 3. 注解与编程式用法

```java
// 1. 绑定原生 MyBatis Mapper 到 ShardingSphere 隔离数据源（与主库 JPA / MyBatis-Plus 隔离）
@Configuration
@EnableShardingMyBatis(basePackageClasses = StatementMapper.class)
public class StatementShardingConfig {
}

// 2. 纯 Java 零 Spring Boot 编程式构造分片数据源
DataSource shardingDs = AxuuShardingFactory.createShardingDataSource(properties);

// 3. 计算任意分片键落点（与 ShardingSphere SPI 完全一致）
ShardTarget target = shardingRouter.route("statements", courseId); // 例如 ds_1.statements_04

// 4. 无分片键场景：单分片直连或逐表遍历（避免 20 表全量广播 OOM）
shardingPhysicalTemplate.forEachShard("statements", (jdbc, shard) -> {
    Long cnt = jdbc.queryForObject("SELECT COUNT(*) FROM " + shard.tableName(), Long.class);
});

// 5. HINT 策略表声明式强制路由（自动创建与回收 HintManager）
@ShardingHint(table = "hint_items", slot = "#slot")
public List<String> listInSlot(int slot) { ... }
```
