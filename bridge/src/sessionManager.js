import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import {
  DEFAULT_EXECUTION_POLICY,
  DEFAULT_MODEL_ID,
  EXECUTION_POLICY_TURBO,
  formatUserFacingError,
  normalizeExecutionPolicy,
} from './drivers/base.js';
import { formatPreviewText } from './desktopMonitor.js';

const MAX_TERMINAL_ENTRIES = 200;
const MAX_TAKEOVER_HISTORY = 10;

function makeId(prefix) {
  return `${prefix}_${crypto.randomBytes(6).toString('hex')}`;
}

/**
 * Manages bridge-owned interactive sessions, active runs, terminal log buffers,
 * and unified views combining bridge sessions with read-only Desktop sessions.
 */
export class SessionManager {
  constructor({ dataDir, driver, workspaceManager, desktopMonitor, uploadManager = null, wsHub }) {
    this.dataDir = dataDir;
    this.sessionsFile = path.join(dataDir, 'sessions.json');
    this.driver = driver;
    this.workspaceManager = workspaceManager;
    this.desktopMonitor = desktopMonitor;
    this.uploadManager = uploadManager;
    this.wsHub = wsHub;

    this.sessions = new Map(); // id -> SessionRecord
    this.activeRuns = new Map(); // sessionId -> { runId, controller, activeTool, summary, control }
    this.pendingApprovals = new Map(); // sessionId -> Map<approvalId, ApprovalRecord>
    this._loadSessions();
  }

  _getPendingApprovals(sessionId) {
    const map = this.pendingApprovals.get(sessionId);
    return map ? Array.from(map.values()) : [];
  }

  _clearPendingApprovals(sessionId, decision = 'cancelled') {
    const map = this.pendingApprovals.get(sessionId);
    if (!map || map.size === 0) return;
    const session = this.sessions.get(sessionId);
    const executionPolicy = normalizeExecutionPolicy(session?.executionPolicy, DEFAULT_EXECUTION_POLICY);
    for (const approvalId of map.keys()) {
      this.wsHub.broadcast('session.approval_resolved', sessionId, {
        approvalId,
        decision,
        executionPolicy,
      });
    }
    this.pendingApprovals.delete(sessionId);
  }

  _ensureDataDir() {
    fs.mkdirSync(this.dataDir, { recursive: true });
  }

  _loadSessions() {
    try {
      if (!fs.existsSync(this.sessionsFile)) return;
      const raw = fs.readFileSync(this.sessionsFile, 'utf8');
      const parsed = JSON.parse(raw);
      if (parsed && Array.isArray(parsed.sessions)) {
        for (const s of parsed.sessions) {
          if (s && s.id) {
            // Reset any stale running/paused state from a previous process crash
            if (s.runState === 'running' || s.runState === 'paused' || s.runState === 'cancelling') {
              s.runState = 'idle';
            }
            s.messages = Array.isArray(s.messages) ? s.messages : [];
            s.terminalEntries = Array.isArray(s.terminalEntries) ? s.terminalEntries : [];
            s.executionPolicy = normalizeExecutionPolicy(s.executionPolicy, DEFAULT_EXECUTION_POLICY);
            this.sessions.set(s.id, s);
          }
        }
      }
    } catch {
      this.sessions.clear();
    }
  }

  _saveSessions() {
    this._ensureDataDir();
    const payload = {
      version: 1,
      updatedAt: new Date().toISOString(),
      sessions: Array.from(this.sessions.values()),
    };
    const tmp = `${this.sessionsFile}.tmp`;
    fs.writeFileSync(tmp, JSON.stringify(payload, null, 2), 'utf8');
    fs.renameSync(tmp, this.sessionsFile);
  }

  _resolveProjectMeta(workspacePath, explicitProjectId = null, explicitProjectName = null) {
    const projectId =
      explicitProjectId ||
      (workspacePath && this.desktopMonitor?.getProjectIdForWorkspace?.(workspacePath)) ||
      (workspacePath && this.workspaceManager?.getProjectIdForWorkspace?.(workspacePath)) ||
      null;
    const projectName =
      explicitProjectName ||
      (workspacePath ? path.basename(workspacePath) || workspacePath : null);
    return { projectId, projectName };
  }

