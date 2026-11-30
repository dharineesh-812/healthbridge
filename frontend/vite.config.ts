import tailwindcss from '@tailwindcss/vite';
import react from '@vitejs/plugin-react';
import { defineConfig, loadEnv } from 'vite';

export default defineConfig(({ mode }) => {
  const { HEALTHBRIDGE_API_TARGET } = loadEnv(mode, process.cwd(), 'HEALTHBRIDGE_');
  const proxy = {
    '/api': { target: HEALTHBRIDGE_API_TARGET || 'http://127.0.0.1:8080' },
  };

  return {
    plugins: [react(), tailwindcss()],
    server: { proxy },
    preview: { proxy },
  };
});
