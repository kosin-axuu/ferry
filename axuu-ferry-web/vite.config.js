import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

// 后端 kosin-ferry 的宿主应用地址。默认走同源 /api，由下面的 dev proxy 转发，
// 这样开发期不用在后端开 CORS；生产部署时把 /api 反向代理到同一个域名即可。
const BACKEND = process.env.FERRY_BACKEND || 'http://127.0.0.1:8080'

export default defineConfig({
  plugins: [vue()],
  server: {
    port: 5173,
    proxy: {
      '/api': {
        target: BACKEND,
        changeOrigin: true
      }
    }
  },
  build: {
    rollupOptions: {
      output: {
        // Vite 8 的打包器换成了 Rolldown，manualChunks 只接受函数，
        // 传对象会直接报 "manualChunks is not a function"。
        // 这里把 spark-md5 单独切一个 chunk：它体积最大且几乎不改，适合长缓存。
        manualChunks: (id) => (id.indexOf("spark-md5") >= 0 ? "digest" : undefined)
      }
    }
  }
});
