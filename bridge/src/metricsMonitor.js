import fs from 'node:fs';
import path from 'node:path';
import { cleanTranscriptMessage, isInternalWorkerPrompt } from './desktopMonitor.js';

export const DEFAULT_WEEKLY_BUDGET_TOKENS = 50_000_000;
export const MIN_WEEKLY_BUDGET_TOKENS = 100_000;
export const MIN_GROUP_BUDGET_TOKENS = 10_000;
export const DEFAULT_GEMINI_WEEKLY_BUDGET = 500_000_000;
export const DEFAULT_GEMINI_5H_BUDGET = 100_000_000;
export const DEFAULT_CLAUDE_GPT_WEEKLY_BUDGET = 200_000_000;
export const DEFAULT_CLAUDE_GPT_5H_BUDGET = 50_000_000;
export const WINDOW_5H_MS = 5 * 3600 * 1000;
export const QUOTA_SOURCE = 'local_estimated_budget';

const WEEKDAY_LABELS_ZH = ['日', '一', '二', '三', '四', '五', '六'];
const SUMMARY_CACHE_TTL_MS = 2000;

export const MODEL_GROUPS = [
  { id: 'gemini', label: 'Gemini 系列' },
  { id: 'claude_gpt', label: 'Claude / GPT 系列' },
];

export function classifyModelGroup(modelId) {
  return /claude|gpt/i.test(String(modelId || '')) ? 'claude_gpt' : 'gemini';
}

function round4(value) {
  if (!Number.isFinite(value)) return 0;
  return Math.round(value * 10_000) / 10_000;
}

export function computeCacheHitRate(inputTokens, cacheReadTokens) {
  const denom = inputTokens + cacheReadTokens;
  if (denom <= 0) return 0;
  return round4(cacheReadTokens / denom);
}

export function formatLocalDateKey(date) {
  const year = date.getFullYear();
  const month = String(date.getMonth() + 1).padStart(2, '0');
  const day = String(date.getDate()).padStart(2, '0');
  return `${year}-${month}-${day}`;
}

export function getLocalDayStart(date) {
  return new Date(date.getFullYear(), date.getMonth(), date.getDate(), 0, 0, 0, 0);
}

export function getLocalWeekBounds(now) {
  const todayStart = getLocalDayStart(now);
  const daysSinceMonday = (todayStart.getDay() + 6) % 7;
  const weekStart = new Date(
    todayStart.getFullYear(),
    todayStart.getMonth(),
    todayStart.getDate() - daysSinceMonday,
    0,
    0,
    0,
    0
  );
  const weekResetAt = new Date(
    weekStart.getFullYear(),
    weekStart.getMonth(),
    weekStart.getDate() + 7,
    0,
    0,
    0,
    0
  );
  return { weekStart, weekResetAt };
}

/**
 * Converts a raw Antigravity model ID (e.g. `gemini-4-neon-medium`,
 * `claude-opus-5-5-high`, `gpt-oss-120b-medium`) into a human-friendly display name.
 */
export function humanizeModelName(modelId) {
  const raw = String(modelId || '').trim();
  if (!raw) return 'Unknown Model';

  const tierMap = {
    xhigh: 'XHigh',
    high: 'High',
    medium: 'Medium',
    low: 'Low',
    minimal: 'Minimal',
  };

  const parts = raw.split('-').filter(Boolean);
  let tier = null;
  if (parts.length > 2) {
    const lastLower = parts[parts.length - 1].toLowerCase();
    if (tierMap[lastLower]) {
      tier = tierMap[lastLower];
      parts.pop();
    }
  }

  // Drop internal routing qualifiers like "tiered"
  const filtered = parts.filter((p) => p.toLowerCase() !== 'tiered');

  // Merge version pairs like ["5", "5"] -> "5.5", and format GPT-OSS / parameter sizes cleanly
  const formatted = [];
  for (let i = 0; i < filtered.length; i += 1) {
    const cur = filtered[i];
    const next = filtered[i + 1];
    const curLower = cur.toLowerCase();
    const nextLower = next ? next.toLowerCase() : '';

    if (curLower === 'gpt' && nextLower === 'oss') {
      formatted.push('GPT-OSS');
      i += 1;
      continue;
    }
    if (/^\d+$/.test(cur) && next && /^\d+$/.test(next)) {
      formatted.push(`${cur}.${next}`);
      i += 1;
      continue;
    }
    if (/^\d+(?:\.\d+)?$/.test(cur)) {
      formatted.push(cur);
    } else if (/^\d+(?:\.\d+)?[bm]$/i.test(cur)) {
      formatted.push(cur.toUpperCase());
    } else if (curLower === 'gpt' || curLower === 'oss') {
      formatted.push(cur.toUpperCase());
    } else {
      formatted.push(cur.charAt(0).toUpperCase() + cur.slice(1).toLowerCase());
    }
  }

  const baseName = formatted.join(' ') || raw;
  return tier ? `${baseName} (${tier})` : baseName;
}

