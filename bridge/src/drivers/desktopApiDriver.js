import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { cleanTranscriptMessage } from '../desktopMonitor.js';
import { DEFAULT_MODEL_ID, DEFAULT_MODELS, formatUserFacingError } from './base.js';

const DEFAULT_POLL_INTERVAL_MS = 800;
const DEFAULT_TIMEOUT_MS = 10 * 60 * 1000; // 10 minutes
const DEFAULT_HTTP_TIMEOUT_MS = 15_000;
const MAX_HISTORY_MESSAGES = 8;
const MAX_HISTORY_ITEM_CHARS = 600;
const MAX_HISTORY_TOTAL_CHARS = 3000;

function safeString(value, fallback = '') {
  if (typeof value === 'string') return value;
  if (value === null || value === undefined) return fallback;
  try {
    return JSON.stringify(value);
  } catch {
    return fallback;
  }
}

function sleep(ms, signal) {
  return new Promise((resolve) => {
    if (signal?.aborted) {
      resolve();
      return;
    }
    const timer = setTimeout(() => {
      signal?.removeEventListener('abort', onAbort);
      resolve();
    }, ms);
    const onAbort = () => {
      clearTimeout(timer);
      resolve();
    };
    signal?.addEventListener('abort', onAbort, { once: true });
  });
}

/**
 * Detects whether Antigravity Desktop's local ConversationService environment
 * variables are available in the current process.
 */
export function detectDesktopApi(env = process.env) {
  const address = String(env?.ANTIGRAVITY_LS_ADDRESS || '').trim();
  const csrfToken = String(env?.ANTIGRAVITY_CSRF_TOKEN || '').trim();
  if (!address || !csrfToken) return null;

  const projectId = String(env?.ANTIGRAVITY_PROJECT_ID || '').trim() || null;
  return { address, csrfToken, projectId };
}

/**
 * Appends a clear Chinese attachment summary block with server-verified local file paths
 * so Antigravity Desktop can directly inspect uploaded images, videos, and files.
 */
export function buildPromptWithAttachments(prompt, attachments = []) {
  const basePrompt = String(prompt ?? '').trim();
  if (!Array.isArray(attachments) || attachments.length === 0) {
    return basePrompt;
  }

  const lines = attachments
    .filter((att) => att && att.localPath)
    .map((att) => {
      const name = String(att.name || path.basename(att.localPath));
      const mime = String(att.mimeType || 'application/octet-stream');
      return `- ${name} (${mime}): ${att.localPath}`;
    });

  if (lines.length === 0) {
    return basePrompt;
  }

  const block = `[用户从手机端上传了附件，已保存在本机路径，可直接读取分析：\n${lines.join('\n')}]`;
  return basePrompt ? `${basePrompt}\n\n${block}` : `请查看并分析我上传的附件。\n\n${block}`;
}

/**
 * Prepends a concise prior-turn summary when a bridge session has multi-turn history.
 */
export function buildPromptWithHistory(prompt, history = []) {
  const currentPrompt = String(prompt ?? '').trim();
  if (!Array.isArray(history) || history.length === 0) {
    return currentPrompt;
  }

  const recent = history
    .filter(
      (msg) =>
        msg &&
        (msg.role === 'user' || msg.role === 'assistant') &&
        typeof msg.content === 'string' &&
        msg.content.trim().length > 0
    )
    .slice(-MAX_HISTORY_MESSAGES);

  if (recent.length === 0) {
    return currentPrompt;
  }

  const lines = [];
  let totalChars = 0;
  for (const msg of recent) {
    const roleLabel = msg.role === 'user' ? '用户' : '助手';
    const collapsed = msg.content.replace(/\r\n?/g, '\n').trim();
    const snippet =
      collapsed.length > MAX_HISTORY_ITEM_CHARS
        ? `${collapsed.slice(0, MAX_HISTORY_ITEM_CHARS - 1)}…`
        : collapsed;
    const entry = `${roleLabel}: ${snippet}`;
    if (totalChars + entry.length > MAX_HISTORY_TOTAL_CHARS && lines.length > 0) {
      break;
    }
    lines.push(entry);
    totalChars += entry.length;
  }

  if (lines.length === 0) {
    return currentPrompt;
  }

  return `[此前对话上下文]\n${lines.join('\n')}\n\n[当前请求]\n${currentPrompt}`;
}

