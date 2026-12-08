import { defineStore } from "pinia";
import * as api from "../api/ferry.js";

// 下载任务的"身份"必须落在本地：后端 DownloadManager 用 ConcurrentHashMap 存任务，
// 进程重启后对象就没了。但已下完的分片在磁盘上，所以只要用同一个 taskId 再调一次
// /download/start，后端会走 doResume 分支复用磁盘状态继续下 —— 这就是重启后续传。
const LS_KEY = "ferry.download.tasks";
const ACTIVE = ["PENDING", "RUNNING"];
const DONE = ["COMPLETED", "CANCELLED", "FAILED"];

let timer = null;
let seq = 0;

function readSaved() {
  try {
    const raw = localStorage.getItem(LS_KEY);
    return raw ? JSON.parse(raw) : [];
  } catch (e) {
    return [];
  }
}

function writeSaved(list) {
  try {
    localStorage.setItem(LS_KEY, JSON.stringify(list));
  } catch (e) {
    /* 配额满就放弃持久化，不影响功能 */
  }
}

export const useDownloadStore = defineStore("download", {
  state: () => ({
    tasks: [],
    threads: 4,
    error: "",
  }),

  getters: {
    activeCount(state) {
      return state.tasks.filter((t) => ACTIVE.indexOf(t.status) >= 0).length;
    },
  },

  actions: {
    // 打开页面时把上次的任务捞回来，能查到的继续跟进度，查不到的标记为"需重新发起"
    hydrate() {
      const saved = readSaved();
      if (!saved.length) return;
      this.tasks = saved.map((t) => Object.assign({}, t, { offline: false }));
      this.refreshAll();
      this.startPolling();
    },

    persist() {
      writeSaved(this.tasks.map((t) => ({
        taskId: t.taskId,
        originFilePath: t.originFilePath,
        filename: t.filename,
        threads: t.threads,
        status: t.status,
        progress: t.progress,
        totalBytes: t.totalBytes,
        downloadedBytes: t.downloadedBytes,
        fileId: t.fileId,
      })));
    },

    async start(payload) {
      this.error = "";
      try {
        const body = await api.startDownload({
          originFilePath: payload.originFilePath,
          filename: payload.filename || undefined,
          threads: payload.threads || undefined,
          taskId: payload.taskId || undefined,
        });
        const found = this.tasks.find((t) => t.taskId === body.taskId);
        const item = found || Object.assign({
          localId: "d" + (++seq),
          originFilePath: payload.originFilePath,
          threads: payload.threads || 0,
          completedParts: [],
          resumable: false,
          offline: false,
        }, body);
        item.status = body.status || "PENDING";
        item.progress = 0;
        item.offline = false;
        if (!found) this.tasks.unshift(item);
        this.persist();
        this.startPolling();
        return item;
      } catch (e) {
        this.error = (e && e.message) || String(e);
        throw e;
      }
    },

    // 服务重启后任务对象丢失：用原来的 taskId 重新发起，后端按磁盘分片续跑
    async reattach(task) {
      return this.start({
        originFilePath: task.originFilePath,
        filename: task.filename,
        threads: task.threads,
        taskId: task.taskId,
      });
    },

    startPolling() {
      if (timer) return;
      timer = setInterval(() => this.refreshAll(), 1000);
    },

    stopPolling() {
      if (timer) { clearInterval(timer); timer = null; }
    },

    async refreshAll() {
      const list = this.tasks.filter((t) => t.taskId);
      if (!list.length) { this.stopPolling(); return; }
      await Promise.all(list.map((t) => this.refreshOne(t)));
      this.persist();
      if (this.tasks.every((t) => DONE.indexOf(t.status) >= 0 || t.offline)) this.stopPolling();
    },

    async refreshOne(task) {
      try {
        const p = await api.downloadProgress(task.taskId);
        if (!p) {
          task.offline = true;
          task.status = "UNKNOWN";
          return;
        }
        task.offline = false;
        task.status = p.status;
        task.progress = Math.round(p.progress || 0);
        task.totalBytes = p.totalBytes || 0;
        task.downloadedBytes = p.downloadedBytes || 0;
        task.speed = p.speedBytesPerSecond || 0;
        task.remainingSeconds = p.remainingSeconds === undefined ? -1 : p.remainingSeconds;
        task.completedParts = p.completedParts || [];
        task.chunkSize = p.chunkSize || 0;
        task.resumable = !!p.resumable;
        task.fileId = p.fileId || "";
        task.errorMessage = p.errorMessage || "";
        task.filename = p.filename || task.filename;
      } catch (e) {
        // 网络抖动不该把任务标死，保留上次数据等下一轮
        if (e && e.status === 404) { task.offline = true; task.status = "UNKNOWN"; }
      }
    },

    async act(task, kind) {
      const call = { pause: api.pauseDownload, resume: api.resumeDownload, cancel: api.cancelDownload }[kind];
      try {
        const r = await call(task.taskId);
        task.notice = r && r.message;
        await this.refreshOne(task);
        this.persist();
        if (kind === "resume") this.startPolling();
        return r;
      } catch (e) {
        task.errorMessage = (e && e.message) || String(e);
      }
    },

    async remove(task) {
      try { await api.removeDownload(task.taskId); } catch (e) { /* 记录可能已经不在内存里 */ }
      this.tasks = this.tasks.filter((t) => t !== task);
      this.persist();
    },

    fileUrl(task) {
      return api.taskFileUrl(task.taskId, false);
    },
  },
});