  _toSummary(s) {
    let lastMessagePreview = '';
    for (let i = s.messages.length - 1; i >= 0; i -= 1) {
      const msg = s.messages[i];
      if (!msg || msg.role !== 'assistant') continue;
      const candidate = formatPreviewText(msg.content, 140);
      if (candidate) {
        lastMessagePreview = candidate;
        break;
      }
    }
    if (!lastMessagePreview) {
      for (let i = s.messages.length - 1; i >= 0; i -= 1) {
        const msg = s.messages[i];
        if (!msg || msg.role !== 'user') continue;
        const candidate = formatPreviewText(msg.content, 140);
        if (candidate) {
          lastMessagePreview = candidate;
          break;
        }
        if (Array.isArray(msg.attachments) && msg.attachments.length > 0) {
          lastMessagePreview = `[发送了 ${msg.attachments.length} 个附件]`;
          break;
        }
      }
    }
    const { projectId, projectName } = this._resolveProjectMeta(
      s.workspacePath,
      s.projectId,
      s.projectName
    );
    return {
      id: s.id,
      title: s.title,
      source: 'bridge',
      readOnly: false,
      workspacePath: s.workspacePath,
      projectId,
      projectName,
      model: s.model,
      executionPolicy: normalizeExecutionPolicy(s.executionPolicy, DEFAULT_EXECUTION_POLICY),
      pendingApprovalCount: this._getPendingApprovals(s.id).length,
      runState: s.runState,
      createdAt: s.createdAt,
      updatedAt: s.updatedAt,
      messageCount: s.messages.length,
      lastMessagePreview,
      usage: s.usage || null,
    };
  }

  getBridgeSessionStats() {
    let activeCount = 0;
    for (const s of this.sessions.values()) {
      if (s.runState === 'running' || s.runState === 'cancelling' || this.activeRuns.has(s.id)) {
        activeCount += 1;
      }
    }
    return {
      activeCount,
      totalCount: this.sessions.size,
    };
  }

  _toDetail(s) {
    return {
      ...this._toSummary(s),
      messages: s.messages,
      pendingApprovals: this._getPendingApprovals(s.id),
    };
  }

  listSessions({ source = 'all', limit = 50 } = {}) {
    const clampedLimit = Math.max(1, Math.min(200, Number(limit) || 50));
    const items = [];

    if (source === 'all' || source === 'bridge') {
      for (const s of this.sessions.values()) {
        items.push(this._toSummary(s));
      }
    }
    if (source === 'all' || source === 'desktop') {
      const desktopSessions = this.desktopMonitor.listSessions(clampedLimit);
      items.push(...desktopSessions);
    }

    items.sort((a, b) => String(b.updatedAt).localeCompare(String(a.updatedAt)));
    return items.slice(0, clampedLimit);
  }

  createSession({ workspacePath, model, title, projectId, executionPolicy } = {}) {
    let resolvedWorkspace = this.workspaceManager.getDefaultWorkspace();
    if (workspacePath) {
      resolvedWorkspace = this.workspaceManager.resolveAllowedWorkspace(workspacePath);
      if (!resolvedWorkspace) {
        return {
          ok: false,
          status: 403,
          code: 'FORBIDDEN',
          message: 'Workspace path is outside registered workspaces',
        };
      }
    }

    const meta = this._resolveProjectMeta(resolvedWorkspace, projectId || null, null);
    const now = new Date().toISOString();
    const record = {
      id: makeId('sess'),
      title: String(title || 'New Session').trim().slice(0, 120) || 'New Session',
      source: 'bridge',
      workspacePath: resolvedWorkspace,
      projectId: meta.projectId,
      projectName: meta.projectName,
      model: String(model || DEFAULT_MODEL_ID),
      executionPolicy: normalizeExecutionPolicy(executionPolicy, DEFAULT_EXECUTION_POLICY),
      runState: 'idle',
      createdAt: now,
      updatedAt: now,
      externalSessionId: null,
      messages: [],
      terminalEntries: [],
    };

    this.sessions.set(record.id, record);
    this._saveSessions();
    return { ok: true, session: this._toDetail(record) };
  }

  getSession(sessionId) {
    const local = this.sessions.get(sessionId);
    if (local) return this._toDetail(local);
    return this.desktopMonitor.getSession(sessionId);
  }

  getTerminalEntries(sessionId, limit = 100) {
    const clamped = Math.max(1, Math.min(500, Number(limit) || 100));
    const local = this.sessions.get(sessionId);
    if (local) {
      return local.terminalEntries.slice(-clamped);
    }
    return this.desktopMonitor.getTerminalEntries(sessionId, clamped);
  }

