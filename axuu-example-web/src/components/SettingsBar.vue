<script setup>
import { ref } from "vue";
import { getBase, setBase } from "../api/ferry.js";
import { useUploadStore } from "../stores/upload.js";
import { ALGORITHMS } from "../utils/digest.js";

const upload = useUploadStore();
const base = ref(getBase());

function apply() {
  setBase(base.value);
  // 改了后端地址就把视图数据重新拉一遍，否则看到的还是上一个后端的仓库
  location.reload();
}
</script>

<template>
  <div class="row" style="margin-left:auto">
    <label class="f">接口地址
      <span class="row">
        <input v-model="base" style="width:170px" placeholder="/api" />
        <button class="ghost" @click="apply">应用</button>
      </span>
    </label>
    <label class="f">摘要算法
      <select v-model="upload.algorithm" style="width:110px">
        <option v-for="a in ALGORITHMS" :key="a" :value="a">{{ a }}</option>
      </select>
    </label>
    <label class="f">分片 MB
      <input v-model.number="upload.chunkSize" type="number" min="1" max="64" style="width:70px"
             @change="upload.chunkSize = Math.max(1, upload.chunkSize || 1) * 1024 * 1024" />
    </label>
    <label class="f">并发
      <input v-model.number="upload.concurrency" type="number" min="1" max="12" style="width:60px" />
    </label>
  </div>
</template>