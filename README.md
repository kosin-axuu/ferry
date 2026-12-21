# ferry

Java 后端能力集合仓库（Gradle 多模块，Groovy DSL）。当前包含**文件传输组件（`axuu-file`）**、
**分库分表组件（`axuu-sharding`）**、**数据库高级动态搜索组件（`axuu-featuresearch`）**、
对应的**示例宿主应用（`axuu-file-example` / `axuu-sharding-example` / `axuu-featuresearch-example`）**，
以及配套的前端控制台。

所有 Java 模块都是 `cn.axuu` 组下的独立构件，可以被仓库外的项目单独引用。

> **分支约定**：`main` 分支面向 **JDK 8 + Spring Boot 2.7.18**；`master` 分支继续维护
> **JDK 17 + Spring Boot 4**。两条分支的依赖基线、Servlet 命名空间和自动装配实现不要互相合并。

---

## 模块一览

| 目录 | Gradle 模块 | Maven 坐标 | 类型 | 说明 | 文档 |
| --- | --- | --- | --- | --- | --- |
| `axuu-file` | `:axuu-file` | `cn.axuu:axuu-file` | 库 / starter | 大文件分片下载、断点续传、秒传、分片上传 | [README](axuu-file/README.md) |
| `axuu-file-example` | `:axuu-file-example` | `cn.axuu:axuu-file-example` | 可执行应用 | 示例宿主：引 `axuu-file` 对外提供 REST 接口 | [README](axuu-file-example/README.md) |
| `axuu-sharding` | `:axuu-sharding` | `cn.axuu:axuu-sharding` | 库（可选自动装配） | 基于 ShardingSphere 5.4.0 + 原生 MyBatis 的双数据源隔离分库分表组件 | [README](axuu-sharding/README.md) |
| `axuu-sharding-example` | `:axuu-sharding-example` | `cn.axuu:axuu-sharding-example` | 可执行应用 | 示例宿主：引 `axuu-sharding` 演示 2 库 × 10 表分片与自定义算法 | [README](axuu-sharding-example/README.md) |
| `axuu-featuresearch` | `:axuu-featuresearch` | `cn.axuu:axuu-featuresearch` | 库 / starter | 无限递归 JSON 高级搜索 + 多类型请求体缓存 + MyBatis 参数化改写 + 三表元数据管理 | [README](axuu-featuresearch/README.md) |
| `axuu-featuresearch-example` | `:axuu-featuresearch-example` | `cn.axuu:axuu-featuresearch-example` | 可执行应用 | 示例宿主：引 `axuu-featuresearch` 演示订单列表高级搜索、多类型请求与元数据 CRUD | [README](axuu-featuresearch-example/README.md) |
| `axuu-file-example-web` | —（非 Gradle 模块） | — | 前端 | Vue 3 控制台，对着 `axuu-file-example` 的接口 | [README](axuu-file-example-web/README.md) |

依赖关系是单向的：

```
axuu-file-example-web  ──HTTP──▶  axuu-file-example        ──project()──▶  axuu-file
                                  axuu-sharding-example    ──project()──▶  axuu-sharding
                                  axuu-featuresearch-example  ──project()──▶  axuu-featuresearch
```

`axuu-file-example` 用 `project(':axuu-file')` 而不是 Maven 坐标引兄弟模块——宿主永远跟着当前源码走，
不会出现"改了 starter 忘了重发、宿主还在用旧 jar"这种最难查的问题。

## 技术栈

| | 版本 | 说明 |
| --- | --- | --- |
| JDK | 8（产物字节码 52） | `options.release = 8` 强制锁定，防止链接 JDK 9+ API |
| Gradle | 8.10.2（wrapper） | Boot 2.7 插件与 Gradle 9 不兼容，因此 main 分支固定在 8.10.2 |
| Spring Boot | 2.7.18 | 由版本目录统一管理 |
| Spring Framework | 5.3.x | 随 Boot 2.7 |
| Vue / Pinia / Vite | 3.5 / 4 / 8 | 前端在 `axuu-file-example-web` |

