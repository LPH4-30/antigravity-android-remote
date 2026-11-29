import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { createBridgeServer } from '../src/server.js';
import { QuotaProvider, isAllowedLocalQuotaUrl, parseOfficialAgyUsageOutput } from '../src/quotaProvider.js';
import { WorkspaceManager } from '../src/workspaces.js';

function makeTempDir(prefix) {
  return fs.mkdtempSync(path.join(os.tmpdir(), prefix));
}

test('QuotaProvider reads standard local JSON file and falls back cleanly on error', async () => {
  const dir = makeTempDir('agy-quota-');
  try {
    const quotaFile = path.join(dir, 'quota.json');
    fs.writeFileSync(
      quotaFile,
      JSON.stringify({
        updatedAt: new Date().toISOString(),
        sourceLabel: 'Test Quota Tool',
        aiCredits: 12.5,
        groups: [
          {
            id: 'gemini',
            label: 'Gemini 系列',
            weekly: { remainingPercent: 66, resetAt: '2026-12-03T19:09:00+08:00' },
            window5h: { remainingPercent: 97, resetAt: '2026-11-29T03:24:00+08:00' },
          },
          {
            id: 'claude_gpt',
            label: 'Claude / GPT 系列',
            weekly: { remainingPercent: 50, resetAt: '2026-12-05T21:48:00+08:00' },
            window5h: { remainingPercent: 0, resetAt: '2026-11-29T02:48:00+08:00' },
          },
        ],
      }),
      'utf8'
    );

    const provider = new QuotaProvider({ quotaFile, cacheTtlMs: 60_000 });
    const snap = await provider.getSnapshot();
    assert.equal(snap.configured, true);
    assert.equal(snap.available, true);
    assert.equal(snap.mode, 'file');
    assert.equal(snap.sourceLabel, 'Test Quota Tool');
    assert.equal(snap.aiCredits, 12.5);
    assert.equal(snap.groups.length, 2);
    assert.equal(snap.groups[0].weekly.remainingPercent, 66);
    assert.equal(snap.groups[1].window5h.remainingPercent, 0);

    // Corrupt file -> graceful fallback on forceRefresh
    fs.writeFileSync(quotaFile, '{broken-json', 'utf8');
    const failed = await provider.getSnapshot({ forceRefresh: true });
    assert.equal(failed.configured, true);
    assert.equal(failed.available, false);
    assert.ok(failed.error);
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test('parseOfficialAgyUsageOutput parses official agy /usage and /credits TSV cleanly', () => {
  const usageOut = [
    'Gemini Models\tWeekly Limit Remaining\t49%\t2026-12-03T07:05:37Z',
    'Gemini Models\tFive Hour Limit Remaining\t79%\t2026-11-29T04:56:38Z',
    'Claude and GPT models\tWeekly Limit Remaining\t0%\t2026-12-03T07:01:34Z',
    'Claude and GPT models\tFive Hour Limit Remaining\tdisabled\t',
  ].join('\n');
  const creditsOut = 'Remaining credits\t0\nUpgrade\thttps://antigravity.google/g1-upgrade\n';

  const parsed = parseOfficialAgyUsageOutput(usageOut, creditsOut);
  assert.equal(parsed.sourceLabel, '官方 CLI 实时额度');
  assert.equal(parsed.aiCredits, 0);
  assert.equal(parsed.groups.length, 2);
  assert.equal(parsed.groups[0].id, 'gemini');
  assert.equal(parsed.groups[0].weekly.remainingPercent, 49);
  assert.equal(parsed.groups[0].window5h.remainingPercent, 79);
  assert.equal(parsed.groups[1].id, 'claude_gpt');
  assert.equal(parsed.groups[1].weekly.remainingPercent, 0);
  assert.equal(parsed.groups[1].window5h.remainingPercent, 0);
});

test('QuotaProvider rejects non-loopback HTTP URLs', async () => {
  assert.equal(isAllowedLocalQuotaUrl('http://127.0.0.1:8787/quota'), true);
  assert.equal(isAllowedLocalQuotaUrl('http://localhost:8787/quota'), true);
  assert.equal(isAllowedLocalQuotaUrl('https://example.com/quota'), false);

  const provider = new QuotaProvider({ quotaUrl: 'https://example.com/quota' });
  const snap = await provider.getSnapshot();
  assert.equal(snap.configured, true);
  assert.equal(snap.available, false);
  assert.match(snap.error, /回环地址/);
});

test('WorkspaceManager creates, validates, and persists new project folders', async () => {
  const parentDir = makeTempDir('agy-ws-parent-');
  const existingProj = path.join(parentDir, 'existing-app');
  const dataDir = makeTempDir('agy-ws-data-');
  fs.mkdirSync(existingProj);

  try {
    const wm = new WorkspaceManager([existingProj], { watch: false, dataDir });
    const parents = wm.getAllowedParentRoots();
    assert.ok(parents.includes(parentDir));

    // Reject path traversal
    const bad = await wm.createWorkspaceFolder({ parentPath: parentDir, name: '../escape' });
    assert.equal(bad.ok, false);
    assert.equal(bad.status, 400);

    // Create valid folder
    const created = await wm.createWorkspaceFolder({ parentPath: parentDir, name: 'new-mobile-proj' });
    assert.equal(created.ok, true);
    assert.equal(created.data.alreadyExisted, false);
    assert.equal(created.data.workspace.name, 'new-mobile-proj');
    assert.equal(fs.existsSync(path.join(parentDir, 'new-mobile-proj')), true);

    // Creating again returns alreadyExisted = true cleanly
    const again = await wm.createWorkspaceFolder({ parentPath: parentDir, name: 'new-mobile-proj' });
    assert.equal(again.ok, true);
    assert.equal(again.data.alreadyExisted, true);

    // Reloading WorkspaceManager restores custom workspace
    const wm2 = new WorkspaceManager([existingProj], { watch: false, dataDir });
    const list = await wm2.listWorkspaces();
    assert.ok(list.some((w) => w.name === 'new-mobile-proj'));
  } finally {
    fs.rmSync(parentDir, { recursive: true, force: true });
    fs.rmSync(dataDir, { recursive: true, force: true });
  }
});

test('Bridge HTTP endpoints expose externalQuota and POST /api/workspaces', async () => {
  const parentDir = makeTempDir('agy-http-parent-');
  const existingProj = path.join(parentDir, 'demo-proj');
  const dataDir = makeTempDir('agy-http-data-');
  const brainDir = makeTempDir('agy-http-brain-');
  fs.mkdirSync(existingProj);

  const quotaFile = path.join(dataDir, 'quota.json');
  fs.writeFileSync(
    quotaFile,
    JSON.stringify({
      updatedAt: new Date().toISOString(),
      sourceLabel: 'Local Bridge Test',
      aiCredits: 3,
      groups: [
        {
          id: 'gemini',
          weekly: { remainingPercent: 80, resetAt: '2026-12-03T19:09:00+08:00' },
          window5h: { remainingPercent: 90, resetAt: '2026-11-29T03:24:00+08:00' },
        },
      ],
    }),
    'utf8'
  );

  const bridge = createBridgeServer({
    port: 0,
    host: '127.0.0.1',
    dataDir,
    brainDir,
    workspaces: [existingProj],
    driver: 'mock',
    watchWorkspaces: false,
    discoverDesktopProjects: false,
    initialCode: '123456',
    quotaFile,
  });

  const started = await bridge.start();
  try {
    const baseUrl = `http://127.0.0.1:${started.port}`;
    const pairRes = await fetch(`${baseUrl}/api/pair`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ code: '123456', deviceName: 'TestPhone' }),
    });
    const { token } = await pairRes.json();
    const authHeaders = {
      Authorization: `Bearer ${token}`,
      'Content-Type': 'application/json',
    };

    // Check externalQuota in GET /api/metrics/usage
    const metricsRes = await fetch(`${baseUrl}/api/metrics/usage?refresh=1`, { headers: authHeaders });
    assert.equal(metricsRes.status, 200);
    const metrics = await metricsRes.json();
    assert.equal(metrics.externalQuota.configured, true);
    assert.equal(metrics.externalQuota.available, true);
    assert.equal(metrics.externalQuota.aiCredits, 3);
    assert.equal(metrics.externalQuota.groups[0].weekly.remainingPercent, 80);

    // Check POST /api/workspaces
    const wsRes = await fetch(`${baseUrl}/api/workspaces`, {
      method: 'POST',
      headers: authHeaders,
      body: JSON.stringify({ parentPath: parentDir, name: 'created-via-http' }),
    });
    assert.equal(wsRes.status, 201);
    const wsBody = await wsRes.json();
    assert.equal(wsBody.workspace.name, 'created-via-http');
    assert.ok(wsBody.workspaces.some((w) => w.name === 'created-via-http'));
    assert.ok(wsBody.parentRoots.includes(parentDir));
  } finally {
    await bridge.stop();
    fs.rmSync(parentDir, { recursive: true, force: true });
    fs.rmSync(dataDir, { recursive: true, force: true });
    fs.rmSync(brainDir, { recursive: true, force: true });
  }
});
