import { describe, expect, it } from 'vitest';
import { readHealthStatus } from './api';

describe('readHealthStatus', () => {
  it.each([
    [200, 'UP'],
    [200, 'UNKNOWN'],
    [503, 'DOWN'],
    [503, 'OUT_OF_SERVICE'],
  ] as const)('reads HTTP %i with Actuator status %s', (httpStatus, status) => {
    expect(readHealthStatus(httpStatus, { status })).toBe(status);
  });

  it.each([
    [200, '<html>'],
    [200, { status: 'DOWN' }],
    [503, { status: 'UP' }],
    [503, null],
    [500, { status: 'DOWN' }],
  ])('rejects a response that does not match the health contract', (httpStatus, payload) => {
    expect(() => readHealthStatus(httpStatus, payload)).toThrow('Unexpected response');
  });
});
