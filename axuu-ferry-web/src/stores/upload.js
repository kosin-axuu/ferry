import { defineStore } from "pinia";
import * as api from "../api/ferry.js";
import { computeDigest } from "../utils/digest.js";
import { runPool, withRetry, isAbort, abortError } from "../utils/pool.js";
import * as resume from "../utils/resume.js";

// File 对象绝不能放进 Pinia 的 state：Vue 的响应式会把它包成 Proxy，
// 之后 file.slice().arrayBuffer() 里的 this 是 Proxy，浏览器直接抛 Illegal invocation。
// 所以文件句柄单独放在这个非响应式的旁路 Map 里，state 中只存可序列化的元信息。
const handles = new Map();
let seq = 0;

function newTask(file) {
  seq += 1;
  return {
    key: "u" + seq + "-" + Date.now(),
    filename: file.name,
    size: file.size,
    lastModified: file.lastModified || 0,
    phase: "queued", // queued -> hashing -> init -> uploading -> merging -> done | error | paused | cancelled
    digest: "",
    algorithm: "",
    hashProgress: 0,
    uploadId: "",
    chunkSize: 0,
    totalChunks: 0,
    uploaded: 0,
    transferred: 0,
    instant: false,
    percent: 0,
    speed: 0,
    error: "",
    result: null,
    startedAt: 0,
  };
}