export const formatModelDisplayName = humanizeModelName;

function emptyCounter() {
  return {
    inputTokens: 0,
    cacheReadTokens: 0,
    outputTokens: 0,
    requests: 0,
  };
}

function addToCounter(counter, evt) {
  counter.inputTokens += evt.inputTokens;
  counter.cacheReadTokens += evt.cacheReadTokens;
  counter.outputTokens += evt.outputTokens;
  counter.requests += 1;
}

function finalizeCounter(counter) {
  const totalTokens = counter.inputTokens + counter.cacheReadTokens + counter.outputTokens;
  return {
    inputTokens: counter.inputTokens,
    cacheReadTokens: counter.cacheReadTokens,
    outputTokens: counter.outputTokens,
    totalTokens,
    cacheHitRate: computeCacheHitRate(counter.inputTokens, counter.cacheReadTokens),
    requests: counter.requests,
  };
}

function finalizeWindowCounter(counter, budgetTokens) {
  const stats = finalizeCounter(counter);
  return {
    ...stats,
    budgetTokens,
    usedRatio: budgetTokens > 0 ? round4(stats.totalTokens / budgetTokens) : 0,
  };
}

function toSafeTokenInt(value) {
  const n = Number(value);
  if (!Number.isFinite(n) || n <= 0) return 0;
  return Math.floor(n);
}

/**
 * Extracts per-turn token usage events and session classification from a single
 * transcript.jsonl file. Scans the full file so account metrics stay accurate.
 */
export function scanTranscriptUsageFile(transcriptPath, stat = null) {
  let fileStat = stat;
  if (!fileStat) {
    try {
      fileStat = fs.statSync(transcriptPath);
    } catch {
      return null;
    }
  }

  let raw = '';
  try {
    raw = fs.readFileSync(transcriptPath, 'utf8');
  } catch {
    return null;
  }

  const events = [];
  let hasGenuineUserTurn = false;
  let lastStatus = 'idle';

  for (const line of raw.split(/\r?\n/)) {
    const trimmed = line.trim();
    if (!trimmed) continue;

    let entry;
    try {
      entry = JSON.parse(trimmed);
    } catch {
      continue;
    }
    if (!entry || typeof entry !== 'object') continue;

    const source = String(entry.source || '').toUpperCase();
    const type = String(entry.type || '').toUpperCase();
    const status = String(entry.status || '').toUpperCase();

    if (status === 'RUNNING' || status === 'PENDING' || status === 'IN_PROGRESS') {
      lastStatus = 'running';
    } else if (status === 'ERROR' || status === 'FAILED') {
      lastStatus = 'error';
    } else if (status === 'COMPLETED' || status === 'DONE') {
      lastStatus = 'idle';
    }

    if (source === 'USER_EXPLICIT' || type === 'USER_INPUT') {
      const rawContent = typeof entry.content === 'string' ? entry.content : typeof entry.text === 'string' ? entry.text : '';
      const cleaned = cleanTranscriptMessage(rawContent, { role: 'user' });
      if (cleaned && !isInternalWorkerPrompt(rawContent) && !isInternalWorkerPrompt(cleaned)) {
        hasGenuineUserTurn = true;
      }
      continue;
    }

    if (source === 'MODEL' && type === 'PLANNER_RESPONSE') {
      const inputTokens = toSafeTokenInt(entry.input_tokens);
      const cacheReadTokens = toSafeTokenInt(entry.cache_read_tokens);
      const outputTokens = toSafeTokenInt(entry.output_tokens);
      const model = typeof entry.model === 'string' && entry.model.trim() ? entry.model.trim() : 'unknown';

      let tsMs = fileStat.mtimeMs;
      if (typeof entry.created_at === 'string') {
        const parsedTs = Date.parse(entry.created_at);
        if (Number.isFinite(parsedTs)) {
          tsMs = parsedTs;
        }
      }

      if (inputTokens > 0 || cacheReadTokens > 0 || outputTokens > 0 || entry.model) {
        events.push({
          tsMs,
          model,
          inputTokens,
          cacheReadTokens,
          outputTokens,
        });
      }
    }
  }

  return {
    mtimeMs: fileStat.mtimeMs,
    size: fileStat.size,
    isInternal: !hasGenuineUserTurn,
    lastStatus,
    events,
  };
}

