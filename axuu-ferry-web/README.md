# axuu-ferry-web · kosin-ferry 前端控制台

Vue 3 + Pinia + Vite 写的**大文件传输控制台**，对着本仓库的 `cn.axuu:kosin-ferry` 后端能力做前端编排：
分片上传、秒传（摘要查重）、断点续传、服务端多线程下载、Range 取回。

这份 README 有三部分，按需跳读：

| 章节 | 内容 |
| --- | --- |
| [一、怎么跑起来](#一怎么跑起来) | 宿主后端最小配置、前端启动、代理 |
| [二、设计思路](#二设计思路) | 分层、状态机、为什么这么选 |
| [三、技术问题与踩坑](#三技术问题与踩坑实录) | 真实踩到的坑与解法 |
| [四、面试高频问答](#四面试高频问答) | 秒传怎么判同、断网、重启…… |

---

## 技术栈与选型理由

| 选择 | 版本 | 为什么 |
| --- | --- | --- |
| Vue | 3.5（`<script setup>` 组合式） | 上传任务这种"多对象各自有进度"的场景，用组件 + store 比 class 组件清晰得多 |
| Pinia | 4 | 三个互相独立的业务域（上传 / 下载 / 仓库）各自成 store；`upload.run(task)` 这类异步动作放 store 里比塞组件里好测 |
| Vite | 8 | 注意：Vite 8 的打包器已换成 **Rolldown**，与 Rollup 有 API 差异，见 [踩坑 3.10](#310-vite-8-的两个不兼容点rolldown) |
| spark-md5 | 3 | 后端默认摘要算法是 **MD5**，而 `crypto.subtle` 不支持 MD5、也不支持流式计算，只能引第三方做增量哈希 |
| 不引 axios | — | 上传需要 `AbortController`、进度、流式，`fetch` 全够用；少一个依赖少一层封装 |
| 不引 UI 库 | — | 这是一个说明"机制"的控制台，不是产品页；自己写 100 行 CSS 比学一套组件库更快 |

---

## 一、怎么跑起来

### 1. 先起后端

`kosin-ferry` 是个 **starter（库）**，它自己不运行，需要一个宿主 Spring Boot 应用把它带起来。最小工程：

```xml
<!-- 宿主的 pom.xml；用 Gradle 就是 implementation "cn.axuu:kosin-ferry:0.0.1-SNAPSHOT" -->
<dependency>
    <groupId>cn.axuu</groupId>
    <artifactId>kosin-ferry</artifactId>
    <version>0.0.1-SNAPSHOT</version>
</dependency>
<!-- starter 里的 spring-boot-starter-web 是 provided，宿主必须自己带上 -->
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-web</artifactId>
</dependency>
```

```yaml
server:
  port: 8080

spring:
  servlet:
    multipart:
      # 坑：Spring Boot 默认 max-file-size 只有 1MB，而这里的分片默认 4MB，
      # 不改这个，第一个分片就传不上去（SizeLimitExceededException，且是 500 不是 400）
      max-file-size: 64MB
      max-request-size: 64MB

axuu:
  ferry:
    enabled: true
    ingest:
      enabled: true
      base-dir: ./ferry-store          # 仓库根，分片暂存与正式文件都在这
      digest-algorithm: MD5            # 必须和前端下拉框选的一致
      default-chunk-size: 4MB
      max-chunk-count: 10000           # 分片数上限，决定单文件最大体积
      session-ttl: 7200000             # 上传会话 2 小时过期
      max-file-size: 0                 # 0 = 不限制
      overwrite-same-name: false
    download:
      enabled: true
      thread-count: 4
      max-retries: 3
      retry-backoff: 1000
```

引入即自动装配，`/api/file/**` 与 `/api/download/**` 就都有了，不需要写任何 Controller。

发布 starter 到本地仓库：

```bash
gradlew.bat :kosin-ferry:publishToMavenLocal
```

### 2. 再起前端

```bash
cd axuu-ferry-web
npm install
npm run dev
```

前端默认请求同源 `/api`，由 Vite dev proxy 转发到 `http://127.0.0.1:9080`，**开发期不用在后端配 CORS**：

```js
// vite.config.js
const BACKEND = process.env.FERRY_BACKEND || "http://127.0.0.1:9080";

server: {
  port: 5173,
  proxy: {
    "/api": { target: BACKEND, changeOrigin: true }
  }
}
```

后端不在 8080 就 `FERRY_BACKEND=http://127.0.0.1:9090 npm run dev`。
页面右上角还能直接改接口地址（写进 `localStorage`，改完刷新生效），方便对着不同环境切。

生产部署两种都行：`npm run build` 出 `dist/`，用 Nginx 把 `/api` 反代到后端；或者把 `dist/` 丢进 Spring Boot 的 `static/` 里同源托管（那时 proxy 就不需要了）。

### 3. 构建产物

```
dist/assets/index-*.js       101 kB（gzip 38 kB）
dist/assets/digest-*.js        8 kB（gzip 2.6 kB）  ← spark-md5 单独切出来的长缓存块
dist/assets/index-*.css        3 kB
```

---

## 目录结构

```
src/
├── main.js                 createApp + createPinia
├── App.vue                 三个 Tab 的外壳
├── api/ferry.js            REST 客户端，只做 HTTP，不含业务
├── utils/
│   ├── digest.js           增量算摘要（MD5 走 spark-md5，其余走 Web Crypto）
│   ├── pool.js             并发池 + 指数退避重试 + Abort 判定
│   ├── resume.js           IndexedDB 断点记录
│   └── format.js           字节 / 速度 / 倒计时格式化
├── stores/
│   ├── upload.js           上传状态机（本项目核心）
│   ├── download.js         服务端下载任务 + 轮询
│   └── library.js          文件仓库、秒传探测、本地导入
└── components/
    ├── SettingsBar.vue     接口地址 / 算法 / 分片 / 并发
    ├── UploadPanel.vue     拖拽多选、逐任务进度、暂停续传取消
    ├── DownloadPanel.vue   发起服务端下载、跟踪进度、取回文件
    └── LibraryPanel.vue    文件列表、摘要查重、进行中会话、本机导入
```

依赖方向是单向的：`components → stores → api/utils`。`utils` 不认识 `stores`，`api` 不认识任何人——所以换成 React 只需要重写 `components` 和 `stores`，`api/ferry.js` 一行不用改。
---

## 二、设计思路

### 2.1 一条主线：续传的事实来源在服务端，不在前端

整个项目最重要的一条设计决定：

> **前端不维护"已经传到哪了"的权威账本。** 每次要续传，都重新问服务端。

后端的做法是把磁盘状态当事实（`IngestService` / `DownloadTask` 共用同一套原语）：

```
分片先写 N.part.tmp → 写完 commit() 时原子改名成 N.part
⇒ 磁盘上存在 N.part  ⟺ 这一片完整可信
⇒ 半截的 .part.tmp 一律不算数
```

于是"续传清单"就是一个集合差集：`应传分片 − 已完成分片`。不需要额外的账本文件，进程崩溃、机器重启、网络中断都不影响判断，因为**磁盘状态本身就是事实**。同一套原语也天然对应对象存储的 multipart upload。

前端因此只需要三步：

1. `POST /file/upload/init` → 拿回 `uploadId` 和 `missingChunks`
2. 只传 `missingChunks` 里那些序号
3. `POST /file/upload/{id}/complete`

哪怕本地 IndexedDB 记录全丢、哪怕换了台电脑、换了个浏览器，只要文件内容一样、摘要一样，`init` 就会返回**同一个 `uploadId`**，已传分片自动复用。这是这套协议最结实的地方。

页面上那个"本机记录的待续传会话"只是**体验优化**（不用重新选文件也能看到上次进度），不是正确性的依据。

### 2.2 上传状态机

`stores/upload.js` 里每个任务只有一个 `phase` 字段在迁移，界面完全由它驱动：

```
queued ──▶ hashing ──▶ init ──▶ uploading ──▶ merging ──▶ done
              │           │          │                        │
              └───────────┴──────────┴──── error / paused ◀────┘
                                             │
                                             └──▶ cancelled（调 DELETE 清服务端分片）
```

几个语义上的讲究：

- **`hashing` 阶段就要能取消。** 一个 10GB 的文件算摘要可能要几十秒，这时候用户点取消，必须真的停下来，所以 `computeDigest` 内部每读一块都检查 `signal.aborted`。
- **`paused` 和 `cancelled` 是两回事。** 暂停只 `abort()` 在途请求，**绝不**调 `DELETE /file/upload/{id}`——服务端会话和已传分片原封不动，回来接着传。取消才会调 `abort` 清理，把 `parts/{uploadId}/` 目录删掉。把这两个混成一个"停止"按钮是最常见的实现错误。
- **`instant=true` 时直接跳到 `done`**，不建 uploading 状态，界面上给一个"秒传命中"的绿标——用户此刻看到的是"0.3 秒传完 4GB"，这是这个功能最有冲击力的地方。
- **`merging` 单独一个 phase**。`complete` 是服务端要重读整文件算摘要、可能跑几秒的动作，不标出来的话用户以为卡死了。

### 2.3 File 对象不能进响应式 state

这是个会直接跑不起来的设计点，不是风格问题：

```js
// 错误示范
state: () => ({ tasks: [{ file: someFile }] })
```

Vue 的响应式会把 `File` 包成 Proxy。之后 `file.slice(0, 1024).arrayBuffer()` 里的 `this` 是这个 Proxy 而不是原生 `File`，浏览器直接抛 **`TypeError: Illegal invocation`**（`Blob` 系列方法都走这个校验，`FileReader`、`crypto.subtle` 传 `ArrayBuffer` 不受影响）。

所以文件句柄放在 store 外部的一个**普通 `Map`** 里，state 中只存可序列化的元信息（`key / filename / size / lastModified`）：

```js
const handles = new Map();          // 非响应式旁路
function fileOf(task) { return handles.get(task.key); }
```

副作用是"刷新页面后 Map 空了，文件句柄找不回来"——这**不是 bug，是浏览器安全模型**：网页不可能在你没重新选择的情况下拿到用户磁盘上的文件。想突破只能用 File System Access API（`showOpenFilePicker` + 持久化 handle，且只有 Chromium 系支持）。这一条在面试里经常被追问，见 [Q15](#q15-用户关掉浏览器再打开还能自动续传吗)。

### 2.4 并发、重试、幂等

`utils/pool.js` 提供两个原语：

```js
runPool(tasks, concurrency, signal)   // N 路协程消费同一个队列
withRetry(fn, { retries, baseDelay, signal })
```

- **`runPool` 是"共享队列 + N 个 worker"**，不是 `Promise.all` 分批。分批会产生"木桶效应"：一批 3 个里有 1 个慢，另外 2 路就闲着。共享队列永远是空了就去 `shift()` 一个，带宽吃满。
- **重试只针对可重试错误**。4xx（除 408/429）多半是业务性失败——会话过期、序号非法、摘要不符——重试一百次也不会变好，直接冒泡给用户看真实原因。网络层错误（`fetch` 抛 `TypeError`，没有 `status`）和 5xx 才重试。
- **退避带抖动**：`baseDelay * 2^(n-1) + random*300`。断网恢复的瞬间，几十个分片同时重试会把自己打挂（惊群），抖动把请求摊开。
- **分片上传天然幂等**：每片的路由里带 `index`，服务端按 `parts/{uploadId}/{index}.part` 覆盖写。同一个分片传两次不会重复计数，乱序到达也无所谓。这是分片协议比"单连接流式续传"好写的根本原因——**幂等让你敢重试**。

### 2.5 为什么断点记录用 IndexedDB 而不是 localStorage

| | localStorage | IndexedDB |
| --- | --- | --- |
| API | 同步，主线程阻塞 | 异步、事件驱动 |
| 容量 | 约 5MB | 按磁盘配额，通常几百 MB 起 |
| 数据结构 | 只能字符串，要 JSON.stringify | 结构化对象 + 索引，能 `getAll` |
| 适合 | 一个 base url、几个偏好 | 每条任务一行的任务表 |

这里要存的是"每条上传任务的续传清单"，是结构化多行数据，而且可能在轮询里高频读写——用 localStorage 会同步卡主线程。代码里 `resume.js` 用 `digest` 做 `keyPath`，天然按内容去重，同一文件重复保存就是 `put` 覆盖。

写盘频率也做了节流：每 5 个分片或传完时才 `persist()`，不是每片都写，避免 IndexedDB 事务把主线程挤爆。

### 2.6 进度、速度、剩余时间

**进度按分片数算，不按字节算**：

```js
task.percent = Math.floor(task.uploaded / task.totalChunks * 100);
```

原因：最后一片往往是残缺大小（`size % chunkSize`），按字节算要在最后时刻跳一下；而且服务端 `uploadedChunks` 返回的就是序号列表，按序号最贴合服务端口径。

**速度用 500ms 滑动窗口**，不用全程平均：

```js
if (now - since > 500) {
  task.speed = (transferred - base) * 1000 / (now - since);
  since = now; base = transferred;
}
```

全程平均会把"刚开始的慢速握手"和"后来断网停顿"都摊进去，速度显示永远偏低且不变化，用户以为卡死了。

**下载侧的速度和 ETA 直接用后端 `ProgressInfo.speedBytesPerSecond / remainingSeconds`**，不在前端重复算——后端有真实的分片完成时间与字节数，比前端从 `progress` 轮询差值反推准得多。前端算速度只能算"我发出的字节数"，而分片是并发的，请求排队时间也算在里面。

### 2.7 哈希块大小 ≠ 上传分片大小

这两个数字容易被混成一个，其实是完全独立的两件事：

| | 作用 | 谁定 | 本项目取值 |
| --- | --- | --- | --- |
| `HASH_BLOCK` | 浏览器一次往内存搬多少字节来喂哈希函数 | 纯前端 | 8MB |
| `chunkSize` | 一次 HTTP 请求的体积、服务端一个 `.part` 文件的体积 | 前后端协商（`init` 时确定并回给前端） | 默认 4MB，可在页面调 |

哈希是把文件切块**流式喂给** `spark.append(buffer)`，中间结果只占几十个字节的哈希状态；分片才是真正要落网络、落磁盘的单位。所以哈希块大一点省 IO 次数，分片小一点便于重试（失败的代价小）。

### 2.8 单文件容量上限：由服务端两个配置相乘决定

`init` 之前必须知道这条约束，否则用户上传大文件会拿到一个看不懂的 400：

```java
// IngestService#init
long size = chunkSize > 0 ? Math.min(chunkSize, ingest.getDefaultChunkSize()) : ingest.getDefaultChunkSize();
if (chunks > ingest.getMaxChunkCount()) {
    throw new IllegalArgumentException("分片数过多: " + chunks + " > 10000，请增大 chunkSize");
}
```

结论有两条：

1. **客户端只能要求更小的分片，不能放大**（服务端取 `min`）。所以前端绝不擅自修改 `chunkSize`，
   只把自己期望的值报上去，**真正生效的大小以 `init` 响应里的 `session.chunkSize` 为准**
   （`applySession()` 会用服务端返回值覆盖本地值，后面的切片也用它）。
2. **单文件上限 = 服务端 `default-chunk-size` × `max-chunk-count`**。默认 4MB × 10000 ≈ **40GB**；
   `kosin-example` 里配的是 8MB，所以是 80GB。

那句"请增大 chunkSize"的报错文案其实**误导客户端**——它增大不了，该改的是服务端配置。
前端因此直接把服务端原文显示出来，让运维看一眼就知道要动 `axuu.ferry.ingest.default-chunk-size`，
而不是在界面上演一个"自动优化"然后把失败原因藏起来。
### 2.9 前后端接口契约对照

`src/api/ferry.js` 与后端 Controller 一一对应，没有一处是猜的：

| 前端函数 | HTTP | 后端方法 | 返回 |
| --- | --- | --- | --- |
| `initUpload` | `POST /api/file/upload/init` | `IngestController#init` | `UploadSession`（`instant` 为秒传命中标记） |
| `uploadStatus` | `GET /api/file/upload/{id}` | `#status` | `UploadSession`，**404 → null** |
| `uploadChunk` | `POST /api/file/upload/{id}/chunk?index=N` | `#chunk` | 更新后的 `UploadSession` |
| `completeUpload` | `POST /api/file/upload/{id}/complete` | `#complete` | `FileMeta`；失败 400 `{success:false,message}` |
| `abortUpload` | `DELETE /api/file/upload/{id}` | `#abort` | `{success:bool}` |
| `uploadSingle` | `POST /api/file/upload/single` | `#single` | `FileMeta`（小文件免切片） |
| `checkDigest` | `GET /api/file/check?digest=` | `#check` | `FileMeta` 或 404 |
| `listFiles` | `GET /api/file/list` | `#files` | `FileMeta[]` |
| `listSessions` | `GET /api/file/upload/list` | `#sessions` | `UploadSession[]`（运维排查用） |
| `importLocal` | `POST /api/file/import?filePath=` | `#importLocal` | `FileMeta`，不复制数据只登记索引 |
| `startDownload` | `POST /api/download/start` | `DownloadController#start` | `{taskId,filename,status}` |
| `downloadProgress` | `GET /api/download/{id}/progress` | `#progress` | `ProgressInfo` |
| `downloadStatus` | `GET /api/download/{id}/status` | `#status` | `{status,progress,resumable,error}` 精简版 |
| `pause/resume/cancelDownload` | `POST /api/download/{id}/{verb}` | `#pause` 等 | `{success,message}`，200/404 |
| `listDownloads` | `GET /api/download/list?status=` | `#list` | `ProgressInfo[]` |
| `taskFileUrl` | `GET /api/download/{id}/file?inline=` | `#file` | 支持 `Range`；未完成 **409 + `X-Download-Progress`** |
| `fileIdUrl` | `GET /api/download/file/{fileId}?inline=` | `#byFileId` | 支持 `Range`，仓库文件直接取 |

关键数据结构（字段名照抄后端，前端不做二次改名）：

```js
UploadSession = { uploadId, chunkSize, totalChunks, fileSize, digestAlgorithm,
                  digest, filename, instant, uploadedChunks[], missingChunks[], file }
FileMeta      = { fileId, filename, digest, digestAlgorithm, size, contentType,
                  storagePath, source, originUrl, createdAt, updatedAt }
ProgressInfo  = { taskId, originFilePath, filename, status, progress,   // progress 是 0~100
                  totalBytes, downloadedBytes, speedBytesPerSecond, remainingSeconds, // 不可估算 = -1
                  chunkSize, resumable, completedParts[], fileId, errorMessage }
Status        = PENDING | RUNNING | PAUSED | COMPLETED | CANCELLED | FAILED
```

`progress` 后端刻意统一成 **0~100 而不是 0~1**，`UploadSession.percent` 与 `ProgressInfo.progress` 同量纲——注释里写了原因："免得前端把 1.0 读成 1%"。这种小口径统一能省掉一整类显示 bug。

---

## 三、技术问题与踩坑实录

### 3.1 摘要必须逐字节对齐，差一个字母秒传永不命中

后端 `cn.axuu.ferry.support.Digests#toHex` 的实现是：

```java
sb.append(Character.forDigit((b >> 4) & 0xF, 16));
```

`Character.forDigit` 产出**小写**十六进制。所以前端算完必须也是小写：

- spark-md5 的 `spark.end()` 返回小写 ✅
- 手写 `bytes[i].toString(16).padStart(2,"0")` 也是小写 ✅（但绝不能忘了 `padStart`，`0x0a` 变成 `"a"` 就对不上了）

如果前端图省事 `.toUpperCase()`，结果是：文件真的传完了（因为服务端只做字符串相等比较），但**永远不会命中秒传**，而且不会报任何错——这种"静默失效"最难查。所以 `LibraryPanel` 里保留了一个"秒传探测"输入框，专门用来人工核对。

另一处对齐：前端下拉选的算法必须等于后端 `axuu.ferry.ingest.digest-algorithm`。因为 `complete` 时服务端会用**自己配置的算法**重读整文件算摘要，和客户端传来的 `digest` 比对。前端算 MD5、服务端配 SHA-256 → 每次合并都被判"摘要不符"而丢弃。

### 3.2 `crypto.subtle` 干不了这件事

浏览器原生 Web Crypto 有两个致命限制：

1. **不支持 MD5**（只支持 SHA-1/256/384/512），而后端默认就是 MD5；
2. **没有流式 API**——`crypto.subtle.digest(algo, buffer)` 要求一次性把整个文件读成一个 `ArrayBuffer`。传 4GB 文件就要 4GB 内存，直接 OOM 或崩标签页。

所以 `utils/digest.js` 分了两条路：

```js
return algo === "MD5" ? md5(file, onProgress, signal)      // spark-md5，可增量，任意大小
                      : subtle(file, algo, onProgress, ...)  // 一次性读入，有上限
```

非 MD5 的分支加了 `SUBTLE_LIMIT = 256MB` 的硬门槛，超了**明确报错并给出解决方向**，而不是让浏览器崩掉：

> 浏览器无法流式计算 SHA-256，超过 256MB 的文件请改用 MD5

真要支持大文件 SHA-256，只有三条路：自己实现分块 SHA-256（`MessageDigest` 那种 update/digest 拆开的写法）、把文件交给后端算、或者用 WASM 版哈希库。这是个典型的"平台能力缺口决定依赖选型"的例子。

### 3.3 哈希不能阻塞主线程

4GB 文件算 MD5，即使分块，一口气算完也会让页面僵死十几秒。`md5()` 里两个动作：

```js
const buffer = await file.slice(offset, end).arrayBuffer();  // ① IO 天然是异步的
spark.append(buffer);
await new Promise((r) => setTimeout(r, 0));                   // ② 主动让出一轮事件循环
```

① 保证大文件读取不堵；② 保证浏览器有机会重绘进度条——否则你看到的是"卡在 0% 很久，然后直接跳 100%"。`onProgress` 回调就是配合这个用的。

**为什么没上 Web Worker**：把哈希放 Worker 才是完全正确的做法（主线程 0 占用），但跨线程要么 `postMessage(file.slice())` 拷贝 ArrayBuffer（内存翻倍），要么传 `FileSystemFileHandle` 再在 Worker 里读（只有 Chromium 系支持）。为了不引入第二套文件读取路径，这里选了"主线程 + 让帧"的折中。这是**明确记录的技术债**，见 [六、演进方向](#六已知限制与演进方向)。

### 3.4 Spring 的 multipart 默认值会吃掉你的分片

这是最容易卡住新人的一个：**Spring Boot 默认 `max-file-size` 是 1MB**，而 kosin-ferry 的分片默认 4MB。第一个分片 POST 上去就抛 `SizeLimitExceededException`，而且是 **500**（容器层抛的，没进 Controller），前端只看到一个 `500 Internal Server Error`，完全不知道跟大小有关。

解法在宿主的 yml 里（上面"怎么跑起来"已给出）：`max-file-size` / `max-request-size` 必须 **≥ 分片大小**，留点余量给 multipart 边界。同理 `server.tomcat.max-swallow-size` 在某些版本也要放开。

### 3.5 404 不是错误，是业务语义

后端有两处用 404 表达"正常状态"：

- `GET /file/upload/{uploadId}` 会话不存在 → 404（TTL 2 小时过期了）
- `GET /file/check?digest=` 没命中 → 404（**这恰恰是"需要真传"的正常回答**）

所以 `request()` 里统一把 404 转成 `null` 返回，而不是抛异常：

```js
if (res.status === 404) return null;
```

由调用方决定怎么处理。探测函数把"未命中"当异常抛的话，主流程里就得写一堆 `try/catch` 去区分"网络炸了"和"这文件没见过"——这两种情况的用户提示完全不同。

### 3.6 `fetch` 默认不对 4xx/5xx 抛错

`fetch` 只在网络层失败时 reject，HTTP 状态码错误照样 resolve。而 `complete` 失败时后端返回的是 `400 + {success:false, message:"合并后摘要不符"}`。不检查 `res.ok` 的话，`await api.completeUpload(id)` 会返回一个 JSON 对象，前端当成 `FileMeta` 显示，界面上"上传成功"但 `fileId` 是 `undefined`——**静默错误**。

`request()` 里统一处理：非 2xx 就尝试解析 body 里的 `message` 并抛出带 `status` 的 Error，界面直接把后端原话显示出来（"摘要不符"、"任务已在进行中"这些都是有价值的信息，不能吞）。

### 3.7 暂停后"继续"要重新问服务端，而不是用内存里的差集

一个隐蔽 bug：内存里缓存了 `missingChunks = [3,4,5]`，用户暂停、半小时后再继续，这半小时里可能同一个文件从另一个标签页传完了 3、4。如果按内存清单硬传，就会白传两片，甚至和后端状态打架。

所以 `uploadMissing()` 第一件事是：

```js
let session = await api.uploadStatus(task.uploadId);   // 重新拿权威差集
this.applySession(task, session);
const missing = session.missingChunks.slice();
```

**本地进度只用于显示，续传清单永远以服务端为准。** 这和 2.1 是同一条原则。

### 3.8 未下完就去取文件，宁可 409 也不要给半截文件

`GET /api/download/{id}/file` 在任务没完成时返回 **409 Conflict + `X-Download-Progress` 头**，而不是把残缺的 `.part` 发给客户端。

这个设计值得学：下载一半的文件如果直接发出去，客户端拿到的是一个"看起来成功、校验必炸"的文件，比报错糟糕得多。前端因此把"取回文件"按钮只在 `status === COMPLETED` 时才渲染。

### 3.9 服务重启后任务对象没了，但分片还在

`DownloadManager` 用 `ConcurrentHashMap` 存任务——纯内存，重启即空。但磁盘上 `parts/{taskId}/` 和 `index/registry.json` 都在。

所以后端留了一个入口：`POST /download/start` 允许调用方**自己指定 `taskId`**。控制器里的 `doResume` 分支会判断：任务已存在且已结束 → 复用记录继续推进；不存在 → 按这个 ID 重建任务并从磁盘已完成分片接着下。

前端配合做两件事：

1. 把 `taskId + originFilePath + filename + threads` 存进 `localStorage`，刷新页面能把任务捞回来继续轮询；
2. 轮询时若 `progress` 返回 404，标记 `offline = true`，界面上给出一个明确按钮 **"用原 taskId 重新挂载续传"**，而不是让任务永远卡在 47%。

**这是"内存态易失、磁盘态权威"的标准处理方式**：可重建的索引丢了不算事，只要不可重建的数据（已下载的分片）还在，就该给用户一条继续的路。

### 3.10 Vite 8 的两个不兼容点（Rolldown）

这两个坑都是今天实际踩到的，很有代表性：

**① `manualChunks` 不再接受对象。** Vite 8 底层打包器换成了 Rolldown，配置写成对象会报：

```
TypeError: manualChunks is not a function
```

必须写成函数：

```js
manualChunks: (id) => (id.indexOf("spark-md5") >= 0 ? "digest" : undefined)
```

**② proxy 的 key 少了前导斜杠会静默失效。** 我最初写成：

```js
proxy: { "api": { target: BACKEND } }   // 请求路径是 /api/...，匹配不上
```

结果 `/api/file/list` 并没有被转发，而是落到了 Vite 的 SPA fallback，**返回 200 + index.html**。如果只断言"HTTP 200 就是代理通了"，就会得出代理正常的错误结论。改成 `"/api"` 后立刻变成 502（因为后端确实没起），这才证明请求真的在往外转。

教训：**验证代理/转发是否生效，不能看有没有 200，要看返回的 `Content-Type` 或错误码语义。** SPA fallback 会把所有未匹配路径变成 200 HTML，这是所有前端代理调试的头号干扰源。
---

## 四、面试高频问答

### Q1 两次上传相同的文件，如何确定是同一个？

**唯一可靠的判据是"内容摘要 + 字节数"，不是文件名、不是大小、不是修改时间。**

逐个排除：

| 判据 | 能不能判定"同一个文件" | 原因 |
| --- | --- | --- |
| 文件名 | ❌ | 同名不同内容太常见（`report.pdf`）；改名后同内容又判不出 |
| 文件大小 | ❌ | 改一个字节大小不变；两张同样分辨率的图大小也可能相同 |
| 大小 + 修改时间 | ❌ | 复制文件时间就变了；内容相同的两份备份时间几乎必然不同 |
| **整体摘要（MD5/SHA-256）+ 大小** | ✅ | 内容相同 ⟹ 摘要相同；加上 size 是为了挡住摘要碰撞 |

所以本项目的做法是：`IngestService#init(digest, filename, size, chunkSize)` 用 **`digest` 作为索引主键**查注册表，命中就直接返回 `instant = true` + 已有的 `FileMeta`，一个字节都不用传。`registry.json` 里存的就是 `digest → FileMeta` 的映射。

**摘要算法的选择有讲究：**

- **MD5（后端默认）**：计算快，1GB 大概 1~2 秒。用于"判断两份内容是否相同"这个目的足够，因为碰撞需要**刻意构造**，正常使用不会出现。
- **SHA-256**：慢约 5~10 倍，但抗构造碰撞。如果场景是"防止有人伪造秒传、冒充别人的文件"，必须用它，MD5 是能被人为造出碰撞的。
- **算法必须由服务端定死**，不能让客户端随意声明——否则攻击者可以换一个弱算法来制造碰撞。本项目里 `digestAlgorithm` 是服务端回传给客户端的字段，`complete` 时服务端按自己配置的算法重算。

**工程上更常见的是"两级摘要"**（网盘、git 都是这么做的）：

```
整体摘要 = SHA256( 分片0摘要 ‖ 分片1摘要 ‖ ... )
```

好处是：修改文件中间一小段，只需要重传变化的那一~两片，其他分片服务端已有可以直接搬走；而且客户端可以**并行算分片摘要**，天然适合多核。代价是服务端要多存一片摘要数组。本项目目前是"整体摘要 + 分片落盘"，没做分片级摘要——这是[已知差距](#q7-单个分片本身怎么校验)。

**"采样哈希"是另一种常见答案，但要讲清边界**：只取文件首、尾、中间若干块拼起来算摘要（Vue/某些下载器这么做），优点是毫秒级出结果，缺点**不是密码学意义的唯一标识**——中间内容改了采样不到，还能被人为构造冲突。所以采样只能用于"快速提示可能相同"，最终确认仍然要全量摘要或分片校验。

**同内容、不同文件名**怎么算？本项目 `filename` 参与 `init` 参数但不参与去重主键——存储按 `digest` 索引，`files/{fileId}-{name}` 落盘。也就是说同一内容换名再传，会命中秒传复用同一份数据，展示名各自保留。要不要允许"一名多内容 / 一内容多名"，取决于业务是"文件仓库"还是"对象存储"，面试时值得反问清楚。

### Q2 秒传机制有什么安全和隐私问题？

这题是 Q1 的进阶，能答出来区分度很高。

**核心风险：哈希即凭证（hash is capability）。**

1. **抢注 / 占位攻击**：攻击者先拿一个知名文件的 MD5 调 `init`，服务端若在没有真实内容的情况下就登记这个 digest，后续所有人传同一 MD5 都会"秒传成功"，拿到的却是攻击者塞进来的东西。
   **解法**：`instant` 只能在服务端**已经验证过内容**（有 `FileMeta` + 落盘文件 + `registry.json` 记录）时返回。本项目正是如此——`findByDigest` 查的是已入库文件索引，不是"声明即通过"。
2. **枚举探测**：`GET /file/check?digest=` 相当于一个"这个文件你们有没有"的预言机。拿一份名单（比如某内部文档的 MD5）就能探测它是否在这套系统里存在。
   **解法**：探测接口必须鉴权、限流；更好的是**按租户/用户隔离命名空间**（`digest` 主键加一层 `scope`），A 用户的文件不会被 B 用户探测到。
3. **越权下载**：一旦知道 `fileId` 或 digest 就能取文件，等于把摘要当密码用。
   **解法**：下载走权限判定，`digest` 只能作为"内容标识"，不能作为"访问凭证"。

**当前本项目是"无鉴权的自用 starter"**，所以文档里必须诚实写明：上生产要先加 `scope` + 权限层。面试时主动说出"我知道我这个实现的边界在哪"，比假装没有这个问题好得多。

### Q3 断网了怎么办？

分四层回答：

**① 检测。** 断网时 `fetch` 直接 reject，抛的是 `TypeError`（**没有 `status` 属性**）。这跟服务端返回 5xx 是完全不同的信号，`withRetry` 里靠这个区分：

```js
const retryable = !status || status === 408 || status === 429 || status >= 500;
```

`!status` 就是网络层失败——没连上、DNS 挂了、连接被重置，全都算。

**② 重试。** 指数退避 + 抖动，默认 3 次：

```js
delay = baseDelay * 2^(n-1) + random * 300
```

抖动很关键：断网恢复那一瞬间，队列里可能积压了几十个待传分片，如果都按固定 1s 重试就会同时打出去，把自己或服务端再次打死（惊群）。

**③ 保证已传部分不废。** 这是这套设计最值钱的地方：分片写完才原子改名成 `N.part`，断在中间的 `.part.tmp` 一律不算数。所以断网**不需要任何"回滚"或"补偿"动作**，磁盘状态天然就是正确的。重试时按 `missingChunks` 重新算差集即可。

**④ 用户体验。** `navigator.onLine` + `online` / `offline` 事件：离线时停止轮询并提示"已离线"，恢复的瞬间立刻拉一次 `uploadStatus` / `downloadProgress` 校准真实进度，而不是等下一个定时器周期。

另外要区分"分片传输中断"和"整个任务中断"：单片失败被重试吸收掉，用户完全无感；重试耗尽才把任务标 `error`，并把服务端返回的原始 `message` 显示出来，同时保留 `uploadId` 让用户点"续传"就能接着走——**失败状态绝不能丢掉已完成的进度**。

### Q4 服务端进程崩溃 / 机器重启了怎么办？

**答案分上传和下载两侧，而且两侧机制不同。**

**上传侧：完全不受影响。** 两个持久化点：

- `parts/{uploadId}/{index}.part` —— 已完成的分片在磁盘上
- `index/registry.json` —— 秒传索引，后端**启动时自动加载**

重启后客户端拿同一个 `digest` 调 `init`，服务端的 `findByDigest` 查不到（因为还没传完）就会返回**同一个 `uploadId` 的既有会话**，并且 `uploadedChunks` 是从磁盘实际扫出来的，`missingChunks` 就是差集。客户端什么都不用改，接着传缺的片即可。

**下载侧：内存态会丢。** `DownloadManager` 的任务表是 `ConcurrentHashMap`，进程一死就没了。但磁盘上 `parts/{taskId}/` 的分片还在。所以后端留了 `POST /download/start?taskId=` 让调用方**自带 ID**：命中已结束的旧记录就 `resume`，记录不存在就用这个 ID 重建任务、从磁盘已有分片继续推进。

前端配合见 [3.9](#39-服务重启后任务对象没了但分片还在)：任务清单落 `localStorage`，轮询 404 时标记"后端已重启，任务对象丢失"，给一个"用原 taskId 重新挂载续传"的按钮。

**崩溃一致性靠的是原子改名，不是日志。** 传统做法是写一个进度文件记录"传到第几片了"，但进程在"写完分片、还没更新进度文件"之间崩掉，账本就和磁盘不一致了。本项目反过来：**磁盘上的文件集合就是账本**，不存在需要恢复的第二份状态。这叫 "state on disk, no ledger"，面试时点出这个对比很加分。

### Q5 分片大小怎么定？

不是玄学，是三个约束算出来的：

| 变小的收益 | 变小的代价 |
| --- | --- |
| 重试便宜（只重传一片） | 请求数暴涨，TLS 握手/HTTP 头开销、服务端线程与文件句柄压力 |
| 进度平滑 | 受 `max-chunk-count = 10000` 硬限制 |
| 内存占用小 | 小包碎片化，吞吐受 RTT 限制 |

| 变大的收益 | 变大的代价 |
| --- | --- |
| 吞吐高、请求少 | 失败重试代价大 |
| 分片数少 | 单请求内存与超时风险（`read-timeout`） |
| 进度跳变大，用户以为卡死 | |

**本项目默认 4MB**，理由：4MB × 10000 片 = 单文件约 40GB，覆盖绝大多数场景；4MB 在百兆宽带上传输约 0.3 秒，重试代价可接受；也不会顶到 multipart 的内存峰值。

**更讲究的实现是动态调整**：连续失败就翻倍分片大小（说明链路不稳），连续成功且耗时短就适当缩小（让进度更平滑）。前端界面上留了分片大小输入框，就是为了让这套策略可被手工验证。

另外要记住**分片大小不是客户端说了算**：服务端会取 `min(chunkSize, default-chunk-size)`，单文件上限由服务端两个配置相乘决定，详见 [2.8](#28-单文件容量上限由服务端两个配置相乘决定)。

### Q6 怎么保证合并后的文件是完整的？

三道关：

1. **分片级**：每片写完才原子改名成 `N.part`，所以"存在"就等价于"完整写入"，不存在半截被当成完整的情况。这是 `commit()` 的意义。
2. **会话级**：`complete` 前必须 `missingChunks` 为空，否则服务端拒绝合并。
3. **整文件级（最关键）**：`complete` 时服务端**重新读一遍合并后的完整文件算摘要**，和 `init` 时客户端声明的 `digest` 比对，**不一致就丢弃整个文件**。

所以即使某个分片内容被悄悄写坏（磁盘位翻转、上游代理篡改、客户端 bug 传错片），最终也会被第 3 道拦住，不会产生"看起来传成功了但文件是坏的"这种最恶劣的情况。`IngestService#complete` 的注释写的就是这件事。

代价是服务端要额外读一遍全文件，10GB 大概是秒级到十几秒的 IO——所以前端单独给这个阶段留了 `merging` 状态，不显示成一个卡住的进度条。

**注意**：第 3 道校验只能证明"服务端收到的字节拼起来等于客户端声称的那个摘要"。它证明不了"客户端算的摘要本身就对应正确的原始文件"——那是客户端的责任。要端到端可信，需要客户端把每片的摘要一起报上来（见下一题）。

### Q7 单个分片本身怎么校验

**这是本项目当前明确的一个缺口，也是我会主动在面试里讲的点。**

现在的链路里，分片只有"字节数对不对"和"序号对不对"两个约束，**没有分片级摘要**。所以：

- 客户端内存里那片数据被改坏（bug、OOM 边缘）→ 传上去照样落盘
- 中间有代理/网关改了 body → 同样发现不了
- 只有等到 `complete` 时整文件摘要不符才被拒，**但这时已经不知道是哪一片坏的**，只能整包重传

改进方案（按代价从低到高）：

1. `POST /chunk?index=N&chunkDigest=xxx`，服务端落盘前算一遍比对，不符直接 400 —— 定位到片，立刻重试那一片；
2. `init` 时把**分片摘要数组**一起上传（大文件可以传 `SHA256(片0摘要‖片1摘要‖...)` 作为整体摘要，就是 Q1 说的两级摘要），服务端可以逐片校验、也天然支持"只传变化的片"；
3. 每片落盘后异步复检，把校验做成后台任务，不阻塞上传路径。

方案 1 成本最低、收益最直接，如果要我加，我会先加它。

### Q8 并发上传会不会乱序或重复？

**会乱序，不会出问题——因为分片上传这个操作是幂等的。**

- 每片的 URL 里带 `index`，服务端写 `parts/{uploadId}/{index}.part`，**路径确定 ⟹ 同一 index 的两次请求是覆盖同一文件**，传两次结果和传一次一样；
- 片与片之间**没有顺序依赖**，不需要"第 3 片必须在第 5 片之前到"，所以 N 路并发随便乱序都行；
- 计数不靠"我发出去了几个"，靠服务端返回的 `uploadedChunks` 长度，所以并发下也不会重复计数。

这正是分片协议比"单连接流式断点续传"好写的根本原因：**幂等才敢重试**。反例是"转账"这种不幂等操作，你就必须引入 `Idempotency-Key`。

至于并发数：本项目默认 3 路（浏览器对同域名有 6 路连接上限，留一半给轮询和其他任务），服务端侧要留意的是每个分片一个线程 + 一个文件句柄，并发数上不去往往是句柄和线程池先到顶，不是带宽。

### Q9 断点续传下载和 HTTP `Range` 是什么关系？

两层不同的东西，别混：

- **`Range` 是 HTTP 协议给"单文件续传"的标准机制**：客户端带 `Range: bytes=1048576-`，服务器回 `206 Partial Content` + `Content-Range: bytes 1048576-.../total`；范围非法回 `416 Range Not Satisfiable`；不支持就干脆忽略这个头、回 `200` + 整个文件。
- **分片并发下载是应用层的编排**：把文件按逻辑切成 N 段，每段各自发一个带 `Range` 的请求，落到 `parts/{taskId}/{i}.part`，全部完成后按序拼接。

本项目后端 `RangeResponses.of(...)` 既**生产** `Range` 响应（供浏览器/客户端续传与边下边播），又在下载任务里**消费** `Range`（作为客户端去请求源站）。

两个必讲的坑：

1. **有些服务器会直接忽略 `Range` 头返回整个文件。** 你以为只取了后半段，实际下了一份全量，还把它当第 K 片写进磁盘 → 文件必然损坏。所以后端在探测阶段就要**实测 Range**（README 原文："为什么探测阶段就要实测 Range"）：拿一个 `bytes=0-0` 试探，如果返回 `200` 而不是 `206`，就说明对方不支持，只能退回单线程整文件下载。
2. **`416` 要正确处理**：本地已有分片字节数 ≥ 远端 `Content-Length` 时，说明远端文件变小了（内容变了！），不能简单重试，必须判定"源文件已变更，续传作废"，清掉重来。用 `ETag` / `Last-Modified` 参与校验更稳。
### Q10 上传进度为什么可能不准？

常见原因，按出现频率排：

1. **按字节累加但最后一片是残片**。`size % chunkSize != 0`，最后一片小得多。按片数算就不会跳变——本项目就是这么做的（见 [2.6](#26-进度速度剩余时间)）。
2. **失败重试被重复计数**。第 3 片传失败重试成功，如果你写的是"每收到一个 200 就 +1"，那没问题；但如果写的是"每发出一个请求就 +1"，就会虚高。本项目**只在成功后 `task.uploaded += 1`**。
3. **并发排队时间被算进速度**。3 路并发时，第 4 片在队列里等了 5 秒才开始传，但你把它算成"5 秒传了一片"，速度就假低。所以要按滑动窗口的实际字节增量算，或者干脆用服务端返回的 `speedBytesPerSecond`。
4. **本地乐观更新与服务端真实状态漂移**。断网、页面刷新、多标签页都会漂移。解法是同一条：**以服务端 `uploadedChunks` 为权威**，每次 `uploadStatus` 回来就覆盖本地值。
5. **进度 99% 卡住**。因为 `complete` 要服务端重读整文件复核摘要，这一步没有任何"百分比"可报。所以单独给它一个 `merging` 阶段文案，而不是让进度条停在 99% 装死。

### Q11 为什么不直接用 tus / 分片上传 SDK？

知道轮子存在、并说清为什么不用，比造轮子本身更重要。

| 方案 | 特点 | 为什么本项目没选 |
| --- | --- | --- |
| **tus.io** | 语言无关的续传协议，`Upload-Length` / `Upload-Offset` + `PATCH`，服务端返回 `Location` | 它解决的是**单个上传流的断点续传**（offset 语义），而我们的需求还包括**秒传（按摘要查重）**和**服务端主动下载**。用 tus 还得在它上面再叠一层去重逻辑 |
| **S3 / OSS multipart upload** | `InitiateMultipartUpload` → `UploadPart(ETag)` → `CompleteMultipartUpload`，天然带分片 ETag 校验 | 后端就是自建存储（本地磁盘），没有对象存储。**但本项目的接口语义是刻意和它对齐的**：init / chunk / complete / abort 四个动作一一对应，将来换成真 OSS 只是把 `IngestService` 换个实现 |
| **Uppy / filepond** | 前端整套 UI + 队列 + 重试 | 需要理解底层机制并写文档，引个黑盒就没法讲清楚了；而且它们默认走 tus |

**面试建议的回答姿势**：先说"生产环境我会优先用 tus 或直接上对象存储的 multipart"，再说"我手写是为了搞清协议里每个状态为什么存在"。既显示你了解生态，又显示你有底层能力——比硬说"自己写的更好"可信得多。

### Q12 两个客户端同时上传同一个新文件会怎样？

这是个竞态问题，真实系统一定会遇到：

- 两端拿**同一个 digest** 调 `init` → 服务端会返回**同一个 `uploadId`**（因为会话就是按 digest 组织的）；
- 于是两边的 `missingChunks` 高度重叠，同一批分片被传两次；
- 好消息：**结果仍然正确**。因为分片按 `index` 覆盖写，最后 `complete` 谁先触发谁合并，另一端会拿到"会话不存在"或已完成的 `FileMeta`；
- 坏消息：白传了一倍带宽；以及**如果两边内容其实不同却撞了同一个 digest**（MD5 构造碰撞），就会出现"先到者定义内容"的接管问题。

改进方向，按必要性排：

1. 服务端对 `(uploadId, index)` 加**分段锁或 CAS**，同一分片只接受一次写入；
2. `init` 返回一个 `ownerToken`，`chunk` / `complete` 必须带上，非属主返回 409，明确"一个会话只有一个驱动者"；
3. 客户端拿到"会话已被他人持有"的响应时，退化成**只做探测**（轮询 `GET /upload/{id}` 看进度），不重复上传；
4. 换 SHA-256 消除内容接管的可能。

当前 starter 是单机、`ConcurrentHashMap` 实现，没有做属主控制——这点在 [已知限制](#六已知限制与演进方向) 里写明了。

### Q13 上传会话和临时分片怎么回收？

三条路径，都有，**包括后台清扫**：

| 触发 | 行为 | 位置 |
| --- | --- | --- |
| 定时清扫 | 扫内存会话表，`lastActiveAt` 超过 `session-ttl`（默认 2h）就调 `abort()`，**连带删掉 `parts/{uploadId}/` 分片** | `IngestService#purgeExpired` |
| 惰性回收 | 任何请求进来先检查 TTL，过期就地 `abort()` 并抛"上传会话已超时回收，请重新 init" | `IngestService#require` |
| 客户端主动 | `DELETE /upload/{id}` 立即清（前端"取消并清理"按钮一定调它，暂停不调） | `IngestController#abort` |

清扫周期在自动装配里定死为 `max(60s, sessionTtl / 2)`，所以最坏情况下过期会话会多占半个 TTL 的空间。

**仍然有一个真实缺口**：`purgeExpired()` 遍历的是内存 `sessions` map。如果进程在分片传完之前就崩了、
或者会话是从旧版本进程留下的，重启后 map 是空的，那些 `parts/` 目录就再也扫不到、变成永久孤儿。
补法是启动时对比一次 `parts/` 目录与 `sessions`，把没有归属的目录直接删掉。
`GET /api/file/upload/list` 可以在运行期人工核对，但替代不了这个启动清理。
### Q14 大文件为什么不能一次读进内存？

三个硬限制：

1. **`ArrayBuffer` 有长度上限**，Chrome 系大约 512MB~2GB（随版本和平台变化），Safari 更小。4GB 文件 `file.arrayBuffer()` 直接抛错。
2. **V8 堆内存**不是给这种用途准备的，读进来就是几百 MB 常驻，容易触发标签页崩溃（"Aw, Snap"）。
3. **`FormData.append(name, blob)` 不会拷贝内容**，这点很多人误以为会——所以只要传的是 `File.slice()` 出来的 `Blob`，浏览器可以流式分块发送，内存峰值只等于传输缓冲。

所以正确姿势是**全程持有 `File` 引用 + 按需 `slice()`**：

```js
const blob = file.slice(index * size, Math.min(file.size, (index + 1) * size));
await api.uploadChunk(uploadId, index, blob, signal);   // Blob 惰性，读的时候才拿
```

`File.slice()` 返回的是**对底层磁盘数据的视图**，不复制内容。这也解释了为什么 Q15 里"刷新页面后句柄没了"是个绕不过去的问题。

### Q15 用户关掉浏览器再打开，还能自动续传吗？

**不能自动，需要用户重新选同一个文件。** 这是浏览器安全模型，不是实现缺陷。

原因：网页永远不可能主动读取用户磁盘上的路径。`File` 对象只存在于"用户这次选择"的上下文中，刷新页面就随 JS 环境一起销毁，IndexedDB 里也存不了它（`File` 不在结构化克隆的可存范围内，除非走 File System Access API 的 handle）。

本项目实现的续传路径是：

```
重开页面 → IndexedDB 里有 {digest, uploadId, filename, size, chunkSize, uploaded, totalChunks}
         → 界面上"本机记录的待续传会话"列出这条
         → 用户重新选中同一个文件
         → 前端算出同样的 digest → 匹配到记录 → 直接跳到 init
         → 服务端返回同一 uploadId 和最新 missingChunks → 只补缺口
```

体验上做到的是"重新选一下文件就能接着传，已经传完的 90% 不用重传"，这就是断点续传在浏览器里能达到的最好效果。

**要真正自动化只有一条路**：File System Access API 的 `showOpenFilePicker()` 拿到 `FileSystemFileHandle`，把它存进 IndexedDB（handle 是可结构化克隆的），下次启动 `requestPermission({mode:'read'})` 恢复读权限。这样确实能"不用重新选文件"。代价：只有 Chromium 系（Chrome/Edge/Opera）支持，Firefox 和 Safari 没有，而且用户仍要重新授权一次。面试里能把"标准做法 + 渐进增强方案"两层都说清楚就够了。

### Q16 这些功能怎么测试？

**核心原则：断点续传必须用"真的把进程杀掉"来测，不能只 mock。**

本仓库 `axuu-ferry` 里那 75 项端到端验证（`gradlew :kosin-ferry:verify`）就是这么设计的，跑的是真 HTTP + 真磁盘 + 嵌入式 Tomcat：

| 场景 | 手法 | 断言 |
| --- | --- | --- |
| 分片下载正确性 | 起真 HTTP 服务器喂大文件 | 拼出来的字节与原文件**逐字节相等** |
| 断点续传 | 传到一半**把服务器关掉**，重启后继续 | 已完成的片不重传、最终内容一致 |
| 进程重启恢复 | 新进程重新扫 `parts/` | 续传清单 = 应传 − 磁盘已有，与上一进程无关 |
| 秒传 | 同内容传两次 | 第二次 `instant=true`，请求数为 0 |
| 分片写坏 | 篡改某片内容再 complete | 被摘要复核拒掉，不留半成品 |
| 摘要造假 | 客户端谎报 digest | init 不认 / complete 拒绝 |
| 监听器回调 | 注册 `DownloadTaskListener` | 进度、完成、失败各回调一次 |

前端的验证方式不同：靠 `FERRY_BACKEND` 指到本地后端，手动做"传一半点暂停 / 刷新页面 / 关浏览器再开"，观察 IndexedDB 记录和 `parts/` 目录是否吻合——**磁盘和索引才是真相，界面只是投影**。

### Q17 为什么不用 axios？

不是不能用，是这个场景 `fetch` 够且更薄：

- 需要 `AbortController` 取消在途分片 → `fetch` 原生支持 `signal`，axios 也是包一层 `AbortController`；
- 需要重试与统一错误语义 → 自己 30 行 `withRetry` + `request()`，比装个 `axios-retry` 更可控；
- 上传进度（`onUploadProgress`）是 axios 相对 `fetch` 唯一的真优势——`fetch` 目前拿不到上传字节进度。本项目用**"已完成分片数"代替字节进度**绕开了这点，而且这个口径恰好和服务端一致（见 2.6）。如果要真正的字节级进度，得换 XHR 或用 `Duplex: "half"` + `ReadableStream` 请求体（Chrome 支持，Safari 不行）。

**这一条值得在面试里主动交代**：说明你知道 `fetch` 上传进度的缺陷，也知道对应的规避手段。

### Q18 前后端最容易出问题的约定是什么？

我踩过的都在这，全是"不报错但结果不对"的类型：

| 约定 | 不一致的后果 |
| --- | --- |
| 摘要**十六进制大小写** | 秒传永不命中，无任何报错（见 3.1） |
| 摘要算法由谁决定 | complete 每次都判"摘要不符" |
| `progress` 是 0~100 还是 0~1 | 进度条永远显示 1% 或 10000%——后端特意统一成 0~100 并在注释里写了原因 |
| 时间单位（`createdAt` 毫秒 vs 秒） | 显示成 1970 年 |
| `remainingSeconds = -1` 表示"不可估算" | 界面显示"-1 秒后完成" |
| 404 到底是错误还是业务语义 | 把"没命中秒传"弹成报错 |
| multipart 大小上限 | 500，看不出跟大小有关 |

**结论一句话**：接口契约里最危险的不是"会报错的字段"，而是"能静默跑出错误结果的字段"。所以我在 `api/ferry.js` 里把字段名**照抄后端**、不做二次改名，并把 404/409/`X-Download-Progress` 这些语义显式处理，而不是统一压成"请求失败"。

---

## 五、界面能验什么

| 面板 | 可以直接演示的点 |
| --- | --- |
| 上传与秒传 | 拖一个文件 → 看 `hashing` 进度 → 完成后复制一份改名再传 → **秒传命中**（0 字节传输） |
| 上传与秒传 | 传到 40% 点**暂停** → 刷新页面 → 重选同一文件 → 从 40% 接着走，`missingChunks` 就是剩下的片 |
| 上传与秒传 | 传完立刻在"文件仓库"里看到 `digest`，拿去"秒传探测"能命中 |
| 下载任务 | 填一个公网大文件 URL → 看多线程进度与速度 → 点暂停再恢复 → 已完成分片保留 |
| 下载任务 | 后端重启后再刷新 → 任务显示"后端已重启，任务对象丢失" → 点"用原 taskId 重新挂载续传" |
| 文件仓库 | 进行中会话表：能看到服务端每个会话实际传了几片，和前端显示对得上就是续传逻辑正确的证据 |

---

## 六、已知限制与演进方向

诚实清单，按我认为的优先级：

1. **没有分片级摘要校验**（Q7）。`complete` 才有整文件复核，一片写坏只能整包重传。加 `chunkDigest` 是第一步。
2. **哈希在主线程算**（3.3）。4GB 文件即便让帧也会明显吃一个核。应改成 Web Worker + `FileSystemFileHandle`，或至少把 spark-md5 搬进 Worker 用 `Transferable` 传 `ArrayBuffer`。
3. **没有鉴权与用户隔离**（Q2）。`digest` 目前是全仓库唯一键，等于"哈希即凭证"。上生产必须加 `scope` + 权限层 + 探测接口限流。
4. **上传会话没有属主控制**（Q12）。两端同传一个文件会白耗一倍带宽。
5. **进程崩溃遗留的 `parts/` 目录无人认领**（Q13）：`purgeExpired()` 只遍历内存会话表，重启后 map 为空，那些目录就成了永久孤儿。应补一次启动对账。
6. **拿不到真实字节级上传进度**（Q17）。需要 XHR 回退或 `ReadableStream` 请求体。
7. **多标签页会互相覆盖同一个任务的状态**，`localStorage` / IndexedDB 都是共享的，需要 `BroadcastChannel` 或 Web Locks API 做互斥。
8. **`download.js` 用固定 1 秒轮询**，任务多时请求数线性涨。应当：可见时才轮、无活跃任务时停（已实现）、失败退避、或者改成 SSE / WebSocket 推进度。
9. **没有分片级别的可视化**（哪几片传了、哪几片重过），排查问题时只能看总数，可惜后端 `completedParts` 已经把数据给出来了。

---

## 七、源码索引

| 关注点 | 前端 | 后端 |
| --- | --- | --- |
| 秒传 / 分片 REST | `src/api/ferry.js` | `web/IngestController.java` |
| 会话与差集计算 | `src/stores/upload.js#uploadMissing` | `service/IngestService.java` |
| 分片落盘与原子改名 | —— | `service/impl/LocalFileService.java`、`service/PartSink.java` |
| 摘要算法与 hex 规则 | `src/utils/digest.js` | `support/Digests.java` |
| 下载任务与线程 | `src/stores/download.js` | `service/DownloadManager.java`、`service/abs/DownloadTask.java` |
| 续传入口（自带 taskId） | `src/stores/download.js#reattach` | `web/DownloadController.java#doResume` |
| Range 响应生成 | `src/api/ferry.js#taskFileUrl` | `support/RangeResponses.java` |
| 配置项 | `src/components/SettingsBar.vue` | `config/FerryProperties.java`（前缀 `axuu.ferry`） |
| 端到端验证 | 手动场景见第五节 | `src/verify/java/.../FerryVerify.java`、`FerryWebVerify.java` |

后端跑全部验证：

```bash
gradlew.bat :kosin-ferry:verify      # 40 项核心 + 35 项 Web 装配
```