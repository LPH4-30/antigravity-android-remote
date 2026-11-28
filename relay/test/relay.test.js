import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { WebSocket } from 'ws';
import { createRelayServer } from '../src/server.js';

function createTempDir() {
  return fs.mkdtempSync(path.join(os.tmpdir(), 'agy-relay-test-'));
}

test('Relay server: email owner registration, signup lock, host creation, HTTP/WS proxy, and 1-tap connect', async (t) => {
  const dataDir = createTempDir();
  const relay = createRelayServer({
    port: 0,
    host: '127.0.0.1',
    publicUrl: 'https://remoteagy.myzixi.xyz',
    dataDir,
    allowSignup: false,
  });
  const { port } = await relay.start();
  const baseUrl = `http://127.0.0.1:${port}`;
  t.after(async () => {
    await relay.stop();
    fs.rmSync(dataDir, { recursive: true, force: true });
  });

  // 1. Health check
  const healthRes = await fetch(`${baseUrl}/health`);
  assert.equal(healthRes.status, 200);
  const health = await healthRes.json();
  assert.equal(health.ok, true);
  assert.equal(health.publicUrl, 'https://remoteagy.myzixi.xyz');
  assert.equal(health.allowSignup, true); // First owner allowed

  // 2. First user registration succeeds
  const regRes = await fetch(`${baseUrl}/api/auth/register`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ email: 'owner@myzixi.xyz', password: 'password123', displayName: 'Owner' }),
  });
  assert.equal(regRes.status, 200);
  const { token: userToken, user } = await regRes.json();
  assert.ok(userToken.startsWith('agy_u_'));
  assert.equal(user.email, 'owner@myzixi.xyz');

  // 3. Second stranger registration blocked when allowSignup=false
  const reg2Res = await fetch(`${baseUrl}/api/auth/register`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ email: 'stranger@example.com', password: 'password123' }),
  });
  assert.equal(reg2Res.status, 403);

  // 4. Create bound PC host
  const createHostRes = await fetch(`${baseUrl}/api/hosts`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${userToken}`,
    },
    body: JSON.stringify({ name: '家用台式机' }),
  });
  assert.equal(createHostRes.status, 200);
  const { host, hostToken } = await createHostRes.json();
  assert.equal(host.name, '家用台式机');
  assert.equal(host.online, false);
  assert.ok(hostToken.startsWith('agy_h_'));

  // 5. Simulate PC Bridge connecting over /ws/host reverse tunnel
  const hostWs = new WebSocket(`ws://127.0.0.1:${port}/ws/host`, {
    headers: { Authorization: `Bearer ${hostToken}` },
  });
  t.after(() => hostWs.close());

  hostWs.on('message', (raw) => {
    const msg = JSON.parse(raw.toString('utf8'));
    if (msg.type === 'relay.welcome') {
      hostWs.send(
        JSON.stringify({
          type: 'host.hello',
          name: '家用台式机',
          lanUrl: 'http://192.168.0.102:38472',
          platform: 'win32',
          engine: 'desktop-api',
        })
      );
    } else if (msg.type === 'http.req') {
      const payload = JSON.stringify({ echoedPath: msg.path, method: msg.method });
      hostWs.send(
        JSON.stringify({
          type: 'http.res',
          id: msg.id,
          status: 200,
          headers: { 'content-type': 'application/json' },
          bodyBase64: Buffer.from(payload).toString('base64'),
        })
      );
    } else if (msg.type === 'ctrl.mintToken') {
      hostWs.send(
        JSON.stringify({
          type: 'ctrl.res',
          id: msg.id,
          result: {
            token: 'bridge_minted_token_xyz',
            lanUrl: 'http://192.168.0.102:38472',
          },
        })
      );
    } else if (msg.type === 'ws.msg') {
      hostWs.send(
        JSON.stringify({
          type: 'ws.msg',
          connId: msg.connId,
          isBinary: false,
          data: `echo:${msg.data}`,
        })
      );
    }
  });

  await new Promise((resolve, reject) => {
    hostWs.once('open', resolve);
    hostWs.once('error', reject);
  });

  // Give host.hello a tick to process
  await new Promise((r) => setTimeout(r, 80));

  // 6. Verify host appears online with LAN URL & relayBaseUrl
  const hostsRes = await fetch(`${baseUrl}/api/hosts`, {
    headers: { Authorization: `Bearer ${userToken}` },
  });
  const { hosts } = await hostsRes.json();
  assert.equal(hosts.length, 1);
  assert.equal(hosts[0].online, true);
  assert.equal(hosts[0].lanUrl, 'http://192.168.0.102:38472');
  assert.equal(hosts[0].relayBaseUrl, `https://remoteagy.myzixi.xyz/h/${host.id}`);

  // 7. Verify 1-tap connect mints bridge token
  const connRes = await fetch(`${baseUrl}/api/hosts/${host.id}/connect`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${userToken}`,
    },
    body: JSON.stringify({ deviceName: 'Xiaomi 13 Pro' }),
  });
  assert.equal(connRes.status, 200);
  const connData = await connRes.json();
  assert.equal(connData.token, 'bridge_minted_token_xyz');
  assert.equal(connData.lanUrl, 'http://192.168.0.102:38472');

  // 8. Verify transparent HTTP proxy through /h/:hostId/*
  const proxyRes = await fetch(`${baseUrl}/h/${host.id}/api/health?foo=bar`);
  assert.equal(proxyRes.status, 200);
  const proxyJson = await proxyRes.json();
  assert.equal(proxyJson.echoedPath, '/api/health?foo=bar');

  // 9. Verify transparent WebSocket proxy through /h/:hostId/ws
  const clientWs = new WebSocket(`ws://127.0.0.1:${port}/h/${host.id}/ws?token=bridge_minted_token_xyz`);
  t.after(() => clientWs.close());
  const reply = await new Promise((resolve, reject) => {
    clientWs.once('open', () => clientWs.send('ping-from-phone'));
    clientWs.once('message', (data) => resolve(data.toString('utf8')));
    clientWs.once('error', reject);
  });
  assert.equal(reply, 'echo:ping-from-phone');
});
