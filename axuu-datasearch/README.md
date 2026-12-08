# kosin-datasearch

基于 MyBatis 拦截器的「高级搜索」：查询方法上标一个注解，框架就把前端传来的结构化筛选条件（字段、操作符、值）翻译成 SQL 片段并改写原始查询，业务层不必为每个列表页手写 where 拼接。

## 构建

本模块属于 Gradle（Groovy DSL）多模块仓库 `axuu`，命令统一在仓库根目录执行：

```bash
gradlew.bat :kosin-datasearch:build            # 编译 + 测试 + 打包
gradlew.bat :kosin-datasearch:bootRun          # 本地启动
gradlew.bat :kosin-datasearch:test -PdbTests   # 连真库跑 contextLoads
```

产物：

| 文件 | 说明 |
| --- | --- |
| `kosin-datasearch-<ver>.jar` | 可执行 bootJar，`java -jar` 直接跑 |
| `kosin-datasearch-<ver>-plain.jar` | 普通 jar，供其他工程依赖 |
| `-sources.jar` / `-javadoc.jar` | 源码与文档附件，随发布上传 |

## 工作原理

`@RequireComplex`（`position` 指定条件在参数中的位置）标注在需要高级搜索的 Controller 方法上，链路如下：

```text
preHandle   FeatureSearchHandlerInterceptor      读取请求体，multipart 走 CachedMultipartHttpServletRequest
              |
              v
            FeatureSearchThreadLocal             ThreadLocal<String> 暂存原始条件 JSON，同线程内传递
              |
              v  拦截 MyBatis Executor.query
            FeatureSearchMyBatisQueryInterceptor 取出条件，解析为 SQL 片段并改写原始语句
              |
              v  afterCompletion
            FeatureSearchHandlerInterceptor      clearData()，防止线程池复用把条件串到下一个请求
```

注册位置：

- `config/WebConfig` 注册 `FeatureSearchHandlerInterceptor`
- `config/MybatisConfig` 在 `@PostConstruct` 中把 `PageInterceptor` 与查询改写拦截器加到容器里的**每一个** `SqlSessionFactory`（多数据源下漏加会导致只有主库生效）
- `config/FilterConfig` 与 `filter/RequestCachingFilter` 提供可重复读取的请求体

## 接口

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/featureSearch/search` | 高级搜索入口，见 `controller/FeatureSearchController` |

## 测试说明

`AxuuDatabaseSearchApplicationTests` 是 `@SpringBootTest contextLoads`，但 `MybatisConfig` 强依赖 `List<SqlSessionFactory>`，而 `application.yml` 没有配 `spring.datasource`——**没有真库时应用上下文必然起不来**。这不是迁移引入的（原先 `mvn test` 同样失败），所以 `build.gradle` 默认把它排除，并允许排除后本模块没有可跑用例：

```bash
gradlew.bat :kosin-datasearch:test -PdbTests   # 配好数据源后连真库回归
```

## 依赖版本说明

有三个依赖必须升级，原因与构建系统无关，而是它们本身和 Spring Boot 3 不兼容：

| 依赖 | 原版本 | 现版本 | 原因 |
| --- | --- | --- | --- |
| `mybatis-spring-boot-starter` | 2.1.0 | 3.0.3 | 2.1.0 属于 Boot 2 / `javax` 世代，而本模块源码已经 `import jakarta.*`；Boot 3 又取消了 `spring.factories` 自动装配入口，旧 starter 在 Boot 3 下根本不会被加载 |
| `pagehelper-spring-boot-starter` | 1.4.6 | 2.1.0 | 同理，1.x 依赖旧版 mybatis-spring |
| `mysql:mysql-connector-java` | 8.0.18 | `com.mysql:mysql-connector-j` 8.2.0 | 旧坐标已废弃 |

依赖全部显式写版本，没有引入 `io.spring.dependency-management`：原根 POM 本就没有 `dependencyManagement`，钉死版本才能忠实还原 Maven 的解析树，不会被 BOM 悄悄改动 Spring 与 Jackson 的版本；并且该插件会在 configuration 解析完成后回改依赖属性，Gradle 8 对此报 deprecation、Gradle 9 直接报错。

## 迁移附带的修正

原 `pom.xml` 把本模块的 parent 写成 `cn.axuu.kosin:axuu-parent`，而仓库根 POM 的坐标是 `cn.axuu:axuu-parent`，本地仓库也不存在前者的构件——也就是说迁移前这个模块的 Maven 构建解析不到父 POM（`Non-resolvable parent POM`）。切到 Gradle 后公共约定由根 `build.gradle` 的 `subprojects` 块承担，该问题一并消除。