  sendMessage(sessionId, { content, model, executionPolicy, attachments } = {}) {
    if (sessionId.startsWith('desktop_')) {
      return {
        ok: false,
        status: 403,
        code: 'FORBIDDEN',
        message: 'Desktop sessions are read-only; create a bridge session to send messages',
      };
    }

    const session = this.sessions.get(sessionId);
    if (!session) {
      return { ok: false, status: 404, code: 'NOT_FOUND', message: 'Session not found' };
    }

    let publicAttachments = [];
    let resolvedAttachments = [];
    if (attachments !== undefined && attachments !== null) {
      if (this.uploadManager) {
        const resolved = this.uploadManager.resolveAttachmentsForMessage(attachments);
        if (!resolved.ok) {
          return resolved;
        }
        publicAttachments = resolved.publicAttachments;
        resolvedAttachments = resolved.resolvedAttachments;
      } else if (Array.isArray(attachments) && attachments.length > 0) {
        return {
          ok: false,
          status: 400,
          code: 'BAD_REQUEST',
          message: 'Uploads are not enabled on this server',
        };
      }
    }

    const text = String(content ?? '').trim();
    if (!text && publicAttachments.length === 0) {
      return {
        ok: false,
        status: 400,
        code: 'BAD_REQUEST',
        message: 'Message content or attachments required',
      };
    }

    if (
      this.activeRuns.has(sessionId) ||
      session.runState === 'running' ||
      session.runState === 'paused' ||
      session.runState === 'cancelling'
    ) {
      return { ok: false, status: 409, code: 'SESSION_BUSY', message: 'Session already has an active run' };
    }

    const now = new Date().toISOString();
    const activeModel = model ? String(model) : session.model || DEFAULT_MODEL_ID;
    session.model = activeModel;
    const activePolicy = executionPolicy
      ? normalizeExecutionPolicy(executionPolicy, session.executionPolicy || DEFAULT_EXECUTION_POLICY)
      : normalizeExecutionPolicy(session.executionPolicy, DEFAULT_EXECUTION_POLICY);
    session.executionPolicy = activePolicy;

    // Auto-title session from first user prompt if still default
    if (session.messages.length === 0 && (session.title === 'New Session' || session.title === '新会话')) {
      const titleSource = text
        ? text.split(/\r?\n/)[0].trim()
        : `[附件] ${publicAttachments[0]?.name || '上传文件'}`;
      const chars = Array.from(titleSource);
      session.title = chars.length > 36 ? `${chars.slice(0, 35).join('').trimEnd()}…` : titleSource;
    }

    const userMsg = {
      id: makeId('msg'),
      role: 'user',
      content: text,
      thinking: null,
      toolCalls: [],
      attachments: publicAttachments,
      status: 'completed',
      createdAt: now,
      updatedAt: now,
    };

    const assistantMsg = {
      id: makeId('msg'),
      role: 'assistant',
      content: '',
      thinking: '',
      toolCalls: [],
      attachments: [],
      status: 'streaming',
      createdAt: now,
      updatedAt: now,
    };

    session.messages.push(userMsg, assistantMsg);
    session.runState = 'running';
    session.updatedAt = now;
    this._saveSessions();

    const runId = makeId('run');
    const controller = new AbortController();
    const runMeta = {
      runId,
      controller,
      activeTool: null,
      control: null,
      summary: text
        ? `Processing: ${text.slice(0, 80)}`
        : `Processing ${publicAttachments.length} attachment(s)`,
    };
    this.activeRuns.set(sessionId, runMeta);

    this.wsHub.broadcast('session.state', sessionId, {
      runState: 'running',
      messageId: assistantMsg.id,
      summary: runMeta.summary,
      error: null,
    });

    // Execute driver turn asynchronously
    this._executeRun({
      session,
      assistantMsg,
      prompt: text,
      model: activeModel,
      executionPolicy: activePolicy,
      attachments: resolvedAttachments,
      runMeta,
    });

    return {
      ok: true,
      data: {
        runId,
        userMessageId: userMsg.id,
        assistantMessageId: assistantMsg.id,
        session: this._toSummary(session),
      },
    };
  }