/**
 * Driver that connects directly to the already-logged-in local Antigravity Desktop
 * `ConversationService` (Connect HTTP+JSON) and streams live steps from
 * `<brainDir>/<conversationId>/.system_generated/logs/transcript.jsonl`.
 */
export class DesktopApiDriver {
  constructor(options = {}) {
    const detected = detectDesktopApi(options.env || process.env);
    this.id = 'desktop-api';
    this.address = String(options.address || detected?.address || '').trim();
    this.csrfToken = String(options.csrfToken || detected?.csrfToken || '').trim();
    this.projectId =
      options.projectId !== undefined ? options.projectId || null : detected?.projectId || null;
    this.brainDir =
      options.brainDir ||
      process.env.ANTIGRAVITY_BRAIN_DIR ||
      path.join(os.homedir(), '.gemini', 'antigravity', 'brain');
    this.pollIntervalMs = Math.max(20, Number(options.pollIntervalMs) || DEFAULT_POLL_INTERVAL_MS);
    this.timeoutMs = Math.max(500, Number(options.timeoutMs) || DEFAULT_TIMEOUT_MS);
    this.httpTimeoutMs = Math.max(500, Number(options.httpTimeoutMs) || DEFAULT_HTTP_TIMEOUT_MS);
    this.fetchImpl = options.fetchImpl || globalThis.fetch;
  }

  getStatus() {
    const ready = Boolean(this.address && this.csrfToken);
    return {
      driver: this.id,
      ready,
      supportsExecutionPolicy: false,
      message: ready
        ? '已直连本机 Antigravity 桌面端账号'
        : '未检测到本机 Antigravity 桌面端连接信息',
    };
  }

  getModels() {
    return {
      driver: this.id,
      defaultModel: DEFAULT_MODEL_ID,
      models: [...DEFAULT_MODELS],
    };
  }

  _buildUrl(method) {
    const base = /^https?:\/\//i.test(this.address)
      ? this.address.replace(/\/+$/, '')
      : `http://${this.address.replace(/\/+$/, '')}`;
    return `${base}/product.v1.ConversationService/${method}`;
  }

