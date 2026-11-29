import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { exec, execFile, execFileSync } from 'node:child_process';

const DEFAULT_CACHE_TTL_MS = 15_000;
const DEFAULT_CLI_CACHE_TTL_MS = 60_000;
const DEFAULT_HTTP_TIMEOUT_MS = 4_000;
const DEFAULT_COMMAND_TIMEOUT_MS = 5_000;
const DEFAULT_CLI_TIMEOUT_MS = 20_000;
const DEFAULT_STALE_AFTER_MS = 30 * 60 * 1000; // 30 minutes

const LOOPBACK_HOSTS = new Set(['127.0.0.1', 'localhost', '::1', '[::1]']);

function clampPercent(value) {
  const num = Number(value);
  if (!Number.isFinite(num)) return null;
  const clamped = Math.max(0, Math.min(100, num));
  return Math.round(clamped * 10) / 10;
}

function normalizePercentFromWindow(win) {
  if (!win || typeof win !== 'object') return null;
  if (win.remainingPercent !== undefined && win.remainingPercent !== null) {
    return clampPercent(win.remainingPercent);
  }
  if (win.remaining_percent !== undefined && win.remaining_percent !== null) {
    return clampPercent(win.remaining_percent);
  }
  if (win.remainingRatio !== undefined && win.remainingRatio !== null) {
    const ratio = Number(win.remainingRatio);
    if (Number.isFinite(ratio)) {
      return clampPercent(ratio <= 1 ? ratio * 100 : ratio);
    }
  }
  if (win.remaining_ratio !== undefined && win.remaining_ratio !== null) {
    const ratio = Number(win.remaining_ratio);
    if (Number.isFinite(ratio)) {
      return clampPercent(ratio <= 1 ? ratio * 100 : ratio);
    }
  }
  return null;
}