  async _executeRun({ session, assistantMsg, prompt, model, executionPolicy, attachments = [], runMeta }) {
    const sessionId = session.id;
    const callbacks = {
      onControlReady: (control) => {
        runMeta.control = control || null;
      },
      onApprovalRequired: (approval) => {
        if (!approval || typeof approval !== 'object') return;
        const approvalId = String(approval.id || makeId('apr'));
        const record = {
          id: approvalId,
          sessionId,
          toolCallId: String(approval.toolCallId || ''),
          toolName: String(approval.toolName || 'run_command'),
          command: String(approval.command || ''),
          cwd: String(approval.cwd || session.workspacePath || ''),
          args: approval.args && typeof approval.args === 'object' ? approval.args : {},
          createdAt: new Date().toISOString(),
        };
        let map = this.pendingApprovals.get(sessionId);
        if (!map) {
          map = new Map();
          this.pendingApprovals.set(sessionId, map);
        }
        map.set(approvalId, record);
        runMeta.summary = `等待审批命令: ${record.command.slice(0, 60)}`;
        this.wsHub.broadcast('session.approval_required', sessionId, {
          approval: record,
        });
      },
      onDelta: (delta) => {
        if (!delta) return;
        assistantMsg.content += delta;
        assistantMsg.updatedAt = new Date().toISOString();
        session.updatedAt = assistantMsg.updatedAt;
        this.wsHub.broadcast('session.delta', sessionId, {
          messageId: assistantMsg.id,
          delta,
          content: assistantMsg.content,
        });
      },
      onThinking: (delta) => {
        if (!delta) return;
        assistantMsg.thinking = (assistantMsg.thinking || '') + delta;
        assistantMsg.updatedAt = new Date().toISOString();
        session.updatedAt = assistantMsg.updatedAt;
        this.wsHub.broadcast('session.thinking', sessionId, {
          messageId: assistantMsg.id,
          delta,
          thinking: assistantMsg.thinking,
        });
      },
      onToolCall: ({ toolCallId, name, args }) => {
        const id = toolCallId || makeId('tc');
        const ts = new Date().toISOString();
        const item = {
          id,
          name: String(name || 'tool'),
          args: args || {},
          status: 'running',
          output: null,
          error: null,
          startedAt: ts,
          completedAt: null,
        };
        assistantMsg.toolCalls.push(item);
        runMeta.activeTool = item.name;
        runMeta.summary = `Running ${item.name}`;
        session.updatedAt = ts;
        this.wsHub.broadcast('session.tool_call', sessionId, {
          messageId: assistantMsg.id,
          toolCallId: id,
          name: item.name,
          args: item.args,
          status: 'running',
        });
      },
      onToolResult: ({ toolCallId, name, status, output, error }) => {
        const ts = new Date().toISOString();
        const existing = assistantMsg.toolCalls.find((tc) => tc.id === toolCallId);
        if (existing) {
          existing.status = status || (error ? 'error' : 'completed');
          existing.output = output ?? null;
          existing.error = error ?? null;
          existing.completedAt = ts;
        }
        runMeta.activeTool = null;
        session.updatedAt = ts;
        this.wsHub.broadcast('session.tool_result', sessionId, {
          messageId: assistantMsg.id,
          toolCallId,
          name: name || existing?.name || 'tool',
          status: status || (error ? 'error' : 'completed'),
          output: output ?? null,
          error: error ?? null,
        });
      },
      onTerminalStart: ({ command, cwd }) => {
        const entryId = makeId('term');
        const startedAt = new Date().toISOString();
        const entry = {
          id: entryId,
          command: String(command || ''),
          cwd: String(cwd || session.workspacePath || ''),
          stdout: '',
          stderr: '',
          exitCode: null,
          status: 'running',
          startedAt,
          completedAt: null,
          durationMs: 0,
        };
        session.terminalEntries.push(entry);
        if (session.terminalEntries.length > MAX_TERMINAL_ENTRIES) {
          session.terminalEntries.shift();
        }
        this.wsHub.broadcast('terminal.log', sessionId, {
          entryId,
          command: entry.command,
          stream: 'meta',
          chunk: `$ ${entry.command}\n`,
          exitCode: null,
          timestamp: startedAt,
        });
        return entryId;
      },
      onTerminalLog: ({ entryId, command, stream, chunk }) => {
        const ts = new Date().toISOString();
        let entry = entryId ? session.terminalEntries.find((e) => e.id === entryId) : null;
        if (!entry) {
          const newId = callbacks.onTerminalStart({ command: command || 'command', cwd: session.workspacePath });
          entry = session.terminalEntries.find((e) => e.id === newId);
        }
        const text = String(chunk ?? '');
        if (stream === 'stderr') entry.stderr += text;
        else entry.stdout += text;

        this.wsHub.broadcast('terminal.log', sessionId, {
          entryId: entry.id,
          command: entry.command,
          stream: stream || 'stdout',
          chunk: text,
          exitCode: entry.exitCode,
          timestamp: ts,
        });
      },
      onTerminalComplete: ({ entryId, exitCode }) => {
        const ts = new Date().toISOString();
        const entry = session.terminalEntries.find((e) => e.id === entryId);
        if (!entry) return;
        entry.exitCode = typeof exitCode === 'number' ? exitCode : 0;
        entry.status = entry.exitCode === 0 ? 'completed' : 'failed';
        entry.completedAt = ts;
        entry.durationMs = Math.max(0, new Date(ts).getTime() - new Date(entry.startedAt).getTime());
        this.wsHub.broadcast('terminal.log', sessionId, {
          entryId: entry.id,
          command: entry.command,
          stream: 'meta',
          chunk: `[exit ${entry.exitCode}]\n`,
          exitCode: entry.exitCode,
          timestamp: ts,
        });
      },
    };

    try {
      const result = await this.driver.runTurn({
        session,
        prompt,
        model,
        executionPolicy: normalizeExecutionPolicy(executionPolicy || session.executionPolicy, DEFAULT_EXECUTION_POLICY),
        attachments,
        callbacks,
        signal: runMeta.controller.signal,
      });

      const finishedAt = new Date().toISOString();
      if (result?.cancelled || runMeta.controller.signal.aborted) {
        assistantMsg.status = 'cancelled';
        session.runState = 'idle';
        assistantMsg.updatedAt = finishedAt;
        session.updatedAt = finishedAt;
        this.wsHub.broadcast('session.state', sessionId, {
          runState: 'idle',
          messageId: assistantMsg.id,
          summary: 'Cancelled by user',
          error: null,
        });
      } else {
        assistantMsg.status = 'completed';
        session.runState = 'idle';
        assistantMsg.updatedAt = finishedAt;
        session.updatedAt = finishedAt;
        this.wsHub.broadcast('session.state', sessionId, {
          runState: 'completed',
          messageId: assistantMsg.id,
          summary: 'Completed',
          error: null,
        });
      }
    } catch (err) {
      const finishedAt = new Date().toISOString();
      const cleanError = formatUserFacingError(err);
      assistantMsg.status = 'error';
      if (!assistantMsg.content) {
        assistantMsg.content = cleanError;
      }
      session.runState = 'error';
      assistantMsg.updatedAt = finishedAt;
      session.updatedAt = finishedAt;
      this.wsHub.broadcast('session.state', sessionId, {
        runState: 'error',
        messageId: assistantMsg.id,
        summary: 'Run failed',
        error: cleanError,
      });
    } finally {
      this._clearPendingApprovals(sessionId, 'cancelled');
      this.activeRuns.delete(sessionId);
      if (this.sessions.has(sessionId)) {
        this._saveSessions();
      }
    }
  }

