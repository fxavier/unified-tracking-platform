import tailwindcss from '@tailwindcss/vite'
import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

export default defineConfig({
  plugins: [react(), tailwindcss()],
  worker: { format: 'es' },
  server: {
    proxy: { '/api': 'http://localhost:8081', '/actuator/health': 'http://localhost:8081', '/map/': 'http://localhost:8080' },
  },
})
