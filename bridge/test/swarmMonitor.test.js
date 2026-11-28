import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {
  SwarmMonitor,
  isValidSwarmId,
  mapMemberState,
  extractMentions,
  isDoneMessage,
} from '../src/swarmMonitor.js';
import { createBridgeServer } from '../src/server.js';

function makeTempDir(prefix) {
  return fs.mkdtempSync(path.join(os.tmpdir(), prefix));
}

function writeSwarmFixture(brainDir, id, { swarmMeta, membersDoc, planDoc, boardLines, mtimeOffsetSec = 0 }) {
  const swarmDir = path.join(brainDir, id, '.system_generated', 'swarm');
  fs.mkdirSync(swarmDir, { recursive: true });
  const ts = new Date(Date.now() - mtimeOffsetSec * 1000);

  if (swarmMeta !== undefined) {
    const p = path.join(swarmDir, 'swarm.json');
    fs.writeFileSync(p, JSON.stringify(swarmMeta, null, 2), 'utf8');
    fs.utimesSync(p, ts, ts);
  }
  if (membersDoc !== undefined) {
    const p = path.join(swarmDir, 'members.json');
    fs.writeFileSync(p, JSON.stringify(membersDoc, null, 2), 'utf8');
    fs.utimesSync(p, ts, ts);
  }
  if (planDoc !== undefined) {
    const p = path.join(swarmDir, 'plan.json');
    fs.writeFileSync(p, JSON.stringify(planDoc, null, 2), 'utf8');
    fs.utimesSync(p, ts, ts);
  }
  if (boardLines !== undefined) {
    const p = path.join(swarmDir, 'board.jsonl');
    const content = boardLines
      .map((line) => (typeof line === 'string' ? line : JSON.stringify(line)))
      .join('\n') + '\n';
    fs.writeFileSync(p, content, 'utf8');
    fs.utimesSync(p, ts, ts);
  }
  return swarmDir;
}

async function api(baseUrl, method, reqPath, { token, body } = {}) {
  const headers = {};
  if (token) headers.Authorization = `Bearer ${token}`;
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  const res = await fetch(`${baseUrl}${reqPath}`, {
    method,
    headers,
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });
  const text = await res.text();
  return { status: res.status, json: text ? JSON.parse(text) : null };
}

test('SwarmMonitor helpers validate IDs, map member states, extract mentions, and detect [done] posts', () => {
  // Strict ID validation
  assert.equal(isValidSwarmId('d5609d5f-99e9-4945-ac84-b18e4ac0b4e4'), true);
  assert.equal(isValidSwarmId('swarm_01-ABC'), true);
  assert.equal(isValidSwarmId('../etc'), false);
  assert.equal(isValidSwarmId('foo/bar'), false);
  assert.equal(isValidSwarmId('foo.bar'), false);
  assert.equal(isValidSwarmId(''), false);

  // Member state mapping
  assert.equal(mapMemberState({ killed: true, phase: 'KILLED', wake_mode: 'working' }), 'killed');
  assert.equal(mapMemberState({ killed: false, phase: 'KILLED' }), 'killed');
  assert.equal(mapMemberState({ killed: false, phase: 'STOPPED' }), 'stopped');
  assert.equal(mapMemberState({ killed: false, phase: 'RUNNING', wake_mode: 'working' }), 'working');
  assert.equal(mapMemberState({ killed: false, phase: 'RUNNING', wake_mode: 'mentions' }), 'waiting');
  assert.equal(mapMemberState({ killed: false, phase: 'RUNNING', wake_mode: 'all' }), 'waiting');
  assert.equal(mapMemberState({ killed: false, phase: 'RUNNING' }), 'working');
  assert.equal(mapMemberState({ killed: false, phase: 'WAITING' }), 'waiting');

  // Mentions extraction (deduplicated, ignores emails and backticked samples)
  assert.deepEqual(
    extractMentions('@bridge-fix please coordinate with @android-fix and @bridge-fix (not user@example.com or `@ignored`)'),
    ['@bridge-fix', '@android-fix']
  );

  // [done] detection ignores coordinator briefs and backticked instructions
  assert.equal(isDoneMessage('@coordinator [done] All bridge tests pass', 'post'), true);
  assert.equal(isDoneMessage('[done] Complete', 'post'), true);
  assert.equal(isDoneMessage('@bridge-fix When done, post `@coordinator [done]`', 'brief'), false);
  assert.equal(isDoneMessage('@bridge-fix Add-on before final `[done]`!', 'post'), false);
});

