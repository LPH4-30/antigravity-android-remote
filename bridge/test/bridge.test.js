import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { execFileSync } from 'node:child_process';
import WebSocket from 'ws';
import { createBridgeServer } from '../src/server.js';
import { buildPairingUri } from '../src/qr.js';
import { DEFAULT_MODEL_ID, DEFAULT_MODELS } from '../src/drivers/base.js';
import {
  PY_RUNNER_SCRIPT,
  detectPythonSdk,
  parseSdkModelSpec,
} from '../src/drivers/pythonSdkDriver.js';

function makeTempDir(prefix) {
  return fs.mkdtempSync(path.join(os.tmpdir(), prefix));
}

function initTempGitRepo(dir) {
  const git = (args) =>
    execFileSync('git', args, { cwd: dir, stdio: 'pipe', windowsHide: true });
  git(['init']);
  git(['config', 'user.email', 'test@example.com']);
  git(['config', 'user.name', 'Bridge Test']);
  fs.writeFileSync(path.join(dir, 'hello.txt'), 'line 1\nline 2\n', 'utf8');
  git(['add', 'hello.txt']);
  git(['commit', '-m', 'Initial commit']);

  // Modify tracked file and create an untracked file
  fs.writeFileSync(path.join(dir, 'hello.txt'), 'line 1\nline 2 updated\nline 3\n', 'utf8');
  fs.writeFileSync(path.join(dir, 'notes.md'), '# Notes\nhello world\n', 'utf8');
}

const TINY_PNG_BYTES = Buffer.from([
  0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a,
  0x00, 0x00, 0x00, 0x0d, 0x49, 0x48, 0x44, 0x52,
]);

function seedDesktopBrain(brainDir) {
  const convId = 'conv-desktop-001';
  const logsDir = path.join(brainDir, convId, '.system_generated', 'logs');
  const uploadDir = path.join(brainDir, convId, '.user_uploaded');
  fs.mkdirSync(logsDir, { recursive: true });
  fs.mkdirSync(uploadDir, { recursive: true });
  fs.writeFileSync(path.join(uploadDir, 'screen_1.png'), TINY_PNG_BYTES);
  fs.writeFileSync(path.join(brainDir, 'outside.png'), TINY_PNG_BYTES);

  const lines = [
    JSON.stringify({
      step_index: 1,
      source: 'USER_EXPLICIT',
      type: 'USER_INPUT',
      status: 'COMPLETED',
      created_at: '2026-11-27T10:00:00.000Z',
      content: [
        '<USER_REQUEST>',
        'Check git status on the project',
        '</USER_REQUEST>',
        '<ADDITIONAL_METADATA>',
        'The user has uploaded 1 image(s):',
        `- C:/Users/Administrator/.gemini/antigravity/brain/${convId}/.user_uploaded/screen_1.png`,
        '</ADDITIONAL_METADATA>',
      ].join('\n'),
    }),
    '{{{ malformed json line that must be skipped safely',
    JSON.stringify({
      step_index: 2,
      source: 'MODEL',
      type: 'PLANNER_RESPONSE',
      status: 'COMPLETED',
      created_at: '2026-11-27T10:00:02.000Z',
      model: 'gemini-4-hydrogen-low',
      thinking: 'Inspecting repository status first.',
      tool_calls: [{ id: 'tc_d1', name: 'run_command', args: { command: 'git status' } }],
      content: 'Let me check git status.',
    }),
    JSON.stringify({
      step_index: 3,
      source: 'MODEL',
      type: 'PLANNER_RESPONSE',
      status: 'COMPLETED',
      created_at: '2026-11-27T10:00:02.500Z',
      model: 'gemini-4-hydrogen-tiered-high',
      content: '',
      thinking: '',
      tool_calls: [],
    }),
    JSON.stringify({
      step_index: 4,
      source: 'MODEL',
      type: 'GENERIC',
      status: 'COMPLETED',
      created_at: '2026-11-27T10:00:03.000Z',
      command: 'git status',
      stdout: 'On branch main\nnothing to commit\n',
      stderr: '',
      exit_code: 0,
    }),
  ];
  fs.writeFileSync(path.join(logsDir, 'transcript.jsonl'), lines.join('\n') + '\n', 'utf8');
  return `desktop_${convId}`;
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

function connectWs(wsUrl) {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(wsUrl);
    const messages = [];
    ws.on('message', (data) => {
      try {
        messages.push(JSON.parse(data.toString('utf8')));
      } catch {
        // ignore
      }
    });
    ws.once('open', () => resolve({ ws, messages }));
    ws.once('error', reject);
  });
}

