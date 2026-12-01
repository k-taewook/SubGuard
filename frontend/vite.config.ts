import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// https://vite.dev/config/
export default defineConfig({
  plugins: [react()],
  // 같은 네트워크의 다른 기기도 내 IP:5173으로 접속할 수 있게 모든 주소에서 받는다
  server: { host: true },
})
