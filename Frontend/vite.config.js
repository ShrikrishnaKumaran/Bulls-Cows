import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

// https://vitejs.dev/config/
export default defineConfig({
  plugins: [react()],
  
  // Build configuration for production
  build: {
    outDir: 'dist',
    sourcemap: false,
    minify: 'terser',
    rollupOptions: {
      output: {
        manualChunks: {
          vendor: ['react', 'react-dom', 'react-router-dom'],
          state: ['zustand'],
          socket: ['socket.io-client'],
        },
      },
    },
  },
  
  // Development server configuration (only used locally)
  server: {
    host: '0.0.0.0',
    port: 5173,
    strictPort: true,
    // Proxy is only for local development - in production, frontend talks directly to backend URL
    proxy: {
      '/api': {
        target: 'http://localhost:5000',
        changeOrigin: true,
        secure: false,
      },
      // The Spring backend runs its Socket.IO server on a separate Netty
      // listener (port 5001), not on the Tomcat port that serves /api.
      '/socket.io': {
        target: 'http://localhost:5001',
        changeOrigin: true,
        secure: false,
        ws: true,
      },
    },
  },
})
