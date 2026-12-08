// 并发池 + 指数退避重试。分片上传的"同时发几路"和"失败了怎么办"都收敛在这里。

export function sleep(ms, signal) {
  return new Promise((resolve, reject) => {
    if (signal && signal.aborted) return reject(abortError());
    const timer = setTimeout(() => {
      if (signal) signal.removeEventListener("abort", onAbort);
      resolve();
    }, ms);
    function onAbort() {
      clearTimeout(timer);
      reject(abortError());
    }
    if (signal) signal.addEventListener("abort", onAbort, { once: true });
  });
}

export function abortError() {
  const e = new Error("已取消");
  e.name = "AbortError";
  return e;
}

export function isAbort(e) {
  return !!e && (e.name === "AbortError" || /取消|abort/i.test(e.message || ""));
}

// 以 concurrency 路并发跑完一批任务。注意：提交顺序 = 分片顺序，但完成顺序不保证。
// 服务端按 index 落盘、乱序无副作用，这正是分片上传天然幂等的原因。
export async function runPool(tasks, concurrency, signal) {
  const queue = tasks.slice();
  const size = Math.max(1, concurrency || 1);
  const workers = new Array(Math.min(size, queue.length)).fill(0).map(async () => {
    while (queue.length) {
      if (signal && signal.aborted) throw abortError();
      const task = queue.shift();
      await task(signal);
    }
  });
  await Promise.all(workers);
}

// 单个分片的失败重试：指数退避 + 随机抖动，避免恢复瞬间几十个分片同时打后端。
// 4xx（除 408/429）多半是业务性错误（会话不存在、序号非法、摘要不符），重试没意义，直接冒泡。
export async function withRetry(fn, options) {
  const opt = options || {};
  const retries = opt.retries === undefined ? 3 : opt.retries;
  const baseDelay = opt.baseDelay === undefined ? 800 : opt.baseDelay;
  let attempt = 0;
  for (;;) {
    try {
      return await fn(attempt);
    } catch (e) {
      if (isAbort(e)) throw e;
      const status = e && e.status;
      const retryable = !status || status === 408 || status === 429 || status >= 500;
      if (!retryable || attempt >= retries) throw e;
      attempt += 1;
      const delay = baseDelay * Math.pow(2, attempt - 1) + Math.random() * 300;
      await sleep(delay, opt.signal);
    }
  }
}