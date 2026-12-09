import { defineStore } from "pinia";
import * as api from "../api/ferry.js";

// 仓库视图：已入库文件、进行中的上传会话、以及"给我服务器上一个本地路径，
// 我把它纳入秒传索引而不复制数据"的 import 能力。
export const useLibraryStore = defineStore("library", {
  state: () => ({
    files: [],
    sessions: [],
    keyword: "",
    checking: null,
    busy: false,
    error: "",
  }),
  getters: {
    filtered(state) {
      const k = state.keyword.trim().toLowerCase();
      if (!k) return state.files;
      return state.files.filter((f) =>
        String(f.filename || "").toLowerCase().indexOf(k) >= 0 ||
        String(f.digest || "").toLowerCase().indexOf(k) >= 0
      );
    },
  },
  actions: {
    async refresh() {
      this.busy = true;
      this.error = "";
      try {
        this.files = (await api.listFiles()) || [];
        this.sessions = (await api.listSessions()) || [];
      } catch (e) {
        this.error = (e && e.message) || String(e);
      } finally {
        this.busy = false;
      }
    },
    async check(digest) {
      this.checking = null;
      this.error = "";
      try {
        this.checking = await api.checkDigest(String(digest || "").trim());
      } catch (e) {
        this.error = (e && e.message) || String(e);
      }
    },
    async importLocal(filePath, filename) {
      this.error = "";
      const r = await api.importLocal(filePath, filename || undefined);
      await this.refresh();
      return r;
    },
    url(file) {
      return api.fileIdUrl(file.fileId, false);
    },
    previewUrl(file) {
      return api.fileIdUrl(file.fileId, true);
    },
  },
});