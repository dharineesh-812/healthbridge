
import { performance } from "node:perf_hooks";
import { readFile } from "node:fs/promises";
import { request } from "@playwright/test";
import { reportPerformance } from "./performance-summary.mjs";

const base = process.env.HEALTHBRIDGE_URL ?? "http://127.0.0.1:8080";
const requests = Number(process.env.HEALTHBRIDGE_BENCH_REQUESTS ?? 150);
const concurrency = Number(process.env.HEALTHBRIDGE_BENCH_CONCURRENCY ?? 8);
const phase = process.argv[2] ?? "unspecified";
const cold = phase.startsWith("cold");
const routes = cold ? [["doctor search (uncached keys)", "/api/v1/doctors?size=20&sort=name"]] : [
  ["doctor search", "/api/v1/doctors?size=20&sort=name"],
  ["hospital search", "/api/v1/hospitals?size=20&sort=name"],
];

async function cacheStatistics() {
  if (process.env.HEALTHBRIDGE_BENCH_CACHE_STATS !== "1" || new URL(base).hostname !== "127.0.0.1") return null;
  const env = Object.fromEntries((await readFile(new URL("../../.env", import.meta.url), "utf8"))
    .split(/\r?\n/).flatMap(line => {
      const match = /^(HEALTHBRIDGE_ADMIN_(?:EMAIL|PASSWORD))=(.*)$/.exec(line);
      return match ? [[match[1], match[2].trim()]] : [];
    }));
  const api = await request.newContext({baseURL: base});
  try {
    const csrf = await (await api.get("/api/v1/auth/csrf", {failOnStatusCode: true})).json();
    const login = await api.post("/api/v1/auth/login", {failOnStatusCode: true,
      headers: {"X-XSRF-TOKEN": csrf.token},
      data: {email: env.HEALTHBRIDGE_ADMIN_EMAIL, password: env.HEALTHBRIDGE_ADMIN_PASSWORD}});
    const {accessToken} = await login.json();
    return await (await api.get("/api/v1/admin/system/cache/statistics", {failOnStatusCode: true,
      headers: {Authorization: `Bearer ${accessToken}`}})).json();
  } finally {
    await api.dispose();
  }
}

const cacheBefore = await cacheStatistics();
for (const [name, path] of routes) {
  async function sample(url) {
    const start = performance.now();
    const response = await fetch(base + url);
    await response.arrayBuffer();
    return {ms: performance.now()-start, ok: response.ok};
  }
  for (let warmup=0;warmup<20;warmup++) await sample(path);
  // Distinct sub-cent bounds preserve the results for positive-fee synthetic consultations.
  const keyStart = BigInt(Date.now()) * 1000n;
  const samplePath = index => cold ? `${path}&minFee=0.000${keyStart + BigInt(index)}` : path;
  let next=0;
  const results=[];
  const start=performance.now();
  await Promise.all(Array.from({length:concurrency},async () => {
    for (let index=next++;index<requests;index=next++) results.push(await sample(samplePath(index)));
  }));
  reportPerformance(phase, name, results, performance.now()-start, concurrency);
}
if (cacheBefore) {
  const cacheAfter=await cacheStatistics();
  const hits=cacheAfter.hits-cacheBefore.hits;
  const misses=cacheAfter.misses-cacheBefore.misses;
  console.log(JSON.stringify({phase,hits,misses,hitRatio:hits/(hits+misses),
    cacheFailures:cacheAfter.failures-cacheBefore.failures}));
}
