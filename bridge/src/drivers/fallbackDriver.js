import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { DEFAULT_MODEL_ID, DEFAULT_MODELS } from './base.js';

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
        message: 'Mock streaming driver active (test mode)',
      };
    }
    return {
      driver: 'local-fallback',
      ready: true,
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

  async runTurn({ session, prompt, model, attachments = [], callbacks, signal }) {
    const isSlow = /__slow__/i.test(prompt);
    const delay = isSlow ? 120 : this.stepDelayMs;
    const attachmentSummary =
      Array.isArray(attachments) && attachments.length > 0
        ? ` [attachments: ${attachments.map((a) => `${a.name} (${a.kind})`).join(', ')}]`
        : '';

    callbacks.onThinking(`Analyzing request for workspace ${session.workspacePath || 'default'} using ${model || DEFAULT_MODEL_ID}...`);
    await sleep(delay, signal);
    if (signal?.aborted) return { cancelled: true };

    const toolCallId = `tc_${Date.now().toString(36)}`;
    const command = 'git status --short';
    callbacks.onToolCall({
      toolCallId,
      name: 'run_command',
      args: { command, cwd: session.workspacePath || process.cwd() },
    });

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
      if (signal?.aborted) return { cancelled: true };
      const chunk = chunks[i] ?? `step ${i + 1}... `;
      callbacks.onDelta(chunk);
    }

    return { cancelled: false };
  }
}
