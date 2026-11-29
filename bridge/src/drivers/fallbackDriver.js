import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import {
  DEFAULT_EXECUTION_POLICY,
  DEFAULT_MODEL_ID,
  DEFAULT_MODELS,
  EXECUTION_POLICY_TURBO,
  normalizeExecutionPolicy,
} from './base.js';

const execFileAsync = promisify(execFile);

function sleep(ms, signal) {
  return new Promise((resolve) => {
    if (signal?.aborted) {
      resolve();
      return;
    }
    const timer = setTimeout(resolve, ms);
    const onAbort = () => {
      clearTimeout(timer);
      resolve();
    };
    signal?.addEventListener('abort', onAbort, { once: true });
  });
}

/**
 * Deterministic local fallback & mock driver.
 * - In `mode: "mock"` (used by automated tests): emits predictable thinking,
 *   tool call, terminal log, and streaming deltas with cooperative cancellation.
 * - In `mode: "fallback"` (used when neither `agy` CLI nor `google-antigravity`
 *   Python SDK is installed/logged in): clearly reports driver status and can
 *   perform safe read-only workspace inspection (`git status`) to stay useful.
 */
export class FallbackDriver {
  constructor({ mode = 'fallback', stepDelayMs = 25 } = {}) {
    this.mode = mode;
    this.id = mode === 'mock' ? 'mock' : 'local-fallback';
    this.stepDelayMs = stepDelayMs;
  }

  getStatus() {
    if (this.mode === 'mock') {
      return {
        driver: 'mock',
        ready: true,
        supportsExecutionPolicy: true,
        message: 'Mock streaming driver active (test mode)',
      };
    }
    return {
      driver: 'local-fallback',
      ready: true,
      supportsExecutionPolicy: false,
      message: '未检测到反重力桌面端连接或 Gemini API 密钥，请在桌面端启动桥接服务或配置密钥',
    };
  }

  getModels() {
    return {
      driver: this.id,
      defaultModel: DEFAULT_MODEL_ID,
      models: [...DEFAULT_MODELS],
    };
  }