  /**
   * Updates per-conversation execution policy (`request_review` | `turbo`) at any time,
   * both while idle and while an agent run is actively executing.
   */
  setExecutionPolicy(sessionId, { executionPolicy } = {}) {
    if (!sessionId || sessionId.startsWith('desktop_')) {
      return {
        ok: false,
        status: 403,
        code: 'FORBIDDEN',
        message: 'Desktop sessions are read-only; policy can only be changed on bridge sessions',
      };
    }

    const session = this.sessions.get(sessionId);
    if (!session) {
      return { ok: false, status: 404, code: 'NOT_FOUND', message: 'Session not found' };
    }

    const raw = String(executionPolicy || '').trim().toLowerCase();
    if (
      raw !== 'request_review' &&
      raw !== 'request-review' &&
      raw !== 'turbo' &&
      raw !== 'always_proceed' &&
      raw !== 'always-proceed'
    ) {
      return {
        ok: false,
        status: 400,
        code: 'BAD_REQUEST',
        message: 'executionPolicy must be "request_review" or "turbo"',
      };
    }

    const nextPolicy = normalizeExecutionPolicy(raw, DEFAULT_EXECUTION_POLICY);
    session.executionPolicy = nextPolicy;
    session.updatedAt = new Date().toISOString();
    this._saveSessions();

    const active = this.activeRuns.get(sessionId);
    if (active?.control?.setPolicy) {
      active.control.setPolicy(nextPolicy);
    }

    if (nextPolicy === EXECUTION_POLICY_TURBO) {
      this._clearPendingApprovals(sessionId, 'allow');
    }

    this.wsHub.broadcast('session.policy_changed', sessionId, {
      executionPolicy: nextPolicy,
    });

    return {
      ok: true,
      data: {
        ok: true,
        sessionId,
        executionPolicy: nextPolicy,
        session: this._toSummary(session),
      },
    };
  }

