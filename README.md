# ferry

Java 后端能力集合仓库（Gradle 多模块，Groovy DSL）。当前包含一个**文件传输 Spring Boot Starter**、
一个把它跑起来的**示例宿主应用**、一个**数据库高级搜索**模块，以及配套的前端控制台。

所有 Java 模块都是 `cn.axuu` 组下的独立构件，可以被仓库外的项目单独引用。

---

## 模块一览

| 目录 | Gradle 模块 | Maven 坐标 | 类型 | 说明 | 文档 |
| --- | --- | --- | --- | --- | --- |
| `axuu-file` | `:axuu-file` | `cn.axuu:axuu-file` | 库 / starter | 大文件分片下载、断点续传、秒传、分片上传 | [README](axuu-file/README.md) |
| `axuu-example` | `:axuu-example` | `cn.axuu:axuu-example` | 可执行应用 | 示例宿主：引 starter 后对外提供 REST 接口 | [README](axuu-example/README.md) |
| `axuu-datasearch` | `:axuu-datasearch` | `cn.axuu:axuu-datasearch` | 可执行应用 | 基于 MyBatis 拦截器的高级搜索 | [README](axuu-datasearch/README.md) |
| `axuu-example-web` | —（非 Gradle 模块） | — | 前端 | Vue 3 控制台，对着 `axuu-example` 的接口 | [README](axuu-example-web/README.md) |

依赖关系是单向的：

```
axuu-example-web  ──HTTP──▶  axuu-example  ──project()──▶  axuu-file
axuu-datasearch   （独立，目前不被上面任何一个依赖）
```

`axuu-example` 用 `project(':axuu-file')` 而不是 Maven 坐标引兄弟模块——宿主永远跟着当前源码走，
不会出现"改了 starter 忘了重发、宿主还在用旧 jar"这种最难查的问题。

## 技术栈

| | 版本 | 说明 |
| --- | --- | --- |
| JDK | 17 | `options.release = 17` 强制锁定，防止高版本 JDK 链到不该用的 API |
| Gradle | 9.8.0（wrapper） | 见 `gradle/wrapper/gradle-wrapper.properties` |
| Spring Boot | 4.0.10 | 由版本目录统一管理 |
| Spring Framework | 7.x | 随 Boot 4 |
| Vue / Pinia / Vite | 3.5 / 4 / 8 | 前端在 `axuu-example-web` |

⚠️ **Spring Boot 4 的 Gradle 插件要求 Gradle ≥ 8.14**，旧 wrapper 会在配置阶段直接失败并报
`Spring Boot plugin requires Gradle 8.x (8.14 or later) or 9.x`。这就是本仓库 wrapper 升到 9.8.0 的原因。

---

## 快速开始

### 构建全部

```bash
gradlew.bat build                # 编译 + 测试 + 打包三个模块
gradlew.bat verifyAll            # 加上 axuu-file 的 75 项端到端验证
gradlew.bat clean build verifyAll
```

### 跑后端

```bash
gradlew.bat :axuu-example:bootRun
```

默认端口 **9080**（`axuu-example/src/main/resources/application.yml` 里改），文件落在
`axuu-example/ferry-store/`。前端地址栏直接可访问的探测接口：

```
GET http://127.0.0.1:9080/api/file/list
```

### 跑前端

```bash
cd axuu-example-web
npm install
npm run dev
```

前端请求同源 `/api`，由 Vite dev proxy 转发到后端，**开发期不用配 CORS**。
后端不在 9080 就 `FERRY_BACKEND=http://127.0.0.1:9090 npm run dev`，或者在页面右上角直接改接口地址。

### 发布到内网 Nexus

```bash
gradlew.bat publish
```

仓库地址按版本自动分流（`-SNAPSHOT` → snapshots，否则 → releases），
凭据从 Gradle 属性读，写在 `~/.gradle/gradle.properties`：

```properties
wangrmUsername=你的账号
wangrmPassword=你的密码
```

没配会直接给一条明确提示，而不是让你去猜 Nexus 返回的 401。

---

## 版本管理

**全仓库的版本号只在 `gradle/libs.versions.toml` 出现一次。**

```toml
[versions]
springBoot = "4.0.10"
mybatisStarter = "4.1.0"
...
```

模块里一律写 `libs.xxx`，不写字面版本：

```groovy
implementation platform(libs.spring.boot.bom)
implementation libs.spring.boot.starter.web
```

两个刻意的选择：

1. **用 Gradle 原生 `platform()` 导入 BOM，不引 `io.spring.dependency-management` 插件。**
   那个插件会在 configuration 解析完成之后回改依赖属性，Gradle 8 报 deprecation、Gradle 9 直接报错。
2. **库模块（`axuu-file`）不导入 BOM，而是写死具体版本。**
   库一旦把 BOM 带进 `api`/`implementation`，发布出的 POM 里会多一段 `dependencyManagement`，
   反过来干扰调用方的版本解析。统一版本是应用的事，库只报告自己要什么。

---

## 命名约定（以及一处尚未统一的地方）

当前规则：**目录名 = Gradle 模块名 = Maven artifactId**，全部 `axuu-*`。

```
axuu-file  →  :axuu-file  →  cn.axuu:axuu-file
```

Java 包名不带模块前缀，直接用能力名：

```
cn.axuu.file        （axuu-file 模块）
cn.axuu.example     （axuu-example 模块）
cn.axuu.datasearch  （axuu-datasearch 模块）
```

