import '@fontsource-variable/manrope';
import '@fontsource/instrument-serif/latin-400.css';
import '@fontsource/instrument-serif/latin-400-italic.css';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { App } from './App';
import { Portal } from './account/Portal';
import { Directory } from './discovery/Directory';
import { DiscoveryTools } from './discovery/Management';
import { AppointmentNavigation, AppointmentPage, Appointments } from './appointment/AppointmentPages';
import './styles.css';

const queryClient = new QueryClient();

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      {location.pathname === '/' ? <App /> : location.pathname.startsWith('/discovery/') ? <Directory /> : <Portal
        extension={user => <><DiscoveryTools user={user} />{(user.role === 'DOCTOR' || user.role === 'ADMIN') && <Appointments role={user.role} dashboard />}</>}
        navigation={user => <AppointmentNavigation user={user} />}
        page={(user, path) => <AppointmentPage user={user} path={path} />}
      />}
    </QueryClientProvider>
  </StrictMode>,
);
