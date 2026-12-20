import assert from "node:assert/strict";

const base = new URL(process.argv[2] ?? "http://127.0.0.1:18080");
const get = path => fetch(new URL(path, base), {redirect: "manual", signal: AbortSignal.timeout(10000)});

const home = await get("/");
assert.equal(home.status, 200);
assert.match(home.headers.get("content-security-policy") ?? "", /frame-ancestors 'none'/);
assert.equal(home.headers.get("x-content-type-options"), "nosniff");
assert.equal(home.headers.get("referrer-policy"), "no-referrer");
if (base.protocol === "https:") assert.match(home.headers.get("strict-transport-security") ?? "", /max-age=/);
const html = await home.text();
assert.match(html, /HealthBridge/);
const script = html.match(/<script[^>]*src="(\/assets\/[^"<>]+\.js)"/);
assert.ok(script);
const asset = await get(script[1]);
assert.equal(asset.status, 200);
assert.match(asset.headers.get("cache-control") ?? "", /immutable/);
assert.equal((await get("/assets/absent.js")).status, 404);
assert.match(await (await get("/admin/system")).text(), /id="root"/);
assert.match(await (await get("/discovery/doctors")).text(), /id="root"/);

const readiness = await get("/api/v1/health/readiness");
assert.equal(readiness.status, 200);
assert.deepEqual(await readiness.json(), {status: "UP"});
const doctors = await get("/api/v1/doctors?size=1");
assert.equal(doctors.status, 200);
assert.ok(Array.isArray(await doctors.json()));
const otherOrigin = await fetch(new URL("/api/v1/doctors?size=1", base), {
  headers: {Origin: "https://unapproved.example.test"}, signal: AbortSignal.timeout(10000),
});
assert.equal(otherOrigin.headers.get("access-control-allow-origin"), null);
await otherOrigin.body?.cancel();
assert.ok([401, 403].includes((await get("/api/v1/admin/system/health")).status));
assert.ok([401, 403].includes((await get("/api/v1/prometheus")).status));
assert.equal((await get("/swagger-ui/index.html")).status, 404);
console.log(`Release HTTP checks passed at ${base.origin}.`);