/**
 * Aggregates real token consumption, cache hit rates, 7-day trends, model breakdown,
 * and configurable weekly quota budgets across all local Antigravity transcripts.
 */
export class MetricsMonitor {
  constructor({
    brainDir,
    dataDir,
    defaultBudgetTokens = DEFAULT_WEEKLY_BUDGET_TOKENS,
    defaultGeminiWeeklyBudget = DEFAULT_GEMINI_WEEKLY_BUDGET,
    defaultGemini5hBudget = DEFAULT_GEMINI_5H_BUDGET,
    defaultClaudeGptWeeklyBudget = DEFAULT_CLAUDE_GPT_WEEKLY_BUDGET,
    defaultClaudeGpt5hBudget = DEFAULT_CLAUDE_GPT_5H_BUDGET,
  } = {}) {
    this.brainDir = brainDir;
    this.dataDir = dataDir;
    this.configFile = dataDir ? path.join(dataDir, 'metrics-config.json') : null;
    this.defaultBudgetTokens = defaultBudgetTokens;
    this.weeklyBudgetTokens = defaultBudgetTokens;
    this.geminiWeeklyBudget = defaultGeminiWeeklyBudget;
    this.gemini5hBudget = defaultGemini5hBudget;
    this.claudeGptWeeklyBudget = defaultClaudeGptWeeklyBudget;
    this.claudeGpt5hBudget = defaultClaudeGpt5hBudget;

    this._fileCache = new Map(); // transcriptPath -> { mtimeMs, size, data }
    this._summaryCache = null; // { expiresAt, signature, result }

    this._loadConfig();
  }

  _loadConfig() {
    if (!this.configFile || !fs.existsSync(this.configFile)) return;
    try {
      const raw = fs.readFileSync(this.configFile, 'utf8');
      const parsed = JSON.parse(raw);
      if (!parsed || typeof parsed !== 'object') return;

      const applyIfValid = (field, minVal) => {
        const val = parsed[field];
        if (typeof val === 'number' && Number.isFinite(val) && val >= minVal) {
          this[field] = Math.floor(val);
        }
      };

      applyIfValid('weeklyBudgetTokens', MIN_WEEKLY_BUDGET_TOKENS);
      applyIfValid('geminiWeeklyBudget', MIN_GROUP_BUDGET_TOKENS);
      applyIfValid('gemini5hBudget', MIN_GROUP_BUDGET_TOKENS);
      applyIfValid('claudeGptWeeklyBudget', MIN_GROUP_BUDGET_TOKENS);
      applyIfValid('claudeGpt5hBudget', MIN_GROUP_BUDGET_TOKENS);
    } catch {
      this.weeklyBudgetTokens = this.defaultBudgetTokens;
    }
  }