  /**
   * Resolves a pending tool command approval (`allow` | `deny`), optionally
   * switching the session into Turbo mode at the same time.
   */
  resolveApproval(sessionId, approvalId, { decision, allow, switchToTurbo = false, reason = '' } = {}) {
    const session = this.sessions.get(sessionId);
    if (!session) {
      return { ok: false, status: 404, code: 'NOT_FOUND', message: 'Session not found' };
    }

    const map = this.pendingApprovals.get(sessionId);
    const pending = map?.get(approvalId);
    if (!pending) {
      return { ok: false, status: 404, code: 'NOT_FOUND', message: 'Pending approval not found or already resolved' };
    }

    const shouldSwitchToTurbo = switchToTurbo === true;
    const isAllowed = shouldSwitchToTurbo
      ? true
      : decision !== undefined
        ? String(decision).trim().toLowerCase() === 'allow'
        : Boolean(allow);
    const resolvedDecision = isAllowed ? 'allow' : 'deny';

    if (shouldSwitchToTurbo) {
      this.setExecutionPolicy(sessionId, { executionPolicy: EXECUTION_POLICY_TURBO });
      return {
        ok: true,
        data: {
          ok: true,
          sessionId,
          approvalId,
          decision: 'allow',
          executionPolicy: EXECUTION_POLICY_TURBO,
        },
      };
    }

    map.delete(approvalId);
    if (map.size === 0) {
      this.pendingApprovals.delete(sessionId);
    }

    const active = this.activeRuns.get(sessionId);
    if (active?.control?.resolveApproval) {
      active.control.resolveApproval({
        approvalId,
        allow: isAllowed,
        reason: String(reason || ''),
      });
    }

    const currentPolicy = normalizeExecutionPolicy(session.executionPolicy, DEFAULT_EXECUTION_POLICY);
    this.wsHub.broadcast('session.approval_resolved', sessionId, {
      approvalId,
      decision: resolvedDecision,
      executionPolicy: currentPolicy,
    });

    return {
      ok: true,
      data: {
        ok: true,
        sessionId,
        approvalId,
        decision: resolvedDecision,
        executionPolicy: currentPolicy,
      },
    };
  }

  /**
   * Pauses an actively running bridge session at the next safe tool boundary.
   */
  pauseSession(sessionId) {
    if (!sessionId || sessionId.startsWith('desktop_')) {
      return {
        ok: false,
        status: 403,
        code: 'FORBIDDEN',
        message: 'Desktop sessions are read-only and cannot be paused via bridge',
      };
    }

    const session = this.sessions.get(sessionId);
    if (!session) {
      return { ok: false, status: 404, code: 'NOT_FOUND', message: 'Session not found' };
    }

    const active = this.activeRuns.get(sessionId);
    if (!active) {
      return { ok: false, status: 409, code: 'NOT_RUNNING', message: 'No active task to pause' };
    }

    if (!active.control?.setPaused) {
      return {
        ok: false,
        status: 400,
        code: 'UNSUPPORTED',
        message: '当前执行引擎不支持远端暂停，请切换官方 Python SDK 模式',
      };
    }

    active.control.setPaused(true);
    session.runState = 'paused';
    session.updatedAt = new Date().toISOString();
    this._saveSessions();

    this.wsHub.broadcast('session.state', sessionId, {
      runState: 'paused',
      summary: '任务已暂停，等待继续',
      error: null,
    });

    return {
      ok: true,
      data: {
        ok: true,
        sessionId,
        runState: 'paused',
        paused: true,
      },
    };
  }

  /**
   * Resumes a previously paused bridge session.
   */
  resumeSession(sessionId) {
    if (!sessionId || sessionId.startsWith('desktop_')) {
      return {
        ok: false,
        status: 403,
        code: 'FORBIDDEN',
        message: 'Desktop sessions are read-only and cannot be resumed via bridge',
      };
    }

    const session = this.sessions.get(sessionId);
    if (!session) {
      return { ok: false, status: 404, code: 'NOT_FOUND', message: 'Session not found' };
    }

    const active = this.activeRuns.get(sessionId);
    if (!active) {
      return { ok: false, status: 409, code: 'NOT_RUNNING', message: 'No active paused task to resume' };
    }

    if (active.control?.setPaused) {
      active.control.setPaused(false);
    }
    session.runState = 'running';
    session.updatedAt = new Date().toISOString();
    this._saveSessions();

    this.wsHub.broadcast('session.state', sessionId, {
      runState: 'running',
      summary: '任务已恢复运行',
      error: null,
    });

    return {
      ok: true,
      data: {
        ok: true,
        sessionId,
        runState: 'running',
        paused: false,
      },
    };
  }

