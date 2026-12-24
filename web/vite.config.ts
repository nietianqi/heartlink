import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

const api = process.env.API ?? 'http://localhost:8180';
export default defineConfig({
  plugins: [react()],
  server: { port: 5180, strictPort: true, fs: { allow: ['..'] }, proxy: { '/api': api, '/ws': { target: api, ws: true } } },
  build: { target: 'es2022', chunkSizeWarningLimit: 700 },
});
