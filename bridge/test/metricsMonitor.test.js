import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {
  MetricsMonitor,
  DEFAULT_WEEKLY_BUDGET_TOKENS,
  DEFAULT_GEMINI_WEEKLY_BUDGET,
  DEFAULT_GEMINI_5H_BUDGET,
  DEFAULT_CLAUDE_GPT_WEEKLY_BUDGET,
  DEFAULT_CLAUDE_GPT_5H_BUDGET,
  classifyModelGroup,
  computeCacheHitRate,
  humanizeModelName,
  formatModelDisplayName,
  getLocalWeekBounds,
} from '../src/metricsMonitor.js';
import { createBridgeServer } from '../src/server.js';

function makeTempDir(prefix) {
  return fs.mkdtempSync(path.join(os.tmpdir(), prefix));
}

function writeTranscript(brainDir, convId, entries) {
  const logsDir = path.join(brainDir, convId, '.system_generated', 'logs');
  fs.mkdirSync(logsDir, { recursive: true });
  const filePath = path.join(logsDir, 'transcript.jsonl');
  fs.writeFileSync(filePath, entries.map((e) => JSON.stringify(e)).join('\n') + '\n', 'utf8');
  return filePath;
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

test('metrics helpers compute cache hit rate, model names, and local Monday week bounds accurately', () => {
  assert.equal(computeCacheHitRate(0, 0), 0);
  assert.equal(computeCacheHitRate(200, 800), 0.8);
  assert.equal(computeCacheHitRate(100, 300), 0.75);

  assert.equal(humanizeModelName('gemini-4-neon-medium'), 'Gemini 4 Neon (Medium)');
  assert.equal(humanizeModelName('gemini-4-hydrogen-tiered-high'), 'Gemini 4 Hydrogen (High)');
  assert.equal(humanizeModelName('claude-opus-5-5-high'), 'Claude Opus 5.5 (High)');
  assert.equal(humanizeModelName('gpt-oss-120b-medium'), 'GPT-OSS 120B (Medium)');
  assert.equal(formatModelDisplayName('gemini-3.8-flash-high'), 'Gemini 3.8 Flash (High)');
  assert.equal(humanizeModelName('gemini-2.5-pro'), 'Gemini 2.5 Pro');

  // Local Saturday 2026-11-28 15:30 -> weekStart Monday 2026-11-23 00:00, weekResetAt Monday 2026-11-30 00:00
  const saturday = new Date(2026, 10, 28, 15, 30, 0, 0);
  const { weekStart, weekResetAt } = getLocalWeekBounds(saturday);
  assert.equal(weekStart.getFullYear(), 2026);
  assert.equal(weekStart.getMonth(), 10);
  assert.equal(weekStart.getDate(), 23);
  assert.equal(weekStart.getHours(), 0);
  assert.equal(weekResetAt.getDate(), 30);
  assert.equal(weekResetAt.getDay(), 1); // Monday

  // Local Sunday 2026-11-29 22:00 -> still belongs to Monday 2026-11-23 week
  const sunday = new Date(2026, 10, 29, 22, 0, 0, 0);
  const sunBounds = getLocalWeekBounds(sunday);
  assert.equal(sunBounds.weekStart.getDate(), 23);
  assert.equal(sunBounds.weekResetAt.getDate(), 30);
});

test('MetricsMonitor aggregates human + worker transcripts, 7-day trends, model breakdown, and persists budget', (t) => {
  const tmpRoot = makeTempDir('ag-metrics-unit-');
  const brainDir = path.join(tmpRoot, 'brain');
  const dataDir = path.join(tmpRoot, 'data');
  t.after(() => fs.rmSync(tmpRoot, { recursive: true, force: true }));

  // Fixed local reference time: Wednesday 2026-11-25 14:00 local
  const fixedNow = new Date(2026, 10, 25, 14, 0, 0, 0);
  const todayTs = new Date(2026, 10, 25, 10, 0, 0, 0).toISOString();
  const mondayTs = new Date(2026, 10, 23, 11, 0, 0, 0).toISOString(); // same week, 2 days ago
  const prevSundayTs = new Date(2026, 10, 22, 18, 0, 0, 0).toISOString(); // last 7 days, previous week

  // 1. Human Desktop conversation (today + Monday)
  writeTranscript(brainDir, 'conv-human-1', [
    {
      step_index: 0,
      source: 'USER_EXPLICIT',
      type: 'USER_INPUT',
      status: 'DONE',
      created_at: mondayTs,
      content: '<USER_REQUEST>\n实现手机端仪表盘\n</USER_REQUEST>',
    },
    {
      step_index: 1,
      source: 'MODEL',
      type: 'PLANNER_RESPONSE',
      status: 'DONE',
      created_at: mondayTs,
      model: 'gemini-4-neon-medium',
      input_tokens: 10_000,
      cache_read_tokens: 90_000,
      output_tokens: 2_000,
      content: '已完成周一分析。',
    },
    {
      step_index: 2,
      source: 'MODEL',
      type: 'PLANNER_RESPONSE',
      status: 'DONE',
      created_at: todayTs,
      model: 'gemini-4-neon-medium',
      input_tokens: 20_000,
      cache_read_tokens: 180_000,
      output_tokens: 5_000,
      content: '今日分析完成。',
    },
  ]);

  // 2. Internal swarm-worker transcript (today + previous Sunday)
  // Must count toward total account usage AND increment totalWorkerSessions (not totalHumanSessions)
  writeTranscript(brainDir, 'conv-worker-1', [
    {
      step_index: 0,
      source: 'SYSTEM',
      type: 'SYSTEM_MESSAGE',
      status: 'DONE',
      created_at: todayTs,
      content:
        'The following is a <SYSTEM_MESSAGE> not actually sent by the user.\n\n<SYSTEM_MESSAGE>\n[swarm] new board message #41\n</SYSTEM_MESSAGE>',
    },
    {
      step_index: 1,
      source: 'MODEL',
      type: 'PLANNER_RESPONSE',
      status: 'DONE',
      created_at: todayTs,
      model: 'claude-opus-5-5-high',
      input_tokens: 5_000,
      cache_read_tokens: 45_000,
      output_tokens: 1_000,
      content: 'Worker run done.',
    },
    {
      step_index: 2,
      source: 'MODEL',
      type: 'PLANNER_RESPONSE',
      status: 'DONE',
      created_at: prevSundayTs,
      model: 'gemini-4-hydrogen-medium',
      input_tokens: 4_000,
      cache_read_tokens: 16_000,
      output_tokens: 500,
      content: 'Previous week worker run.',
    },
  ]);

  const monitor = new MetricsMonitor({ brainDir, dataDir });
  assert.equal(monitor.getWeeklyBudgetTokens(), DEFAULT_WEEKLY_BUDGET_TOKENS);

  const metrics = monitor.getUsageMetrics({
    now: fixedNow,
    activeBridgeSessions: 1,
    totalBridgeSessions: 2,
  });

  // Today: human today (20k + 180k + 5k = 205k) + worker today (5k + 45k + 1k = 51k) = 256k
  assert.equal(metrics.today.inputTokens, 25_000);
  assert.equal(metrics.today.cacheReadTokens, 225_000);
  assert.equal(metrics.today.outputTokens, 6_000);
  assert.equal(metrics.today.totalTokens, 256_000);
  assert.equal(metrics.today.cacheHitRate, 0.9);
  assert.equal(metrics.today.requests, 2);

  // Week (Mon Nov 23 .. Mon Nov 30): today (256k) + Monday (102k) = 358k (excludes prevSundayTs!)
  assert.equal(metrics.week.inputTokens, 35_000);
  assert.equal(metrics.week.cacheReadTokens, 315_000);
  assert.equal(metrics.week.outputTokens, 8_000);
  assert.equal(metrics.week.totalTokens, 358_000);
  assert.equal(metrics.week.cacheHitRate, 0.9);
  assert.equal(metrics.week.requests, 3);
  assert.equal(metrics.week.budgetTokens, 50_000_000);
  assert.equal(metrics.week.budgetUsedRatio, 0.0072);
  assert.equal(metrics.week.quotaSource, 'local_estimated_budget');

  // 7-day trend: 7 entries oldest -> today, last entry labeled '今', includes prevSunday (index 3)
  assert.equal(metrics.dailyTrend.length, 7);
  assert.equal(metrics.dailyTrend[6].label, '今');
  assert.equal(metrics.dailyTrend[6].date, '2026-11-25');
  assert.equal(metrics.dailyTrend[6].totalTokens, 256_000);
  const mondayBucket = metrics.dailyTrend.find((d) => d.date === '2026-11-23');
  assert.ok(mondayBucket);
  assert.equal(mondayBucket.label, '一');
  assert.equal(mondayBucket.totalTokens, 102_000);
  const sundayBucket = metrics.dailyTrend.find((d) => d.date === '2026-11-22');
  assert.ok(sundayBucket);
  assert.equal(sundayBucket.label, '日');
  assert.equal(sundayBucket.totalTokens, 20_500);

  // Models sorted by totalTokens desc (within current week)
  assert.equal(metrics.models.length, 2);
  assert.equal(metrics.models[0].model, 'gemini-4-neon-medium');
  assert.equal(metrics.models[0].displayName, 'Gemini 4 Neon (Medium)');
  assert.equal(metrics.models[0].totalTokens, 307_000);
  assert.equal(metrics.models[0].requests, 2);
  assert.equal(metrics.models[0].cacheHitRate, 0.9);
  assert.equal(metrics.models[1].model, 'claude-opus-5-5-high');
  assert.equal(metrics.models[1].displayName, 'Claude Opus 5.5 (High)');
  assert.equal(metrics.models[1].totalTokens, 51_000);
  assert.ok(Math.abs(metrics.models[0].share + metrics.models[1].share - 1) < 0.001);

  // Sessions summary separates human (2 bridge + 1 desktop) vs worker (1 desktop)
  assert.equal(metrics.sessions.activeCount, 1);
  assert.equal(metrics.sessions.totalHumanSessions, 3);
  assert.equal(metrics.sessions.totalWorkerSessions, 1);

  // Budget update validation + persistence across reload
  assert.equal(monitor.setWeeklyBudgetTokens(50_000).ok, false);
  assert.equal(monitor.setWeeklyBudgetTokens('1000000').ok, false);
  assert.equal(monitor.setWeeklyBudgetTokens(Number.NaN).ok, false);

  const updated = monitor.setWeeklyBudgetTokens(1_000_000);
  assert.equal(updated.ok, true);
  assert.equal(updated.data.weeklyBudgetTokens, 1_000_000);

  // Reload fresh instance from same dataDir
  const reloaded = new MetricsMonitor({ brainDir, dataDir });
  assert.equal(reloaded.getWeeklyBudgetTokens(), 1_000_000);
  const reloadedMetrics = reloaded.getUsageMetrics({ now: fixedNow });
  assert.equal(reloadedMetrics.week.budgetTokens, 1_000_000);
  assert.equal(reloadedMetrics.week.budgetUsedRatio, 0.358);
});

test('Bridge HTTP API exposes GET /api/metrics/usage, PUT /api/metrics/budget, and session usage', async (t) => {
  const tmpRoot = makeTempDir('ag-metrics-http-');
  const dataDir = path.join(tmpRoot, 'data');
  const brainDir = path.join(tmpRoot, 'brain');
  const repoDir = path.join(tmpRoot, 'repo');
  fs.mkdirSync(repoDir, { recursive: true });

  const nowIso = new Date().toISOString();
  writeTranscript(brainDir, 'conv-live-usage', [
    {
      step_index: 0,
      source: 'USER_EXPLICIT',
      type: 'USER_INPUT',
      status: 'DONE',
      created_at: nowIso,
      content: '<USER_REQUEST>\n查看本次会话的缓存命中率\n</USER_REQUEST>',
    },
    {
      step_index: 1,
      source: 'MODEL',
      type: 'PLANNER_RESPONSE',
      status: 'DONE',
      created_at: nowIso,
      model: 'gemini-4-neon-medium',
      input_tokens: 15_000,
      cache_read_tokens: 85_000,
      output_tokens: 3_000,
      content: '当前缓存命中率为 85%。',
    },
  ]);

  const bridge = createBridgeServer({
    host: '127.0.0.1',
    port: 0,
    dataDir,
    brainDir,
    workspaces: [repoDir],
    driver: 'mock',
    watchWorkspaces: false,
    initialCode: '112233',
  });

  const { port } = await bridge.start();
  const baseUrl = `http://127.0.0.1:${port}`;
  t.after(async () => {
    await bridge.stop();
    fs.rmSync(tmpRoot, { recursive: true, force: true });
  });

  // Unauthenticated access rejected with 401
  const unauthGet = await api(baseUrl, 'GET', '/api/metrics/usage');
  assert.equal(unauthGet.status, 401);
  const unauthPut = await api(baseUrl, 'PUT', '/api/metrics/budget', {
    body: { weeklyBudgetTokens: 20_000_000 },
  });
  assert.equal(unauthPut.status, 401);

  // Pair to obtain Bearer token
  const pairRes = await api(baseUrl, 'POST', '/api/pair', {
    body: { code: '112233', deviceName: 'Xiaomi Metrics Test' },
  });
  assert.equal(pairRes.status, 200);
  const token = pairRes.json.token;

  // GET /api/metrics/usage
  const usageRes = await api(baseUrl, 'GET', '/api/metrics/usage', { token });
  assert.equal(usageRes.status, 200);
  assert.ok(typeof usageRes.json.generatedAt === 'string');
  assert.equal(usageRes.json.today.inputTokens, 15_000);
  assert.equal(usageRes.json.today.cacheReadTokens, 85_000);
  assert.equal(usageRes.json.today.outputTokens, 3_000);
  assert.equal(usageRes.json.today.totalTokens, 103_000);
  assert.equal(usageRes.json.today.cacheHitRate, 0.85);
  assert.equal(usageRes.json.today.requests, 1);
  assert.equal(usageRes.json.week.budgetTokens, 50_000_000);
  assert.equal(usageRes.json.week.quotaSource, 'local_estimated_budget');
  assert.equal(usageRes.json.dailyTrend.length, 7);
  assert.equal(usageRes.json.dailyTrend[6].label, '今');
  assert.equal(usageRes.json.models[0].model, 'gemini-4-neon-medium');
  assert.equal(usageRes.json.sessions.totalHumanSessions, 1);
  assert.equal(usageRes.json.sessions.totalWorkerSessions, 0);

  // PUT /api/metrics/budget validation error
  const badBudget = await api(baseUrl, 'PUT', '/api/metrics/budget', {
    token,
    body: { weeklyBudgetTokens: 99_999 },
  });
  assert.equal(badBudget.status, 400);
  assert.equal(badBudget.json.error.code, 'BAD_REQUEST');

  // PUT /api/metrics/budget valid update & persistence
  const okBudget = await api(baseUrl, 'PUT', '/api/metrics/budget', {
    token,
    body: { weeklyBudgetTokens: 1_000_000 },
  });
  assert.equal(okBudget.status, 200);
  assert.equal(okBudget.json.weeklyBudgetTokens, 1_000_000);
  assert.equal(fs.existsSync(path.join(dataDir, 'metrics-config.json')), true);

  const afterBudget = await api(baseUrl, 'GET', '/api/metrics/usage', { token });
  assert.equal(afterBudget.status, 200);
  assert.equal(afterBudget.json.week.budgetTokens, 1_000_000);
  assert.equal(afterBudget.json.week.budgetUsedRatio, 0.103);

  // Per-session usage exposed in both /api/sessions list and /api/sessions/:id detail
  const listRes = await api(baseUrl, 'GET', '/api/sessions?source=desktop', { token });
  assert.equal(listRes.status, 200);
  const summary = listRes.json.sessions.find((s) => s.id === 'desktop_conv-live-usage');
  assert.ok(summary);
  assert.deepEqual(summary.usage, {
    inputTokens: 15_000,
    cacheReadTokens: 85_000,
    outputTokens: 3_000,
    totalTokens: 103_000,
    cacheHitRate: 0.85,
  });

  const detailRes = await api(baseUrl, 'GET', '/api/sessions/desktop_conv-live-usage', { token });
  assert.equal(detailRes.status, 200);
  assert.deepEqual(detailRes.json.session.usage, summary.usage);
});

test('MetricsMonitor classifies gemini vs claude_gpt groups, filters rolling 5h window, and updates per-group budgets', async (t) => {
  assert.equal(classifyModelGroup('claude-opus-5-5-high'), 'claude_gpt');
  assert.equal(classifyModelGroup('Claude-Sonnet-4'), 'claude_gpt');
  assert.equal(classifyModelGroup('gpt-oss-120b-medium'), 'claude_gpt');
  assert.equal(classifyModelGroup('GPT-5-high'), 'claude_gpt');
  assert.equal(classifyModelGroup('gemini-4-neon-medium'), 'gemini');
  assert.equal(classifyModelGroup('orchestrator-v2'), 'gemini');
  assert.equal(classifyModelGroup('unknown'), 'gemini');
  assert.equal(classifyModelGroup(''), 'gemini');

  const tmpRoot = makeTempDir('ag-metrics-groups-');
  const brainDir = path.join(tmpRoot, 'brain');
  const dataDir = path.join(tmpRoot, 'data');
  const repoDir = path.join(tmpRoot, 'repo');
  fs.mkdirSync(repoDir, { recursive: true });
  t.after(() => fs.rmSync(tmpRoot, { recursive: true, force: true }));

  // Fixed local reference time: Wednesday 2026-11-25 14:00:00
  const fixedNow = new Date(2026, 10, 25, 14, 0, 0, 0);
  const within5hTs = new Date(fixedNow.getTime() - 2 * 3600 * 1000).toISOString(); // 12:00 (inside 5h & week)
  const exact5hTs = new Date(fixedNow.getTime() - 5 * 3600 * 1000).toISOString(); // 09:00 (exact 5h boundary, included)
  const outside5hSameDayTs = new Date(fixedNow.getTime() - (5 * 3600 + 60) * 1000).toISOString(); // 08:59 (outside 5h, inside week)
  const mondayTs = new Date(2026, 10, 23, 10, 0, 0, 0).toISOString(); // Monday (outside 5h, inside week)

  writeTranscript(brainDir, 'conv-groups-test', [
    {
      step_index: 0,
      source: 'USER_EXPLICIT',
      type: 'USER_INPUT',
      status: 'DONE',
      created_at: mondayTs,
      content: '<USER_REQUEST>\n测试分组统计与5小时滑动窗口\n</USER_REQUEST>',
    },
    // Gemini: inside 5h (10k + 90k + 2k = 102k)
    {
      step_index: 1,
      source: 'MODEL',
      type: 'PLANNER_RESPONSE',
      status: 'DONE',
      created_at: within5hTs,
      model: 'gemini-4-neon-medium',
      input_tokens: 10_000,
      cache_read_tokens: 90_000,
      output_tokens: 2_000,
    },
    // Orchestrator -> Gemini group: exact 5h boundary (5k + 15k + 1k = 21k)
    {
      step_index: 2,
      source: 'MODEL',
      type: 'PLANNER_RESPONSE',
      status: 'DONE',
      created_at: exact5hTs,
      model: 'orchestrator-router',
      input_tokens: 5_000,
      cache_read_tokens: 15_000,
      output_tokens: 1_000,
    },
    // Gemini: outside 5h (5h + 1m ago), inside week (20k + 80k + 5k = 105k)
    {
      step_index: 3,
      source: 'MODEL',
      type: 'PLANNER_RESPONSE',
      status: 'DONE',
      created_at: outside5hSameDayTs,
      model: 'gemini-4-hydrogen-tiered-high',
      input_tokens: 20_000,
      cache_read_tokens: 80_000,
      output_tokens: 5_000,
    },
    // Claude: inside 5h (8k + 32k + 4k = 44k)
    {
      step_index: 4,
      source: 'MODEL',
      type: 'PLANNER_RESPONSE',
      status: 'DONE',
      created_at: within5hTs,
      model: 'claude-opus-5-5-high',
      input_tokens: 8_000,
      cache_read_tokens: 32_000,
      output_tokens: 4_000,
    },
    // GPT: Monday (outside 5h, inside week) (12k + 48k + 6k = 66k)
    {
      step_index: 5,
      source: 'MODEL',
      type: 'PLANNER_RESPONSE',
      status: 'DONE',
      created_at: mondayTs,
      model: 'gpt-oss-120b-medium',
      input_tokens: 12_000,
      cache_read_tokens: 48_000,
      output_tokens: 6_000,
    },
  ]);

  const monitor = new MetricsMonitor({ brainDir, dataDir });
  const metrics = monitor.getUsageMetrics({ now: fixedNow });

  assert.equal(Array.isArray(metrics.groups), true);
  assert.equal(metrics.groups.length, 2);

  const gemini = metrics.groups.find((g) => g.id === 'gemini');
  const claudeGpt = metrics.groups.find((g) => g.id === 'claude_gpt');
  assert.ok(gemini);
  assert.ok(claudeGpt);

  assert.equal(gemini.label, 'Gemini 系列');
  assert.equal(claudeGpt.label, 'Claude / GPT 系列');

  // Gemini week: 102k + 21k + 105k = 228k (3 requests)
  assert.equal(gemini.week.inputTokens, 35_000);
  assert.equal(gemini.week.cacheReadTokens, 185_000);
  assert.equal(gemini.week.outputTokens, 8_000);
  assert.equal(gemini.week.totalTokens, 228_000);
  assert.equal(gemini.week.requests, 3);
  assert.equal(gemini.week.budgetTokens, DEFAULT_GEMINI_WEEKLY_BUDGET);
  assert.equal(gemini.week.usedRatio, 0.0005);

  // Gemini window5h: 102k + 21k = 123k (2 requests, excludes 5h+1m event)
  assert.equal(gemini.window5h.inputTokens, 15_000);
  assert.equal(gemini.window5h.cacheReadTokens, 105_000);
  assert.equal(gemini.window5h.outputTokens, 3_000);
  assert.equal(gemini.window5h.totalTokens, 123_000);
  assert.equal(gemini.window5h.cacheHitRate, 0.875);
  assert.equal(gemini.window5h.requests, 2);
  assert.equal(gemini.window5h.budgetTokens, DEFAULT_GEMINI_5H_BUDGET);
  assert.equal(gemini.window5h.usedRatio, 0.0012);

  // Claude / GPT week: 44k + 66k = 110k (2 requests)
  assert.equal(claudeGpt.week.inputTokens, 20_000);
  assert.equal(claudeGpt.week.cacheReadTokens, 80_000);
  assert.equal(claudeGpt.week.outputTokens, 10_000);
  assert.equal(claudeGpt.week.totalTokens, 110_000);
  assert.equal(claudeGpt.week.cacheHitRate, 0.8);
  assert.equal(claudeGpt.week.requests, 2);
  assert.equal(claudeGpt.week.budgetTokens, DEFAULT_CLAUDE_GPT_WEEKLY_BUDGET);
  assert.equal(claudeGpt.week.usedRatio, 0.0006);

  // Claude / GPT window5h: 44k (1 request, excludes Monday GPT event)
  assert.equal(claudeGpt.window5h.inputTokens, 8_000);
  assert.equal(claudeGpt.window5h.cacheReadTokens, 32_000);
  assert.equal(claudeGpt.window5h.outputTokens, 4_000);
  assert.equal(claudeGpt.window5h.totalTokens, 44_000);
  assert.equal(claudeGpt.window5h.cacheHitRate, 0.8);
  assert.equal(claudeGpt.window5h.requests, 1);
  assert.equal(claudeGpt.window5h.budgetTokens, DEFAULT_CLAUDE_GPT_5H_BUDGET);
  assert.equal(claudeGpt.window5h.usedRatio, 0.0009);

  // Atomic validation & persistence for per-group budgets
  assert.equal(monitor.setBudgets({}).ok, false);
  const badPatch = monitor.setBudgets({ geminiWeeklyBudget: 1_000_000, claudeGpt5hBudget: 9_999 });
  assert.equal(badPatch.ok, false);
  assert.equal(monitor.geminiWeeklyBudget, DEFAULT_GEMINI_WEEKLY_BUDGET); // unchanged due to atomic validation

  const okPatch = monitor.setBudgets({
    geminiWeeklyBudget: 1_000_000,
    gemini5hBudget: 500_000,
    claudeGptWeeklyBudget: 200_000,
    claudeGpt5hBudget: 100_000,
  });
  assert.equal(okPatch.ok, true);
  assert.deepEqual(okPatch.data, {
    weeklyBudgetTokens: DEFAULT_WEEKLY_BUDGET_TOKENS,
    geminiWeeklyBudget: 1_000_000,
    gemini5hBudget: 500_000,
    claudeGptWeeklyBudget: 200_000,
    claudeGpt5hBudget: 100_000,
  });

  // Reload from .data/metrics-config.json and verify ratios
  const reloaded = new MetricsMonitor({ brainDir, dataDir });
  const after = reloaded.getUsageMetrics({ now: fixedNow });
  const reloadedGemini = after.groups.find((g) => g.id === 'gemini');
  const reloadedClaude = after.groups.find((g) => g.id === 'claude_gpt');
  assert.equal(reloadedGemini.week.budgetTokens, 1_000_000);
  assert.equal(reloadedGemini.week.usedRatio, 0.228);
  assert.equal(reloadedGemini.window5h.budgetTokens, 500_000);
  assert.equal(reloadedGemini.window5h.usedRatio, 0.246);
  assert.equal(reloadedClaude.week.budgetTokens, 200_000);
  assert.equal(reloadedClaude.week.usedRatio, 0.55);
  assert.equal(reloadedClaude.window5h.budgetTokens, 100_000);
  assert.equal(reloadedClaude.window5h.usedRatio, 0.44);

  // Verify HTTP PUT /api/metrics/budget with partial per-group fields
  const bridge = createBridgeServer({
    host: '127.0.0.1',
    port: 0,
    dataDir,
    brainDir,
    workspaces: [repoDir],
    driver: 'mock',
    watchWorkspaces: false,
    initialCode: '445566',
  });
  const { port } = await bridge.start();
  const baseUrl = `http://127.0.0.1:${port}`;
  t.after(async () => {
    await bridge.stop();
  });

  const pairRes = await api(baseUrl, 'POST', '/api/pair', {
    body: { code: '445566', deviceName: 'Quota Groups Test' },
  });
  assert.equal(pairRes.status, 200);
  const token = pairRes.json.token;

  const emptyPut = await api(baseUrl, 'PUT', '/api/metrics/budget', { token, body: {} });
  assert.equal(emptyPut.status, 400);

  const partialPut = await api(baseUrl, 'PUT', '/api/metrics/budget', {
    token,
    body: { claudeGpt5hBudget: 250_000 },
  });
  assert.equal(partialPut.status, 200);
  assert.equal(partialPut.json.claudeGpt5hBudget, 250_000);
  assert.equal(partialPut.json.geminiWeeklyBudget, 1_000_000);

  const usageRes = await api(baseUrl, 'GET', '/api/metrics/usage', { token });
  assert.equal(usageRes.status, 200);
  assert.equal(usageRes.json.groups.length, 2);
  assert.equal(usageRes.json.groups[0].id, 'gemini');
  assert.equal(usageRes.json.groups[0].week.budgetTokens, 1_000_000);
  assert.equal(usageRes.json.groups[1].id, 'claude_gpt');
  assert.equal(usageRes.json.groups[1].window5h.budgetTokens, 250_000);
});