  /**
   * Takes over a read-only Desktop session by creating a new interactive bridge
   * session pre-populated with recent cleaned turns and immediately dispatching
   * the user's new message to the active driver.
   */
  takeoverSession(sessionId, { content, model, executionPolicy, attachments } = {}) {
    if (!sessionId || !sessionId.startsWith('desktop_')) {
      return {
        ok: false,
        status: 400,
        code: 'BAD_REQUEST',
        message: 'Only desktop sessions can be taken over',
      };
    }

    const text = String(content ?? '').trim();
    const hasIncomingAttachments = Array.isArray(attachments) && attachments.length > 0;
    if (!text && !hasIncomingAttachments) {
      return {
        ok: false,
        status: 400,
        code: 'BAD_REQUEST',
        message: 'Message content or attachments required',
      };
    }

    const desktopSession = this.desktopMonitor.getSession(sessionId);
    if (!desktopSession) {
      return {
        ok: false,
        status: 404,
        code: 'NOT_FOUND',
        message: 'Desktop session not found',
      };
    }

    const rawMessages = Array.isArray(desktopSession.messages) ? desktopSession.messages : [];
    const recentTurns = rawMessages
      .filter((msg) => {
        if (!msg || (msg.role !== 'user' && msg.role !== 'assistant')) return false;
        const hasText = typeof msg.content === 'string' && msg.content.trim().length > 0;
        const hasAttachments = Array.isArray(msg.attachments) && msg.attachments.length > 0;
        return hasText || hasAttachments;
      })
      .slice(-MAX_TAKEOVER_HISTORY);

    const now = new Date().toISOString();
    const historySnapshot = recentTurns.map((msg) => ({
      id: makeId('msg'),
      role: msg.role,
      content: typeof msg.content === 'string' ? msg.content : '',
      thinking: msg.role === 'assistant' && msg.thinking ? String(msg.thinking) : null,
      toolCalls: [],
      attachments: Array.isArray(msg.attachments)
        ? msg.attachments.map((att) => ({
            id: String(att.id || ''),
            name: String(att.name || ''),
            url: String(att.url || ''),
            mimeType: String(att.mimeType || 'image/jpeg'),
            ...(att.size !== undefined ? { size: Number(att.size) || 0 } : {}),
            ...(att.kind !== undefined ? { kind: String(att.kind) } : {}),
          }))
        : [],
      status: 'completed',
      createdAt: msg.createdAt || now,
      updatedAt: msg.updatedAt || msg.createdAt || now,
    }));

    const baseTitle = String(desktopSession.title || '桌面会话').trim() || '桌面会话';
    const takeoverTitle = (baseTitle.startsWith('续聊 · ') ? baseTitle : `续聊 · ${baseTitle}`).slice(0, 120);
    const activeModel =
      model && String(model).trim()
        ? String(model).trim()
        : desktopSession.model || DEFAULT_MODEL_ID;

    let resolvedWorkspace = this.workspaceManager.getDefaultWorkspace();
    if (desktopSession.workspacePath) {
      const registered =
        this.workspaceManager.resolveAllowedWorkspace(desktopSession.workspacePath) ||
        this.workspaceManager.registerWorkspace?.(desktopSession.workspacePath, {
          projectId: desktopSession.projectId || null,
        });
      if (registered) {
        resolvedWorkspace = registered;
      }
    }

    const meta = this._resolveProjectMeta(
      resolvedWorkspace,
      desktopSession.projectId || null,
      desktopSession.projectName || null
    );

    const record = {
      id: makeId('sess'),
      title: takeoverTitle,
      source: 'bridge',
      workspacePath: resolvedWorkspace,
      projectId: meta.projectId,
      projectName: meta.projectName,
      model: activeModel,
      executionPolicy: normalizeExecutionPolicy(executionPolicy, DEFAULT_EXECUTION_POLICY),
      runState: 'idle',
      createdAt: now,
      updatedAt: now,
      externalSessionId: null,
      takenOverFrom: sessionId,
      messages: historySnapshot,
      terminalEntries: [],
    };

    this.sessions.set(record.id, record);
    this._saveSessions();

    const sendResult = this.sendMessage(record.id, {
      content: text,
      model: activeModel,
      executionPolicy: record.executionPolicy,
      attachments,
    });
    if (!sendResult.ok) {
      this.sessions.delete(record.id);
      this._saveSessions();
      return sendResult;
    }

    return {
      ok: true,
      data: {
        session: this._toDetail(record),
        userMessageId: sendResult.data.userMessageId,
        assistantMessageId: sendResult.data.assistantMessageId,
        runId: sendResult.data.runId,
      },
    };
  }

