import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';

async function endpoint(t, { readyAfter = 0, docsStatus = 200 } = {}) {
  const requests = [];
  let probes = 0;
  const server = createServer((req, res) => {
    requests.push(req.url);
    if (req.url === '/q/health/ready') {
      const up = ++probes > readyAfter;
      res.writeHead(up ? 200 : 503, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ status: up ? 'UP' : 'DOWN' }));
    } else {
      res.writeHead(docsStatus); res.end('technical endpoint');
    }
  });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => new Promise(resolve => server.close(resolve)));
  return { url: `http://127.0.0.1:${server.address().port}`, requests };
}
function smoke(api, realtime, timeout) {
  return new Promise((resolve, reject) => {
    const child = spawn('bash', [fileURLToPath(new URL('./smoke.sh', import.meta.url))], {
      env: { ...process.env, SMOKE_API_URL: api.url, SMOKE_REALTIME_URL: realtime.url, SMOKE_TIMEOUT_SECONDS: String(timeout) },
      signal: AbortSignal.timeout(12000),
    });
    let output = '';
    child.stdout.on('data', chunk => output += chunk);
    child.stderr.on('data', chunk => output += chunk);
    child.once('error', reject);
    child.once('close', code => resolve({ code, output }));
  });
}
test('waits through initial 503 responses and checks OpenAPI/Swagger on both services', async t => {
  const api = await endpoint(t, { readyAfter: 2 });
  const realtime = await endpoint(t, { readyAfter: 1 });
  const result = await smoke(api, realtime, 8);
  assert.equal(result.code, 0, result.output);
  for (const service of [api, realtime]) {
    assert.ok(service.requests.includes('/q/openapi'));
    assert.ok(service.requests.includes('/q/swagger-ui/'));
  }
});
test('fails within the deadline and preserves the DOWN response if readiness never recovers', async t => {
  const api = await endpoint(t, { readyAfter: Infinity });
  const realtime = await endpoint(t);
  const result = await smoke(api, realtime, 2);
  assert.equal(result.code, 1);
  assert.match(result.output, /HTTP 503/);
  assert.match(result.output, /DOWN/);
  assert.ok(!api.requests.includes('/q/openapi'));
});
test('still fails when Swagger/OpenAPI is unavailable after readiness succeeds', async t => {
  const api = await endpoint(t, { docsStatus: 404 });
  const realtime = await endpoint(t);
  const result = await smoke(api, realtime, 3);
  assert.equal(result.code, 22, result.output);
});