  _saveConfig() {
    if (!this.configFile || !this.dataDir) return;
    fs.mkdirSync(this.dataDir, { recursive: true });
    const payload = {
      version: 2,
      weeklyBudgetTokens: this.weeklyBudgetTokens,
      geminiWeeklyBudget: this.geminiWeeklyBudget,
      gemini5hBudget: this.gemini5hBudget,
      claudeGptWeeklyBudget: this.claudeGptWeeklyBudget,
      claudeGpt5hBudget: this.claudeGpt5hBudget,
      updatedAt: new Date().toISOString(),
    };
    const tmp = `${this.configFile}.tmp`;
    fs.writeFileSync(tmp, JSON.stringify(payload, null, 2), 'utf8');
    fs.renameSync(tmp, this.configFile);
  }

  getBudgets() {
    return {
      weeklyBudgetTokens: this.weeklyBudgetTokens,
      geminiWeeklyBudget: this.geminiWeeklyBudget,
      gemini5hBudget: this.gemini5hBudget,
      claudeGptWeeklyBudget: this.claudeGptWeeklyBudget,
      claudeGpt5hBudget: this.claudeGpt5hBudget,
    };
  }

  getWeeklyBudgetTokens() {
    return this.weeklyBudgetTokens;
  }

  setBudgets(patch = {}) {
    if (!patch || typeof patch !== 'object' || Array.isArray(patch)) {
      return {
        ok: false,
        status: 400,
        code: 'BAD_REQUEST',
        message: 'Budget payload must be a JSON object',
      };
    }

    const fieldRules = [
      { key: 'weeklyBudgetTokens', min: MIN_WEEKLY_BUDGET_TOKENS },
      { key: 'geminiWeeklyBudget', min: MIN_GROUP_BUDGET_TOKENS },
      { key: 'gemini5hBudget', min: MIN_GROUP_BUDGET_TOKENS },
      { key: 'claudeGptWeeklyBudget', min: MIN_GROUP_BUDGET_TOKENS },
      { key: 'claudeGpt5hBudget', min: MIN_GROUP_BUDGET_TOKENS },
    ];

    const updates = {};
    let providedCount = 0;

    for (const { key, min } of fieldRules) {
      if (!Object.prototype.hasOwnProperty.call(patch, key) || patch[key] === undefined) {
        continue;
      }
      providedCount += 1;
      const val = patch[key];
      if (typeof val !== 'number' || !Number.isFinite(val) || val < min) {
        return {
          ok: false,
          status: 400,
          code: 'BAD_REQUEST',
          message: `${key} must be a finite number >= ${min}`,
        };
      }
      updates[key] = Math.floor(val);
    }

    if (providedCount === 0) {
      return {
        ok: false,
        status: 400,
        code: 'BAD_REQUEST',
        message:
          'At least one budget field (weeklyBudgetTokens, geminiWeeklyBudget, gemini5hBudget, claudeGptWeeklyBudget, claudeGpt5hBudget) is required',
      };
    }

    for (const [key, value] of Object.entries(updates)) {
      this[key] = value;
    }

    this._saveConfig();
    this._summaryCache = null;

    return {
      ok: true,
      data: this.getBudgets(),
    };
  }

  setWeeklyBudgetTokens(rawBudget) {
    return this.setBudgets({ weeklyBudgetTokens: rawBudget });
  }

  _scanAllTranscripts() {
    if (!this.brainDir || !fs.existsSync(this.brainDir)) {
      return [];
    }

    let entries;
    try {
      entries = fs.readdirSync(this.brainDir, { withFileTypes: true });
    } catch {
      return [];
    }

    const activePaths = new Set();
    const scanned = [];

    for (const dirent of entries) {
      if (!dirent.isDirectory()) continue;
      const transcriptPath = path.join(
        this.brainDir,
        dirent.name,
        '.system_generated',
        'logs',
        'transcript.jsonl'
      );

      let stat;
      try {
        stat = fs.statSync(transcriptPath);
        if (!stat.isFile()) continue;
      } catch {
        continue;
      }

      activePaths.add(transcriptPath);
      const cached = this._fileCache.get(transcriptPath);
      if (cached && cached.mtimeMs === stat.mtimeMs && cached.size === stat.size) {
        scanned.push(cached.data);
        continue;
      }

      const data = scanTranscriptUsageFile(transcriptPath, stat);
      if (data) {
        this._fileCache.set(transcriptPath, {
          mtimeMs: stat.mtimeMs,
          size: stat.size,
          data,
        });
        scanned.push(data);
      }
    }

    // Prune deleted files from cache
    for (const key of this._fileCache.keys()) {
      if (!activePaths.has(key)) {
        this._fileCache.delete(key);
      }
    }

    return scanned;
  }

