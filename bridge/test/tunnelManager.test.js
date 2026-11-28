import test from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { TunnelManager, extractTryCloudflareUrl } from '../src/tunnelManager.js';
import { createBridgeServer } from '../src/server.js';
import { buildPairingUri } from '../src/qr.js';

function createFakeChild() {
  const child = new EventEmitter();
  child.stdout = new EventEmitter();
  child.stderr = new EventEmitter();
  child.exitCode = null;
  child.killed = false;
  child.kill = (signal = 'SIGTERM') => {
    child.killed = true;
    child.exitCode = 0;
    queueMicrotask(() => {
      child.emit('exit', 0, signal);
      child.emit('close', 0, signal);
    });
    return true;
  };
  return child;
}

async function api(baseUrl, method, reqPath, { token, body, headers = {} } = {}) {
  const reqHeaders = { ...headers };
  if (token) reqHeaders.Authorization = `Bearer ${token}`;
  if (body !== undefined) reqHeaders['Content-Type'] = 'application/json';

  const res = await fetch(`${baseUrl}${reqPath}`, {
    method,
    headers: reqHeaders,
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });
  const text = await res.text();
  let json = null;
  try {
    json = JSON.parse(text);
  } catch {
    json = text;
  }
  return { status: res.status, json };
}

test('extractTryCloudflareUrl parses Quick Tunnel URL from cloudflared stderr output', () => {
  const sampleStderr = `
2026-11-28T13:20:01Z INF +--------------------------------------------------------------------------------------------+
2026-11-28T13:20:01Z INF |  Your quick Tunnel has been created! Visit it at (it may take some time to be reachable):  |
2026-11-28T13:20:01Z INF |  https://antigravity-test-123.trycloudflare.com                                            |
2026-11-28T13:20:01Z INF +--------------------------------------------------------------------------------------------+
`;
  assert.equal(
    extractTryCloudflareUrl(sampleStderr),
    'https://antigravity-test-123.trycloudflare.com'
  );
  assert.equal(extractTryCloudflareUrl('no url here'), null);
  assert.equal(extractTryCloudflareUrl('https://example.com'), null);
});

test('TunnelManager handles Quick Tunnel URL parsing, auto-restart backoff, and clean stop', async () => {
  const spawned = [];
  const spawnFn = (bin, args) => {
    const child = createFakeChild();
    spawned.push({ bin, args, child });
    return child;
  };

  const tm = new TunnelManager({
    enabled: true,
    localPort: 38472,
    spawnFn,
    backoffInitialMs: 30,
    backoffMaxMs: 60,
  });

  assert.equal(tm.getStatus().enabled, true);
  assert.equal(tm.getStatus().mode, 'quick');

  await tm.start();
  assert.equal(tm.getStatus().status, 'starting');
  assert.equal(spawned.length, 1);
  assert.deepEqual(spawned[0].args, [
    'tunnel',
    '--url',
    'http://127.0.0.1:38472',
    '--no-autoupdate',
    '--protocol',
    'http2',
  ]);

  const waitPromise = tm.waitForUrl(2000);
  spawned[0].child.stderr.emit(
    'data',
    Buffer.from('INF | https://quick-one-abc.trycloudflare.com |\n')
  );

  const statusAfterUrl = await waitPromise;
  assert.equal(statusAfterUrl.status, 'connected');
  assert.equal(statusAfterUrl.publicUrl, 'https://quick-one-abc.trycloudflare.com');
  assert.equal(statusAfterUrl.error, null);

  // Unexpected exit triggers reconnecting + restart
  spawned[0].child.exitCode = 1;
  spawned[0].child.emit('exit', 1, null);
  assert.equal(tm.getStatus().status, 'reconnecting');
  assert.equal(tm.getStatus().publicUrl, null);

  await new Promise((r) => setTimeout(r, 80));
  assert.equal(spawned.length, 2);

  spawned[1].child.stderr.emit(
    'data',
    Buffer.from('INF | https://quick-two-xyz.trycloudflare.com |\n')
  );
  assert.equal(tm.getStatus().status, 'connected');
  assert.equal(tm.getStatus().publicUrl, 'https://quick-two-xyz.trycloudflare.com');

  await tm.stop();
  assert.equal(spawned[1].child.killed, true);
  assert.equal(tm.getStatus().status, 'disabled');
});

test('TunnelManager supports Named Tunnel with token and configured REMOTE_PUBLIC_URL', async () => {
  const spawned = [];
  const spawnFn = (bin, args) => {
    const child = createFakeChild();
    spawned.push({ bin, args, child });
    return child;
  };

  const tm = new TunnelManager({
    enabled: false,
    token: 'eyJhIjoiZmFrZXRva2VuIn0=',
    remotePublicUrl: 'https://bridge.example.com/',
    spawnFn,
  });

  assert.equal(tm.getStatus().enabled, true);
  assert.equal(tm.getStatus().mode, 'named');
  assert.equal(tm.getStatus().publicUrl, 'https://bridge.example.com');

  await tm.start();
  assert.deepEqual(spawned[0].args, [
    'tunnel',
    '--no-autoupdate',
    '--protocol',
    'http2',
    'run',
    '--token',
    'eyJhIjoiZmFrZXRva2VuIn0=',
  ]);

  spawned[0].child.stderr.emit(
    'data',
    Buffer.from('2026-11-28T13:20:05Z INF Registered tunnel connection connIndex=0\n')
  );
  assert.equal(tm.getStatus().status, 'connected');
  assert.equal(tm.getStatus().publicUrl, 'https://bridge.example.com');

  await tm.stop();
});