test('SwarmMonitor lists swarms sorted by updatedAt, tolerates malformed JSONL, and computes detail fields', (t) => {
  const tmpRoot = makeTempDir('ag-swarm-unit-');
  const brainDir = path.join(tmpRoot, 'brain');
  t.after(() => fs.rmSync(tmpRoot, { recursive: true, force: true }));

  // 1. Active swarm (newest)
  writeSwarmFixture(brainDir, 'swarm-active-1', {
    mtimeOffsetSec: 5,
    swarmMeta: { version: 1, backend: 'local', swarm_id: 'swarm-active-1', created_at: '2026-11-28T10:00:00Z' },
    membersDoc: {
      title: 'Antigravity Android Remote',
      members: {
        coordinator: { role: 'coordinator', phase: 'RUNNING', wake_mode: 'mentions', killed: false, model: 'gemini-4-neon-xhigh' },
        'bridge-fix': { role: 'worker', phase: 'RUNNING', wake_mode: 'working', killed: false, applied_model: 'gemini-4-neon-xhigh' },
        'fix-verifier': { role: 'worker', phase: 'RUNNING', wake_mode: 'mentions', killed: false, model: 'claude-opus-5-5-high' },
        'old-worker': { role: 'worker', phase: 'KILLED', wake_mode: 'working', killed: true, model: 'gemini-4-neon-medium' },
        'paused-helper': { role: 'worker', phase: 'STOPPED', killed: false, model: 'gpt-oss-120b-medium' },
      },
    },
    planDoc: {
      goal: { title: 'Mobile Swarm UI', line: 'Read-only live swarm dashboard on phone.' },
      tasks: {
        'bridge-fix': 'Expose GET /api/swarms endpoints',
        'fix-verifier': 'Audit and test endpoints',
      },
      threads: [
        {
          id: 't-swarm',
          title: 'Swarm API',
          goal: 'Provide list and detail swarm endpoints.',
          tasks: ['bridge-fix', 'fix-verifier'],
        },
      ],
    },
    boardLines: [
      {
        seq: 1,
        agent: 'coordinator',
        kind: 'brief',
        time: '2026-11-28 20:00:00',
        text: '@bridge-fix Build swarm API. Post `@coordinator [done]` when finished.',
      },
      '{{{ broken jsonl line that must be skipped safely',
      {
        seq: 2,
        agent: 'bridge-fix',
        time: '2026-11-28 20:05:00',
        text: '@fix-verifier Ready for initial review of @bridge-fix changes.',
      },
      {
        seq: 3,
        agent: 'monitor',
        time: '2026-11-28 20:06:00',
        text: 'Swarm healthy; bridge-fix working.',
      },
    ],
  });

  // 2. Completed swarm (older, non-killed waiting workers whose latest non-monitor post is [done])
  writeSwarmFixture(brainDir, 'swarm-done-2', {
    mtimeOffsetSec: 60,
    swarmMeta: { version: 1, swarm_id: 'swarm-done-2', created_at: '2026-11-27T08:00:00Z' },
    membersDoc: {
      title: 'Finished Sprint',
      members: {
        coordinator: { role: 'coordinator', phase: 'RUNNING', wake_mode: 'mentions', killed: false, model: 'gemini-4-neon-medium' },
        worker1: { role: 'worker', phase: 'RUNNING', wake_mode: 'mentions', killed: false, model: 'claude-sonnet-5-5-high' },
      },
    },
    boardLines: [
      { seq: 1, agent: 'coordinator', kind: 'brief', time: '2026-11-27 16:00:00', text: '@worker1 Do sprint.' },
      { seq: 2, agent: 'worker1', time: '2026-11-27 16:30:00', text: '@coordinator [done] All checks green.' },
    ],
  });

  const monitor = new SwarmMonitor(brainDir);
  const swarms = monitor.listSwarms();
  assert.equal(swarms.length, 2);
  assert.equal(swarms[0].id, 'swarm-active-1');
  assert.equal(swarms[0].title, 'Antigravity Android Remote');
  assert.equal(swarms[0].goalTitle, 'Mobile Swarm UI');
  assert.equal(swarms[0].goalLine, 'Read-only live swarm dashboard on phone.');
  assert.equal(swarms[0].workingCount, 1);
  assert.equal(swarms[0].waitingCount, 3); // coordinator + fix-verifier + paused-helper (stopped)
  assert.equal(swarms[0].killedCount, 1);
  assert.equal(swarms[0].totalMembers, 5);
  assert.equal(swarms[0].messageCount, 3); // malformed line skipped
  assert.equal(swarms[0].status, 'active');

  assert.equal(swarms[1].id, 'swarm-done-2');
  assert.equal(swarms[1].status, 'completed');
  assert.equal(swarms[1].workingCount, 0);

  // Detail with limit=2 still computes lastPostSeq across all messages (including #1 by coordinator!)
  const detail = monitor.getSwarm('swarm-active-1', { limit: 2 });
  assert.ok(detail);
  assert.equal(detail.id, 'swarm-active-1');
  assert.equal(detail.createdAt, '2026-11-28T10:00:00Z');
  assert.equal(detail.status, 'active');
  assert.deepEqual(detail.goal, { title: 'Mobile Swarm UI', line: 'Read-only live swarm dashboard on phone.' });
  assert.equal(detail.threads.length, 1);
  assert.deepEqual(detail.threads[0].tasks, ['bridge-fix', 'fix-verifier']);
  assert.equal(detail.messages.length, 2);
  assert.equal(detail.messages[0].seq, 2);
  assert.equal(detail.messages[1].seq, 3);
  assert.deepEqual(detail.messages[0].mentions, ['@fix-verifier', '@bridge-fix']);
  assert.equal(detail.messages[0].isDone, false);

  const bridgeMember = detail.members.find((m) => m.name === 'bridge-fix');
  assert.ok(bridgeMember);
  assert.equal(bridgeMember.state, 'working');
  assert.equal(bridgeMember.killed, false);
  assert.equal(bridgeMember.modelDisplayName, 'Gemini 4 Neon (XHigh)');
  assert.equal(bridgeMember.taskDescription, 'Expose GET /api/swarms endpoints');
  assert.equal(bridgeMember.lastPostSeq, 2);
  assert.equal(bridgeMember.lastPostTime, '2026-11-28 20:05:00');

  const coordMember = detail.members.find((m) => m.name === 'coordinator');
  assert.equal(coordMember.state, 'waiting');
  assert.equal(coordMember.lastPostSeq, 1);

  const pausedMember = detail.members.find((m) => m.name === 'paused-helper');
  assert.equal(pausedMember.state, 'stopped');
  assert.equal(pausedMember.modelDisplayName, 'GPT-OSS 120B (Medium)');

  const killedMember = detail.members.find((m) => m.name === 'old-worker');
  assert.equal(killedMember.state, 'killed');
  assert.equal(killedMember.killed, true);

  // Path traversal rejected by getSwarm
  assert.equal(monitor.getSwarm('../swarm-active-1'), null);
});