function toLocalIsoString(dateOrMs) {
  const d = dateOrMs instanceof Date ? dateOrMs : new Date(dateOrMs);
  if (!Number.isFinite(d.getTime())) return null;
  const pad = (n) => String(n).padStart(2, '0');
  const offsetMin = -d.getTimezoneOffset();
  const sign = offsetMin >= 0 ? '+' : '-';
  const absMin = Math.abs(offsetMin);
  const offH = pad(Math.floor(absMin / 60));
  const offM = pad(absMin % 60);
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}${sign}${offH}:${offM}`;
}

function normalizeResetAt(win) {
  if (!win || typeof win !== 'object') return null;
  const raw = win.resetAt ?? win.reset_at ?? win.nextResetAt ?? null;
  if (raw === null || raw === undefined) return null;
  const str = String(raw).trim();
  if (!str) return null;
  const parsed = Date.parse(str);
  return Number.isFinite(parsed) ? toLocalIsoString(parsed) : str;
}

function normalizeWindow(win) {
  if (!win || typeof win !== 'object') return null;
  const remainingPercent = normalizePercentFromWindow(win);
  const resetAt = normalizeResetAt(win);
  if (remainingPercent === null && resetAt === null) return null;
  return {
    remainingPercent,
    resetAt,
  };
}

function normalizeGroupId(rawId, label) {
  const src = String(rawId || label || '').trim().toLowerCase();
  if (!src) return null;
  if (src.includes('claude') || src.includes('gpt')) return 'claude_gpt';
  if (src.includes('gemini')) return 'gemini';
  return src.replace(/[^a-z0-9_-]+/g, '_').replace(/^_+|_+$/g, '') || null;
}

function defaultLabelForGroup(id, fallback) {
  if (fallback && String(fallback).trim()) return String(fallback).trim();
  if (id === 'gemini') return 'Gemini 系列';
  if (id === 'claude_gpt') return 'Claude / GPT 系列';
  return id;
}

export function isAllowedLocalQuotaUrl(rawUrl) {
  if (!rawUrl || typeof rawUrl !== 'string') return false;
  try {
    const parsed = new URL(rawUrl.trim());
    if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') return false;
    return LOOPBACK_HOSTS.has(parsed.hostname.toLowerCase());
  } catch {
    return false;
  }
}

/**
 * Detects the official Antigravity CLI (`agy`) binary across PATH and standard install locations.
 */
export function detectOfficialAgyBinary() {
  const candidates = [];
  if (process.platform === 'win32') {
    const localAppData = process.env.LOCALAPPDATA || path.join(os.homedir(), 'AppData', 'Local');
    candidates.push(path.join(localAppData, 'agy', 'bin', 'agy.exe'));
  } else {
    candidates.push(path.join(os.homedir(), '.local', 'bin', 'agy'));
    candidates.push('/usr/local/bin/agy');
  }

  for (const candidate of candidates) {
    try {
      if (candidate && fs.existsSync(candidate) && fs.statSync(candidate).isFile()) {
        return candidate;
      }
    } catch {
      // ignore
    }
  }

  try {
    const cmd = process.platform === 'win32' ? 'where.exe' : 'which';
    const out = execFileSync(cmd, ['agy'], {
      encoding: 'utf8',
      stdio: ['ignore', 'pipe', 'ignore'],
      windowsHide: true,
    });
    const first = out.split(/\r?\n/).map((s) => s.trim()).find(Boolean);
    if (first && fs.existsSync(first)) return first;
  } catch {
    // not in PATH
  }
  return null;
}

/**
 * Parses official `agy -p /usage` (TSV) and optional `agy -p /credits` output
 * into the Bridge standard external quota structure.
 */
export function parseOfficialAgyUsageOutput(usageText, creditsText = '') {
  const lines = String(usageText || '')
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter(Boolean);

  const groupMap = new Map();

  for (const line of lines) {
    const cols = line.split('\t').map((c) => c.trim());
    if (cols.length < 3) continue;
    const [rawGroup, rawMetric, rawVal, rawReset] = cols;
    const id = normalizeGroupId(rawGroup, rawGroup);
    if (!id) continue;

    let entry = groupMap.get(id);
    if (!entry) {
      entry = {
        id,
        label: defaultLabelForGroup(id, ''),
        weekly: null,
        window5h: null,
      };
      groupMap.set(id, entry);
    }

    const metricLower = rawMetric.toLowerCase();
    const isWeekly = metricLower.includes('weekly') || metricLower.includes('week');
    const is5h = metricLower.includes('five hour') || metricLower.includes('5h') || metricLower.includes('5 hour');
    if (!isWeekly && !is5h) continue;

    const valLower = rawVal.toLowerCase();
    let remainingPercent = null;
    if (valLower === 'disabled') {
      remainingPercent = 0;
    } else {
      const m = rawVal.match(/(\d+(?:\.\d+)?)\s*%/);
      if (m) {
        remainingPercent = clampPercent(m[1]);
      }
    }

    let resetAt = null;
    if (rawReset) {
      const parsed = Date.parse(rawReset);
      resetAt = Number.isFinite(parsed) ? toLocalIsoString(parsed) : rawReset;
    }

    const win = remainingPercent !== null || resetAt !== null ? { remainingPercent, resetAt } : null;
    if (win) {
      if (isWeekly) entry.weekly = win;
      else if (is5h) entry.window5h = win;
    }
  }

  let aiCredits = null;
  const creditLines = String(creditsText || '').split(/\r?\n/);
  for (const line of creditLines) {
    const m = line.match(/remaining\s+credits\s*[:\t ]\s*(\d+(?:\.\d+)?)/i);
    if (m) {
      const num = Number(m[1]);
      if (Number.isFinite(num) && num >= 0) {
        aiCredits = Math.round(num * 100) / 100;
        break;
      }
    }
  }

  const groups = Array.from(groupMap.values()).filter((g) => g.weekly || g.window5h);
  if (groups.length === 0) {
    throw new Error('未能从官方命令行解析出有效的额度信息');
  }

  return {
    sourceLabel: '官方 CLI 实时额度',
    updatedAt: new Date().toISOString(),
    aiCredits,
    groups,
  };
}

/**
 * Validates and normalizes an external quota JSON payload into the Bridge standard format.
 */
export function normalizeExternalQuotaPayload(
  payload,
  { fallbackSourceLabel = null, nowMs = Date.now(), staleAfterMs = DEFAULT_STALE_AFTER_MS } = {}
) {
  if (!payload || typeof payload !== 'object' || Array.isArray(payload)) {
    throw new Error('外部额度数据必须是 JSON 对象');
  }

  const rawGroups = Array.isArray(payload.groups) ? payload.groups : [];
  const groups = [];
  const seenIds = new Set();

  for (const item of rawGroups) {
    if (!item || typeof item !== 'object') continue;
    const id = normalizeGroupId(item.id, item.label || item.name);
    if (!id || seenIds.has(id)) continue;
    const weekly = normalizeWindow(item.weekly ?? item.week);
    const window5h = normalizeWindow(item.window5h ?? item.fiveHour ?? item.five_hour);
    if (!weekly && !window5h) continue;
    seenIds.add(id);
    groups.push({
      id,
      label: defaultLabelForGroup(id, item.label || item.name),
      weekly,
      window5h,
    });
  }

  let aiCredits = null;
  const rawCredits = payload.aiCredits ?? payload.ai_credits ?? payload.credits;
  if (rawCredits !== undefined && rawCredits !== null && rawCredits !== '') {
    const num = Number(rawCredits);
    if (Number.isFinite(num) && num >= 0) {
      aiCredits = Math.round(num * 100) / 100;
    }
  }

  if (groups.length === 0 && aiCredits === null) {
    throw new Error('外部额度数据缺少有效的模型分组或积分字段');
  }

  let updatedAt = null;
  let stale = false;
  const rawUpdated = payload.updatedAt ?? payload.updated_at ?? payload.timestamp;
  if (rawUpdated) {
    const parsed = Date.parse(String(rawUpdated));
    if (Number.isFinite(parsed)) {
      updatedAt = toLocalIsoString(parsed);
      stale = nowMs - parsed > staleAfterMs;
    }
  }

  const sourceLabel =
    String(payload.sourceLabel || payload.source_label || fallbackSourceLabel || '').trim() || null;

  return {
    sourceLabel,
    updatedAt,
    stale,
    aiCredits,
    groups,
  };
}

/**
 * Pluggable real-time quota provider.
 * Priority:
 * 1. User-configured local JSON file (`BRIDGE_QUOTA_FILE`)
 * 2. User-configured loopback HTTP endpoint (`BRIDGE_QUOTA_URL`)
 * 3. User-configured local command (`BRIDGE_QUOTA_COMMAND`)
 * 4. Official Antigravity CLI (`agy -p /usage`) when installed locally
 */
export class QuotaProvider {
  constructor({
    quotaFile = '',
    quotaUrl = '',
    quotaCommand = '',
    enableAgyCli = true,
    agyBinaryPath = undefined,
    cacheTtlMs = null,
    httpTimeoutMs = DEFAULT_HTTP_TIMEOUT_MS,
    commandTimeoutMs = DEFAULT_COMMAND_TIMEOUT_MS,
    cliTimeoutMs = DEFAULT_CLI_TIMEOUT_MS,
    staleAfterMs = DEFAULT_STALE_AFTER_MS,
    fetchImpl = null,
    nowFn = () => Date.now(),
  } = {}) {
    this.quotaFile = String(quotaFile || '').trim();
    this.quotaUrl = String(quotaUrl || '').trim();
    this.quotaCommand = String(quotaCommand || '').trim();
    this.enableAgyCli = enableAgyCli;
    this.agyBinaryPath =
      agyBinaryPath !== undefined
        ? agyBinaryPath
        : enableAgyCli
          ? detectOfficialAgyBinary()
          : null;
    this.cacheTtlMs =
      cacheTtlMs !== null
        ? cacheTtlMs
        : this.getMode() === 'agy_cli'
          ? DEFAULT_CLI_CACHE_TTL_MS
          : DEFAULT_CACHE_TTL_MS;
    this.httpTimeoutMs = httpTimeoutMs;
    this.commandTimeoutMs = commandTimeoutMs;
    this.cliTimeoutMs = cliTimeoutMs;
    this.staleAfterMs = staleAfterMs;
    this.fetchImpl = fetchImpl || globalThis.fetch;
    this.nowFn = nowFn;
    this._cache = null;
    this._inflight = null;
  }

  getMode() {
    if (this.quotaFile) return 'file';
    if (this.quotaUrl) return 'http';
    if (this.quotaCommand) return 'command';
    if (this.enableAgyCli && this.agyBinaryPath) return 'agy_cli';
    return 'none';
  }

  isConfigured() {
    return this.getMode() !== 'none';
  }

  /**
   * Fires a non-blocking background fetch at bridge startup so the first mobile
   * request gets an instant cached snapshot without waiting on CLI latency.
   */
  warmup() {
    if (!this.isConfigured()) return;
    this.getSnapshot({ forceRefresh: true }).catch(() => {});
  }

  async getSnapshot({ forceRefresh = false } = {}) {
    const mode = this.getMode();
    if (mode === 'none') {
      return {
        configured: false,
        available: false,
        mode: 'none',
        sourceLabel: null,
        updatedAt: null,
        stale: false,
        error: null,
        aiCredits: null,
        groups: [],
      };
    }

    const nowMs = this.nowFn();
    if (!forceRefresh && this._cache) {
      if (nowMs < this._cache.expiresAt) {
        return this._cache.snapshot;
      }
      // Stale-while-revalidate: return last known good snapshot immediately and refresh in background
      if (this._cache.snapshot?.available) {
        if (!this._inflight) {
          this._inflight = this._fetchSnapshot(mode, nowMs).finally(() => {
            this._inflight = null;
          });
          this._inflight.catch(() => {});
        }
        return this._cache.snapshot;
      }
    }

    // Coalesce concurrent refreshes so multiple mobile polls never spawn duplicate CLI processes
    if (this._inflight) {
      return this._inflight;
    }

    this._inflight = this._fetchSnapshot(mode, nowMs).finally(() => {
      this._inflight = null;
    });
    return this._inflight;
  }

  async _fetchSnapshot(mode, nowMs) {
    let snapshot;
    try {
      let rawPayload;
      let defaultLabel;
      let fileMtimeIso = null;

      if (mode === 'file') {
        defaultLabel = '本地额度文件';
        const resolved = path.resolve(this.quotaFile);
        if (!fs.existsSync(resolved)) {
          throw new Error('未找到配置的额度数据文件');
        }
        const stat = fs.statSync(resolved);
        fileMtimeIso = new Date(stat.mtimeMs).toISOString();
        const text = fs.readFileSync(resolved, 'utf8').trim();
        if (!text) {
          throw new Error('额度数据文件为空');
        }
        try {
          rawPayload = JSON.parse(text);
        } catch {
          throw new Error('额度数据文件不是合法的 JSON 格式');
        }
      } else if (mode === 'http') {
        defaultLabel = '本机额度服务';
        if (!isAllowedLocalQuotaUrl(this.quotaUrl)) {
          throw new Error('外部额度地址仅允许指向本机回环地址（127.0.0.1 / localhost）');
        }
        if (typeof this.fetchImpl !== 'function') {
          throw new Error('当前运行环境不支持 HTTP 请求');
        }
        const controller = new AbortController();
        const timer = setTimeout(() => controller.abort(), this.httpTimeoutMs);
        try {
          const res = await this.fetchImpl(this.quotaUrl, {
            method: 'GET',
            headers: { Accept: 'application/json' },
            signal: controller.signal,
          });
          if (!res.ok) {
            throw new Error(`本机额度服务返回状态码 ${res.status}`);
          }
          rawPayload = await res.json();
        } catch (err) {
          if (err?.name === 'AbortError') {
            throw new Error('请求本机额度服务超时');
          }
          throw err;
        } finally {
          clearTimeout(timer);
        }
      } else if (mode === 'command') {
        defaultLabel = '本机额度脚本';
        rawPayload = await this._runCommand(this.quotaCommand);
      } else {
        defaultLabel = '官方 CLI 实时额度';
        const [usageOut, creditsOut] = await Promise.all([
          this._runAgySlashCommand('/usage'),
          this._runAgySlashCommand('/credits').catch(() => ''),
        ]);
        rawPayload = parseOfficialAgyUsageOutput(usageOut, creditsOut);
      }

      const normalized = normalizeExternalQuotaPayload(rawPayload, {
        fallbackSourceLabel: defaultLabel,
        nowMs,
        staleAfterMs: this.staleAfterMs,
      });

      const effectiveUpdatedAt = normalized.updatedAt || fileMtimeIso || new Date(nowMs).toISOString();
      const effectiveUpdatedMs = Date.parse(effectiveUpdatedAt);
      const effectiveStale = Number.isFinite(effectiveUpdatedMs)
        ? nowMs - effectiveUpdatedMs > this.staleAfterMs
        : normalized.stale;

      snapshot = {
        configured: true,
        available: true,
        mode,
        sourceLabel: normalized.sourceLabel,
        updatedAt: effectiveUpdatedAt,
        stale: effectiveStale,
        error: null,
        aiCredits: normalized.aiCredits,
        groups: normalized.groups,
      };
    } catch (err) {
      snapshot = {
        configured: true,
        available: false,
        mode,
        sourceLabel: null,
        updatedAt: null,
        stale: false,
        error: err?.message ? String(err.message) : '实时额度数据源暂不可用',
        aiCredits: null,
        groups: [],
      };
    }

    this._cache = {
      expiresAt: nowMs + this.cacheTtlMs,
      snapshot,
    };
    return snapshot;
  }

  _runAgySlashCommand(slashCmd) {
    return new Promise((resolve, reject) => {
      execFile(
        this.agyBinaryPath,
        ['-p', slashCmd, '--print-timeout', '15s'],
        {
          timeout: this.cliTimeoutMs,
          maxBuffer: 512 * 1024,
          windowsHide: true,
        },
        (err, stdout, stderr) => {
          if (err) {
            if (err.killed) {
              reject(new Error(`调用官方命令行 ${slashCmd} 超时`));
              return;
            }
            const detail = String(stderr || err.message || '').trim();
            reject(new Error(`调用官方命令行 ${slashCmd} 失败：${detail}`));
            return;
          }
          resolve(String(stdout || '').trim());
        }
      );
    });
  }

  _runCommand(command) {
    return new Promise((resolve, reject) => {
      exec(
        command,
        {
          timeout: this.commandTimeoutMs,
          maxBuffer: 512 * 1024,
          windowsHide: true,
        },
        (err, stdout) => {
          if (err) {
            if (err.killed) {
              reject(new Error('执行本机额度脚本超时'));
              return;
            }
            reject(new Error(`执行本机额度脚本失败：${err.message}`));
            return;
          }
          const text = String(stdout || '').trim();
          if (!text) {
            reject(new Error('本机额度脚本未输出任何内容'));
            return;
          }
          try {
            resolve(JSON.parse(text));
          } catch {
            reject(new Error('本机额度脚本输出不是合法的 JSON 格式'));
          }
        }
      );
    });
  }
}