test('buildPairingUri includes optional encoded remote parameter', () => {
  assert.equal(
    buildPairingUri('192.168.0.54', 38472, '123456'),
    'antigravity-remote://pair?host=192.168.0.54&port=38472&code=123456'
  );
  assert.equal(
    buildPairingUri('192.168.0.54', 38472, '123456', 'https://my-box.trycloudflare.com'),
    'antigravity-remote://pair?host=192.168.0.54&port=38472&remote=https%3A%2F%2Fmy-box.trycloudflare.com&code=123456'
  );
});

test('POST /api/pair rate-limits after 5 failed attempts, expires codes after 15m, and GET /api/server/info returns dual URLs', async (t) => {
  const tmpRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'ag-tunnel-test-'));
  const dataDir = path.join(tmpRoot, 'data');
  const brainDir = path.join(tmpRoot, 'brain');
  fs.mkdirSync(dataDir, { recursive: true });
  fs.mkdirSync(brainDir, { recursive: true });

  let fakeNow = Date.parse('2026-11-28T12:00:00.000Z');
  const fakeTunnel = {
    enabled: true,
    setLocalPort() {},
    async start() {},
    async stop() {},
    getStatus() {
      return {
        enabled: true,
        mode: 'quick',
        status: 'connected',
        publicUrl: 'https://live-demo.trycloudflare.com',
        error: null,
      };
    },
  };

  const bridge = createBridgeServer({
    host: '127.0.0.1',
    port: 0,
    dataDir,
    brainDir,
    workspaces: [tmpRoot],
    driver: 'mock',
    watchWorkspaces: false,
    initialCode: '112233',
    nowFn: () => fakeNow,
    tunnelManager: fakeTunnel,
  });

  const { port } = await bridge.start();
  const baseUrl = `http://127.0.0.1:${port}`;

  t.after(async () => {
    await bridge.stop();
    fs.rmSync(tmpRoot, { recursive: true, force: true });
  });

  // /api/health must NOT leak publicUrl or remoteUrl
  const health = await api(baseUrl, 'GET', '/api/health');
  assert.equal(health.status, 200);
  assert.equal('publicUrl' in health.json, false);
  assert.equal('remoteUrl' in health.json, false);
  assert.equal('tunnel' in health.json, false);

  // /api/server/info requires Bearer auth
  const unauthInfo = await api(baseUrl, 'GET', '/api/server/info');
  assert.equal(unauthInfo.status, 401);
  assert.equal(unauthInfo.json.error.code, 'UNAUTHORIZED');

  // 5 failed attempts from same IP -> 6th returns 429 RATE_LIMITED
  for (let i = 0; i < 5; i++) {
    const fail = await api(baseUrl, 'POST', '/api/pair', {
      headers: { 'CF-Connecting-IP': '203.0.113.10' },
      body: { code: '999999' },
    });
    assert.equal(fail.status, 401);
    assert.equal(fail.json.error.code, 'INVALID_PAIRING_CODE');
  }

  const rateLimited = await api(baseUrl, 'POST', '/api/pair', {
    headers: { 'CF-Connecting-IP': '203.0.113.10' },
    body: { code: '112233' },
  });
  assert.equal(rateLimited.status, 429);
  assert.equal(rateLimited.json.error.code, 'RATE_LIMITED');

  // Different IP is not rate limited and receives lanUrl + remoteUrl in serverInfo
  const paired = await api(baseUrl, 'POST', '/api/pair', {
    headers: { 'CF-Connecting-IP': '203.0.113.20' },
    body: { code: '112233', deviceName: 'Remote Phone' },
  });
  assert.equal(paired.status, 200);
  assert.ok(paired.json.token.startsWith('agb_'));
  assert.match(paired.json.serverInfo.lanUrl, new RegExp(`^http://.+:${port}$`));
  assert.equal(paired.json.serverInfo.remoteUrl, 'https://live-demo.trycloudflare.com');

  // Authenticated GET /api/server/info returns dual URLs + tunnel status
  const info = await api(baseUrl, 'GET', '/api/server/info', { token: paired.json.token });
  assert.equal(info.status, 200);
  assert.match(info.json.lanUrl, new RegExp(`^http://.+:${port}$`));
  assert.equal(info.json.remoteUrl, 'https://live-demo.trycloudflare.com');
  assert.deepEqual(info.json.tunnel, {
    enabled: true,
    mode: 'quick',
    status: 'connected',
    publicUrl: 'https://live-demo.trycloudflare.com',
  });

  // Pairing code expires after 15 minutes
  const rotatedCode = bridge.authManager.rotatePairingCode();
  fakeNow += 15 * 60 * 1000 + 1000; // +15m 1s
  const expired = await api(baseUrl, 'POST', '/api/pair', {
    headers: { 'CF-Connecting-IP': '203.0.113.30' },
    body: { code: rotatedCode },
  });
  assert.equal(expired.status, 401);
  assert.equal(expired.json.error.code, 'INVALID_PAIRING_CODE');
});