export const useUploadStore = defineStore("upload", {
  state: () => ({
    tasks: [],
    concurrency: 3,
    chunkSize: 4 * 1024 * 1024,
    // 分片大小只是"期望值"：服务端会取 min(chunkSize, default-chunk-size)，客户端无权放大。
    // 因此这里不设 maxChunkCount 之类的假旋钮，一切以 init 回传的 session.chunkSize 为准。
    saved: [], // IndexedDB 里的历史断点，用于"没选文件也能看到上次传到哪"
  }),
  actions: {
    async loadSaved() {
      try {
        this.saved = await resume.loadAll();
      } catch (e) {
        this.saved = [];
      }
    },

    matchSaved(task) {
      return this.saved.find((r) => r.digest === task.digest && r.size === task.size) || null;
    },

    addFiles(files) {
      const added = [];
      Array.prototype.forEach.call(files, (file) => {
        const t = newTask(file);
        handles.set(t.key, file);
        this.tasks.push(t);
        added.push(t);
      });
      return added;
    },

    fileOf(task) {
      return handles.get(task.key);
    },

    // 完整流水线：算摘要 -> init（可能秒传）-> 只补缺失分片 -> complete 复核合并
    async run(task) {
      const file = this.fileOf(task);
      if (!file) return;
      task.error = "";
      task.startedAt = Date.now();
      task.controller = new AbortController();
      const signal = task.controller.signal;
      try {
        task.phase = "hashing";
        task.digest = await computeDigest(file, this.algorithm, (p) => { task.hashProgress = p; }, signal);
        task.algorithm = String(this.algorithm || "MD5").toUpperCase();

        task.phase = "init";
        // 服务端是 Math.min(chunkSize, defaultChunkSize)：客户端只能要求更小分片，**无权放大**。
        // 所以这里不能自作主张改数字，只把自己期望的值报上去，真正生效的大小以 init 响应里的
        // session.chunkSize 为准（applySession 会用服务端返回值覆盖本地值）。
        // 单文件上限 = 服务端 default-chunk-size × max-chunk-count，超了会拿到 400 "分片数过多"，
        // 要改的是服务端配置而不是前端。
        task.chunkSize = task.chunkSize || this.chunkSize;
        const session = await withRetry(
          () => api.initUpload({
            digest: task.digest,
            filename: task.filename,
            size: task.size,
            chunkSize: task.chunkSize || this.chunkSize,
          }),
          { signal }
        );
        this.applySession(task, session);

        // 秒传命中：服务端已有同摘要文件，网络一个字节都不用传
        if (session.instant) {
          task.instant = true;
          task.phase = "done";
          task.percent = 100;
          task.result = session.file;
          await resume.removeRecord(task.digest);
          await this.loadSaved();
          return;
        }

        await this.uploadMissing(task, file, signal);

        task.phase = "merging";
        const meta = await api.completeUpload(task.uploadId);
        task.result = meta;
        task.percent = 100;
        task.phase = "done";
        await resume.removeRecord(task.digest);
        await this.loadSaved();
      } catch (e) {
        if (isAbort(e)) {
          task.phase = task.cancelled ? "cancelled" : "paused";
        } else {
          task.phase = "error";
          task.error = (e && e.message) || String(e);
        }
      }
    },

    // 服务端返回的 missingChunks 是续传的唯一事实来源：
    // 本地进度只是显示用的乐观估计，真传了哪几片由磁盘上有没有 N.part 决定。
    applySession(task, session) {
      if (!session) return;
      task.uploadId = session.uploadId;
      task.chunkSize = session.chunkSize || task.chunkSize || this.chunkSize;
      task.totalChunks = session.totalChunks || 0;
      task.algorithm = session.digestAlgorithm || task.algorithm;
      task.instant = !!session.instant;
      const done = (session.uploadedChunks || []).length;
      task.uploaded = done;
      task.transferred = Math.min(task.size, done * task.chunkSize);
      if (task.totalChunks) task.percent = Math.floor((done / task.totalChunks) * 100);
    },

    async uploadMissing(task, file, signal) {
      let session = await api.uploadStatus(task.uploadId);
      if (!session) throw new Error("上传会话不存在或已过期，请重新上传");
      this.applySession(task, session);
      const missing = (session.missingChunks || []).slice();
      if (!missing.length) return;

      const size = task.chunkSize;
      let since = Date.now();
      let base = task.transferred;

      const tasks = missing.map((index) => async (sig) => {
        const blob = file.slice(index * size, Math.min(file.size, (index + 1) * size));
        await withRetry(() => api.uploadChunk(task.uploadId, index, blob, sig), { signal: sig });
        task.uploaded += 1;
        task.transferred = Math.min(file.size, task.transferred + blob.size);
        if (task.totalChunks) task.percent = Math.floor((task.uploaded / task.totalChunks) * 100);
        const now = Date.now();
        if (now - since > 500) {
          task.speed = Math.round(((task.transferred - base) * 1000) / (now - since));
          since = now;
          base = task.transferred;
        }
        if (task.uploaded % 5 === 0 || task.uploaded === task.totalChunks) await this.persist(task);
      });

      task.phase = "uploading";
      await runPool(tasks, this.concurrency, signal);
    },

    async persist(task) {
      if (!task.uploadId || !task.digest) return;
      await resume.saveRecord({
        digest: task.digest,
        algorithm: task.algorithm,
        uploadId: task.uploadId,
        filename: task.filename,
        size: task.size,
        chunkSize: task.chunkSize,
        totalChunks: task.totalChunks,
        uploaded: task.uploaded,
        lastModified: task.lastModified,
        updatedAt: Date.now(),
      });
    },

    // 暂停：掐断在途请求，但绝不删服务端的会话与已传分片
    pause(task) {
      if (task.phase === "uploading" || task.phase === "hashing" || task.phase === "init") {
        task.controller && task.controller.abort();
        task.phase = "paused";
      }
    },

    async resume(task) {
      if (task.phase === "done") return;
      task.cancelled = false;
      await this.run(task);
    },

    // 取消：除了中断请求，还要调 DELETE 让服务端清掉已传分片，避免占着暂存目录
    async cancel(task) {
      task.cancelled = true;
      task.controller && task.controller.abort();
      if (task.uploadId) {
        try { await api.abortUpload(task.uploadId); } catch (e) { /* 会话可能已经结束 */ }
        await resume.removeRecord(task.digest).catch(() => {});
      }
      task.phase = "cancelled";
      await this.loadSaved();
    },

    drop(task) {
      this.tasks = this.tasks.filter((t) => t !== task);
      handles.delete(task.key);
    },
  },
});

