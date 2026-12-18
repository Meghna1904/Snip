import { performance } from 'node:perf_hooks';

const base = new URL(process.argv[2] ?? 'http://localhost:8080');
const concurrency = Number(process.argv[3] ?? 20);
const requests = Number(process.argv[4] ?? 1000);
const destination = 'https://example.com/snip-load-test';

if (!Number.isSafeInteger(concurrency) || !Number.isSafeInteger(requests) || concurrency < 1 || requests < concurrency) {
  throw new Error('Use positive integers with request count at least as large as concurrency.');
}

async function request(path, options) {
  return fetch(new URL(path, base), { signal: AbortSignal.timeout(10_000), ...options });
}

async function readJson(response, expectedStatus) {
  if (response.status !== expectedStatus) {
    throw new Error(`Expected HTTP ${expectedStatus}, got ${response.status}: ${await response.text()}`);
  }
  return response.json();
}

const response = await request('/api/shorten', {
  method: 'POST',
  headers: { 'Content-Type': 'application/json' },
  body: JSON.stringify({ originalUrl: destination }),
});
const { shortUrl } = await readJson(response, 201);
const path = new URL(shortUrl).pathname;
const analyticsPath = `/api/analytics/${path.split('/').at(-1)}`;

async function redirect() {
  const response = await request(path, { redirect: 'manual' });
  const location = response.headers.get('location');
  await response.arrayBuffer();
  if (response.status !== 302 || location !== destination) {
    throw new Error(`HTTP ${response.status}, Location ${location}`);
  }
}

const warmup = 20;
for (let i = 0; i < warmup; i += 1) await redirect();
const { clickCount: before } = await readJson(await request(analyticsPath), 200);

const latencies = [];
const errors = new Map();
let issued = 0;
const started = performance.now();

async function worker() {
  while (issued < requests) {
    issued += 1;
    const sent = performance.now();
    try {
      await redirect();
      latencies.push(performance.now() - sent);
    } catch (error) {
      errors.set(error.message, (errors.get(error.message) ?? 0) + 1);
    }
  }
}

await Promise.all(Array.from({ length: concurrency }, worker));
const seconds = (performance.now() - started) / 1000;
const { clickCount: after } = await readJson(await request(analyticsPath), 200);
latencies.sort((left, right) => left - right);

function percentile(fraction) {
  return latencies.length === 0 ? null : Number(latencies[Math.ceil(fraction * latencies.length) - 1].toFixed(2));
}

const clicksRecorded = after - before;
const report = {
  measuredAt: new Date().toISOString(),
  baseUrl: base.origin,
  nodeVersion: process.version,
  warmup,
  concurrency,
  requests,
  successfulRedirects: latencies.length,
  failedRedirects: requests - latencies.length,
  clicksRecorded,
  durationSeconds: Number(seconds.toFixed(3)),
  successfulRedirectsPerSecond: Number((latencies.length / seconds).toFixed(2)),
  latencyMs: { p50: percentile(0.5), p95: percentile(0.95), p99: percentile(0.99) },
  errors: Object.fromEntries(errors),
};
console.log(JSON.stringify(report, null, 2));
if (latencies.length !== requests || clicksRecorded !== requests) process.exitCode = 1;
