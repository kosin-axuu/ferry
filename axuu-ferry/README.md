# kosin-ferry

文件能力 Spring Boot Starter：**大文件分片下载、断点续传、秒传、分片上传续传**。引入依赖即可注入使用，默认零配置。

## 目录

- [它能做什么](#它能做什么)
- [怎么引入](#怎么引入)
- [核心原理：分片可见性](#核心原理分片可见性)
- [配置项](#配置项)
- [服务端下载](#服务端下载)
- [秒传与分片上传](#秒传与分片上传)
- [用 FerryClient 调用远端](#用-ferryclient-调用远端)
- [取回文件（Range 支持）](#取回文件range-支持)
- [扩展点](#扩展点)
- [构建与验证](#构建与验证)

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
    implementation "cn.axuu:kosin-ferry:0.0.1-SNAPSHOT"
}
```

```xml
<!-- 对方的 pom.xml：照常可用，发布时会同时产出 Maven POM 与 Gradle Module Metadata -->
<dependency>
    <groupId>cn.axuu</groupId>
    <artifactId>kosin-ferry</artifactId>
    <version>0.0.1-SNAPSHOT</version>
</dependency>
```

> spring-boot-starter-web 与 jakarta.servlet-api 都是 **provided**，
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

仓库目录布局（`axuu.ferry.ingest.base-dir`）：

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

前缀 `axuu.ferry`，全部有合理默认值，不写也能跑。

```yaml
axuu:
  ferry:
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
      base-dir: ./ferry-store # 文件仓库根目录
      digest-algorithm: MD5       # 秒传摘要算法，可换 SHA-256
      default-chunk-size: 4194304 # 服务端建议的分片大小
      max-chunk-count: 10000      # 分片数上限，防止超细切片
      max-file-size: 0            # 0 表示不限制
      allowed-extensions: []      # 白名单，空表示不限制
      session-ttl: 7200000        # 上传会话存活时长，过期自动回收
      overwrite-same-name: false  # 同名文件是覆盖还是另起序号
    client:
      enabled: false              # 打开才注册 FerryClient
      base-url: http://127.0.0.1:8080  # 远端 ferry 服务地址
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

HTTP 接口（`axuu.ferry.download.enabled=true` 时注册）：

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

## 用 FerryClient 调用远端

上面这套流程已经封装好了，业务侧一行：

```yaml
axuu:
  ferry:
    client:
      enabled: true
      base-url: http://192.168.100.101:8080
```

```java
@Autowired
private FerryClient ferryClient;

// 算摘要 -> 秒传探测 -> 并发只补缺失分片 -> 合并，全在里面
FileMeta meta = ferryClient.upload(Path.of("D:/videos/movie.mp4"));

// 想要进度回调
FileMeta m2 = ferryClient.upload(Path.of("D:/videos/movie.mp4"), percent -> System.out.println(percent + "%"));

// 只问一次「服务端有了吗」
Optional<FileMeta> hit = ferryClient.findByDigest(Path.of("D:/videos/movie.mp4"));

// 小文件直传，跳过切片
ferryClient.uploadSingle(Path.of("D:/notes.txt"));
```

上传中途失败会自动 `abort` 清理服务端会话；如果是进程被杀，
下次 `upload` 同一个文件时服务端按摘要认得这个会话，会返回同样的 uploadId 和已收分片清单，
因此只补没传上去的那几片——这就是上传侧的断点续传。

只用 JDK 自带的 `java.net.http.HttpClient`，不额外拖 okhttp / feign。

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
gradlew.bat :kosin-ferry:build            # 编译 + 打 jar/sources/javadoc
gradlew.bat :kosin-ferry:verifyCore       # 真 HTTP + 真磁盘那组验证
gradlew.bat :kosin-ferry:verifyWeb        # 嵌入式 Tomcat 那组验证
gradlew.bat verifyAll                        # 全仓库端到端验证
gradlew.bat :kosin-ferry:publishToMavenLocal
```

`verify` 跑两组真环境用例（不是 mock）：

| 任务 | 环境 | 覆盖 |
| --- | --- | --- |
| `:kosin-ferry:verifyCore` | 真 HTTP 服务器 + 真磁盘 | 分片下载、进程重启后断点续传且字节完全一致、秒传、分片上传写坏一片后续传、摘要造假被拒、整文件直传、监听器回调 |
| `:kosin-ferry:verifyWeb` | 嵌入式 Tomcat + 真 DispatcherServlet + 真 multipart | 自动装配是否真注册了 controller、配置绑定、FerryClient 与 REST 契约互通、Range 与 416、中文文件名、缺 base-url 时启动即失败 |

中断模拟是**按分片起始偏移掐断连接**，确保测的是真续传：重启后请求的分片数确实少于一次完整下载。

## 注意

- 内置 REST 接口没有任何鉴权，生产环境请自己加网关或 Spring Security 保护 `/api/**`。
- MD5 够用于秒传查重与完整性校验，但**不要**拿它当安全用途；需要更强保证时把 `digest-algorithm` 换成 `SHA-256`
- `base-dir` 下都是服务端自己生成的路径，任务 ID 建议自己控制字符集

