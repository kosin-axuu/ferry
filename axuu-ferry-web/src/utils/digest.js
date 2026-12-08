import SparkMD5 from "spark-md5";
import { abortError } from "./pool.js";

// 关键认知：哈希用的读取块大小（HASH_BLOCK）与"上传分片大小"（chunkSize）是两件独立的事。
// 前者只决定浏览器一次往内存搬多少字节，后者是网络请求粒度与后端落盘粒度，两者互不影响。
const HASH_BLOCK = 8 * 1024 * 1024;

// Web Crypto 只提供 crypto.subtle.digest(buffer) 这种一次性接口，没有流式 API。
// 所以非 MD5 的算法只能整文件读进内存，超过这个上限就直接拒绝，而不是把浏览器 OOM 掉。
const SUBTLE_LIMIT = 256 * 1024 * 1024;

export const ALGORITHMS = ["MD5", "SHA-1", "SHA-256", "SHA-512"];

// 返回小写十六进制字符串，与后端 cn.axuu.ferry.support.Digests.toHex 完全一致；
// 大小写差一个字符，秒传就永远命不中。
export async function computeDigest(file, algorithm, onProgress, signal) {
  const algo = String(algorithm || "MD5").toUpperCase();
  return algo === "MD5" ? md5(file, onProgress, signal) : subtle(file, algo, onProgress, signal);
}

async function md5(file, onProgress, signal) {
  const spark = new SparkMD5.ArrayBuffer();
  const total = file.size;
  let offset = 0;
  if (total === 0) return spark.end();
  while (offset < total) {
    if (signal && signal.aborted) throw abortError();
    const end = Math.min(offset + HASH_BLOCK, total);
    const buffer = await file.slice(offset, end).arrayBuffer();
    spark.append(buffer);
    offset = end;
    if (onProgress) onProgress(Math.floor((offset / total) * 100));
    // File.slice + arrayBuffer 已经是异步的，这里再让出一轮事件循环，
    // 保证进度条能真正重绘，而不是算完一口气跳到 100%。
    await new Promise((resolve) => setTimeout(resolve, 0));
  }
  return spark.end();
}

async function subtle(file, algo, onProgress, signal) {
  if (file.size > SUBTLE_LIMIT) {
    throw new Error(
      "浏览器无法流式计算 " + algo + "，超过 " + Math.floor(SUBTLE_LIMIT / 1024 / 1024) +
      "MB 的文件请改用 MD5，或把后端 axuu.ferry.ingest.digest-algorithm 设为 MD5"
    );
  }
  if (onProgress) onProgress(5);
  const buffer = await file.arrayBuffer();
  if (signal && signal.aborted) throw abortError();
  const digest = await crypto.subtle.digest(algo, buffer);
  if (onProgress) onProgress(100);
  const bytes = new Uint8Array(digest);
  let hex = "";
  for (let i = 0; i < bytes.length; i += 1) hex += bytes[i].toString(16).padStart(2, "0");
  return hex;
}