test('Bridge HTTP API exposes GET /api/swarms and GET /api/swarms/:id with auth and traversal guards', async (t) => {
  const tmpRoot = makeTempDir('ag-swarm-http-');
  const dataDir = path.join(tmpRoot, 'data');
  const brainDir = path.join(tmpRoot, 'brain');
  const repoDir = path.join(tmpRoot, 'repo');
  fs.mkdirSync(repoDir, { recursive: true });

  writeSwarmFixture(brainDir, 'conv-swarm-http', {
    swarmMeta: { version: 1, swarm_id: 'conv-swarm-http', created_at: '2026-11-28T12:00:00Z' },
    membersDoc: {
      title: 'HTTP Swarm E2E',
      members: {
        coordinator: { role: 'coordinator', phase: 'RUNNING', wake_mode: 'mentions', killed: false, model: 'gemini-4-neon-xhigh' },
        builder: { role: 'worker', phase: 'RUNNING', wake_mode: 'working', killed: false, model: 'claude-opus-5-5-high' },
      },
    },
    planDoc: {
      goal: { title: 'Ship Swarm UI', line: 'End-to-end verification.' },
      tasks: { builder: 'Build endpoints' },
      threads: [{ id: 't1', title: 'Backend', goal: 'Add REST routes', tasks: ['builder'] }],
    },
    boardLines: [
      { seq: 1, agent: 'coordinator', kind: 'brief', time: '2026-11-28 20:00:00', text: '@builder Build API' },
      { seq: 2, agent: 'builder', time: '2026-11-28 20:01:00', text: '@coordinator [done] Built API' },
    ],
  });

  const bridge = createBridgeServer({
    host: '127.0.0.1',
    port: 0,
    dataDir,
    brainDir,
    workspaces: [repoDir],
    driver: 'mock',
    watchWorkspaces: false,
    initialCode: '223344',
  });

  const { port } = await bridge.start();
  const baseUrl = `http://127.0.0.1:${port}`;
  t.after(async () => {
    await bridge.stop();
    fs.rmSync(tmpRoot, { recursive: true, force: true });
  });

  // Unauthenticated access rejected with 401
  assert.equal((await api(baseUrl, 'GET', '/api/swarms')).status, 401);
  assert.equal((await api(baseUrl, 'GET', '/api/swarms/conv-swarm-http')).status, 401);

  // Pair to get Bearer token
  const pairRes = await api(baseUrl, 'POST', '/api/pair', {
    body: { code: '223344', deviceName: 'Swarm Test Phone' },
  });
  assert.equal(pairRes.status, 200);
  const token = pairRes.json.token;

  // GET /api/swarms
  const listRes = await api(baseUrl, 'GET', '/api/swarms', { token });
  assert.equal(listRes.status, 200);
  assert.equal(listRes.json.swarms.length, 1);
  assert.equal(listRes.json.swarms[0].id, 'conv-swarm-http');
  assert.equal(listRes.json.swarms[0].status, 'active');

  // GET /api/swarms/:id
  const detailRes = await api(baseUrl, 'GET', '/api/swarms/conv-swarm-http?limit=1', { token });
  assert.equal(detailRes.status, 200);
  assert.equal(detailRes.json.swarm.id, 'conv-swarm-http');
  assert.equal(detailRes.json.swarm.messages.length, 1);
  assert.equal(detailRes.json.swarm.messages[0].seq, 2);
  assert.equal(detailRes.json.swarm.messages[0].isDone, true);
  assert.deepEqual(detailRes.json.swarm.messages[0].mentions, ['@coordinator']);

  // Invalid / traversal IDs return 400
  for (const badPath of ['/api/swarms/..%2Fetc', '/api/swarms/bad.id', '/api/swarms/a/b']) {
    const badRes = await api(baseUrl, 'GET', badPath, { token });
    assert.equal(badRes.status, 400, `Expected 400 for ${badPath}`);
    assert.equal(badRes.json.error.code, 'BAD_REQUEST');
  }

  // Non-existent valid ID returns 404
  const notFound = await api(baseUrl, 'GET', '/api/swarms/nonexistent-swarm-id', { token });
  assert.equal(notFound.status, 404);
  assert.equal(notFound.json.error.code, 'NOT_FOUND');
});

test('Live smoke check parses local Antigravity brain swarms cleanly when present', () => {
  const localBrainDir = path.join(os.homedir(), '.gemini', 'antigravity', 'brain');
  if (!fs.existsSync(localBrainDir)) return;

  const monitor = new SwarmMonitor(localBrainDir);
  const swarms = monitor.listSwarms();
  assert.ok(Array.isArray(swarms));

  for (const summary of swarms) {
    assert.ok(isValidSwarmId(summary.id));
    assert.ok(typeof summary.title === 'string' && summary.title.length > 0);
    assert.ok(['active', 'completed'].includes(summary.status));
    assert.equal(summary.workingCount + summary.waitingCount + summary.killedCount, summary.totalMembers);

    const detail = monitor.getSwarm(summary.id, { limit: 20 });
    assert.ok(detail);
    assert.equal(detail.id, summary.id);
    assert.ok(Array.isArray(detail.members));
    assert.ok(Array.isArray(detail.messages));
    assert.ok(detail.messages.length <= 20);
  }
});