⚠️ 本分支不能再把 wrapper 升回 Gradle 9：Spring Boot 2.7 的 Gradle 插件在 Gradle 9 上会在依赖解析阶段
报 `LenientConfiguration.getFiles()` 相关错误。JDK 17 / Boot 4 的同等实现请切到 `master` 分支。

---

## 快速开始

### 构建全部

```bash
gradlew.bat build                                 # 编译 + 测试 + 打包全部模块
gradlew.bat verifyAll                             # 加上 axuu-file 端到端验证与 axuu-sharding 2库20表离线测试
gradlew.bat publishToMavenLocal                   # 发布 3 个库模块到本地 ~/.m2
gradlew.bat publishAndReleaseToMavenCentral       # 发布正式版到 Maven Central（需在 ~/.gradle/gradle.properties 配置 Central Portal 与 GPG 签名）
```

### 跑后端

```bash
gradlew.bat :axuu-file-example:bootRun
```

默认端口 **9080**（`axuu-file-example/src/main/resources/application.yml` 里改），文件落在
`axuu-file-example/file-store/`。前端地址栏直接可访问的探测接口：

```
GET http://127.0.0.1:9080/api/file/list
```

### 跑前端

```bash
cd axuu-file-example-web
npm install
npm run dev
```

前端请求同源 `/api`，由 Vite dev proxy 转发到后端，**开发期不用配 CORS**。
后端不在 9080 就 `EXAMPLE_BACKEND=http://127.0.0.1:9090 npm run dev`，或者在页面右上角直接改接口地址。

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
springBoot = "2.7.18"
mybatisStarter = "2.3.2"
...
```

模块里一律写 `libs.xxx`，不写字面版本：

```groovy
implementation platform(libs.spring.boot.bom)
implementation libs.spring.boot.starter.web
```

两个刻意的选择：

1. **用 Gradle 原生 `platform()` 导入 BOM，不引 `io.spring.dependency-management` 插件。**
   那个插件会在 configuration 解析完成之后回改依赖属性，与新版 Gradle 的兼容性也不稳定。
2. **库模块（`axuu-file`）不导入 BOM，而是写死具体版本。**
   库一旦把 BOM 带进 `api`/`implementation`，发布出的 POM 里会多一段 `dependencyManagement`，
   反过来干扰调用方的版本解析。统一版本是应用的事，库只报告自己要什么。

---

## 命名约定

整仓库遵循一条规则：**目录名 = Gradle 模块名 = Maven artifactId**，都是 `axuu-*`；
Java 包名去掉模块前缀，直接用能力名。

```
axuu-file  →  :axuu-file  →  cn.axuu:axuu-file  →  包 cn.axuu.file
```

| 层面 | 统一后的取值 |
| --- | --- |
| 模块 / 坐标 | `axuu-file`、`axuu-file-example`、`axuu-sharding`、`axuu-sharding-example`、`axuu-featuresearch` |
| 包名 | `cn.axuu.file`、`cn.axuu.example`、`featuresearch` |
| 主要类名 | `FileClient`、`FileProperties`、`FileAutoConfiguration`、`FileVerify`、`FileWebVerify` |
| 配置前缀 | `axuu.file.*` |
| 默认存储目录 | `./file-store` |
| 入口类 / 测试类 | `AxuuExampleApplication` + `AxuuExampleApplicationTests`；`AxuuFeatureSearchApplication` + `AxuuFeatureSearchApplicationTests` |
| 前端环境变量 | `EXAMPLE_BACKEND`（覆盖 dev proxy 目标） |
| 前端 REST 封装 | `src/api/file.js` |

根项目名仍是 `ferry`（`rootProject.name` 与仓库目录名一致），它是聚合仓库的名字，不参与发布坐标。

注意两件事：

- **配置前缀是对外契约。** 从 `axuu.ferry.*` 换成 `axuu.file.*` 之后，任何还在写旧前缀的
  `application.yml` 都会被 Spring **静默忽略**（不报错，直接退回默认值）。所以升级 starter 时
  必须同步改调用方的配置，这件事没法兼容处理。
- **YAML 的嵌套键和点号写法都要改。** 批量替换时只改 `axuu.ferry` 这种点号形式是不够的，
  `axuu:` 下面缩进的 `ferry:` 键同样要换成 `file:`，否则前缀绑定不上。

---

## 跨模块的坑

这些都不是单个模块内部的事，踩过一次就要写在这里：

**① `include` 的名字必须能在磁盘上找到同名目录。**
Gradle 找不到对应目录时**不报错**，只是该项目没有 `build.gradle`、没有任务——被静默构建成一个空壳，
构建照样"成功"但什么都没编。要么目录名和模块名一致，要么显式写 `project(":x").projectDir = file("y")`。

**② JDK 8 分支禁止使用 Java 9+ 语言特性与 API。**
不要用 `var`、`record`、模式匹配 `instanceof`、switch 箭头表达式、文本块、`List.of`、`Map.of`、
`Stream.toList()`、`String.isBlank()`、`Path.of()`、`HttpClient` 等；根构建的 `options.release = 8`
会在编译期拦截遗漏。

**③ Servlet 命名空间使用 `javax.servlet`。**
Boot 2.7 对应 Servlet 4.0；不能出现 `jakarta.servlet`，否则会在宿主容器启动时出现类加载或 Bean 装配失败。

**④ `spring.servlet.multipart.max-file-size` 默认只有 1MB。**
分片上传会在这之前被容器拒掉，报 **500** 且看不出跟大小有关。见 `axuu-file-example/README.md`。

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
| `gradlew.bat :axuu-file-example:test` | 宿主应用能否真的把 starter 的三个核心 bean 注入进来 |
| `gradlew.bat :axuu-featuresearch:test` | `axuu-featuresearch` 核心单元测试 + H2/MyBatis/PageHelper 离线集成测试 |
| `gradlew.bat :axuu-featuresearch-example:test` | `axuu-featuresearch-example` 全链路 MockMvc 端到端离线测试 |

验证脚本不是单元测试的替代品，而是**真 HTTP + 真磁盘 + 真嵌入式 Tomcat** 的冒烟：
断点续传这种东西，mock 出来的绿灯毫无意义——必须把进程真杀掉重启再测。
细节见 [axuu-file/README.md](axuu-file/README.md)。

---

## 版本升级与 Maven Central 发布指南

本仓库通过 `com.vanniktech.maven.publish` 插件将 3 个库模块（`cn.axuu:axuu-file`、`cn.axuu:axuu-sharding`、`cn.axuu:axuu-featuresearch`）聚合发布到 **Sonatype Central Portal（Maven Central）**。

### 1. 本机前置凭据（仅一次配置，绝不入库）

在当前操作系统的用户目录 `~/.gradle/gradle.properties`（Windows 为 `C:\Users\<用户名>\.gradle\gradle.properties`）中维护以下凭据：

```properties
mavenCentralUsername=<Central Portal User Token 用户名>
mavenCentralPassword=<Central Portal User Token 密码>
signingInMemoryKeyId=<GPG 短 KeyId，8 位>
signingInMemoryKeyPassword=<GPG 私钥口令>
signingInMemoryKey=<ASCII Armor 导出的 GPG 私钥，换行用 \n 转义为单行>
```

> **安全注意**：`~/.gradle/gradle.properties` 仅存在于本机用户目录，严禁拷贝进仓库或提交到 Git；公钥需提前上传至 `hkps://keyserver.ubuntu.com` 与 `hkps://keys.openpgp.org`。

