# kosin-example（磁盘目录 axuu-example）

`kosin-ferry` 是一个 starter（库），它自己不运行 —— 这个模块就是把它带起来的**宿主 Spring Boot 应用**，
专门给 `axuu-ferry-web` 前端控制台提供 `/api/file/**` 与 `/api/download/**`。

它不含任何业务代码：所有接口都来自 starter 的自动装配。所以这个工程本身就是一个证明——
**加依赖 + 写配置即可，不用写一行胶水**。

## 启动

```bash
# 仓库根目录
gradlew.bat :kosin-example:bootRun
```

在 IDEA 里直接跑 `KosinExampleApplication` 的 main 方法也一样。默认端口 **9080**。

## 依赖怎么引

```groovy
dependencies {
    implementation platform(libs.spring.boot.bom)   // 版本统一由 gradle/libs.versions.toml 决定
    implementation project(':kosin-ferry')          // 引兄弟模块，不引本地仓库坐标
    implementation libs.spring.boot.starter.web     // starter 里的 web 是 compileOnly，宿主必须自带
}
```

用 `project(':kosin-ferry')` 而不是 `cn.axuu:kosin-ferry:0.0.1-SNAPSHOT`，是为了让宿主永远跟着当前源码走，
避免"改了 starter 忘了重发、宿主还在用旧 jar"。对外部工程则照常引坐标即可。

## 两个必须知道的配置坑

### 1. `axuu.ferry.*` 里的 size 字段是**裸字节数**，不是 DataSize

```yaml
axuu:
  ferry:
    ingest:
      default-chunk-size: 8388608        # 对：8MB 的字节数
    download:
      buffer-size: 65536                 # 对：64KB 的字节数
      min-size-for-multi-thread: 4194304 # 对：4MB
```

写成 `8MB` / `64KB` 会在启动时直接抛：

```
BindException: Failed to bind properties under 'axuu.ferry.download.buffer-size' to int
```

因为 `FerryProperties` 里这些字段声明的是 `Long` / `Integer`，不是 Spring 的 `DataSize`。
**这和 `spring.servlet.multipart.max-file-size: 64MB` 正好相反**——那个类才是 `DataSize`，可以带单位。
同一个文件里两种风格并存，是这类配置最容易踩的地方。

### 2. `multipart max-file-size` 必须 ≥ 单个分片大小

Spring Boot 默认只有 **1MB**。分片超过它，第一个分片就被容器拒掉，而且报的是 **500**
（`SizeLimitExceededException` 发生在进 Controller 之前），从响应里完全看不出跟大小有关。

本模块设为 64MB，覆盖 8MB 的分片还留了 8 倍余量。

但要清楚**单文件容量上限其实不由 multipart 决定**，而是服务端两个配置相乘：

```
单文件最大 ≈ axuu.ferry.ingest.default-chunk-size × max-chunk-count
```

因为 `IngestService#init` 会取 `Math.min(chunkSize, defaultChunkSize)` —— **客户端只能要求更小分片，
不能放大**。本模块配的是 8MB × 10000 = 约 80GB，这才是真实天花板；把 multipart 再调大也不会让上限变化，
超限时该改的是 `default-chunk-size`。
所以单片最大约等于 `文件大小 / 10000`；64MB 意味着 640GB 以内的文件都能传。
再大就该改分片策略，而不是无脑加大这个值——分片越大，失败重试的代价越高。

## 已实测通过的链路

```
POST /api/file/upload/single   -> digest 与客户端本地独立计算的 MD5 逐字符一致
GET  /api/file/check?digest=   -> 命中已入库文件
POST /api/file/upload/init     -> 同 digest 换文件名：instant=true、percent=100、零字节传输（秒传）
POST /api/file/upload/{id}/chunk -> missingChunks 精确递减 [0,1,2] -> [1,2] -> [2] -> []
POST /api/file/upload/{id}/complete -> 服务端复核整文件摘要后入库，字节数一致
POST /api/download/start（本机路径）-> 自动路由到本地任务，completed 后取回文件 MD5 与原片一致
```

## 以后挂别的 starter

`settings.gradle` 里已经确立了"目录 `axuu-*` / 模块 `kosin-*`"的解耦写法，照抄一对即可：

```groovy
include "kosin-example"
project(":kosin-example").projectDir = file("axuu-example")
```

要引入 `kosin-datasearch`，注意它是**一个自带 `@SpringBootApplication` 的完整应用**，
不是库。把它作为依赖塞进宿主之前，得先解决两件事：它的 `MybatisConfig` 强依赖
`List<SqlSessionFactory>`（也就是必须有真实数据源配置），以及它的自动装配类会和本宿主的
组件扫描范围冲突。所以目前 `build.gradle` 里没有引它——**这是有意的，不是漏了**。
真要复用它的搜索能力，正确做法是先把那部分代码抽成独立的库模块（比如 `kosin-datasearch-core`），
再由宿主同时引两个 starter。
