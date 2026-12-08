// REST 客户端。所有路径都相对 base（默认 "/api"，开发期由 Vite dev proxy 转发到后端）。
// 与后端契约一一对应：cn.axuu.ferry.web.IngestController / DownloadController。
const LS_KEY = "ferry.api.base";

export function getBase() {
  return localStorage.getItem(LS_KEY) || "/api";
}

export function setBase(value) {
  const v = String(value || "").trim().replace(/\/+$/, "");
  localStorage.setItem(LS_KEY, v || "/api");
}

function url(path, query) {
  const u = getBase() + path;
  if (!query) return u;
  const qs = new URLSearchParams();
  Object.entries(query).forEach((entry) => {
    const k = entry[0];
    const v = entry[1];
    if (v !== undefined && v !== null && v !== "") qs.append(k, String(v));
  });
  const s = qs.toString();
  return s ? u + "?" + s : u;
}

// 后端在合并失败 / 摘要不符时返回 400 + {success:false,message}，这里统一抛成 Error 供上层显示。
// 404 一律当作"没有这个资源"返回 null，让调用方自己决定是提示还是忽略。
async function request(method, path, opts) {
  const o = opts || {};
  const res = await fetch(url(path, o.query), {
    method,
    body: o.body,
    signal: o.signal,
    headers: o.headers,
  });
  if (o.raw) return res;
  if (res.status === 404) return null;
  if (!res.ok) {
    let message = res.status + " " + res.statusText;
    try {
      const data = await res.json();
      if (data && data.message) message = data.message;
    } catch (e) {
      /* 响应体不是 JSON，保留状态码信息即可 */
    }
    const err = new Error(message);
    err.status = res.status;
    throw err;
  }
  if (res.status === 204) return null;
  return res.json();
}

/* ---------------- 秒传与分片上传：/api/file/** ---------------- */

export function initUpload(payload) {
  return request("POST", "/file/upload/init", { query: payload });
}

export function uploadStatus(uploadId) {
  return request("GET", "/file/upload/" + encodeURIComponent(uploadId));
}

export function uploadChunk(uploadId, index, blob, signal) {
  const fd = new FormData();
  // part 名必须是 chunk，后端用的是 @RequestPart("chunk")
  fd.append("chunk", blob, String(index));
  return request("POST", "/file/upload/" + encodeURIComponent(uploadId) + "/chunk", {
    query: { index },
    body: fd,
    signal,
  });
}

export function completeUpload(uploadId) {
  return request("POST", "/file/upload/" + encodeURIComponent(uploadId) + "/complete");
}

export function abortUpload(uploadId) {
  return request("DELETE", "/file/upload/" + encodeURIComponent(uploadId));
}

export function uploadSingle(file, filename) {
  const fd = new FormData();
  fd.append("file", file, file.name);
  return request("POST", "/file/upload/single", { query: { filename }, body: fd });
}

export function checkDigest(digest) {
  return request("GET", "/file/check", { query: { digest } });
}

export function listFiles() {
  return request("GET", "/file/list");
}

export function listSessions() {
  return request("GET", "/file/upload/list");
}

export function importLocal(filePath, filename) {
  return request("POST", "/file/import", { query: { filePath, filename } });
}

/* ---------------- 服务端下载任务：/api/download/** ---------------- */

export function startDownload(payload) {
  return request("POST", "/download/start", { query: payload });
}

export function downloadProgress(id) {
  return request("GET", "/download/" + encodeURIComponent(id) + "/progress");
}

export function downloadStatus(id) {
  return request("GET", "/download/" + encodeURIComponent(id) + "/status");
}

export function pauseDownload(id) {
  return request("POST", "/download/" + encodeURIComponent(id) + "/pause");
}

export function resumeDownload(id) {
  return request("POST", "/download/" + encodeURIComponent(id) + "/resume");
}

export function cancelDownload(id) {
  return request("POST", "/download/" + encodeURIComponent(id) + "/cancel");
}

export function removeDownload(id) {
  return request("DELETE", "/download/" + encodeURIComponent(id));
}

export function listDownloads(status) {
  return request("GET", "/download/list", { query: { status } });
}

// 浏览器侧真正取文件的两条链接：任务维度 / 文件维度，都支持 Range。
export function taskFileUrl(id, inline) {
  return url("/download/" + encodeURIComponent(id) + "/file", { inline: inline ? "true" : "false" });
}

export function fileIdUrl(fileId, inline) {
  return url("/download/file/" + encodeURIComponent(fileId), { inline: inline ? "true" : "false" });
}