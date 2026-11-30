import { useQuery } from '@tanstack/react-query';
import { Activity, RefreshCw } from 'lucide-react';
import { getHealth, type HealthStatus } from './api';

const statusCopy: Record<HealthStatus, { label: string; description: string; tone: string }> = {
  UP: { label: 'Operational', description: 'The API and its database connection are healthy.', tone: 'healthy' },
  DOWN: { label: 'Service degraded', description: 'The backend reported that a health check failed.', tone: 'problem' },
  OUT_OF_SERVICE: { label: 'Out of service', description: 'The API reported that it is temporarily out of service.', tone: 'problem' },
  UNKNOWN: { label: 'Status unknown', description: 'The API responded without a confirmed health status.', tone: 'pending' },
};

const errorCopy = {
  label: 'Unable to check',
  description: 'A valid health response could not be retrieved. Check that the backend is running and try again.',
  tone: 'problem',
};

export function HealthPanel() {
  const health = useQuery({
    queryKey: ['health'],
    queryFn: ({ signal }) => getHealth(signal),
    networkMode: 'always',
    retry: false,
    staleTime: 15_000,
    refetchInterval: 30_000,
  });

  const status = health.isPending
    ? { label: 'Checking', description: 'Waiting for a response from the HealthBridge API.', tone: 'pending' }
    : health.isError || !health.data
      ? errorCopy
      : statusCopy[health.data];
  const checkedAt = health.isError ? health.errorUpdatedAt : health.dataUpdatedAt;

  return (
    <section className="health-section" id="system-status" aria-labelledby="system-status-title">
      <div className="health-heading">
        <div className="status-icon" aria-hidden="true"><Activity size={22} /></div>
        <div>
          <h2 id="system-status-title">System status</h2>
          <p>Live connectivity check for the HealthBridge backend.</p>
        </div>
      </div>
      <div className="health-result">
        <div aria-live="polite" aria-atomic="true" className="health-message">
          <p className="status-label" data-tone={status.tone}>{status.label}</p>
          <p>{status.description}</p>
          {checkedAt > 0 && (
            <p className="last-checked">
              Last checked <time dateTime={new Date(checkedAt).toISOString()}>
                {new Date(checkedAt).toLocaleTimeString(undefined, { hour: 'numeric', minute: '2-digit', second: '2-digit' })}
              </time>
            </p>
          )}
        </div>
        <button className="button button-outline" disabled={health.isFetching} onClick={() => void health.refetch()}>
          <RefreshCw size={16} aria-hidden="true" className={health.isFetching ? 'spinning' : undefined} />
          Refresh status
        </button>
      </div>
    </section>
  );
}
