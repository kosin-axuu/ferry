<script setup>
import { ref, watch } from "vue";
import { useLibraryStore } from "../stores/library.js";
import { bytes, time } from "../utils/format.js";

const props = defineProps({ active: Boolean });
const store = useLibraryStore();
const checkDigest = ref("");
const importPath = ref("");
const importName = ref("");
const importError = ref("");

watch(() => props.active, (v) => { if (v && !store.files.length) store.refresh(); });

async function doImport() {
  importError.value = "";
  try {
    await store.importLocal(importPath.value.trim(), importName.value.trim());
    importPath.value = "";
    importName.value = "";
  } catch (e) {
    importError.value = (e && e.message) || String(e);
  }
}
</script>

<template>
  <section class="card">
    <h2>文件仓库</h2>
    <div class="row">
      <button class="ghost" @click="store.refresh()">刷新</button>
      <input v-model="store.keyword" placeholder="按文件名或摘要过滤" style="flex:1;min-width:180px" />
      <span class="muted">共 {{ store.files.length }} 个文件，{{ store.sessions.length }} 个进行中的上传会话</span>
    </div>
    <div v-if="store.error" class="err-text">{{ store.error }}</div>

    <div class="row" style="margin-top:10px">
      <input v-model="checkDigest" placeholder="粘贴一个摘要，问服务端有没有" style="flex:1;min-width:220px" />
      <button class="ghost" @click="store.check(checkDigest)">秒传探测</button>
    </div>
    <div v-if="store.checking" class="meta" style="margin-top:6px">
      命中：{{ store.checking.filename }} · {{ bytes(store.checking.size) }} ·
      {{ store.checking.digestAlgorithm }} · 入库于 {{ time(store.checking.createdAt) }}
    </div>
    <div v-else-if="checkDigest && store.checking === null && store.error" class="meta">未命中</div>

    <div class="row" style="margin-top:10px">
      <input v-model="importPath" placeholder="服务器本机绝对路径，纳入秒传索引但不复制数据" style="flex:1;min-width:240px" />
      <input v-model="importName" placeholder="展示文件名（可选）" style="width:170px" />
      <button class="ghost" @click="doImport">导入</button>
    </div>
    <div v-if="importError" class="err-text">{{ importError }}</div>

    <table style="margin-top:14px">
      <thead>
        <tr><th>文件名</th><th class="num">大小</th><th>摘要</th><th>来源</th><th>入库时间</th><th></th></tr>
      </thead>
      <tbody>
        <tr v-for="f in store.filtered" :key="f.fileId">
          <td>{{ f.filename }}</td>
          <td class="num">{{ bytes(f.size) }}</td>
          <td class="muted" style="font-size:11px">{{ f.digestAlgorithm }} {{ (f.digest || '').slice(0, 12) }}…</td>
          <td class="muted">{{ f.source }}</td>
          <td class="muted">{{ time(f.createdAt) }}</td>
          <td>
            <a :href="store.url(f)">下载</a>
            <a :href="store.previewUrl(f)" style="margin-left:8px">预览</a>
          </td>
        </tr>
        <tr v-if="!store.filtered.length"><td colspan="6" class="muted">仓库为空</td></tr>
      </tbody>
    </table>

    <div v-if="store.sessions.length" style="margin-top:16px">
      <h2 style="font-size:13px">进行中的上传会话（服务端事实，不是前端猜的）</h2>
      <table>
        <thead><tr><th>uploadId</th><th>文件名</th><th class="num">已传/总片</th><th class="num">进度</th><th>摘要</th></tr></thead>
        <tbody>
          <tr v-for="s in store.sessions" :key="s.uploadId">
            <td class="muted" style="font-size:11px">{{ s.uploadId }}</td>
            <td>{{ s.filename }}</td>
            <td class="num">{{ (s.uploadedChunks || []).length }}/{{ s.totalChunks }}</td>
            <td class="num">{{ s.percent !== undefined ? s.percent : '-' }}%</td>
            <td class="muted" style="font-size:11px">{{ (s.digest || '').slice(0, 12) }}…</td>
          </tr>
        </tbody>
      </table>
    </div>
  </section>
</template>