import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import i18n from './i18n-plugin.ts';

const api = process.env.API ?? 'http://localhost:8180';
export default defineConfig({
  plugins: [i18n(), react()],
  server: { port: 5180, strictPort: true, fs: { allow: ['..'] }, proxy: { '/api': api, '/ws': { target: api, ws: true } } },
  build: { target: 'es2022', chunkSizeWarningLimit: 700 },
});
