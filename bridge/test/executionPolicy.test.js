import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { execFileSync } from 'node:child_process';
import WebSocket from 'ws';
import { createBridgeServer } from '../src/server.js';
import { PY_RUNNER_SCRIPT } from '../src/drivers/pythonSdkDriver.js';

function makeTempDir(prefix) {
  return fs.mkdtempSync(path.join(os.tmpdir(), prefix));
}

async function apiJson(baseUrl, pathname, { method = 'GET', token, body } = {}) {
  const headers = { Accept: 'application/json' };
  if (token) headers.Authorization = `Bearer ${token}`;
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  const res = await fetch(`${baseUrl}${pathname}`, {
    method,
    headers,
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });
  const text = await res.text();
  return { status: res.status, data: text ? JSON.parse(text) : null };
}

function connectWs(baseUrl, token) {
  return new Promise((resolve, reject) => {
    const wsUrl = baseUrl.replace(/^http/, 'ws') + `/ws?token=${encodeURIComponent(token)}`;
    const ws = new WebSocket(wsUrl);
    const events = [];
    ws.on('message', (raw) => {
      try {
        events.push(JSON.parse(raw.toString('utf8')));
      } catch {
        // ignore
      }
    });
    ws.once('open', () => resolve({ ws, events }));
    ws.once('error', reject);
  });
}

async function waitForEvent(events, predicate, timeoutMs = 4000) {
  const started = Date.now();
  while (Date.now() - started < timeoutMs) {
    const found = events.find(predicate);
    if (found) return found;
    await new Promise((r) => setTimeout(r, 25));
  }
  throw new Error('Timed out waiting for WebSocket event');
}

test('PY_RUNNER_SCRIPT compiles cleanly with Python AST parser', () => {
  const pyBin = process.platform === 'win32' ? 'python' : 'python3';
  const out = execFileSync(
    pyBin,
    ['-c', 'import sys; compile(sys.stdin.read(), "py_runner.py", "exec"); print("OK")'],
    { input: PY_RUNNER_SCRIPT, encoding: 'utf8', windowsHide: true }
  );
  assert.equal(out.trim(), 'OK');
});

