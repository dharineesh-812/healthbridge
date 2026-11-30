// @vitest-environment jsdom
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { getHealth } from './api';
import { HealthPanel } from './HealthPanel';

vi.mock('./api', () => ({ getHealth: vi.fn() }));

function renderPanel() {
  const client = new QueryClient();
  render(
    <QueryClientProvider client={client}>
      <HealthPanel />
    </QueryClientProvider>,
  );
}

afterEach(() => {
  cleanup();
  vi.resetAllMocks();
});

describe('HealthPanel', () => {
  it('loads the backend health and refreshes it on request', async () => {
    vi.mocked(getHealth).mockResolvedValueOnce('UP').mockResolvedValueOnce('DOWN');
    renderPanel();

    expect(screen.getByText('Checking')).toBeTruthy();
    await screen.findByText('Operational');
    fireEvent.click(screen.getByRole('button', { name: 'Refresh status' }));

    expect(await screen.findByText('Service degraded')).toBeTruthy();
    expect(getHealth).toHaveBeenCalledTimes(2);
  });

  it('shows a connection error and lets the visitor recover', async () => {
    vi.mocked(getHealth).mockRejectedValueOnce(new Error('offline')).mockResolvedValueOnce('UP');
    renderPanel();

    await screen.findByText('Unable to check');
    fireEvent.click(screen.getByRole('button', { name: 'Refresh status' }));

    expect(await screen.findByText('Operational')).toBeTruthy();
  });
});
