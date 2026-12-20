import '@fontsource-variable/manrope';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { lazy, StrictMode, Suspense } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter, Route, Routes } from 'react-router';
import { LoadingState } from './ui/primitives';
import './styles.css';

const Landing = lazy(() => import('./App').then(module => ({ default: module.App })));
const Directory = lazy(() => import('./discovery/Directory').then(module => ({ default: module.Directory })));
const Account = lazy(() => import('./account/WorkspaceRoutes').then(module => ({ default: module.WorkspaceRoutes })));
const queryClient = new QueryClient();

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <BrowserRouter>
        <Suspense fallback={<main className="shell"><LoadingState label="Opening HealthBridge…" /></main>}>
          <Routes>
            <Route index element={<Landing />} />
            <Route path="discovery/*" element={<Directory />} />
            <Route path="*" element={<Account />} />
          </Routes>
        </Suspense>
      </BrowserRouter>
    </QueryClientProvider>
  </StrictMode>,
);
