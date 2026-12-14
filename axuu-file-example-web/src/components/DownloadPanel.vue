<script setup>
import { ref } from "vue";
import { useDownloadStore } from "../stores/download.js";
import { bytes, speed, eta } from "../utils/format.js";

const store = useDownloadStore();
const originFilePath = ref("");
const filename = ref("");

async function submit() {
  if (!originFilePath.value.trim()) return;
  await store.start({
    originFilePath: originFilePath.value.trim(),
    filename: filename.value.trim(),
    threads: store.threads,
  });
  originFilePath.value = "";
  filename.value = "";
}
</script>

<template>
  <section class="card">
    <h2>服务端下载任务</h2>
    <div class="muted" style="font-size:12px;margin-bottom:10px">
      <code>originFilePath</code> 既可以是 http(s) 地址，也可以是服务器本机路径 —— 后端
      <code>DownloadManager</code> 按各工厂的 <code>supports()</code> 自动路由，调用方不用区分。
      分片先写 <code>N.part.tmp</code>，提交时原子改名成 <code>N.part</code>，所以"磁盘上有 N.part"就等价于"这一片完整可信"。
    </div>

    <div class="row">
      <label class="f" style="flex:1">来源地址或本机路径
        <input v-model="originFilePath" placeholder="https://... 或 /data/big.iso" />
      </label>
      <label class="f">保存文件名
        <input v-model="filename" style="width:160px" />
      </label>
      <label class="f">线程
        <input v-model.number="store.threads" type="number" min="1" max="16" style="width:64px" />
      </label>
      <button class="act" style="align-self:flex-end" @click="submit">发起下载</button>
    </div>
    <div v-if="store.error" class="err-text">{{ store.error }}</div>

    <div v-if="!store.tasks.length" class="muted" style="margin-top:14px">还没有任务。</div>

    <div v-for="t in store.tasks" :key="t.taskId" class="task">
      <div class="row">
        <span class="name">{{ t.filename || t.taskId }}</span>
        <span class="badge" :class="{ run: t.status === 'RUNNING', err: t.status === 'FAILED' }">{{ t.status }}</span>
        <span class="badge" v-if="t.offline">后端已重启，任务对象丢失</span>
        <span class="muted">{{ Math.round(t.progress || 0) }}%</span>
      </div>

      <div class="bar" :class="{ done: t.status === 'COMPLETED', err: t.status === 'FAILED' }">
        <i :style="{ width: (t.progress || 0) + '%' }"></i>
      </div>
      <div class="meta">
        {{ bytes(t.downloadedBytes) }} / {{ bytes(t.totalBytes) }} · {{ speed(t.speed) }} · 剩余 {{ eta(t.remainingSeconds) }}
        · 已完成分片 {{ (t.completedParts || []).length }}
        <span v-if="t.chunkSize">· 片 {{ bytes(t.chunkSize) }}</span>
      </div>
      <div class="meta" style="word-break:break-all">{{ t.originFilePath }}</div>
      <div v-if="t.errorMessage" class="err-text">{{ t.errorMessage }}</div>

      <div class="row" style="margin-top:6px">
        <button class="ghost" v-if="t.status === 'RUNNING' || t.status === 'PENDING'" @click="store.act(t, 'pause')">暂停</button>
        <button class="ghost" v-if="t.status === 'PAUSED'" @click="store.act(t, 'resume')">继续</button>
        <button class="ghost" v-if="t.offline" @click="store.reattach(t)">用原 taskId 重新挂载续传</button>
        <button class="ghost" @click="store.act(t, 'cancel')">取消并删除内容</button>
        <button class="ghost" @click="store.remove(t)">从列表移除</button>
        <a v-if="t.status === 'COMPLETED'" class="act" style="text-decoration:none" :href="store.fileUrl(t)">取回文件</a>
      </div>
    </div>
  </section>
</template>