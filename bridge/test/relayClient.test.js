import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { createBridgeServer } from '../src/server.js';
import { createRelayServer } from '../../relay/src/server.js';

function tmpDir(prefix) {
  return fs.mkdtempSync(path.join(os.tmpdir(), prefix));
}

test('Bridge <-> Relay end-to-end: persistent tunnel, 1-tap connect, and proxied /api/server/info', async (t) => {
  const relayDir = tmpDir('agy-e2e-relay-');
  const bridgeDir = tmpDir('agy-e2e-bridge-');
  const relay = createRelayServer({
    port: 0,
    host: '127.0.0.1',
    publicUrl: 'https://remoteagy.myzixi.xyz',
    dataDir: relayDir,
    allowSignup: true,
  });
  const { port: relayPort } = await relay.start();
  const relayLocalUrl = `http://127.0.0.1:${relayPort}`;

  const regRes = await fetch(`${relayLocalUrl}/api/auth/register`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ email: 'me@myzixi.xyz', password: 'secret-password' }),
  });
  const { token: userToken } = await regRes.json();

  const hostRes = await fetch(`${relayLocalUrl}/api/hosts`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${userToken}`,
    },
    body: JSON.stringify({ name: 'Windows 主机' }),
  });
  const { host, hostToken } = await hostRes.json();

  const bridge = createBridgeServer({
    port: 0,
    host: '127.0.0.1',
    dataDir: bridgeDir,
    driver: 'mock',
    workspaces: [bridgeDir],
    watchWorkspaces: false,
    discoverDesktopProjects: false,
    relayUrl: relayLocalUrl,
    relayHostToken: hostToken,
    relayHostName: 'Windows 主机',
  });
  await bridge.start();
  const publicUrl = await bridge.relayClient.waitForReady(5000);
  assert.equal(publicUrl, `${relayLocalUrl}/h/${host.id}`);

  t.after(async () => {
    await bridge.stop();
    await relay.stop();
    fs.rmSync(relayDir, { recursive: true, force: true });
    fs.rmSync(bridgeDir, { recursive: true, force: true });
  });

  // 1-tap connect from authenticated mobile user mints a real local Bridge token
  const connRes = await fetch(`${relayLocalUrl}/api/hosts/${host.id}/connect`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${userToken}`,
    },
    body: JSON.stringify({ deviceName: 'Xiaomi 13 Pro' }),
  });
  assert.equal(connRes.status, 200);
  const { token: bridgeToken } = await connRes.json();
  assert.ok(bridgeToken.startsWith('agb_'));

  // Mobile uses that Bridge token through the Relay HTTP proxy to call /api/server/info
  const infoRes = await fetch(`${relayLocalUrl}/h/${host.id}/api/server/info`, {
    headers: { Authorization: `Bearer ${bridgeToken}` },
  });
  assert.equal(infoRes.status, 200);
  const info = await infoRes.json();
  assert.equal(info.remoteUrl, `${relayLocalUrl}/h/${host.id}`);
  assert.equal(info.tunnel.mode, 'self-hosted-relay');
  assert.equal(info.tunnel.status, 'connected');
});