  cancelSession(sessionId, { confirmed = false } = {}) {
    if (sessionId.startsWith('desktop_')) {
      return {
        ok: false,
        status: 403,
        code: 'FORBIDDEN',
        message: 'Cannot cancel read-only desktop sessions from bridge',
      };
    }

    const session = this.sessions.get(sessionId);
    if (!session) {
      return { ok: false, status: 404, code: 'NOT_FOUND', message: 'Session not found' };
    }

    const active = this.activeRuns.get(sessionId);
    if (!active) {
      return {
        ok: true,
        data: {
          ok: true,
          sessionId,
          runState: session.runState,
          cancelled: false,
        },
      };
    }

    if (confirmed !== true) {
      return {
        ok: false,
        status: 409,
        code: 'CONFIRMATION_REQUIRED',
        message: 'Cancelling an actively running task requires confirmed: true',
        requiresConfirmation: true,
      };
    }

    session.runState = 'cancelling';
    session.updatedAt = new Date().toISOString();
    this.wsHub.broadcast('session.state', sessionId, {
      runState: 'cancelling',
      summary: 'Cancelling run...',
      error: null,
    });
    active.controller.abort();

    return {
      ok: true,
      data: {
        ok: true,
        sessionId,
        runState: 'cancelling',
        cancelled: true,
      },
    };
  }

  deleteSession(sessionId, { confirmed = false } = {}) {
    if (sessionId.startsWith('desktop_')) {
      return {
        ok: false,
        status: 403,
        code: 'FORBIDDEN',
        message: 'Desktop sessions are read-only and cannot be deleted via bridge',
      };
    }

    if (confirmed !== true) {
      return {
        ok: false,
        status: 409,
        code: 'CONFIRMATION_REQUIRED',
        message: 'Deleting a session is destructive and requires confirmed: true',
        requiresConfirmation: true,
      };
    }

    const session = this.sessions.get(sessionId);
    if (!session) {
      return { ok: false, status: 404, code: 'NOT_FOUND', message: 'Session not found' };
    }

    const active = this.activeRuns.get(sessionId);
    if (active) {
      active.controller.abort();
      this.activeRuns.delete(sessionId);
    }

    this.sessions.delete(sessionId);
    this._saveSessions();

    return {
      ok: true,
      data: {
        ok: true,
        deletedSessionId: sessionId,
      },
    };
  }

  listTasks() {
    const tasks = [];
    for (const s of this.sessions.values()) {
      const active = this.activeRuns.get(s.id);
      const last = s.messages[s.messages.length - 1];
      tasks.push({
        id: `task_${s.id}`,
        sessionId: s.id,
        sessionTitle: s.title,
        source: 'bridge',
        workspacePath: s.workspacePath,
        runState: s.runState,
        summary: active?.summary || (last ? formatPreviewText(last.content, 100) || 'Idle' : 'Idle'),
        activeTool: active?.activeTool || null,
        updatedAt: s.updatedAt,
      });
    }

    const desktopSummaries = this.desktopMonitor.listSessions(20);
    for (const ds of desktopSummaries) {
      tasks.push({
        id: `task_${ds.id}`,
        sessionId: ds.id,
        sessionTitle: ds.title,
        source: 'desktop',
        workspacePath: ds.workspacePath,
        runState: ds.runState,
        summary: ds.lastMessagePreview || '点击查看对话详情',
        activeTool: null,
        updatedAt: ds.updatedAt,
      });
    }

    tasks.sort((a, b) => {
      const aActive = a.runState === 'running' || a.runState === 'cancelling' ? 0 : 1;
      const bActive = b.runState === 'running' || b.runState === 'cancelling' ? 0 : 1;
      if (aActive !== bActive) return aActive - bActive;
      return String(b.updatedAt).localeCompare(String(a.updatedAt));
    });

    return tasks;
  }

  cancelAllRuns() {
    for (const run of this.activeRuns.values()) {
      run.controller.abort();
    }
    this.activeRuns.clear();
  }
}
