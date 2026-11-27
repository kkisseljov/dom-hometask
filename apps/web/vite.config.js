import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  server: {
    strictPort: true,
    proxy: {
      '/api/v2/': {
        target: 'https://dragonsofmugloar.com',
        changeOrigin: true,
        timeout: 15000,
        proxyTimeout: 12000,
      },
    },
  },
})
