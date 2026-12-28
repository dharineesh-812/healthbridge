import tailwindcss from '@tailwindcss/vite';
import react from '@vitejs/plugin-react';
import { defineConfig, loadEnv } from 'vite';

export default defineConfig(({ mode }) => {
  const { HEALTHBRIDGE_API_TARGET, HEALTHBRIDGE_OAUTH_TARGET } = loadEnv(mode, process.cwd(), 'HEALTHBRIDGE_');
  const proxy = {
    ...(HEALTHBRIDGE_OAUTH_TARGET ? {
      '/api/v1/auth/me': { target: HEALTHBRIDGE_API_TARGET || 'http://127.0.0.1:8082' },
      '/api/v1/auth': { target: HEALTHBRIDGE_OAUTH_TARGET },
      '/oauth2': { target: HEALTHBRIDGE_OAUTH_TARGET },
      '/oauth/': { target: HEALTHBRIDGE_OAUTH_TARGET },
      '/.well-known/openid-configuration': { target: HEALTHBRIDGE_OAUTH_TARGET },
      '/.well-known/oauth-authorization-server': { target: HEALTHBRIDGE_OAUTH_TARGET },
      '/login/oauth2/code': { target: HEALTHBRIDGE_OAUTH_TARGET },
      '/userinfo': { target: HEALTHBRIDGE_OAUTH_TARGET },
      '/connect/logout': { target: HEALTHBRIDGE_OAUTH_TARGET },
    } : {}),
    '/api': { target: HEALTHBRIDGE_API_TARGET || 'http://127.0.0.1:8080' },
  };

  return {
    plugins: [react(), tailwindcss()],
    build: { assetsInlineLimit: 0 },
    server: { proxy },
    preview: { proxy },
  };
});
