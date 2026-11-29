import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { spawn, execFileSync } from 'node:child_process';
import { DEFAULT_MODEL_ID, DEFAULT_MODELS } from './base.js';
import { buildPromptWithAttachments } from './desktopApiDriver.js';

export function detectAgyCli() {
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
    const out = execFileSync(cmd, ['agy'], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'], windowsHide: true });
    const first = out.split(/\r?\n/).map((s) => s.trim()).find(Boolean);
    return first || null;
  } catch {
    return null;
  }
}

/**
 * Wraps the Antigravity CLI (`agy`) in headless stream-json mode.
 */
export class AgyCliDriver {
  constructor(binaryPath = 'agy') {
    this.id = 'agy-cli';
    this.binaryPath = binaryPath;
  }

  getStatus() {
    return {
      driver: this.id,
      ready: true,
      supportsExecutionPolicy: false,
      message: `Antigravity CLI detected at ${this.binaryPath}`,
    };
  }

  getModels() {
    return {
      driver: this.id,
      defaultModel: DEFAULT_MODEL_ID,
      models: [...DEFAULT_MODELS],
    };
  }

  runTurn({ session, prompt, attachments = [], model, callbacks, signal }) {
    return new Promise((resolve, reject) => {
      const effectivePrompt = buildPromptWithAttachments(prompt, attachments);
      const args = ['--output-format', 'stream-json', '-p', effectivePrompt];
      if (model) {
        args.push('--model', model);
      }
      if (session.externalSessionId) {
        args.push('--conversation', session.externalSessionId);
      }

      const child = spawn(this.binaryPath, args, {
        cwd: session.workspacePath || process.cwd(),
        windowsHide: true,
        stdio: ['ignore', 'pipe', 'pipe'],
      });

      const killChild = () => {
        try {
          if (process.platform === 'win32' && child.pid) {
            spawn('taskkill', ['/pid', String(child.pid), '/t', '/f'], { windowsHide: true });
          } else {
            child.kill('SIGTERM');
          }
        } catch {
          // ignore
        }
      };

      if (signal) {
        if (signal.aborted) {
          killChild();
          resolve({ cancelled: true });
          return;
        }
        signal.addEventListener('abort', killChild, { once: true });
      }

      let stdoutBuf = '';
      let stderrText = '';

      child.stdout.on('data', (chunk) => {
        stdoutBuf += chunk.toString('utf8');
        let idx;
        while ((idx = stdoutBuf.indexOf('\n')) >= 0) {
          const line = stdoutBuf.slice(0, idx).trim();
          stdoutBuf = stdoutBuf.slice(idx + 1);
          if (!line) continue;
          this._handleStreamLine(line, session, callbacks);
        }
      });

      child.stderr.on('data', (chunk) => {
        const text = chunk.toString('utf8');
        stderrText += text;
        callbacks.onTerminalLog({
          command: `agy ${args.join(' ')}`,
          stream: 'stderr',
          chunk: text,
        });
      });

      child.on('error', (err) => {
        reject(err);
      });

      child.on('close', (code) => {
        if (stdoutBuf.trim()) {
          this._handleStreamLine(stdoutBuf.trim(), session, callbacks);
        }
        if (signal?.aborted) {
          resolve({ cancelled: true });
          return;
        }
        if (code !== 0) {
          reject(new Error(stderrText.trim() || `agy CLI exited with code ${code}`));
          return;
        }
        resolve({ cancelled: false });
      });
    });
  }

  _handleStreamLine(line, session, callbacks) {
    let evt;
    try {
      evt = JSON.parse(line);
    } catch {
      callbacks.onDelta(line + '\n');
      return;
    }

    const convId = evt.conversation_id || evt.session_id;
    if (convId && !session.externalSessionId) {
      session.externalSessionId = String(convId);
    }

    const type = String(evt.type || '').toLowerCase();
    if (type.includes('thought') || type.includes('thinking')) {
      callbacks.onThinking(evt.delta || evt.text || evt.content || '');
    } else if (type.includes('tool_call') || type === 'tool_use') {
      callbacks.onToolCall({
        toolCallId: evt.id || evt.tool_call_id,
        name: evt.name || 'tool',
        args: evt.args || evt.input || {},
      });
    } else if (type.includes('tool_result')) {
      callbacks.onToolResult({
        toolCallId: evt.tool_call_id || evt.id,
        name: evt.name || 'tool',
        status: evt.is_error ? 'error' : 'completed',
        output: typeof evt.output === 'string' ? evt.output : JSON.stringify(evt.output ?? evt.content ?? ''),
        error: evt.is_error ? String(evt.error || evt.output || 'Tool error') : null,
      });
    } else if (evt.delta || evt.text || evt.content) {
      callbacks.onDelta(String(evt.delta ?? evt.text ?? evt.content));
    }
  }
}