  /**
   * Returns unique model IDs discovered across all local Antigravity transcripts,
   * ordered by most recently seen descending.
   */
  getDiscoveredModels() {
    const scanned = this._scanAllTranscripts();
    const seen = new Map(); // modelId -> lastSeenMs

    for (const item of scanned) {
      for (const evt of item.events) {
        const id = typeof evt.model === 'string' ? evt.model.trim() : '';
        if (!id || id.toLowerCase() === 'unknown') continue;
        const prev = seen.get(id) ?? -1;
        if (evt.tsMs > prev) {
          seen.set(id, evt.tsMs);
        }
      }
    }

    return Array.from(seen.entries())
      .sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0]))
      .map(([id, lastSeenMs]) => ({
        id,
        displayName: humanizeModelName(id),
        lastSeenMs,
      }));
  }

  getUsageMetrics({ now = null, activeBridgeSessions = 0, totalBridgeSessions = 0 } = {}) {
    const useCache = now === null;
    const currentNow = now instanceof Date ? now : new Date();
    const cacheSig = `${this.weeklyBudgetTokens}:${this.geminiWeeklyBudget}:${this.gemini5hBudget}:${this.claudeGptWeeklyBudget}:${this.claudeGpt5hBudget}:${activeBridgeSessions}:${totalBridgeSessions}:${formatLocalDateKey(currentNow)}`;

    if (
      useCache &&
      this._summaryCache &&
      this._summaryCache.signature === cacheSig &&
      Date.now() < this._summaryCache.expiresAt
    ) {
      return this._summaryCache.result;
    }

    const todayStart = getLocalDayStart(currentNow);
    const todayEnd = new Date(
      todayStart.getFullYear(),
      todayStart.getMonth(),
      todayStart.getDate() + 1,
      0,
      0,
      0,
      0
    );
    const { weekStart, weekResetAt } = getLocalWeekBounds(currentNow);

    // Prepare 7-day trend buckets (oldest -> today)
    const dailyBuckets = [];
    const dailyByKey = new Map();
    for (let offset = 6; offset >= 0; offset -= 1) {
      const day = new Date(
        todayStart.getFullYear(),
        todayStart.getMonth(),
        todayStart.getDate() - offset,
        0,
        0,
        0,
        0
      );
      const dateKey = formatLocalDateKey(day);
      const bucket = {
        date: dateKey,
        label: offset === 0 ? '今' : WEEKDAY_LABELS_ZH[day.getDay()],
        counter: emptyCounter(),
      };
      dailyBuckets.push(bucket);
      dailyByKey.set(dateKey, bucket.counter);
    }

    const todayCounter = emptyCounter();
    const weekCounter = emptyCounter();
    const weekModelMap = new Map();
    const trendModelMap = new Map();
    const groupCounters = {
      gemini: { week: emptyCounter(), window5h: emptyCounter() },
      claude_gpt: { week: emptyCounter(), window5h: emptyCounter() },
    };

    const scanned = this._scanAllTranscripts();
    let totalHumanSessions = Number(totalBridgeSessions) || 0;
    let totalWorkerSessions = 0;
    let activeDesktopSessions = 0;

    const todayStartMs = todayStart.getTime();
    const todayEndMs = todayEnd.getTime();
    const weekStartMs = weekStart.getTime();
    const weekResetMs = weekResetAt.getTime();
    const nowMs = currentNow.getTime();
    const window5hStartMs = nowMs - WINDOW_5H_MS;

    const addToModelMap = (map, evt) => {
      let bucket = map.get(evt.model);
      if (!bucket) {
        bucket = emptyCounter();
        map.set(evt.model, bucket);
      }
      addToCounter(bucket, evt);
    };

    for (const item of scanned) {
      if (item.isInternal) {
        totalWorkerSessions += 1;
      } else {
        totalHumanSessions += 1;
      }

      if (item.lastStatus === 'running' && nowMs - item.mtimeMs < 30_000) {
        activeDesktopSessions += 1;
      }

      for (const evt of item.events) {
        const groupId = classifyModelGroup(evt.model);

        if (evt.tsMs >= todayStartMs && evt.tsMs < todayEndMs) {
          addToCounter(todayCounter, evt);
        }

        if (evt.tsMs >= weekStartMs && evt.tsMs < weekResetMs) {
          addToCounter(weekCounter, evt);
          addToCounter(groupCounters[groupId].week, evt);
          addToModelMap(weekModelMap, evt);
        }

        if (evt.tsMs >= window5hStartMs && evt.tsMs <= nowMs) {
          addToCounter(groupCounters[groupId].window5h, evt);
        }

        const evtDateKey = formatLocalDateKey(new Date(evt.tsMs));
        const dayCounter = dailyByKey.get(evtDateKey);
        if (dayCounter) {
          addToCounter(dayCounter, evt);
          addToModelMap(trendModelMap, evt);
        }
      }
    }

    const todaySummary = finalizeCounter(todayCounter);
    const weekTotals = finalizeCounter(weekCounter);
    const budgetTokens = this.weeklyBudgetTokens;
    const budgetUsedRatio = budgetTokens > 0 ? round4(weekTotals.totalTokens / budgetTokens) : 0;

    const groupBudgets = {
      gemini: { week: this.geminiWeeklyBudget, window5h: this.gemini5hBudget },
      claude_gpt: { week: this.claudeGptWeeklyBudget, window5h: this.claudeGpt5hBudget },
    };

    const groups = MODEL_GROUPS.map(({ id, label }) => ({
      id,
      label,
      week: finalizeWindowCounter(groupCounters[id].week, groupBudgets[id].week),
      window5h: finalizeWindowCounter(groupCounters[id].window5h, groupBudgets[id].window5h),
    }));

    const dailyTrend = dailyBuckets.map((b) => ({
      date: b.date,
      label: b.label,
      ...finalizeCounter(b.counter),
    }));

    // Prefer current week model breakdown; fall back to 7-day window if week is empty
    const chosenModelMap = weekModelMap.size > 0 ? weekModelMap : trendModelMap;
    const rawModels = [];
    let modelTotalSum = 0;
    for (const [model, counter] of chosenModelMap.entries()) {
      const stats = finalizeCounter(counter);
      modelTotalSum += stats.totalTokens;
      rawModels.push({
        model,
        displayName: humanizeModelName(model),
        ...stats,
      });
    }
    rawModels.sort((a, b) => b.totalTokens - a.totalTokens || b.requests - a.requests);
    const models = rawModels.map((m) => ({
      ...m,
      share: modelTotalSum > 0 ? round4(m.totalTokens / modelTotalSum) : 0,
    }));

    const result = {
      generatedAt: currentNow.toISOString(),
      today: todaySummary,
      week: {
        weekStart: weekStart.toISOString(),
        weekResetAt: weekResetAt.toISOString(),
        ...weekTotals,
        budgetTokens,
        budgetUsedRatio,
        quotaSource: QUOTA_SOURCE,
      },
      groups,
      dailyTrend,
      models,
      sessions: {
        activeCount: (Number(activeBridgeSessions) || 0) + activeDesktopSessions,
        totalHumanSessions,
        totalWorkerSessions,
      },
    };

    if (useCache) {
      this._summaryCache = {
        expiresAt: Date.now() + SUMMARY_CACHE_TTL_MS,
        signature: cacheSig,
        result,
      };
    }

    return result;
  }
}