async function waitFor(predicate, timeoutMs = 4000) {
  const start = Date.now();
  while (Date.now() - start < timeoutMs) {
    const val = predicate();
    if (val) return val;
    await new Promise((r) => setTimeout(r, 20));
  }
  throw new Error(`Timed out after ${timeoutMs}ms waiting for condition`);
}

test('Antigravity Bridge end-to-end protocol suite', async (t) => {
  const tmpRoot = makeTempDir('ag-bridge-test-');
  const dataDir = path.join(tmpRoot, 'data');
  const repoDir = path.join(tmpRoot, 'repo');
  const brainDir = path.join(tmpRoot, 'brain');
  fs.mkdirSync(repoDir, { recursive: true });
  initTempGitRepo(repoDir);
  const desktopSessionId = seedDesktopBrain(brainDir);

  const bridge = createBridgeServer({
    host: '127.0.0.1',
    port: 0,
    dataDir,
    brainDir,
    workspaces: [repoDir],
    driver: 'mock',
    watchWorkspaces: false,
    initialCode: '654321',
  });

  const { port } = await bridge.start();
  const baseUrl = `http://127.0.0.1:${port}`;
  const wsBase = `ws://127.0.0.1:${port}`;

  t.after(async () => {
    await bridge.stop();
    fs.rmSync(tmpRoot, { recursive: true, force: true });
  });

  let primaryToken = null;
  let primaryDeviceId = null;

  await t.test('public /api/health and pairing URI formatting', async () => {
    const res = await api(baseUrl, 'GET', '/api/health');
    assert.equal(res.status, 200);
    assert.equal(res.json.ok, true);
    assert.equal(res.json.service, 'antigravity-bridge');
    assert.equal(res.json.engine.driver, 'mock');
    assert.equal(res.json.engine.ready, true);

    const uri = buildPairingUri('192.168.0.54', 38472, '654321');
    assert.equal(uri, 'antigravity-remote://pair?host=192.168.0.54&port=38472&code=654321');
  });

  await t.test('rejects unauthenticated REST and WebSocket requests with 401', async () => {
    for (const ep of ['/api/sessions', '/api/workspaces', '/api/models', '/api/tasks']) {
      const res = await api(baseUrl, 'GET', ep);
      assert.equal(res.status, 401, `Expected 401 on ${ep}`);
      assert.equal(res.json.error.code, 'UNAUTHORIZED');
    }

    const badTokenRes = await api(baseUrl, 'GET', '/api/sessions', { token: 'agb_invalid' });
    assert.equal(badTokenRes.status, 401);

    await assert.rejects(
      () => connectWs(`${wsBase}/ws?token=invalid_token`),
      (err) => /401/.test(err.message)
    );
  });

  await t.test('pairing validates 6-digit code, rotates code, and persists SHA-256 hash', async () => {
    const badFormat = await api(baseUrl, 'POST', '/api/pair', { body: { code: '123' } });
    assert.equal(badFormat.status, 400);

    const wrongCode = await api(baseUrl, 'POST', '/api/pair', { body: { code: '000000' } });
    assert.equal(wrongCode.status, 401);
    assert.equal(wrongCode.json.error.code, 'INVALID_PAIRING_CODE');

    const ok = await api(baseUrl, 'POST', '/api/pair', {
      body: { code: '654321', deviceName: 'Pixel 9 Test' },
    });
    assert.equal(ok.status, 200);
    assert.ok(ok.json.token.startsWith('agb_'));
    assert.ok(ok.json.deviceId.startsWith('dev_'));
    assert.equal(ok.json.serverInfo.port, port);

    primaryToken = ok.json.token;
    primaryDeviceId = ok.json.deviceId;

    // Replay of used code must fail
    const replay = await api(baseUrl, 'POST', '/api/pair', { body: { code: '654321' } });
    assert.equal(replay.status, 401);

    // Persisted tokens.json must NOT contain raw token
    const stored = fs.readFileSync(path.join(dataDir, 'tokens.json'), 'utf8');
    assert.equal(stored.includes(primaryToken), false);
    assert.equal(stored.includes(primaryDeviceId), true);
  });

  await t.test('workspaces, git changes, unified diff, and path traversal guard', async () => {
    const wsRes = await api(baseUrl, 'GET', '/api/workspaces', { token: primaryToken });
    assert.equal(wsRes.status, 200);
    assert.equal(wsRes.json.workspaces.length, 1);
    assert.equal(wsRes.json.workspaces[0].isGitRepo, true);
    assert.ok(wsRes.json.workspaces[0].dirtyCount >= 2);

    const changesRes = await api(
      baseUrl,
      'GET',
      `/api/workspaces/changes?path=${encodeURIComponent(repoDir)}`,
      { token: primaryToken }
    );
    assert.equal(changesRes.status, 200);
    const modified = changesRes.json.files.find((f) => f.path === 'hello.txt');
    const untracked = changesRes.json.files.find((f) => f.path === 'notes.md');
    assert.ok(modified && modified.status === 'M');
    assert.ok(untracked && untracked.status === 'U');

    const diffMod = await api(
      baseUrl,
      'GET',
      `/api/workspaces/diff?path=${encodeURIComponent(repoDir)}&file=hello.txt`,
      { token: primaryToken }
    );
    assert.equal(diffMod.status, 200);
    assert.ok(diffMod.json.diff.includes('+line 2 updated'));
    assert.ok(diffMod.json.additions >= 2);

    const diffUntracked = await api(
      baseUrl,
      'GET',
      `/api/workspaces/diff?path=${encodeURIComponent(repoDir)}&file=notes.md`,
      { token: primaryToken }
    );
    assert.equal(diffUntracked.status, 200);
    assert.ok(diffUntracked.json.diff.includes('+# Notes'));

    // Path traversal blocked
    const traversal = await api(
      baseUrl,
      'GET',
      `/api/workspaces/diff?path=${encodeURIComponent(repoDir)}&file=../../etc/passwd`,
      { token: primaryToken }
    );
    assert.equal(traversal.status, 403);
    assert.equal(traversal.json.error.code, 'FORBIDDEN');

    const outsideWs = await api(
      baseUrl,
      'GET',
      `/api/workspaces/changes?path=${encodeURIComponent(os.tmpdir())}`,
      { token: primaryToken }
    );
    assert.equal(outsideWs.status, 403);
  });

  await t.test('desktop transcript parsing and read-only protection', async () => {
    const listRes = await api(baseUrl, 'GET', '/api/sessions?source=desktop', { token: primaryToken });
    assert.equal(listRes.status, 200);
    const found = listRes.json.sessions.find((s) => s.id === desktopSessionId);
    assert.ok(found, 'Expected seeded desktop session');
    assert.equal(found.source, 'desktop');
    assert.equal(found.readOnly, true);

    const detailRes = await api(baseUrl, 'GET', `/api/sessions/${desktopSessionId}`, { token: primaryToken });
    assert.equal(detailRes.status, 200);
    assert.equal(detailRes.json.session.messages.length, 2);
    assert.equal(detailRes.json.session.messages[0].content, 'Check git status on the project');
    assert.deepEqual(detailRes.json.session.messages[0].attachments, [
      {
        id: 'att_conv-desktop-001_1',
        name: 'screen_1.png',
        url: '/api/desktop/media/conv-desktop-001/screen_1.png',
        mimeType: 'image/png',
      },
    ]);
    assert.equal(detailRes.json.session.messages[1].thinking, 'Inspecting repository status first.');
    assert.equal(detailRes.json.session.messages[1].toolCalls.length, 1);

    const termRes = await api(baseUrl, 'GET', `/api/sessions/${desktopSessionId}/terminal`, { token: primaryToken });
    assert.equal(termRes.status, 200);
    assert.equal(termRes.json.entries.length, 1);
    assert.equal(termRes.json.entries[0].exitCode, 0);

    // Mutating read-only desktop session is forbidden
    const sendBlocked = await api(baseUrl, 'POST', `/api/sessions/${desktopSessionId}/messages`, {
      token: primaryToken,
      body: { content: 'hello' },
    });
    assert.equal(sendBlocked.status, 403);

    const delBlocked = await api(baseUrl, 'DELETE', `/api/sessions/${desktopSessionId}`, {
      token: primaryToken,
      body: { confirmed: true },
    });
    assert.equal(delBlocked.status, 403);
  });

  await t.test('GET /api/desktop/media/:convId/:filename authenticates and blocks traversal', async () => {
    const mediaPath = '/api/desktop/media/conv-desktop-001/screen_1.png';

    // 401 without auth
    const unauth = await fetch(`${baseUrl}${mediaPath}`);
    assert.equal(unauth.status, 401);

    // 200 via Authorization: Bearer header
    const withHeader = await fetch(`${baseUrl}${mediaPath}`, {
      headers: { Authorization: `Bearer ${primaryToken}` },
    });
    assert.equal(withHeader.status, 200);
    assert.equal(withHeader.headers.get('content-type'), 'image/png');
    assert.equal(withHeader.headers.get('cache-control'), 'private, max-age=3600');
    const bytesHeader = Buffer.from(await withHeader.arrayBuffer());
    assert.deepEqual(bytesHeader, TINY_PNG_BYTES);

    // 200 via ?token= query parameter
    const withQuery = await fetch(
      `${baseUrl}${mediaPath}?token=${encodeURIComponent(primaryToken)}`
    );
    assert.equal(withQuery.status, 200);
    const bytesQuery = Buffer.from(await withQuery.arrayBuffer());
    assert.deepEqual(bytesQuery, TINY_PNG_BYTES);

    // Traversal and disallowed extension attempts blocked with 400 or 403
    for (const badPath of [
      '/api/desktop/media/conv-desktop-001/..%2F..%2Foutside.png',
      '/api/desktop/media/..%2Fconv-desktop-001/screen_1.png',
      '/api/desktop/media/conv-desktop-001/transcript.jsonl',
      '/api/desktop/media/conv-desktop-001/..',
    ]) {
      const badRes = await fetch(`${baseUrl}${badPath}`, {
        headers: { Authorization: `Bearer ${primaryToken}` },
      });
      assert.ok(
        badRes.status === 400 || badRes.status === 403,
        `Expected 400/403 for ${badPath}, got ${badRes.status}`
      );
    }

    // Non-existent valid image returns 404
    const missingRes = await fetch(`${baseUrl}/api/desktop/media/conv-desktop-001/missing.png`, {
      headers: { Authorization: `Bearer ${primaryToken}` },
    });
    assert.equal(missingRes.status, 404);
  });

  await t.test('POST /api/sessions/:id/takeover creates interactive bridge session with context and triggers live run', async () => {
    // 401 without auth
    const unauth = await api(baseUrl, 'POST', `/api/sessions/${desktopSessionId}/takeover`, {
      body: { content: 'Continue checking' },
    });
    assert.equal(unauth.status, 401);

    // 400 on empty content
    const emptyContent = await api(baseUrl, 'POST', `/api/sessions/${desktopSessionId}/takeover`, {
      token: primaryToken,
      body: { content: '   ' },
    });
    assert.equal(emptyContent.status, 400);

    // 404 on unknown desktop session
    const missingDesktop = await api(baseUrl, 'POST', '/api/sessions/desktop_does-not-exist/takeover', {
      token: primaryToken,
      body: { content: 'Continue' },
    });
    assert.equal(missingDesktop.status, 404);

    // 201 on valid desktop session takeover
    const takeoverRes = await api(baseUrl, 'POST', `/api/sessions/${desktopSessionId}/takeover`, {
      token: primaryToken,
      body: { content: '请继续检查未提交的改动', model: 'gemini-4-neon-medium' },
    });
    assert.equal(takeoverRes.status, 201);
    assert.ok(takeoverRes.json.session.id.startsWith('sess_'));
    assert.equal(takeoverRes.json.session.source, 'bridge');
    assert.equal(takeoverRes.json.session.readOnly, false);
    assert.equal(takeoverRes.json.session.title, '续聊 · Check git status on the project');
    assert.equal(takeoverRes.json.session.model, 'gemini-4-neon-medium');
    assert.ok(takeoverRes.json.userMessageId);
    assert.ok(takeoverRes.json.assistantMessageId);

    // Pre-populated with 2 desktop turns + 2 newly appended (user + streaming assistant) = 4 messages
    assert.equal(takeoverRes.json.session.messages.length, 4);
    assert.equal(takeoverRes.json.session.messages[0].content, 'Check git status on the project');
    assert.equal(takeoverRes.json.session.messages[0].attachments.length, 1);
    assert.equal(takeoverRes.json.session.messages[1].content, 'Let me check git status.');
    assert.equal(takeoverRes.json.session.messages[2].id, takeoverRes.json.userMessageId);
    assert.equal(takeoverRes.json.session.messages[2].content, '请继续检查未提交的改动');
    assert.equal(takeoverRes.json.session.messages[3].id, takeoverRes.json.assistantMessageId);

    const newSessionId = takeoverRes.json.session.id;

    // Wait for live run to complete
    let detail = null;
    for (let i = 0; i < 40; i++) {
      detail = await api(baseUrl, 'GET', `/api/sessions/${newSessionId}`, { token: primaryToken });
      if (detail.json.session.runState === 'idle') break;
      await new Promise((r) => setTimeout(r, 30));
    }
    assert.equal(detail.json.session.runState, 'idle');
    const lastMsg = detail.json.session.messages[detail.json.session.messages.length - 1];
    assert.equal(lastMsg.status, 'completed');
    assert.ok(lastMsg.content.includes('请继续检查未提交的改动'));
  });

  await t.test('GET /api/models returns current Antigravity 4.x / Claude 5.5 catalog and merges transcript models', async () => {
    const modelsRes = await api(baseUrl, 'GET', '/api/models', { token: primaryToken });
    assert.equal(modelsRes.status, 200);
    assert.equal(modelsRes.json.defaultModel, 'gemini-4-neon-medium');
    assert.equal(DEFAULT_MODEL_ID, 'gemini-4-neon-medium');

    const ids = modelsRes.json.models.map((m) => m.id);
    // Must include current Antigravity 4.x / 3.8 / Claude 5.5 / GPT-OSS catalog
    for (const expected of [
      'gemini-4-neon-xhigh',
      'gemini-4-neon-high',
      'gemini-4-neon-medium',
      'gemini-4-neon-low',
      'gemini-4-hydrogen-xhigh',
      'gemini-4-hydrogen-high',
      'gemini-4-hydrogen-medium',
      'gemini-4-argon-high',
      'gemini-4-carbon-high',
      'gemini-3.8-flash-high',
      'gemini-3.8-flash-medium',
      'claude-opus-5-5-high',
      'claude-opus-5-5-medium',
      'claude-sonnet-5-5-high',
      'claude-sonnet-5-5-medium',
      'gpt-oss-120b-medium',
    ]) {
      assert.ok(ids.includes(expected), `Expected current model ${expected} in /api/models`);
    }

    // Must NOT include stale hardcoded 2.5 or Claude Sonnet 4 defaults
    for (const stale of ['gemini-2.5-pro', 'gemini-2.5-flash', 'claude-sonnet-4']) {
      assert.equal(ids.includes(stale), false, `Stale model ${stale} must not appear in /api/models`);
    }

    // Every model exposes name, label, description, provider, capabilities
    for (const entry of modelsRes.json.models) {
      assert.ok(entry.id && entry.name && entry.label && entry.description);
      assert.equal(entry.name, entry.label);
    }

    // Dynamically merged from seeded desktop transcript (`gemini-4-hydrogen-low`)
    const merged = modelsRes.json.models.find((m) => m.id === 'gemini-4-hydrogen-low');
    assert.ok(merged, 'Expected locally discovered transcript model gemini-4-hydrogen-low');
    assert.equal(merged.name, 'Gemini 4 Hydrogen (Low)');
    assert.equal(merged.label, 'Gemini 4 Hydrogen (Low)');
    assert.equal(merged.provider, 'google');

    // Internal `-tiered-` alias already covered by `gemini-4-hydrogen-high` must not duplicate
    assert.equal(ids.includes('gemini-4-hydrogen-tiered-high'), false);
  });

  await t.test('session CRUD, WS streaming, ping/pong, reconnect catch-up, terminal logs, and tasks', async () => {
    const created = await api(baseUrl, 'POST', '/api/sessions', {
      token: primaryToken,
      body: { workspacePath: repoDir, model: 'gemini-4-neon-medium', title: 'Test Chat' },
    });
    assert.equal(created.status, 201);
    assert.equal(created.json.session.model, 'gemini-4-neon-medium');
    const sessionId = created.json.session.id;

    const { ws, messages } = await connectWs(`${wsBase}/ws?token=${encodeURIComponent(primaryToken)}`);
    await waitFor(() => messages.some((m) => m.type === 'connection.ready'));

    // Ping/pong
    ws.send(JSON.stringify({ type: 'ping', ts: 12345 }));
    const pong = await waitFor(() => messages.find((m) => m.type === 'pong'));
    assert.equal(pong.payload.ts, 12345);

    const startEventId = messages.find((m) => m.type === 'connection.ready').payload.latestEventId;

    // Trigger streaming message
    const sendRes = await api(baseUrl, 'POST', `/api/sessions/${sessionId}/messages`, {
      token: primaryToken,
      body: { content: 'Inspect workspace status' },
    });
    assert.equal(sendRes.status, 202);

    await waitFor(() =>
      messages.some((m) => m.type === 'session.state' && m.sessionId === sessionId && m.payload.runState === 'completed')
    );

    const types = new Set(messages.filter((m) => m.sessionId === sessionId).map((m) => m.type));
    assert.ok(types.has('session.thinking'));
    assert.ok(types.has('session.tool_call'));
    assert.ok(types.has('session.tool_result'));
    assert.ok(types.has('terminal.log'));
    assert.ok(types.has('session.delta'));
    ws.close();

    // Verify reconnect catch-up replays events after startEventId
    const reconnected = await connectWs(
      `${wsBase}/ws?token=${encodeURIComponent(primaryToken)}&lastEventId=${startEventId}`
    );
    const ready = await waitFor(() => reconnected.messages.find((m) => m.type === 'connection.ready'));
    assert.ok(ready.payload.replayCount > 0);
    assert.equal(ready.payload.replayTruncated, false);
    reconnected.ws.close();

    // Verify persisted session detail & terminal logs & tasks
    const detail = await api(baseUrl, 'GET', `/api/sessions/${sessionId}`, { token: primaryToken });
    assert.equal(detail.status, 200);
    assert.equal(detail.json.session.messages.length, 2);
    assert.ok(detail.json.session.messages[1].content.includes('Inspect workspace status'));

    const term = await api(baseUrl, 'GET', `/api/sessions/${sessionId}/terminal`, { token: primaryToken });
    assert.equal(term.status, 200);
    assert.ok(term.json.entries.length >= 1);
    assert.equal(term.json.entries[0].exitCode, 0);

    const tasks = await api(baseUrl, 'GET', '/api/tasks', { token: primaryToken });
    assert.equal(tasks.status, 200);
    assert.ok(tasks.json.tasks.some((task) => task.sessionId === sessionId));

    // High-risk delete guard
    const delUnconfirmed = await api(baseUrl, 'DELETE', `/api/sessions/${sessionId}`, {
      token: primaryToken,
    });
    assert.equal(delUnconfirmed.status, 409);
    assert.equal(delUnconfirmed.json.error.code, 'CONFIRMATION_REQUIRED');
    assert.equal(delUnconfirmed.json.error.requiresConfirmation, true);

    const delConfirmed = await api(baseUrl, 'DELETE', `/api/sessions/${sessionId}`, {
      token: primaryToken,
      body: { confirmed: true },
    });
    assert.equal(delConfirmed.status, 200);
    assert.equal(delConfirmed.json.deletedSessionId, sessionId);

    const afterDel = await api(baseUrl, 'GET', `/api/sessions/${sessionId}`, { token: primaryToken });
    assert.equal(afterDel.status, 404);
  });

  await t.test('cancel requires confirmed: true while running and aborts cleanly', async () => {
    const created = await api(baseUrl, 'POST', '/api/sessions', {
      token: primaryToken,
      body: { workspacePath: repoDir, title: 'Cancel Test' },
    });
    const sessionId = created.json.session.id;

    const sendRes = await api(baseUrl, 'POST', `/api/sessions/${sessionId}/messages`, {
      token: primaryToken,
      body: { content: 'Run __slow__ task' },
    });
    assert.equal(sendRes.status, 202);

    // Unconfirmed cancel rejected while running
    const unconfirmed = await api(baseUrl, 'POST', `/api/sessions/${sessionId}/cancel`, {
      token: primaryToken,
      body: {},
    });
    assert.equal(unconfirmed.status, 409);
    assert.equal(unconfirmed.json.error.requiresConfirmation, true);

    // Confirmed cancel succeeds
    const confirmed = await api(baseUrl, 'POST', `/api/sessions/${sessionId}/cancel`, {
      token: primaryToken,
      body: { confirmed: true },
    });
    assert.equal(confirmed.status, 200);
    assert.equal(confirmed.json.cancelled, true);

    // Wait for session to settle back to idle
    let detail = null;
    for (let i = 0; i < 30; i++) {
      detail = await api(baseUrl, 'GET', `/api/sessions/${sessionId}`, { token: primaryToken });
      if (detail.json.session.runState === 'idle') break;
      await new Promise((r) => setTimeout(r, 25));
    }
    assert.equal(detail.json.session.runState, 'idle');
  });

  await t.test('auth revoke requires confirmed: true and immediately invalidates token', async () => {
    const unconfirmed = await api(baseUrl, 'POST', '/api/auth/revoke', {
      token: primaryToken,
      body: {},
    });
    assert.equal(unconfirmed.status, 409);
    assert.equal(unconfirmed.json.error.requiresConfirmation, true);

    const revoked = await api(baseUrl, 'POST', '/api/auth/revoke', {
      token: primaryToken,
      body: { confirmed: true },
    });
    assert.equal(revoked.status, 200);
    assert.equal(revoked.json.revokedDeviceId, primaryDeviceId);

    const afterRevoke = await api(baseUrl, 'GET', '/api/sessions', { token: primaryToken });
    assert.equal(afterRevoke.status, 401);
  });
});

