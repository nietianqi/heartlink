import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

export default defineConfig({
  plugins: [react()],
  resolve: { dedupe: ['react', 'react-dom', 'react-router-dom'] },
  server: { port: 5181, strictPort: true, fs: { allow: ['..'] }, proxy: { '/admin-api': process.env.API ?? 'http://localhost:8181' } },
  build: { target: 'es2022', chunkSizeWarningLimit: 700 },
});
