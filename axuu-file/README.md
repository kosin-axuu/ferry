# axuu-file

文件能力 Spring Boot Starter：**大文件分片下载、断点续传、秒传、分片上传续传**。引入依赖即可注入使用，默认零配置。

> 当前 `main` 分支基线为 **JDK 8 + Spring Boot 2.7.18 + javax.servlet 4.0**。

## 目录

- [它能做什么](#它能做什么)
- [怎么引入](#怎么引入)
- [核心原理：分片可见性](#核心原理分片可见性)
- [配置项](#配置项)
- [服务端下载](#服务端下载)
- [秒传与分片上传](#秒传与分片上传)
- [用 FileClient 调用远端](#用-fileclient-调用远端)
- [取回文件（Range 支持）](#取回文件range-支持)
- [扩展点](#扩展点)
- [构建与验证](#构建与验证)
- [设计思路](#设计思路)
- [技术决策与取舍](#技术决策与取舍)
- [面试高频问答（后端向）](#面试高频问答后端向)
- [已知边界](#已知边界)

## 它能做什么

| 能力 | 说明 |
| --- | --- |
| 分片下载 | 服务端主动去拉远端文件（http/https 或本机路径），按 Range 并发切片，每片独立退避重试 |
| 断点续传 | 应用重启后用同一个 taskId 再调一次 start，已下完的分片自动跳过，只补差集 |
| 秒传 | 客户端先报整文件摘要，服务端命中即返回已有文件，一个字都不用传 |
| 分片上传续传 | 上传中断后重新 init 拿回同一个 uploadId 与已收分片清单，只补没传上去的片 |
| 摘要复核 | 合并时服务端重算整文件摘要，与客户端声明不符即丢弃并报错，防止污染秒传索引 |

## 怎么引入

本模块是 axuu 多模块 Gradle 工程（Groovy DSL）的一个子项目。发布到本地仓库后：

```groovy
// 对方的 build.gradle
dependencies {
    implementation "cn.axuu:axuu-file:0.0.1-SNAPSHOT"
}
```

```xml
<!-- 对方的 pom.xml：照常可用，发布时会同时产出 Maven POM 与 Gradle Module Metadata -->
<dependency>
    <groupId>cn.axuu</groupId>
    <artifactId>axuu-file</artifactId>
    <version>0.0.1-SNAPSHOT</version>
</dependency>
```

> spring-boot-starter-web 与 javax.servlet-api 都是 **provided**，
> 只有真正需要内置 REST 接口时才需要它们。纯后台服务引用本模块不会被强行拖进 Tomcat。

引入后 Spring Boot 通过 `META-INF/spring/...AutoConfiguration.imports` 自动装配，不需要任何配置。

## 核心原理：分片可见性

下载续传、上传续传、合并入库、秒传去重共用同一套原语，就是这一条规矩：

> 分片先写 `N.part.tmp`，写完调用 `commit()` 时**原子改名**成 `N.part`；

- 磁盘上存在 `N.part` ⟺ 这一片是完整的、可以信任的
- 半截的 `.part.tmp` 不算数，`abort()` 直接删掉

于是「续传清单」= 应传分片序号 − 磁盘上已完成序号，一个集合差集搞定，
不需要额外的账本文件，进程崩溃、机器重启、网络中断都不影响判断（磁盘状态本身就是事实）。
同一套原语也天然对应对象存储的 multipart upload。

仓库目录布局（`axuu.file.ingest.base-dir`）：

```
base-dir/
├── index/registry.json      秒传索引，启动时自动加载，重启不丢
├── files/{fileId}-{name}    正式文件
└── parts/{scope}/           分片暂存：下载任务 ID 或上传会话 ID 各占一个目录
```

**为什么探测阶段就要实测 Range**：不少服务器会直接忽略 Range 头返回整个文件。
如果等到并发下载中途才发现，多个线程会各写一份完整内容到同一个文件，产物直接损坏。
所以先用一次 `Range: bytes=0-0` 实测，必须返回 206 且正好 1 字节才算真支持；
否则退化成单流下载（依然可用，只是不能分片和续传）。

## 配置项

前缀 `axuu.file`，全部有合理默认值，不写也能跑。

```yaml
axuu:
  file:
    enabled: true                 # 总开关，false 时自动装配全部失效
    download:
      enabled: true               # false 时不注册下载接口
      thread-count: 4             # 分片并发线程数
      min-size-for-multi-thread: 4194304   # 小于此字节数不切分片
      buffer-size: 65536          # 单次读写缓冲
      connect-timeout: 15000
      read-timeout: 30000
      max-retries: 3              # 单片失败重试次数，指数退避
      retry-backoff: 1000         # 退避基数（毫秒）
      max-tracked-tasks: 512      # 内存任务表上限，超出淘汰最早结束的
    ingest:
      enabled: true               # false 时不注册上传接口
      base-dir: ./file-store # 文件仓库根目录
      digest-algorithm: MD5       # 秒传摘要算法，可换 SHA-256
      default-chunk-size: 4194304 # 服务端建议的分片大小
      max-chunk-count: 10000      # 分片数上限，防止超细切片
      max-file-size: 0            # 0 表示不限制
      allowed-extensions: []      # 白名单，空表示不限制
      session-ttl: 7200000        # 上传会话存活时长，过期自动回收
      overwrite-same-name: false  # 同名文件是覆盖还是另起序号
    client:
      enabled: false              # 打开才注册 FileClient
      base-url: http://127.0.0.1:9080  # 远端 axuu-file 服务地址
      api-path: /api/file         # 接口根路径，网关加了前缀时改这里
      chunk-size: 4194304
      parallelism: 4              # 分片并发上传线程数
      digest-algorithm: MD5       # 必须与服务端 ingest.digest-algorithm 一致
      max-retries: 3
      connect-timeout: 15000
      read-timeout: 60000
```

> 客户端 `digest-algorithm` 与服务端不一致时秒传永远查不中——这是最常见的踩坑点。

## 服务端下载

注入直接用：

```java
@Autowired
private DownloadManager downloadManager;

// 断点续传的入口：自己指定任务 ID 并在本地记下它
String taskId = "movie-2026-episode-03";
downloadManager.start(taskId, "https://example.com/big.mp4", "big.mp4", 4);
```

重启应用后再调一次同样的 `start(taskId, ...)`，已完成分片会被跳过。
控制与查询：

```java
downloadManager.pause(taskId);    // 已下分片保留在磁盘
downloadManager.resume(taskId);   // 从断点继续
downloadManager.cancel(taskId);   // 取消并清理已下分片
DownloadTask t = downloadManager.getTask(taskId);
t.getProgress();                  // 0~100
t.getProgressInfo();              // 含速度、预估剩余、已完成分片序号
```

HTTP 接口（`axuu.file.download.enabled=true` 时注册）：

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/download/start` | 开始或续传。参数 `originFilePath`、`filename`、`threads`、`taskId` |
| GET | `/api/download/{id}/progress` | 完整进度快照 |
| GET | `/api/download/{id}/status` | 精简状态，适合轮询 |
| POST | `/api/download/{id}/pause` | 暂停 |
| POST | `/api/download/{id}/resume` | 恢复/重试 |
| POST | `/api/download/{id}/cancel` | 取消并删除 |
| DELETE | `/api/download/{id}` | 从任务表移除（不删文件） |
| GET | `/api/download/list` | 任务列表，可按 `status` 过滤 |
| GET | `/api/download/{id}/file` | 取回下载结果，支持 Range |
| GET | `/api/download/file/{fileId}` | 按文件 ID 取回仓库文件，支持 Range |

```bash
# 发起下载，并自己指定 taskId 以便日后续传
curl -X POST "http://localhost:8080/api/download/start?originFilePath=https://example.com/big.mp4&taskId=job-1"

# 轮询进度
curl "http://localhost:8080/api/download/job-1/progress"

# 应用重启后，同一个 taskId 再发一次即从断点继续
curl -X POST "http://localhost:8080/api/download/start?originFilePath=https://example.com/big.mp4&taskId=job-1"
```

## 秒传与分片上传

客户端三步走：

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/file/upload/init` | 秒传探测兼初始化。参数 `digest`、`filename`、`size`、`chunkSize` |
| GET | `/api/file/upload/{uploadId}` | 查已传分片，取续传差集 |
| POST | `/api/file/upload/{uploadId}/chunk` | 上传一个分片，multipart 字段名 `chunk`，参数 `index` |
| POST | `/api/file/upload/{uploadId}/complete` | 合并入库，服务端复算摘要 |
| DELETE | `/api/file/upload/{uploadId}` | 放弃并清理 |
| POST | `/api/file/upload/single` | 小文件直传，字段名 `file` |
| POST | `/api/file/import` | 把服务器上已有文件纳入秒传索引，不复制数据 |
| GET | `/api/file/check?digest=` | 摘要查重，命中返回元数据，未命中 404 |
| GET | `/api/file/list` | 仓库文件列表 |
| GET | `/api/file/upload/list` | 进行中的上传会话，运维排查用 |

`init` 的响应里：

- `instant=true` → 秒传命中，`file` 就是结果，**一个字节都不用传**
- `instant=false` → 按 `chunkSize` 切片，**只传 `missingChunks` 里的序号**

```bash
# 1) 秒传探测
curl -X POST "http://localhost:8080/api/file/upload/init?digest=8f14e45fceea167a5a36dedd4bea2543&filename=movie.mp4&size=1073741824"

# 2) 未命中才需要传分片（只传 missingChunks 里的）
curl -X POST "http://localhost:8080/api/file/upload/abc123/chunk?index=0" -F "chunk=@part-0.bin"

# 3) 合并入库
curl -X POST "http://localhost:8080/api/file/upload/abc123/complete"
```

## 用 FileClient 调用远端

上面这套流程已经封装好了，业务侧一行：

```yaml
axuu:
  file:
    client:
      enabled: true
      base-url: http://192.168.100.101:8080
```

```java
@Autowired
private FileClient fileClient;

// 算摘要 -> 秒传探测 -> 并发只补缺失分片 -> 合并，全在里面
FileMeta meta = fileClient.upload(Path.of("D:/videos/movie.mp4"));

// 想要进度回调
FileMeta m2 = fileClient.upload(Path.of("D:/videos/movie.mp4"), percent -> System.out.println(percent + "%"));

// 只问一次「服务端有了吗」
Optional<FileMeta> hit = fileClient.findByDigest(Path.of("D:/videos/movie.mp4"));

// 小文件直传，跳过切片
fileClient.uploadSingle(Path.of("D:/notes.txt"));
```

上传中途失败会自动 `abort` 清理服务端会话；如果是进程被杀，
下次 `upload` 同一个文件时服务端按摘要认得这个会话，会返回同样的 uploadId 和已收分片清单，
因此只补没传上去的那几片——这就是上传侧的断点续传。

只用 JDK 8 自带的 `HttpURLConnection`，不额外拖 okhttp / feign。

## 取回文件（Range 支持）

```bash
# 续传/边下边播：只要第 1000~1999 字节
curl -H "Range: bytes=1000-1999" -D - "http://localhost:8080/api/download/job-1/file" -o slice.bin
```

- 支持 `bytes=a-b` / `bytes=a-` / `bytes=-n`，返回 206 与 `Content-Range`
- 区间非法返回 416
- 任务没下完直接取回返回 **409**，并在 `X-Download-Progress` 头里给当前进度
  （给客户端一个残缺文件比明确报错更糟）
- `filename` 用 RFC 5987 编码，中文文件名不会乱码；`inline=true` 可让浏览器内预览而非另存为

## 扩展点

所有 Bean 都是 `@ConditionalOnMissingBean`，随时可以自己接管。

**换存储**（数据库、Redis、对象存储）：注册一个 `FileService` Bean 覆盖默认的 `LocalFileService`。

```java
@Bean
public FileService fileService() {
    return new MyOssFileService();
}
```

接口只有分片原语（`beginPart` / `completedParts` / `publishParts`）和元数据查询两组方法，
按上面「分片可见性」的规矩实现即可，对象存储的 multipart 能直接映射。

**加新协议**（ftp、sftp 等）：注册 `DownloadTaskFactory`，用 `@Order` 排在内置工厂之前：

```java
@Bean
@Order(0)
public DownloadTaskFactory<? extends DownloadTask> ftpFactory(FileService fileService) {
    return new FtpDownloadTaskFactory(properties, fileService);
}
```

**把下载历史落库/发通知**：注册 `DownloadTaskListener`，容器会按 `@Order` 收集逐个回调：

```java
@Bean
public DownloadTaskListener auditListener() {
    return new DownloadTaskListener() {
        @Override public void onCompleted(DownloadTask task, FileMeta file) { /* 落库 */ }
        @Override public void onFailed(DownloadTask task, Throwable error) { /* 告警 */ }
        @Override public void onCancelled(DownloadTask task) { /* 审计 */ }
    };
}
```

不实现任何监听器也不影响下载功能。任务表本身只在内存且受 `max-tracked-tasks` 限制，
要长期历史就靠这个回调自己落库。

## 后台维护

自动装配会起一个**守护线程**（不是 `@EnableScheduling`，避免给宿主应用带来全局副作用），
按 `session-ttl / 2` 的间隔回收断头上传会话、清理残留临时分片。

## 构建与验证

命令在**仓库根目录**（`axuu/`）执行，`gradlew.bat` 只在根目录有一份：

```bash
gradlew.bat :axuu-file:build            # 编译 + 打 jar/sources/javadoc
gradlew.bat :axuu-file:verifyCore       # 真 HTTP + 真磁盘那组验证
gradlew.bat :axuu-file:verifyWeb        # 嵌入式 Tomcat 那组验证
gradlew.bat verifyAll                        # 全仓库端到端验证
gradlew.bat :axuu-file:publishToMavenLocal
```

`verify` 跑两组真环境用例（不是 mock）：

| 任务 | 环境 | 覆盖 |
| --- | --- | --- |
| `:axuu-file:verifyCore` | 真 HTTP 服务器 + 真磁盘 | 分片下载、进程重启后断点续传且字节完全一致、秒传、分片上传写坏一片后续传、摘要造假被拒、整文件直传、监听器回调 |
| `:axuu-file:verifyWeb` | 嵌入式 Tomcat + 真 DispatcherServlet + 真 multipart | 自动装配是否真注册了 controller、配置绑定、FileClient 与 REST 契约互通、Range 与 416、中文文件名、缺 base-url 时启动即失败 |

中断模拟是**按分片起始偏移掐断连接**，确保测的是真续传：重启后请求的分片数确实少于一次完整下载。

## 注意

- 内置 REST 接口没有任何鉴权，生产环境请自己加网关或 Spring Security 保护 `/api/**`。
- MD5 够用于秒传查重与完整性校验，但**不要**拿它当安全用途；需要更强保证时把 `digest-algorithm` 换成 `SHA-256`
- `base-dir` 下都是服务端自己生成的路径，任务 ID 建议自己控制字符集


---

# 设计思路

前面是"怎么用"，从这里开始是"为什么这么设计"。配套的客户端视角见 `../axuu-file-example-web`。

## 三条不变量

整个 starter 的正确性建立在三条规矩上，其余代码都是它们的推论：

**① 分片可见性 = 磁盘上存在 `N.part`**

分片先写 `N.part.tmp`，`PartSink.commit()` 时 `Files.move(..., ATOMIC_MOVE)` 改名成 `N.part`；
临时文件用 `CREATE_NEW` 打开，避免覆盖已经在名的目标。于是：

```
存在 N.part   ⟺  这一片完整、可读、可信
存在 .part.tmp ⟺  上一进程写坏了 / 写一半，一律不算数
```

这是全部续传逻辑的地基。**"续传清单"因此永远是一个集合差集**：`0..total-1  −  completedParts(uploadId)`。
不需要账本、不需要进度文件、不需要崩溃恢复流程——磁盘状态本身就是事实。
`abort()` 则直接删掉整个暂存目录。

**② uploadId 由内容派生，不是随机数**

```java
uploadId = MD5(digest + ":" + chunkSize).substring(0, 24)
```

同一个文件（同摘要）、同分片大小，**在任何时刻、任何进程里都算出同一个 uploadId**。
这一条把"断点续传"从一个需要状态机的功能，降维成了一句 `init`：

- 客户端断网重连 → `init` 拿回同一个会话
- 应用重启、内存里的 `sessions` 全没了 → `init` 还是同一个会话，已传分片靠磁盘扫出来
- 换台机器、换浏览器重传同一份内容 → 依旧落回同一批分片

反过来说，**`chunkSize` 变了就是另一个会话**（分片边界完全不同，旧片不可复用），
所以它必须参与派生。这也是 `stableUploadId` 不叫 `randomUUID` 的原因。

**③ 唯一持久化账本是 `index/registry.json`**

`registry` 是内存里的 `ConcurrentHashMap<digest, FileMeta>`，负责秒传查重。写盘策略是
"标记脏 + 2 秒合并写 + `ATOMIC_MOVE` 覆盖"，重启时 `loadRegistry()` 自动恢复。
注意它只登记**已入库的完整文件**，进行中的上传会话不入账——因为会话可以从磁盘重建，没必要再存一份会漂移的副本。

## 分层

```
model/      FileMeta、UploadSession         纯数据，可 JSON 序列化，跨进程边界用
support/    Digests、FileNames、RangeResponses   无状态工具，被 service 和 web 共用
service/    abs/DownloadTask（模板方法）
            impl/LocalFileService（磁盘与索引）
            IngestService（秒传 + 会话编排）
            DownloadManager（任务注册表 + 线程池 + 路由）
factory/    DownloadTaskFactory + Local/Web 两个实现   按 supports() 选实现
client/     FileClient                          HTTP 侧调用同一套 REST
web/        IngestController、DownloadController  只做参数转换，不含业务
config/     FileProperties、FileAutoConfiguration
```

依赖方向严格单向，`service` 不认识 `web`，`support` 不认识任何人。
所以"只想要下载能力、不要 REST 接口"的后台服务，引了这个包也不会被塞进 Tomcat
（`spring-boot-starter-web` 是 `compileOnly`，controller 外层还有条件注解兜着）。

## 下载任务的状态机

```
PENDING ──▶ RUNNING ──▶ COMPLETED
              │  ▲          ▲
       pause  ▼  │ resume   │（已入库，fileId 可用）
              PAUSED ────────┘
              │
              ├──▶ FAILED    （重试耗尽，磁盘分片保留，可 resume）
              └──▶ CANCELLED （主动取消，磁盘分片删除）
```

**`FAILED` 和 `CANCELLED` 的区别是"磁盘上留不留东西"**，这条区分决定了能不能续传，
所以 `resumable()` 只对这两种状态返回 true，而 `CANCELLED` 已经删干净了。

任务的**执行态在内存**（`ConcurrentHashMap` + 线程池），**数据态在磁盘**（`parts/{taskId}/`）。
这种切分让重启的代价只剩"重新登记任务"：`POST /api/download/start` 允许调用方自带 `taskId`，
命中已结束的记录就复用、没记录就按这个 ID 重建并从磁盘已有分片继续推进。

## 自动装配为什么要拆成内嵌类

```java
@Configuration(proxyBeanMethods = false)
class FileAutoConfiguration {
    @Bean FileService / IngestService / DownloadManager ...   // 无条件，纯后台也能用
    @ConditionalOnWebApplication @ConditionalOnClass(DispatcherServlet)
    static class WebControllers { IngestController; DownloadController }   // 只在 Web 环境注册
    @ConditionalOnProperty axuu.file.client.enabled=true
    FileClient fileClient(...)                              // 显式打开才有
}
```

判据是"谁可能不需要我"：一个只做服务端下载编排的批处理应用，不该被迫起 Web 容器；
一个只想用 `FileClient` 调远端的客户端应用，不该被迫在本地建 `file-store`。
`proxyBeanMethods = false` 是因为这些 bean 之间没有互相调用，省掉 CGLIB 代理开销。

`FileClient` 用 `@ConditionalOnProperty` 而默认 false，是刻意的设计：**打开它就必须配 `base-url`，
否则启动即失败**。宁可在启动日志里炸一条明确的，也不要在第一次调用时抛一个含糊的 NPE。
---

# 技术决策与取舍

## 一个必须先讲清的约束：`chunkSize` 是上限裁剪，不是协商

```java
long size = chunkSize > 0 ? Math.min(chunkSize, ingest.getDefaultChunkSize())
                          : ingest.getDefaultChunkSize();
```

客户端在 `init` 里传的 `chunkSize` **只能要求更小，不能要求更大**——服务端取 `min` 夹一下。
由此推出一条很容易算错的容量公式：

```
单文件最大可传 ≈ default-chunk-size × max-chunk-count
默认 4MB × 10000 = 约 40GB
```

要传更大的文件，唯一办法是调服务端的 `axuu.file.ingest.default-chunk-size`，
客户端传多都没用。超过就直接抛 `分片数过多: N > 10000，请增大 chunkSize`——
**这句报错信息在这里是误导性的**，客户端根本"增大"不了，该改的是服务端配置。

这也是 `axuu-file-example-web` 里那处逻辑的由来：前端不能自作主张放大分片，只能在 `init` 后**采用服务端回传的
`session.chunkSize`** 来切（`UploadSession.chunkSize` 是权威值）。

## 为什么默认 MD5 而不是 SHA-256

| | MD5 | SHA-256 |
| --- | --- | --- |
| 吞吐 | 高 5~10 倍 | 慢 |
| 用途匹配 | "判断两份内容是否相同"完全够 | 防篡改、防构造碰撞 |
| 风险 | 可被**刻意构造**碰撞 | 目前没有实际碰撞 |

秒传的目的只是**去重**，不是**鉴权**，所以默认 MD5 换性能是划算的。算法由服务端
`axuu.file.ingest.digest-algorithm` 定死并回传给客户端（`UploadSession.digestAlgorithm`），
客户端无权声明——否则攻击者挑个弱算法制造碰撞。

真正需要防伪造的场景（比如把摘要当访问凭证），必须换 SHA-256，并且加下一节说的分片级校验。

## 为什么用 `registry.json` 而不是数据库

秒传索引的全部需求是：`digest → FileMeta` 的点查、启动时全量加载、进程内并发读。
没有事务、没有关联查询、没有多实例共享——这个量级上引数据库是负资产（多一个外部依赖、
多一套迁移脚本、部署时要先建库）。所以选择"内存 `ConcurrentHashMap` + 定时全量快照 JSON"。

配套的三个设计决定：

- **写合并**：`scheduleFlush()` 延迟 2 秒落盘，把一次批量入库的几十次写合并成一次，避免写放大；
- **原子替换**：先写临时文件再 `Files.move(ATOMIC_MOVE)`，不会出现"读到半截 JSON"；
- **只存已完成文件**：进行中的会话不入账，因为它可从磁盘分片重建。多存一份反而会引入不一致。

代价也很明确：**单机、单进程**。多实例部署时两个节点的 registry 会各自漂移。
真要横向扩展，把 `FileService` 换成一个共享实现（MySQL / Redis / 对象存储）即可——
这正是它被抽成接口的原因，`LocalFileService` 只是默认实现。

## 为什么没有分片级摘要（当前最大的缺口）

现在的校验链条是：`分片存在性`（原子改名）→ `整文件摘要`（`complete` 时服务端重算比对）。
中间缺了一层——**单个分片内容对不对，没人管**。

后果是：某片在客户端内存里就被算坏、或被中间代理改过，服务端会照收，
直到 `complete` 才因整文件摘要不符而**整体丢弃**，此时已经**定位不到是哪一片坏的，只能全部重传**。
文件越大，这个代价越接近"从头再来"。

补法很直接：`POST /chunk?index=N&chunkDigest=xxx`，落盘前算一遍比对，不符返回 400，
客户端立刻重传那一片。再进一步就是两级摘要（`digest = SHA256(片0摘要 ‖ 片1摘要 ‖ …)`，
即 git / 网盘的做法），那样还能支持"只传内容变化的那几片"。

我刻意没做，是为了先保证主链路（分片、秒传、续传、Range）干净可用；
但这属于**已知该补的债**，不是"没想到"。

## 为什么下载要实测 `Range`

不是所有服务器都老实实现 `Range`：**不少会直接忽略这个头，返回 200 + 整个文件**。
如果不实测就发并发分片请求，每个请求都会拖回一份全量数据，还都当成"第 K 片"写进磁盘——
拼出来的文件必然损坏，而且全程没有任何报错。

所以 `WebDownloadTask` 在探测阶段就发一次 `bytes=0-0`：拿到 `206` 说明对方支持，可以分片并发；
拿到 `200` 说明对方装死，退化成单线程整文件下载。`min-size-for-multi-thread`（默认 4MB）
之下的文件也直接单线程——分片省下的时间还不够覆盖探测往返。

服务端侧 `RangeResponses` 是同一套规矩的另一面：

- 无 `Range` → `200` + `Accept-Ranges: bytes`
- 有 `Range` → `206` + `Content-Range` + 精确的 `Content-Length`
- 范围越界 → `416` + `Content-Range: bytes */size`（客户端据此判断"本地副本比远端大"，即源文件已变更）
- 文件名一律走 `filename*`（RFC 5987），中文文件名不再乱码
- 附带 `X-Content-Type-Options: nosniff`，不让浏览器猜类型

## 速度、ETA 与重试

**速度是采样算的，不是平均值**：每累计够 `sampleBytes` 就记一次
`speedBps = Δbytes × 1000 / Δms`，同时更新 `remainingSeconds = (total − done) / speedBps`。
用全程平均的话，起步阶段的握手延迟和任何一次断流都会把速度永久拉低，显示出来永远是个不动的小数字。
无法估算时 `remainingSeconds = -1`，客户端据此显示 `-` 而不是 `-1 秒`。

**重试是指数退避，封顶 64 倍**：

```java
delay = retryBackoff × 2^min(6, attempt − 1)
```

封顶是防止 `attempt` 大了之后一次睡眠几分钟。默认 `max-retries=3`、`retry-backoff=1000`，
即 1s / 2s / 4s。
---

# 面试高频问答（后端向）

客户端侧的问答（两次上传如何判同、断网、关浏览器）在 `../axuu-file-example-web`，这里只问服务端。

### Q1 秒传是怎么实现的？为什么说它有安全边界？

三步：客户端算整文件摘要 → `POST /api/file/upload/init` → 服务端 `findByDigest` 查索引，
命中就返回 `instant=true` + 现成的 `FileMeta`，一个字节不用传。

安全边界在于**摘要即凭证（hash is capability）**：

1. **抢注**：如果 `init` 允许"客户端声明一个 digest 就登记"，攻击者可以先用知名文件的 MD5 占位，
   后续所有人传同摘要都会"命中"到他塞的内容。**本实现的防线是**：`instant` 只在 `registry` 里
   已经有 `FileMeta`（即曾经完整通过 `complete` 的整文件摘要复核）时才返回，**不存在"声明即通过"**。
2. **枚举探测**：`GET /api/file/check?digest=` 等于一个"这个文件你有没有"的预言机。
   拿一份敏感文件的 MD5 清单就能探测。生产必须加鉴权 + 限流。
3. **越权读取**：知道 `fileId` 或 digest 就能取文件，等于把摘要当密码用。

**当前实现是单机自用 starter，没有权限层**——这是明确的边界，不是遗漏。上生产要给 `digest`
加租户命名空间（`scope`），并把 check/list 接口纳入鉴权。

### Q2 上传到一半应用重启，还能续传吗？

**能，而且是这套设计最结实的地方。** 三个机制叠加：

1. `uploadId = MD5(digest + ":" + chunkSize)` 是**内容派生**的，重启前后算出来一模一样；
2. 已传分片在 `parts/{uploadId}/N.part`，磁盘上的东西不会因为 JVM 死掉而消失；
3. `init` 重建会话后，续传清单由 `fileService.completedParts(uploadId)` **扫磁盘**得到，
   而不是读某个内存计数器。

所以内存里的 `sessions` map 丢了根本不重要。实测链路：传 3 片 → 只传 0、1 → 重启进程 →
再 `init` 同一个 digest → 返回同一 uploadId 且 `missingChunks = [2]`。

唯一会丢的情况是 `session-ttl` 到点被回收（默认 2 小时无活动），那批分片会被 `purgeExpired()` 删掉。

### Q3 怎么防止"半截分片被当成完整"？

靠**命名 + 原子改名**，不靠校验、也不靠日志：

```java
Path tmp = dir.resolve(index + ".part.tmp");
Files.deleteIfExists(tmp);                       // 清掉上一次没写完的残骸
Files.newOutputStream(tmp, CREATE_NEW, WRITE);   // CREATE_NEW：不覆盖已在名的目标
// commit() 时
Files.move(tmp, dir.resolve(index + ".part"), REPLACE_EXISTING, ATOMIC_MOVE);
```

于是"完整"这个概念被物理地绑定到文件名上：**`N.part` 存在 ⟺ 写完并 commit 过**。
进程在任意时刻被杀，最坏结果是留下一个 `.part.tmp`，而扫描逻辑只看 `N.part`，天然忽略它。

反面做法是"写一个 progress.json 记录传到第几片"——那样就会出现"分片写完、账本没更新"的
中间态，账本和磁盘不一致时你必须决定信谁。**取消账本，让磁盘做唯一事实**，这类问题直接消失。

### Q4 为什么 `uploadId` 用内容派生，不用 UUID？

UUID 会把"续传"变成一个需要外部记忆的功能：客户端必须**记住**那个 UUID，丢了就永远接不上，
换设备、换浏览器、清缓存都会断。

内容派生的 `MD5(digest:chunkSize)` 让 uploadId 变成**可重算的纯函数**——任何客户端在任何时刻，
只要手里有同一个文件，就能推出同一个会话 ID。断点续传因此不需要"恢复会话"这个动作，
它自然发生。

附带两个好处：**天然幂等去重**（同内容同分片大小不会开出两个会话），
以及**日志可追溯**（看到 uploadId 就知道对应哪份内容）。

代价是分片大小一变就是新会话（旧分片无法复用），所以 `chunkSize` 必须由服务端权威决定并回传。

### Q5 两个客户端同时上传同一个新文件会怎样？

会**互相合并成同一个会话**——`sessions.compute(uploadId, ...)` 里如果已存在且 digest 与
chunkSize 都一致，就 `touch()` 复用，不会新建。

结果：

- **正确性没问题**。分片按 `index` 定名覆盖写，两边传的是同样的字节，谁传都一样；
  `complete` 有 `record.fileId` 短路，重复调用直接返回已入库的 `FileMeta`，不会合两次。
- **浪费带宽**：两边的 `missingChunks` 高度重叠，同一批片各传一份。
- **要真正解决**得引入属主令牌（`init` 发 token，非属主的 `chunk` 返回 409），
  非属主退化为"只轮询进度不重复上传"。当前没做，属于已知取舍。

### Q6 `complete` 时发现分片缺失或摘要不符，分别怎么处理？为什么？

**缺失**：`publishParts` 按 `0..max` 逐片检查，任一片不存在就抛
`缺少分片 i（共需 n 片），拒绝合并`，**绝不产出半成品**。

**摘要不符**：合并后服务端重读整文件算摘要，与 `init` 时客户端声明的对不上 → 丢弃整个文件。
外层还有 `catch (IOException)` → `dropParts()` 清掉暂存 + 移除会话。

两个选择的理由是一样的：**"看起来成功但内容是错的"比"明确失败"糟糕得多**。
半截文件会让用户以为传完了，等到用的时候才发现坏了，那时上下文早就丢了。
而拒绝合并的代价只是重传，用户可感知、可恢复。

另外 `complete` 是幂等的（`record.fileId` 已存在就直接返回缓存的 `FileMeta`），
所以客户端重试 `complete` 是安全的——这在不可靠网络上很重要。

### Q7 任务表会不会无限增长？

会，所以有淘汰。`maxTrackedTasks`（默认 512）超限时 `evictIfNeeded()` 按
**提交顺序** `submissionOrder` 从头淘汰已完成的任务。

这里的关键设计是：**淘汰的是内存里的任务对象，不是磁盘上的文件**。
已完成的任务早已 `publish` 成 `FileMeta` 进 registry，被记住的是文件而不是过程，
所以淘汰任务不影响秒传、也不影响已下载的文件可取回。
被淘汰的进行中任务则等价于"进程重启"场景——用同一个 taskId 重新 `start` 即可续。

### Q8 合并会不会把大文件读进内存？

不会。`publishParts` 用固定大小的 `COPY_BUFFER` 流式搬运，逐片 `InputStream → OutputStream`，
内存占用与文件大小无关，只与 buffer 有关。分片本身也是边收边落盘，
`MultipartFile.getInputStream()` 不整体 read 成 byte[]。

所以一个 40GB 文件的合并是**磁盘 IO 密集**操作（读 40GB 写 40GB），
`merging` 阶段可能要几十秒——这也是接口要单独有 `complete` 这一步、而不是"最后一传完就算成功"的原因。

### Q9 `416` 应该当错误处理还是当信号处理？

**当信号。** 客户端带 `Range: bytes=X-` 拿到 `416 Range Not Satisfiable`，
意味着"X 已经不在远端文件的长度范围内"，也就是**本地副本比远端长**。
对续传来说这不是重试能解决的错，而是"源文件变了/本地多了脏数据"的确定信号，
正确动作是丢弃本地副本重新下载。

服务端侧对应实现是 `416 + Content-Range: bytes */size`——把真实长度回给客户端，
让它能自己判断该截断还是重来。只回一个裸 416 是把问题踢回给客户端。

### Q10 这套东西和 S3 multipart / tus 是什么关系？

概念是一一对应的，理解这层映射就能读懂任何对象存储的分片 API：

| axuu-file | S3 / OSS | tus |
| --- | --- | --- |
| `POST /upload/init` | `CreateMultipartUpload` → UploadId | `POST`（创建，返回 Location） |
| `POST /upload/{id}/chunk?index=` | `UploadPart(PartNumber, ETag)` | `PATCH` + `Upload-Offset` |
| `GET /upload/{id}` 取 missingChunks | `ListParts` | `HEAD` 取 offset |
| `POST /upload/{id}/complete` | `CompleteMultipartUpload` | （无独立动作） |
| `DELETE /upload/{id}` | `AbortMultipartUpload` | `DELETE` |
| `parts/{uploadId}/N.part` | 存储内部的分片 | `{id}.part` |

差别在两点：**① 本项目多了"秒传"（按 digest 查重）**，S3/tus 都没有；
**② 本项目用"分片序号 + 幂等覆盖"，tus 用"字节 offset + 单调推进"**——
前者天然支持乱序并发，后者只支持单流续传。

选 offset 还是 index，是分片协议最根本的一个分野，值得在面试里点出来。

---

# 已知边界

按我认为需要优先补的顺序：

1. **没有权限层与租户隔离**，`digest` 全局唯一 = 哈希即凭证（见 Q1）。
2. **没有分片级摘要校验**，坏片只能在 `complete` 时整体暴露（见"技术决策"最后一节）。
3. **单机假设**：`sessions` / `tasks` / `registry` 全在进程内，多实例会各自漂移。
   扩展点是 `FileService` 接口，换共享实现即可，但 `DownloadManager` 的内存任务表也要一起换。
4. **`chunkSize` 不能大于服务端 `default-chunk-size`**，导致单文件上限被这个乘积锁死，
   而超限时报错文案还误导客户端（说"请增大 chunkSize"）。
5. **同内容并发上传会重复传分片**，缺属主令牌。
6. **`registry.json` 是全量覆盖写**，索引大到几百 MB 时会有明显写放大，届时应改增量或换 KV 存储。