  async runTurn({ session, prompt, model, executionPolicy, attachments = [], callbacks, signal }) {
    const isSlow = /__slow__/i.test(prompt);
    const requiresMockApproval = this.mode === 'mock' && /__approval__/i.test(prompt);
    const delay = isSlow ? 120 : this.stepDelayMs;
    const attachmentSummary =
      Array.isArray(attachments) && attachments.length > 0
        ? ` [attachments: ${attachments.map((a) => `${a.name} (${a.kind})`).join(', ')}]`
        : '';

    let livePolicy = normalizeExecutionPolicy(executionPolicy || session?.executionPolicy, DEFAULT_EXECUTION_POLICY);
    let isPaused = false;
    let resumeResolvers = [];
    const waitIfPaused = () => {
      if (!isPaused || signal?.aborted) return Promise.resolve();
      return new Promise((resolve) => {
        resumeResolvers.push(resolve);
        signal?.addEventListener('abort', () => resolve(), { once: true });
      });
    };
    let pendingResolver = null;
    const resolvePending = (decision) => {
      if (pendingResolver) {
        const fn = pendingResolver;
        pendingResolver = null;
        fn(decision);
      }
    };

    callbacks.onControlReady?.({
      setPaused: (paused) => {
        isPaused = Boolean(paused);
        if (!isPaused) {
          const list = resumeResolvers;
          resumeResolvers = [];
          for (const fn of list) fn();
        }
      },
      setPolicy: (nextPolicy) => {
        livePolicy = normalizeExecutionPolicy(nextPolicy, livePolicy);
        if (livePolicy === EXECUTION_POLICY_TURBO) {
          resolvePending({ allow: true, reason: 'Switched to Turbo mode' });
        }
      },
      resolveApproval: ({ allow, reason }) => {
        resolvePending({ allow: Boolean(allow), reason: reason || '' });
      },
    });

    callbacks.onThinking(`Analyzing request for workspace ${session.workspacePath || 'default'} using ${model || DEFAULT_MODEL_ID}...`);
    await sleep(delay, signal);
    await waitIfPaused();
    if (signal?.aborted) return { cancelled: true };

    const toolCallId = `tc_${Date.now().toString(36)}`;
    const command = 'git status --short';
    callbacks.onToolCall({
      toolCallId,
      name: 'run_command',
      args: { command, cwd: session.workspacePath || process.cwd() },
    });

    if (requiresMockApproval && livePolicy !== EXECUTION_POLICY_TURBO) {
      const approvalId = `apr_mock_${Date.now().toString(36)}`;
      const decision = await new Promise((resolve) => {
        pendingResolver = resolve;
        const onAbort = () => resolvePending({ allow: false, cancelled: true });
        signal?.addEventListener('abort', onAbort, { once: true });
        callbacks.onApprovalRequired?.({
          id: approvalId,
          toolCallId,
          toolName: 'run_command',
          command,
          cwd: session.workspacePath || process.cwd(),
          args: { command, cwd: session.workspacePath || process.cwd() },
        });
      });

      if (signal?.aborted || decision?.cancelled) {
        return { cancelled: true };
      }

      if (!decision?.allow) {
        callbacks.onToolResult({
          toolCallId,
          name: 'run_command',
          status: 'error',
          output: '',
          error: decision?.reason || '用户在手机端拒绝执行该命令',
        });
        callbacks.onDelta(`[mock:${model || DEFAULT_MODEL_ID}] Command rejected by user.`);
        return { cancelled: false };
      }
    }

    const termEntryId = callbacks.onTerminalStart({
      command,
      cwd: session.workspacePath || process.cwd(),
    });

    let gitOut = '';
    let exitCode = 0;
    if (this.mode === 'mock') {
      await sleep(delay, signal);
      if (signal?.aborted) return { cancelled: true };
      gitOut = ' M bridge/src/server.js\n';
      callbacks.onTerminalLog({
        entryId: termEntryId,
        command,
        stream: 'stdout',
        chunk: gitOut,
      });
    } else if (session.workspacePath) {
      try {
        const { stdout } = await execFileAsync('git', ['status', '--short'], {
          cwd: session.workspacePath,
          windowsHide: true,
          timeout: 5000,
        });
        gitOut = stdout || '(working tree clean)\n';
      } catch (err) {
        gitOut = err.message || 'Not a git repository\n';
        exitCode = 1;
      }
      callbacks.onTerminalLog({
        entryId: termEntryId,
        command,
        stream: exitCode === 0 ? 'stdout' : 'stderr',
        chunk: gitOut,
      });
    }

    callbacks.onTerminalComplete({
      entryId: termEntryId,
      exitCode,
    });

    callbacks.onToolResult({
      toolCallId,
      name: 'run_command',
      status: exitCode === 0 ? 'completed' : 'error',
      output: gitOut.trim() || '(clean)',
      error: exitCode === 0 ? null : gitOut.trim(),
    });

    if (signal?.aborted) return { cancelled: true };

    const chunks =
      this.mode === 'mock'
        ? [
            `[mock:${model || DEFAULT_MODEL_ID}] `,
            `Received prompt: "${prompt}".${attachmentSummary} `,
            `Workspace inspection complete.`,
          ]
        : [
            `Antigravity Companion Bridge is running in **local-fallback** mode (neither \`agy\` CLI nor \`google-antigravity\` Python SDK is currently installed on this host).\n\n`,
            `Received prompt: "${prompt}"${attachmentSummary}\n`,
            `Workspace \`${session.workspacePath || 'N/A'}\` status:\n\`\`\`\n${gitOut.trim() || '(clean)'}\n\`\`\`\n`,
            `Install \`agy\` CLI or \`google-antigravity\` Python SDK to enable full autonomous agent execution.`,
          ];

    const totalSteps = isSlow ? 10 : chunks.length;
    for (let i = 0; i < totalSteps; i++) {
      await sleep(delay, signal);
      await waitIfPaused();
      if (signal?.aborted) return { cancelled: true };
      const chunk = chunks[i] ?? `step ${i + 1}... `;
      callbacks.onDelta(chunk);
    }

    return { cancelled: false };
  }
}
