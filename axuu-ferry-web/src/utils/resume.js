// 断点记录持久化在 IndexedDB，而不是 localStorage。
// 原因：localStorage 是同步 API 且有 5MB 配额，写多张任务表会直接卡住主线程；
// IndexedDB 异步、容量按磁盘算，而且我们要存的是"每条任务的续传清单"这种结构化记录。
//
// 存什么：digest / uploadId / filename / size / chunkSize / lastModified / 已完成分片序号。
// 浏览器关掉再打开也还在，这就是"刷新页面继续传"的依据。
const DB_NAME = "kosin-ferry-web";
const STORE = "uploads";
const VERSION = 1;

let dbPromise = null;

function open() {
  if (dbPromise) return dbPromise;
  dbPromise = new Promise((resolve, reject) => {
    const req = indexedDB.open(DB_NAME, VERSION);
    req.onupgradeneeded = () => {
      const db = req.result;
      if (!db.objectStoreNames.contains(STORE)) {
        db.createObjectStore(STORE, { keyPath: "digest" });
      }
    };
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error || new Error("IndexedDB 打开失败"));
  });
  return dbPromise;
}

function tx(mode, run) {
  return open().then((db) => new Promise((resolve, reject) => {
    const t = db.transaction(STORE, mode);
    const store = t.objectStore(STORE);
    let result;
    Promise.resolve(run(store)).then((r) => { result = r; });
    t.oncomplete = () => resolve(result);
    t.onerror = () => reject(t.error || new Error("IndexedDB 事务失败"));
    t.onabort = () => reject(t.error || new Error("IndexedDB 事务被中止"));
  }));
}

export function loadAll() {
  return tx("readonly", (store) => new Promise((resolve) => {
    const req = store.getAll();
    req.onsuccess = () => resolve(req.result || []);
    req.onerror = () => resolve([]);
  }));
}

export function saveRecord(record) {
  return tx("readwrite", (store) => { store.put(record); });
}

export function removeRecord(digest) {
  return tx("readwrite", (store) => { store.delete(digest); });
}

export function clearAll() {
  return tx("readwrite", (store) => { store.clear(); });
}