  async _callRpc(method, body, signal) {
    if (!this.address || !this.csrfToken) {
      throw new Error('未检测到本机 Antigravity 桌面端连接信息，请在桌面端启动桥接服务');
    }

    const reqController = new AbortController();
    const timer = setTimeout(() => reqController.abort(), this.httpTimeoutMs);
    const onCallerAbort = () => reqController.abort();
    if (signal) {
      if (signal.aborted) {
        clearTimeout(timer);
        const abortErr = new Error('ABORTED');
        abortErr.name = 'AbortError';
        throw abortErr;
      }
      signal.addEventListener('abort', onCallerAbort, { once: true });
    }

    try {
      const res = await this.fetchImpl(this._buildUrl(method), {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'Connect-Protocol-Version': '1',
          'x-antigravity-csrf-token': this.csrfToken,
        },
        body: JSON.stringify(body || {}),
        signal: reqController.signal,
      });

      const text = await res.text();
      let json = null;
      try {
        json = text ? JSON.parse(text) : {};
      } catch {
        json = null;
      }

      if (!res.ok) {
        if (res.status === 401 || res.status === 403) {
          throw new Error('Antigravity 桌面端鉴权失败，请重新从桌面端启动桥接服务');
        }
        if (res.status === 404) {
          throw new Error('本机 Antigravity 桌面端未找到目标会话');
        }
        if (res.status >= 500) {
          throw new Error('本机 Antigravity 桌面端服务暂时不可用，请稍后重试');
        }
        const detail = json?.message || json?.error?.message || text || `HTTP ${res.status}`;
        throw new Error(formatUserFacingError(`Antigravity 桌面端返回错误：${detail}`));
      }

      return json || {};
    } catch (err) {
      if (signal?.aborted) {
        const abortErr = new Error('ABORTED');
        abortErr.name = 'AbortError';
        throw abortErr;
      }
      if (err?.name === 'AbortError') {
        throw new Error('连接本机 Antigravity 桌面端超时，请稍后重试');
      }
      const msg = String(err?.message || '');
      if (
        msg.startsWith('Antigravity 桌面端') ||
        msg.startsWith('本机 Antigravity 桌面端') ||
        msg.startsWith('未检测到本机') ||
        msg.startsWith('无法连接本机')
      ) {
        throw err;
      }
      throw new Error(
        formatUserFacingError(
          `Antigravity ConversationService ${method} failed: ${msg}`,
          '无法连接本机 Antigravity 桌面端服务，请确认桌面端正在运行'
        )
      );
    } finally {
      clearTimeout(timer);
      signal?.removeEventListener('abort', onCallerAbort);
    }
  }

  _getTranscriptPath(desktopConversationId) {
    if (!this.brainDir || !desktopConversationId) return null;
    if (
      desktopConversationId.includes('/') ||
      desktopConversationId.includes('\\') ||
      desktopConversationId.includes('..')
    ) {
      return null;
    }
    return path.join(
      this.brainDir,
      desktopConversationId,
      '.system_generated',
      'logs',
      'transcript.jsonl'
    );
  }

  _drainTranscript(transcriptPath, state, hooks) {
    if (!transcriptPath || !fs.existsSync(transcriptPath)) return;

    let raw = '';
    try {
      raw = fs.readFileSync(transcriptPath, 'utf8');
    } catch {
      return;
    }

    const lines = raw.split(/\r?\n/);
    for (let i = 0; i < lines.length; i += 1) {
      const trimmed = lines[i].trim();
      if (!trimmed) continue;

      let entry;
      try {
        entry = JSON.parse(trimmed);
      } catch {
        // Ignore partial or malformed line being written concurrently
        continue;
      }
      if (!entry || typeof entry !== 'object') continue;

      const source = String(entry.source || '').toUpperCase();
      const type = String(entry.type || '').toUpperCase();

      if (
        source === 'SYSTEM' ||
        type === 'SYSTEM_MESSAGE' ||
        type === 'CHECKPOINT' ||
        source === 'USER_EXPLICIT' ||
        type === 'USER_INPUT'
      ) {
        continue;
      }

      if (type === 'ERROR_MESSAGE') {
        const errText = safeString(entry.content || entry.error || entry.message || '').trim();
        if (errText) {
          state.lastErrorMessage = errText;
        }
        continue;
      }

      let stepState = state.steps.get(i);
      if (!stepState) {
        stepState = {
          emittedThinkingLen: 0,
          emittedContentLen: 0,
          emittedToolCallIds: new Set(),
          emittedGeneric: false,
        };
        state.steps.set(i, stepState);
      }

      if (source === 'MODEL' && type === 'PLANNER_RESPONSE') {
        // 1. Thinking deltas
        if (entry.thinking) {
          const thinkingText = cleanTranscriptMessage(safeString(entry.thinking), {
            role: 'assistant',
          });
          if (thinkingText.length > stepState.emittedThinkingLen) {
            const delta = thinkingText.slice(stepState.emittedThinkingLen);
            const prefix =
              stepState.emittedThinkingLen === 0 && state.hasEmittedThinking ? '\n' : '';
            stepState.emittedThinkingLen = thinkingText.length;
            state.hasEmittedThinking = true;
            hooks.onThinking?.(prefix + delta);
          }
        }

        // 2. Tool calls
        if (Array.isArray(entry.tool_calls)) {
          for (let tcIdx = 0; tcIdx < entry.tool_calls.length; tcIdx += 1) {
            const tc = entry.tool_calls[tcIdx];
            if (!tc || typeof tc !== 'object') continue;
            const toolCallId = String(tc.id || `dtc_${i}_${tcIdx}`);
            if (stepState.emittedToolCallIds.has(toolCallId)) continue;
            stepState.emittedToolCallIds.add(toolCallId);

            const name = String(tc.name || tc.tool || 'tool');
            const args = tc.args ?? tc.arguments ?? {};
            state.pendingToolCalls.push({ toolCallId, name, resolved: false });
            hooks.onToolCall?.({ toolCallId, name, args });
          }
        }

        // 3. Assistant content deltas
        if (entry.content) {
          const contentText = cleanTranscriptMessage(safeString(entry.content), {
            role: 'assistant',
          });
          if (contentText.length > stepState.emittedContentLen) {
            const delta = contentText.slice(stepState.emittedContentLen);
            const needsSeparator =
              stepState.emittedContentLen === 0 &&
              state.hasEmittedContent &&
              !state.lastContentEndedWithNewline;
            stepState.emittedContentLen = contentText.length;
            state.hasEmittedContent = true;
            state.lastContentEndedWithNewline = contentText.endsWith('\n');
            hooks.onDelta?.((needsSeparator ? '\n\n' : '') + delta);
          }
        }
      } else if (source === 'MODEL' && type === 'GENERIC' && !stepState.emittedGeneric) {
        stepState.emittedGeneric = true;
        const outputText = safeString(entry.output ?? entry.content ?? entry.result ?? '');
        const errorText = entry.error ? safeString(entry.error) : null;
        const explicitId = entry.tool_call_id ? String(entry.tool_call_id) : null;

        let matched = explicitId
          ? state.pendingToolCalls.find((tc) => tc.toolCallId === explicitId)
          : state.pendingToolCalls.find((tc) => !tc.resolved);

        if (matched) {
          matched.resolved = true;
          hooks.onToolResult?.({
            toolCallId: matched.toolCallId,
            name: matched.name,
            status: errorText ? 'error' : 'completed',
            output: outputText.slice(0, 4000),
            error: errorText,
          });
        } else if (explicitId) {
          hooks.onToolResult?.({
            toolCallId: explicitId,
            name: String(entry.name || 'tool'),
            status: errorText ? 'error' : 'completed',
            output: outputText.slice(0, 4000),
            error: errorText,
          });
        }

        const command = entry.command || entry.args?.CommandLine || entry.args?.command || null;
        if (
          command ||
          entry.stdout !== undefined ||
          entry.stderr !== undefined ||
          entry.exit_code !== undefined
        ) {
          const cmdStr = command ? String(command) : 'command';
          const stdoutStr = safeString(entry.stdout ?? outputText).slice(0, 8000);
          const stderrStr = safeString(entry.stderr ?? '').slice(0, 4000);
          const exitCode = typeof entry.exit_code === 'number' ? entry.exit_code : errorText ? 1 : 0;

          const entryId = hooks.onTerminalStart?.({
            command: cmdStr,
            cwd: entry.cwd || '',
          });
          if (stdoutStr) {
            hooks.onTerminalLog?.({
              entryId,
              command: cmdStr,
              stream: 'stdout',
              chunk: stdoutStr,
            });
          }
          if (stderrStr) {
            hooks.onTerminalLog?.({
              entryId,
              command: cmdStr,
              stream: 'stderr',
              chunk: stderrStr,
            });
          }
          if (entryId) {
            hooks.onTerminalComplete?.({ entryId, exitCode });
          }
        }
      }
    }
  }

  /**
   * Sends a prompt to Antigravity Desktop's ConversationService and streams
   * thinking, tool calls/results, terminal logs, and assistant deltas from transcript.jsonl.
   */
  async sendPrompt({
    sessionId,
    title,
    prompt,
    model,
    workspacePath,
    projectId,
    attachments,
    history,
    onThinking,
    onToolCall,
    onToolResult,
    onDelta,
    onTerminalLog,
    onTerminalStart,
    onTerminalComplete,
    signal,
  }) {
    if (signal?.aborted) {
      return { cancelled: true };
    }

    const promptWithAttachments = buildPromptWithAttachments(prompt, attachments);
    const promptText = buildPromptWithHistory(promptWithAttachments, history);
    const createBody = {
      title: String(title || '手机端远程会话').trim().slice(0, 100) || '手机端远程会话',
      model: String(model || DEFAULT_MODEL_ID).trim() || DEFAULT_MODEL_ID,
      prompt: [{ text: promptText }],
    };
    const effectiveProjectId = projectId || this.projectId;
    if (effectiveProjectId) {
      createBody.projectId = effectiveProjectId;
    }

    let created;
    try {
      created = await this._callRpc('CreateConversation', createBody, signal);
    } catch (err) {
      if (err?.name === 'AbortError' || signal?.aborted) {
        return { cancelled: true };
      }
      throw err;
    }

    const desktopConversationId = String(created?.conversation?.id || created?.id || '').trim();
    if (!desktopConversationId) {
      throw new Error('Antigravity 桌面端创建会话失败：未返回有效会话 ID');
    }

    const transcriptPath = this._getTranscriptPath(desktopConversationId);
    const hooks = {
      onThinking,
      onToolCall,
      onToolResult,
      onDelta,
      onTerminalLog,
      onTerminalStart,
      onTerminalComplete,
    };
    const streamState = {
      steps: new Map(),
      pendingToolCalls: [],
      hasEmittedThinking: false,
      hasEmittedContent: false,
      lastContentEndedWithNewline: true,
      lastErrorMessage: null,
    };

    const startedAt = Date.now();
    let consecutivePollErrors = 0;

    while (true) {
      if (signal?.aborted) {
        return { cancelled: true, conversationId: desktopConversationId };
      }

      if (Date.now() - startedAt > this.timeoutMs) {
        throw new Error('Antigravity 桌面端响应超时，请稍后重试');
      }

      // Drain any transcript lines already written before/during polling
      this._drainTranscript(transcriptPath, streamState, hooks);

      let convRes;
      try {
        convRes = await this._callRpc(
          'GetConversation',
          { conversationId: desktopConversationId },
          signal
        );
        consecutivePollErrors = 0;
      } catch (err) {
        if (err?.name === 'AbortError' || signal?.aborted) {
          return { cancelled: true, conversationId: desktopConversationId };
        }
        consecutivePollErrors += 1;
        const fatal =
          err.message.includes('鉴权失败') || err.message.includes('未找到目标会话');
        if (fatal || consecutivePollErrors >= 3) {
          throw err;
        }
        await sleep(this.pollIntervalMs, signal);
        continue;
      }

      // Drain transcript again after GetConversation returns
      this._drainTranscript(transcriptPath, streamState, hooks);

      const runState = String(
        convRes?.state?.runState || convRes?.conversation?.state?.runState || ''
      ).toUpperCase();

      if (runState === 'RUN_STATE_IDLE') {
        // Final transcript drain so the last assistant reply is never missed
        this._drainTranscript(transcriptPath, streamState, hooks);
        if (!streamState.hasEmittedContent && streamState.lastErrorMessage) {
          throw new Error(formatUserFacingError(streamState.lastErrorMessage));
        }
        return { cancelled: false, conversationId: desktopConversationId };
      }

      await sleep(this.pollIntervalMs, signal);
    }
  }

  /**
   * Standard Bridge driver interface invoked by SessionManager.
   */
  async runTurn({ session, prompt, model, attachments, callbacks, signal }) {
    // SessionManager pushes [userMsg, assistantMsg(streaming)] before calling runTurn;
    // exclude that trailing pair when building prior multi-turn context.
    const allMessages = Array.isArray(session?.messages) ? session.messages : [];
    const history = allMessages.length >= 2 ? allMessages.slice(0, -2) : [];

    const result = await this.sendPrompt({
      sessionId: session?.id,
      title: session?.title,
      prompt,
      model,
      workspacePath: session?.workspacePath,
      projectId: session?.projectId,
      attachments,
      history,
      onThinking: callbacks?.onThinking,
      onToolCall: callbacks?.onToolCall,
      onToolResult: callbacks?.onToolResult,
      onDelta: callbacks?.onDelta,
      onTerminalLog: callbacks?.onTerminalLog,
      onTerminalStart: callbacks?.onTerminalStart,
      onTerminalComplete: callbacks?.onTerminalComplete,
      signal,
    });

    if (result?.conversationId && session) {
      session.externalSessionId = result.conversationId;
    }

    return { cancelled: Boolean(result?.cancelled) };
  }
}
