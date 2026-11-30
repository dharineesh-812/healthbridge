import axios from 'axios';

export type HealthStatus = 'UP' | 'DOWN' | 'OUT_OF_SERVICE' | 'UNKNOWN';

export function readHealthStatus(httpStatus: number, data: unknown): HealthStatus {
  const status = typeof data === 'object' && data !== null && 'status' in data
    ? data.status
    : undefined;

  if (httpStatus === 200 && (status === 'UP' || status === 'UNKNOWN')) {
    return status;
  }

  if (httpStatus === 503 && (status === 'DOWN' || status === 'OUT_OF_SERVICE')) {
    return status;
  }

  throw new Error('Unexpected response from the HealthBridge health endpoint.');
}

export async function getHealth(signal: AbortSignal): Promise<HealthStatus> {
  const { status, data } = await axios.get<unknown>('/api/v1/health', {
    signal,
    timeout: 6000,
    validateStatus: (code) => code === 200 || code === 503,
  });

  return readHealthStatus(status, data);
}