**还没统一的**：类名与配置前缀仍是历史名 `Ferry` / `axuu.ferry.*`——

| 项目 | 现值 | 若跟模块名走 |
| --- | --- | --- |
| 主要类名 | `FerryClient`、`FerryProperties`、`FerryAutoConfiguration` | `FileClient`、`FileProperties`… |
| 配置前缀 | `axuu.ferry.*` | `axuu.file.*` |
| 默认存储目录 | `./ferry-store` | `./file-store` |

这是**已知且刻意保留**的状态，不是遗漏：配置前缀是对外契约，改它会波及调用方的 yml 和三份文档的示例，
要挑一个还没人依赖它的时机做。

另外**入口类命名目前是混用的**，值得顺手收一下：

| 模块 | main 类 | 测试类 |
| --- | --- | --- |
| `axuu-example` | `AxuuExampleApplication` | `KosinExampleApplicationTests` ← 前缀不一致 |
| `axuu-datasearch` | `AxuuDataSearchApplication` | `AxuuDatabaseSearchApplicationTests` ← 少/多一个 "base" |

测试类不会被外部引用，改名零风险，建议统一成 `AxuuExampleApplicationTests`、`AxuuDataSearchApplicationTests`。
`application.yml` 无关，但要确认 Gradle 里没有写死 main class 的地方。

---

## 跨模块的坑

这些都不是单个模块内部的事，踩过一次就要写在这里：

**① `include` 的名字必须能在磁盘上找到同名目录。**
Gradle 找不到对应目录时**不报错**，只是该项目没有 `build.gradle`、没有任务——被静默构建成一个空壳，
构建照样"成功"但什么都没编。要么目录名和模块名一致，要么显式写 `project(":x").projectDir = file("y")`。

**② Spring Boot 4 不再传递 Jackson 2。**
Boot 4 默认改用 Jackson 3（`tools.jackson`）。凡是用 `com.fasterxml.jackson.databind.ObjectMapper`
的模块都必须自己声明 `libs.jackson.databind`，否则是"程序包不存在"。

**③ Spring Framework 7 删掉了 `spring-jcl` 构件，也删了 `ContentCachingRequestWrapper` 的单参构造器。**
凡是手抄一份依赖清单的地方都会烂掉。`axuu-file` 的验证配置因此改成继承 `compileClasspath`，
不再维护手工清单。

**④ `spring.servlet.multipart.max-file-size` 默认只有 1MB。**
分片上传会在这之前被容器拒掉，报 **500** 且看不出跟大小有关。见 `axuu-example/README.md`。

**⑤ 单文件容量上限由服务端两个配置相乘决定，客户端改不了。**
`IngestService#init` 取 `Math.min(chunkSize, defaultChunkSize)`，所以
`上限 ≈ default-chunk-size × max-chunk-count`。那句"请增大 chunkSize"的报错对客户端是误导。

**⑥ PowerShell 变量名大小写不敏感。**
写脚本时 `$r` 和 `$R` 是同一个变量，在同一个脚本里复用会静默覆盖，导致后面的路径全部错位。

---

## 验证

| 命令 | 覆盖 |
| --- | --- |
| `gradlew.bat verifyAll` | `axuu-file` 的 40 项核心 + 35 项 Web 装配 = 75 项端到端 |
| `gradlew.bat :axuu-example:test` | 宿主应用能否真的把 starter 的三个核心 bean 注入进来 |
| `gradlew.bat :axuu-datasearch:test -PdbTests` | 连真库跑 `contextLoads`（默认跳过，见该模块 README） |

验证脚本不是单元测试的替代品，而是**真 HTTP + 真磁盘 + 真嵌入式 Tomcat** 的冒烟：
断点续传这种东西，mock 出来的绿灯毫无意义——必须把进程真杀掉重启再测。
细节见 [axuu-file/README.md](axuu-file/README.md)。

---

## 目录结构

```
ferry/
├── settings.gradle            模块清单（名字必须与目录同名）
├── build.gradle               公共约定 + verifyAll 聚合任务 + Nexus 发布仓库
├── gradle.properties          JVM 参数、并行、构建缓存
├── gradle/
│   ├── libs.versions.toml     全仓库唯一的版本来源
│   └── wrapper/               Gradle 9.8.0
├── axuu-file/                 starter（库，不产 bootJar）
├── axuu-example/              宿主应用（产 bootJar）
├── axuu-datasearch/           高级搜索应用（产 bootJar）
└── axuu-example-web/          Vue 3 控制台（独立 npm 工程，不在 Gradle 里）
```

`axuu-file` 和 `axuu-datasearch` 目录里另有一份 wrapper，是为了能"在子目录里只构建该模块"：

```bash
cd axuu-file
gradlew.bat build        # 只跑 :axuu-file 的任务，不会牵连其他模块
```

---

## 相关文档

- [axuu-file/README.md](axuu-file/README.md) — 分片/秒传/续传的接口、配置、设计思路、后端面试问答
- [axuu-example/README.md](axuu-example/README.md) — 宿主应用怎么起、两个必踩的配置坑
- [axuu-datasearch/README.md](axuu-datasearch/README.md) — MyBatis 拦截器改写查询的机制
- [axuu-example-web/README.md](axuu-example-web/README.md) — 前端设计思路、状态机、面试问答
