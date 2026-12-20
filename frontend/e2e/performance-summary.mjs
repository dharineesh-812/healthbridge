export function reportPerformance(phase, name, samples, elapsed, concurrency) {
  if (!samples.length) throw new Error(`No samples collected for ${name}`);
  const durations = samples.map(sample => sample.ms).sort((a, b) => a - b);
  const round = value => Number(value.toFixed(2));
  const percentile = value => round(durations[Math.ceil(durations.length * value) - 1]);
  console.log(JSON.stringify({
    phase, name, requests: samples.length, concurrency,
    averageMs: round(durations.reduce((a, b) => a + b, 0) / samples.length),
    medianMs: percentile(.5), p95Ms: percentile(.95), p99Ms: percentile(.99),
    requestsPerSecond: round(samples.length * 1000 / elapsed),
    errors: samples.filter(sample => !sample.ok).length,
  }));
}

export function trackBrowserPost(page, path, label) {
  const phase = process.env.HEALTHBRIDGE_WORKFLOW_BENCHMARK;
  if (!phase) return () => {};
  const samples = [];
  page.on("requestfinished", request => {
    if (request.method() !== "POST" || !path.test(new URL(request.url()).pathname)) return;
    const timing = request.timing();
    samples.push({ ms: timing.responseEnd, ok: request.existingResponse()?.ok() ?? false });
  });
  return () => {
    // Use the sum of HTTP spans because the browser pauses for UI actions between samples.
    reportPerformance(phase, label, samples, samples.reduce((total, sample) => total + sample.ms, 0), 1);
  };
}