### 2. 升级发版注意事项

- **正式版本不可覆盖**：Maven Central 对已发布的正式版本号（如 `1.0.0`）永久不可变，任何修复（包括升级传递依赖消除 CVE）都必须递增版本号（遵循语义化版本，如 `1.0.0` → `1.0.1`）。
- **勿发 `-SNAPSHOT` 到正式通道**：`publishAndReleaseToMavenCentral` 仅用于正式版本；本地联调请使用 `publishToMavenLocal`。
- **只发库模块，不发示例模块**：仅应用了 `com.vanniktech.maven.publish` 的 3 个库模块会被发布，`*-example` 模块不会被上传。
- **同步延迟**：Central Portal 校验通过并显示 `Deployment is being published to Maven Central` 后，全球中央仓库与国内镜像通常需要 **10–30 分钟**完成同步；本机可先通过 `publishToMavenLocal` 立即联调。
- **消费端同步升级**：发布新版本后，记得把下游项目（如 `SentenceCraft-Server/build.gradle`）的坐标版本一并升至新版本号。

### 3. 标准升级发布命令

```powershell
# 1. 修改根 build.gradle 中 allprojects.version（如 1.0.0 -> 1.0.1）

# 2. 跑通测试与本地发布预检（校验编译、Javadoc、Sources 与 GPG 签名）
.\gradlew.bat :axuu-sharding:test :axuu-featuresearch:test --no-daemon
.\gradlew.bat :axuu-file:publishToMavenLocal :axuu-sharding:publishToMavenLocal :axuu-featuresearch:publishToMavenLocal --no-daemon

# 3. 正式上传并自动发布到 Maven Central（3 个库模块自动合并为同一个 Deployment）
.\gradlew.bat publishAndReleaseToMavenCentral --no-daemon

# 4. 提交版本改动并打 Git Tag 推送
git add .
git commit -m "chore(release): release v1.0.1"
git tag v1.0.1
git push origin master --tags
```

