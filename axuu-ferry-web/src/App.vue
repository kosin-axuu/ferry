<script setup>
import { ref, onMounted, onBeforeUnmount } from "vue";
import SettingsBar from "./components/SettingsBar.vue";
import UploadPanel from "./components/UploadPanel.vue";
import DownloadPanel from "./components/DownloadPanel.vue";
import LibraryPanel from "./components/LibraryPanel.vue";
import { useUploadStore } from "./stores/upload.js";
import { useDownloadStore } from "./stores/download.js";
import { useLibraryStore } from "./stores/library.js";

const tab = ref("upload");
const upload = useUploadStore();
const download = useDownloadStore();
const library = useLibraryStore();

onMounted(() => {
  upload.loadSaved();
  download.hydrate();
  library.refresh();
});

onBeforeUnmount(() => download.stopPolling());
</script>

<template>
  <div class="app">
    <header class="top">
      <h1>kosin-ferry 控制台</h1>
      <span class="tag">大文件分片上传 / 秒传 / 断点续传 / 服务端下载</span>
      <SettingsBar />
    </header>

    <nav class="tabs">
      <button :class="{ on: tab === 'upload' }" @click="tab = 'upload'">上传与秒传</button>
      <button :class="{ on: tab === 'download' }" @click="tab = 'download'">下载任务</button>
      <button :class="{ on: tab === 'library' }" @click="tab = 'library'">文件仓库</button>
    </nav>

    <UploadPanel v-show="tab === 'upload'" />
    <DownloadPanel v-show="tab === 'download'" />
    <LibraryPanel v-show="tab === 'library'" :active="tab === 'library'" />
  </div>
</template>