test('Execution policy defaults to request_review, supports mid-chat switching and remote command approval', async () => {
  const workspaceDir = makeTempDir('agy-policy-ws-');
  const dataDir = makeTempDir('agy-policy-data-');
  const brainDir = makeTempDir('agy-policy-brain-');

  const server = createBridgeServer({
    port: 0,
    host: '127.0.0.1',
    driver: 'mock',
    workspaces: [workspaceDir],
    dataDir,
    brainDir,
    watchWorkspaces: false,
    initialCode: '112233',
  });
  const started = await server.start();

  let wsConn;
  try {
    const baseUrl = `http://127.0.0.1:${started.port}`;

    // 1. Health reports supportsExecutionPolicy: true in mock/sdk driver
    const health = await apiJson(baseUrl, '/api/health');
    assert.equal(health.status, 200);
    assert.equal(health.data.engine.supportsExecutionPolicy, true);

    // 2. Pair device
    const pair = await apiJson(baseUrl, '/api/pair', {
      method: 'POST',
      body: { code: '112233', deviceName: 'PolicyTestPhone' },
    });
    assert.equal(pair.status, 200);
    const token = pair.data.token;

    wsConn = await connectWs(baseUrl, token);

    // 3. New session defaults to request_review
    const created = await apiJson(baseUrl, '/api/sessions', {
      method: 'POST',
      token,
      body: { workspacePath: workspaceDir, title: 'Policy Session' },
    });
    assert.equal(created.status, 201);
    const sessionId = created.data.session.id;
    assert.equal(created.data.session.executionPolicy, 'request_review');
    assert.deepEqual(created.data.session.pendingApprovals, []);

    // 4. Send __approval__ prompt -> pauses and emits session.approval_required
    const send1 = await apiJson(baseUrl, `/api/sessions/${sessionId}/messages`, {
      method: 'POST',
      token,
      body: { content: 'Run check __approval__' },
    });
    assert.equal(send1.status, 202);

    const aprEvt1 = await waitForEvent(
      wsConn.events,
      (e) => e.type === 'session.approval_required' && e.sessionId === sessionId
    );
    const approvalId1 = aprEvt1.payload.approval.id;
    assert.equal(aprEvt1.payload.approval.command, 'git status --short');

    // Verify GET session detail exposes pendingApprovals
    const detailWhileWaiting = await apiJson(baseUrl, `/api/sessions/${sessionId}`, { token });
    assert.equal(detailWhileWaiting.data.session.pendingApprovals.length, 1);
    assert.equal(detailWhileWaiting.data.session.pendingApprovals[0].id, approvalId1);

    // 5. Approve command -> run completes
    const allowRes = await apiJson(baseUrl, `/api/sessions/${sessionId}/approvals/${approvalId1}`, {
      method: 'POST',
      token,
      body: { decision: 'allow' },
    });
    assert.equal(allowRes.status, 200);
    assert.equal(allowRes.data.decision, 'allow');

    await waitForEvent(
      wsConn.events,
      (e) => e.type === 'session.state' && e.sessionId === sessionId && e.payload?.runState === 'completed'
    );

    // 6. Second turn: reject command -> completes with rejection message
    wsConn.events.length = 0;
    const send2 = await apiJson(baseUrl, `/api/sessions/${sessionId}/messages`, {
      method: 'POST',
      token,
      body: { content: 'Second __approval__' },
    });
    assert.equal(send2.status, 202);

    const aprEvt2 = await waitForEvent(
      wsConn.events,
      (e) => e.type === 'session.approval_required' && e.sessionId === sessionId
    );
    const denyRes = await apiJson(
      baseUrl,
      `/api/sessions/${sessionId}/approvals/${aprEvt2.payload.approval.id}`,
      {
        method: 'POST',
        token,
        body: { decision: 'deny', reason: 'Do not run' },
      }
    );
    assert.equal(denyRes.status, 200);
    assert.equal(denyRes.data.decision, 'deny');

    await waitForEvent(
      wsConn.events,
      (e) => e.type === 'session.state' && e.sessionId === sessionId && e.payload?.runState === 'completed'
    );
    const afterDeny = await apiJson(baseUrl, `/api/sessions/${sessionId}`, { token });
    const lastAssistant = afterDeny.data.session.messages.at(-1);
    assert.match(lastAssistant.content, /rejected/i);

    // 7. Third turn: switch to turbo WHILE approval is pending -> immediately auto-approves & completes!
    wsConn.events.length = 0;
    const send3 = await apiJson(baseUrl, `/api/sessions/${sessionId}/messages`, {
      method: 'POST',
      token,
      body: { content: 'Third __approval__' },
    });
    assert.equal(send3.status, 202);

    await waitForEvent(
      wsConn.events,
      (e) => e.type === 'session.approval_required' && e.sessionId === sessionId
    );

    const switchRes = await apiJson(baseUrl, `/api/sessions/${sessionId}/policy`, {
      method: 'PUT',
      token,
      body: { executionPolicy: 'turbo' },
    });
    assert.equal(switchRes.status, 200);
    assert.equal(switchRes.data.executionPolicy, 'turbo');

    await waitForEvent(
      wsConn.events,
      (e) => e.type === 'session.policy_changed' && e.payload?.executionPolicy === 'turbo'
    );
    await waitForEvent(
      wsConn.events,
      (e) => e.type === 'session.state' && e.sessionId === sessionId && e.payload?.runState === 'completed'
    );

    // 8. Switch back to request_review while idle
    const switchBack = await apiJson(baseUrl, `/api/sessions/${sessionId}/policy`, {
      method: 'PUT',
      token,
      body: { executionPolicy: 'request_review' },
    });
    assert.equal(switchBack.status, 200);
    assert.equal(switchBack.data.executionPolicy, 'request_review');

    // 9. Pause and resume an active slow run cleanly
    wsConn.events.length = 0;
    const send4 = await apiJson(baseUrl, `/api/sessions/${sessionId}/messages`, {
      method: 'POST',
      token,
      body: { content: 'Slow task __slow__' },
    });
    assert.equal(send4.status, 202);

    const pauseRes = await apiJson(baseUrl, `/api/sessions/${sessionId}/pause`, {
      method: 'POST',
      token,
    });
    assert.equal(pauseRes.status, 200);
    assert.equal(pauseRes.data.runState, 'paused');
    assert.equal(pauseRes.data.paused, true);

    await waitForEvent(
      wsConn.events,
      (e) => e.type === 'session.state' && e.sessionId === sessionId && e.payload?.runState === 'paused'
    );

    const resumeRes = await apiJson(baseUrl, `/api/sessions/${sessionId}/resume`, {
      method: 'POST',
      token,
    });
    assert.equal(resumeRes.status, 200);
    assert.equal(resumeRes.data.runState, 'running');
    assert.equal(resumeRes.data.paused, false);

    await waitForEvent(
      wsConn.events,
      (e) => e.type === 'session.state' && e.sessionId === sessionId && e.payload?.runState === 'completed'
    );
  } finally {
    wsConn?.ws?.close();
    await server.stop();
    fs.rmSync(workspaceDir, { recursive: true, force: true });
    fs.rmSync(dataDir, { recursive: true, force: true });
    fs.rmSync(brainDir, { recursive: true, force: true });
  }
});