> 若只需单独发布某一个模块（例如只发 `axuu-sharding`），可执行 `.\gradlew.bat :axuu-sharding:publishAndReleaseToMavenCentral --no-daemon`。

---

## 目录结构

```
ferry/
├── settings.gradle            模块清单（名字必须与目录同名）
├── build.gradle               公共约定 + verifyAll 聚合任务 + Maven Central 发布配置（com.vanniktech.maven.publish）
├── gradle.properties          JVM 参数、并行、构建缓存
├── gradle/
│   ├── libs.versions.toml     全仓库唯一的版本来源
│   └── wrapper/               Gradle 8.10.2
├── axuu-file/                 文件传输组件（库，不产 bootJar）
├── axuu-file-example/         文件传输宿主应用（产 bootJar）
├── axuu-file-example-web/     Vue 3 控制台（独立 npm 工程，不在 Gradle 里）
├── axuu-sharding/             ShardingSphere 5.4.0 分库分表组件（库，不产 bootJar）
├── axuu-sharding-example/     分库分表宿主应用（产 bootJar）
├── axuu-featuresearch/           高级动态搜索组件（库，不产 bootJar）
└── axuu-featuresearch-example/   高级动态搜索宿主应用（产 bootJar）
```

`axuu-file` 和 `axuu-featuresearch` 目录里另有一份 wrapper，是为了能"在子目录里只构建该模块"：

```bash
cd axuu-file
gradlew.bat build        # 只跑 :axuu-file 的任务，不会牵连其他模块
```

---

## 相关文档

- [axuu-file/README.md](axuu-file/README.md) — 分片/秒传/续传的接口、配置、设计思路、后端面试问答
- [axuu-file-example/README.md](axuu-file-example/README.md) — 文件传输宿主应用怎么起、两个必踩的配置坑
- [axuu-featuresearch/README.md](axuu-featuresearch/README.md) — 高级动态搜索架构、多类型请求体缓存、递归 JSON 协议与三表元数据 API
- [axuu-featuresearch-example/README.md](axuu-featuresearch-example/README.md) — 高级搜索示例宿主启动与多场景演示
- [axuu-file-example-web/README.md](axuu-file-example-web/README.md) — 前端设计思路、状态机、面试问答
- [axuu-sharding/README.md](axuu-sharding/README.md) — ShardingSphere 5.4.0 分库分表组件接入说明
- [axuu-sharding-example/README.md](axuu-sharding-example/README.md) — 分库分表示例宿主与 2 库 × 10 表演示