test('PythonSdkDriver normalizes current Antigravity model IDs cleanly for google-antigravity SDK', () => {
  assert.deepEqual(parseSdkModelSpec('gemini-4-neon-medium'), {
    rawModel: 'gemini-4-neon-medium',
    baseModel: 'gemini-4-neon',
    thinkingLevel: 'medium',
    isGemini: true,
  });
  assert.deepEqual(parseSdkModelSpec('gemini-4-hydrogen-xhigh'), {
    rawModel: 'gemini-4-hydrogen-xhigh',
    baseModel: 'gemini-4-hydrogen',
    thinkingLevel: 'xhigh',
    isGemini: true,
  });
  assert.deepEqual(parseSdkModelSpec('gemini-4-hydrogen-tiered-high'), {
    rawModel: 'gemini-4-hydrogen-tiered-high',
    baseModel: 'gemini-4-hydrogen',
    thinkingLevel: 'high',
    isGemini: true,
  });
  assert.deepEqual(parseSdkModelSpec('gemini-3.8-flash-high'), {
    rawModel: 'gemini-3.8-flash-high',
    baseModel: 'gemini-3.8-flash',
    thinkingLevel: 'high',
    isGemini: true,
  });
  assert.deepEqual(parseSdkModelSpec('claude-opus-5-5-high'), {
    rawModel: 'claude-opus-5-5-high',
    baseModel: 'claude-opus-5-5-high',
    thinkingLevel: null,
    isGemini: false,
  });
  assert.deepEqual(parseSdkModelSpec('gpt-oss-120b-medium'), {
    rawModel: 'gpt-oss-120b-medium',
    baseModel: 'gpt-oss-120b-medium',
    thinkingLevel: null,
    isGemini: false,
  });

  // If google-antigravity SDK is installed locally, verify LocalAgentConfig + proto conversion
  // accepts every single model in DEFAULT_MODELS without error.
  const pyBin = detectPythonSdk();
  if (!pyBin) return;

  const verifyScript = `
import json, sys
ns = {"__name__": "bridge_runner_test"}
exec(sys.stdin.read(), ns)
from google.antigravity import LocalAgentConfig, CapabilitiesConfig
from google.antigravity.connections.local import local_connection as lc

models = json.loads(sys.argv[1])
results = []
for item in models:
    model_arg = ns["build_model_arg"](item["rawModel"], item["baseModel"], item["thinkingLevel"])
    cfg = LocalAgentConfig(capabilities=CapabilitiesConfig(), model=model_arg)
    protos = lc.build_models_proto(cfg.models)
    text_proto = protos[0]
    tl = text_proto.gemini_api_endpoint.options.thinking_level if text_proto.HasField("gemini_api_endpoint") else ""
    results.append({"id": item["rawModel"], "name": text_proto.name, "thinkingLevel": tl})
print(json.dumps(results))
`;

  const specs = DEFAULT_MODELS.map((m) => parseSdkModelSpec(m.id));
  const out = execFileSync(pyBin, ['-c', verifyScript, JSON.stringify(specs)], {
    input: PY_RUNNER_SCRIPT,
    encoding: 'utf8',
    windowsHide: true,
  });
  const verified = JSON.parse(out.trim());
  assert.equal(verified.length, DEFAULT_MODELS.length);

  const neonMed = verified.find((v) => v.id === 'gemini-4-neon-medium');
  assert.deepEqual(neonMed, { id: 'gemini-4-neon-medium', name: 'gemini-4-neon', thinkingLevel: 'medium' });

  const hydroHigh = verified.find((v) => v.id === 'gemini-4-hydrogen-high');
  assert.deepEqual(hydroHigh, { id: 'gemini-4-hydrogen-high', name: 'gemini-4-hydrogen', thinkingLevel: 'high' });

  const claudeOpus = verified.find((v) => v.id === 'claude-opus-5-5-high');
  assert.deepEqual(claudeOpus, { id: 'claude-opus-5-5-high', name: 'claude-opus-5-5-high', thinkingLevel: '' });
});
