<script setup>
import { ref, computed } from "vue";
import { useUploadStore } from "../stores/upload.js";
import { bytes, speed, time } from "../utils/format.js";

const store = useUploadStore();
const picker = ref(null);
const over = ref(false);

const pending = computed(() => store.tasks.filter((t) => t.phase === "queued"));

function pick() { picker.value && picker.value.click(); }

function onFiles(e) {
  const list = e.target.files || e.dataTransfer.files;
  if (!list || !list.length) return;
  const added = store.addFiles(list);
  added.forEach((t) => store.run(t)); // 选完即开始算摘要，不用手点
  if (e.target.files) e.target.value = "";
}

function startAll() { pending.value.forEach((t) => store.run(t)); }
</script>

<template>
  <section class="card">
    <h2>分片上传 / 秒传</h2>

    <div class="drop" :class="{ over }" @click="pick"
         @dragover.prevent="over = true" @dragleave="over = false"
         @drop.prevent="over = false; onFiles($event)">
      点击选择文件，或把文件拖到这里（可多选）
      <div class="muted" style="font-size:12px;margin-top:6px">
        流程：算摘要 → <code>POST /file/upload/init</code> → 命中秒传即结束；未命中只补 <code>missingChunks</code> → <code>complete</code> 由服务端复核整文件摘要后合并入库
      </div>
    </div>
    <input ref="picker" type="file" multiple hidden @change="onFiles" />

    <div class="row" style="margin-top:12px">
      <button class="act" :disabled="!pending.length" @click="startAll">开始待传任务（{{ pending.length }}）</button>
      <button class="ghost" @click="store.tasks = []">清空列表</button>
      <span class="muted">并发 {{ store.concurrency }} · 分片 {{ bytes(store.chunkSize) }} · 算法 {{ store.algorithm }}</span>
    </div>

    <div v-if="store.saved.length" class="card" style="margin-top:12px;background:#12151c">
      <h2 style="font-size:13px">本机记录的待续传会话（IndexedDB）</h2>
      <div v-for="r in store.saved" :key="r.digest" class="muted" style="font-size:12px">
        {{ r.filename }} · {{ r.uploaded }}/{{ r.totalChunks }} 片 · uploadId {{ r.uploadId }} · {{ time(r.updatedAt) }}
        <span class="badge">重选同一文件即可续传</span>
      </div>
    </div>

    <div v-for="t in store.tasks" :key="t.key" class="task">
      <div class="row">
        <span class="name">{{ t.filename }}</span>
        <span v-if="t.instant" class="badge instant">秒传命中</span>
        <span class="badge" :class="{ run: t.phase === 'uploading', err: t.phase === 'error' }">{{ t.phase }}</span>
        <span class="muted">{{ bytes(t.size) }}</span>
      </div>

      <div v-if="t.phase === 'hashing' || (t.hashProgress > 0 && t.hashProgress < 100)">
        <div class="bar hash"><i :style="{ width: t.hashProgress + '%' }"></i></div>
        <div class="meta">计算 {{ t.algorithm }} 摘要 {{ t.hashProgress }}%</div>
      </div>

      <div v-if="t.digest && !t.instant" class="meta">digest {{ t.digest }}</div>

      <div v-if="t.totalChunks && !t.instant">
        <div class="bar" :class="{ done: t.phase === 'done', err: t.phase === 'error' }">
          <i :style="{ width: t.percent + '%' }"></i>
        </div>
        <div class="meta">
          分片 {{ t.uploaded }}/{{ t.totalChunks }} · {{ t.percent }}% · {{ speed(t.speed) }}
          · uploadId {{ t.uploadId }}
          <span v-if="t.uploaded > 0">（服务端已落盘 {{ t.uploaded }} 片，刷新后可续）</span>
        </div>
      </div>

      <div v-if="t.result" class="meta">
        入库 fileId {{ t.result.fileId }} · {{ t.result.digestAlgorithm }} {{ t.result.digest }}
      </div>
      <div v-if="t.error" class="err-text">{{ t.error }}</div>
      <div v-if="t.notice" class="meta" style="color:#e0a63c">{{ t.notice }}</div>

      <div class="row" style="margin-top:6px">
        <button class="ghost" v-if="t.phase === 'queued' || t.phase === 'error' || t.phase === 'paused'"
                @click="store.run(t)">开始 / 续传</button>
        <button class="ghost" v-if="t.phase === 'uploading'" @click="store.pause(t)">暂停</button>
        <button class="ghost" v-if="t.phase === 'uploading'" @click="store.cancel(t)">取消并清理</button>
        <button class="ghost" @click="store.drop(t)">移除</button>
        <a class="ghost" style="text-decoration:none" v-if="t.result"
           :href="'/api/download/file/' + t.result.fileId">下载回来</a>
      </div>
    </div>
  </section>
</template>