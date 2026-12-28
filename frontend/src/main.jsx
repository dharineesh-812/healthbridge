import '@fontsource-variable/manrope';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { lazy, StrictMode, Suspense } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter, Route, Routes } from 'react-router';
import { AuthProvider } from './account/AuthContext';
import { LoadingState } from './ui/primitives';
import './styles.css';

const Landing = lazy(() => import('./App').then(module => ({ default: module.App })));
const Directory = lazy(() => import('./discovery/Directory').then(module => ({ default: module.Directory })));
const Account = lazy(() => import('./account/WorkspaceRoutes').then(module => ({ default: module.WorkspaceRoutes })));
const queryClient = new QueryClient();
const rootElement = document.getElementById('root');

if (!rootElement) {
  throw new Error('Root element "#root" not found.');
}

createRoot(rootElement).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <BrowserRouter>
        <AuthProvider>
          <Suspense fallback={<main className="shell"><LoadingState label="Opening HealthBridge…" /></main>}>
            <Routes>
              <Route index element={<Landing />} />
              <Route path="discovery/*" element={<Directory />} />
              <Route path="*" element={<Account />} />
            </Routes>
          </Suspense>
        </AuthProvider>
      </BrowserRouter>
    </QueryClientProvider>
  </StrictMode>,
);
