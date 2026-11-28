import { spawn } from 'node:child_process';
import { EventEmitter } from 'node:events';
import fs from 'node:fs';
import path from 'node:path';

const TRY_CLOUDFLARE_URL_RE = /https:\/\/[a-z0-9-]+\.trycloudflare\.com\b/i;
const NAMED_TUNNEL_CONNECTED_RE = /Registered tunnel connection|Connection [a-z0-9-]+ registered/i;

/**
 * Extracts a Quick Tunnel trycloudflare.com HTTPS URL from cloudflared output.
 */
export function extractTryCloudflareUrl(text) {
  if (!text) return null;
  const match = TRY_CLOUDFLARE_URL_RE.exec(String(text));
  return match ? match[0] : null;
}

/**
 * Resolves the cloudflared executable path across PATH and common Windows install locations.
 */
export function resolveCloudflaredBinary(overridePath = null) {
  if (overridePath && String(overridePath).trim()) {
    return String(overridePath).trim();
  }
  if (process.env.CLOUDFLARED_PATH && process.env.CLOUDFLARED_PATH.trim()) {
    return process.env.CLOUDFLARED_PATH.trim();
  }

  if (process.platform === 'win32') {
    const candidates = [
      path.join(process.env.USERPROFILE || 'C:\\Users\\Administrator', 'Tools', 'cloudflared', 'cloudflared.exe'),
      path.join(process.env.LOCALAPPDATA || '', 'Microsoft', 'WinGet', 'Links', 'cloudflared.exe'),
      'C:\\Program Files (x86)\\cloudflared\\cloudflared.exe',
      'C:\\Program Files\\cloudflared\\cloudflared.exe',
    ].filter(Boolean);

    for (const candidate of candidates) {
      try {
        if (fs.existsSync(candidate)) {
          return candidate;
        }
      } catch {
        // ignore fs probe errors
      }
    }
  }

  return 'cloudflared';
}

function normalizePublicUrl(url) {
  if (!url || typeof url !== 'string') return null;
  const trimmed = url.trim().replace(/\/+$/, '');
  return trimmed || null;
}

/**
 * Manages a Cloudflare Tunnel (Quick Tunnel or Named Token Tunnel) child process
 * with stdout/stderr URL parsing, status tracking, auto-restart backoff, and clean shutdown.
 */
export class TunnelManager extends EventEmitter {
  constructor({
    enabled = false,
    localPort = 38472,
    token = '',
    remotePublicUrl = '',
    protocol = 'http2',
    binary = null,
    spawnFn = spawn,
    backoffInitialMs = 2000,
    backoffMaxMs = 30000,
  } = {}) {
    super();
    this.token = String(token || '').trim();
    this.mode = this.token ? 'named' : enabled ? 'quick' : 'none';
    this.enabled = this.mode !== 'none';
    this.localPort = Number(localPort) || 38472;
    this.configuredPublicUrl = normalizePublicUrl(remotePublicUrl);
    this.protocol = protocol === undefined ? 'http2' : protocol;
    this.binary = binary;
    this.spawnFn = spawnFn;
    this.backoffInitialMs = backoffInitialMs;
    this.backoffMaxMs = backoffMaxMs;

    this.status = this.enabled ? 'disabled' : 'disabled';
    this.publicUrl = this.mode === 'named' ? this.configuredPublicUrl : null;
    this.error = null;

    this._child = null;
    this._stopping = false;
    this._started = false;
    this._reconnectTimer = null;
    this._backoffMs = backoffInitialMs;
    this._waiters = [];
  }

  setLocalPort(port) {
    const num = Number(port);
    if (Number.isFinite(num) && num > 0) {
      this.localPort = num;
    }
  }

  getStatus() {
    return {
      enabled: this.enabled,
      mode: this.mode,
      status: this.status,
      publicUrl: this.publicUrl,
      error: this.error,
    };
  }

  _setStatus(status, { publicUrl, error } = {}) {
    this.status = status;
    if (publicUrl !== undefined) {
      this.publicUrl = normalizePublicUrl(publicUrl);
    }
    if (error !== undefined) {
      this.error = error;
    }
    const snapshot = this.getStatus();
    this.emit('status', snapshot);
    if (status === 'connected' || status === 'error') {
      this._flushWaiters(snapshot);
    }
  }

  _flushWaiters(snapshot) {
    if (this._waiters.length === 0) return;
    const pending = this._waiters.splice(0, this._waiters.length);
    for (const waiter of pending) {
      clearTimeout(waiter.timer);
      waiter.resolve(snapshot);
    }
  }

  _buildArgs() {
    if (this.mode === 'named') {
      const args = ['tunnel', '--no-autoupdate'];
      if (this.protocol) {
        args.push('--protocol', this.protocol);
      }
      args.push('run', '--token', this.token);
      return args;
    }
    const args = ['tunnel', '--url', `http://127.0.0.1:${this.localPort}`, '--no-autoupdate'];
    if (this.protocol) {
      args.push('--protocol', this.protocol);
    }
    return args;
  }

  _handleOutput(chunk) {
    const text = String(chunk || '');
    if (!text) return;

    if (this.mode === 'quick') {
      const url = extractTryCloudflareUrl(text);
      if (url && url !== this.publicUrl) {
        this._backoffMs = this.backoffInitialMs;
        this._setStatus('connected', { publicUrl: url, error: null });
        this.emit('url', url);
      }
      return;
    }

    if (this.mode === 'named' && NAMED_TUNNEL_CONNECTED_RE.test(text)) {
      this._backoffMs = this.backoffInitialMs;
      if (this.status !== 'connected') {
        this._setStatus('connected', { publicUrl: this.configuredPublicUrl, error: null });
        if (this.publicUrl) {
          this.emit('url', this.publicUrl);
        }
      }
    }
  }

  _spawnProcess() {
    if (this._stopping || !this.enabled) return;

    const bin = resolveCloudflaredBinary(this.binary);
    const args = this._buildArgs();
    let child;
    try {
      child = this.spawnFn(bin, args, {
        stdio: ['ignore', 'pipe', 'pipe'],
        windowsHide: true,
      });
    } catch (err) {
      this._setStatus('error', {
        error: err?.message || `Failed to spawn ${bin}`,
      });
      return;
    }

    this._child = child;

    if (child.stdout) {
      child.stdout.on('data', (buf) => this._handleOutput(buf.toString('utf8')));
    }
    if (child.stderr) {
      child.stderr.on('data', (buf) => this._handleOutput(buf.toString('utf8')));
    }

    child.on('error', (err) => {
      if (this._child === child) {
        this._child = null;
      }
      if (this._stopping) return;
      const msg =
        err && err.code === 'ENOENT'
          ? 'cloudflared executable not found in PATH'
          : err?.message || 'cloudflared process error';
      this._setStatus('error', { error: msg });
    });

    child.on('exit', (code, signal) => {
      if (this._child === child) {
        this._child = null;
      }
      if (this._stopping) return;

      const reason = signal
        ? `cloudflared exited via signal ${signal}`
        : `cloudflared exited with code ${code ?? 'unknown'}`;

      if (this.mode === 'quick') {
        this._setStatus('reconnecting', { publicUrl: null, error: reason });
      } else {
        this._setStatus('reconnecting', { error: reason });
      }

      this._scheduleReconnect();
    });
  }

  _scheduleReconnect() {
    if (this._stopping || !this.enabled) return;
    if (this._reconnectTimer) {
      clearTimeout(this._reconnectTimer);
    }
    const delay = this._backoffMs;
    this._backoffMs = Math.min(this._backoffMs * 2, this.backoffMaxMs);
    this._reconnectTimer = setTimeout(() => {
      this._reconnectTimer = null;
      if (!this._stopping) {
        this._spawnProcess();
      }
    }, delay);
    if (typeof this._reconnectTimer.unref === 'function') {
      this._reconnectTimer.unref();
    }
  }

  async start() {
    if (!this.enabled) {
      this._setStatus('disabled', { publicUrl: null, error: null });
      return this.getStatus();
    }
    if (this._started && this._child) {
      return this.getStatus();
    }
    this._stopping = false;
    this._started = true;
    this._backoffMs = this.backoffInitialMs;
    this._setStatus('starting', {
      publicUrl: this.mode === 'named' ? this.configuredPublicUrl : null,
      error: null,
    });
    this._spawnProcess();
    return this.getStatus();
  }

  waitForUrl(timeoutMs = 15000) {
    if (!this.enabled || this.status === 'connected' || this.status === 'error') {
      return Promise.resolve(this.getStatus());
    }
    return new Promise((resolve) => {
      const timer = setTimeout(() => {
        const idx = this._waiters.findIndex((w) => w.resolve === resolve);
        if (idx >= 0) this._waiters.splice(idx, 1);
        resolve(this.getStatus());
      }, timeoutMs);
      if (typeof timer.unref === 'function') {
        timer.unref();
      }
      this._waiters.push({ resolve, timer });
    });
  }

  async stop() {
    this._stopping = true;
    this._started = false;

    if (this._reconnectTimer) {
      clearTimeout(this._reconnectTimer);
      this._reconnectTimer = null;
    }

    const child = this._child;
    this._child = null;

    if (child && child.exitCode === null && !child.killed) {
      await new Promise((resolve) => {
        let settled = false;
        const finish = () => {
          if (settled) return;
          settled = true;
          clearTimeout(forceTimer);
          resolve();
        };

        child.once('exit', finish);
        child.once('close', finish);

        try {
          child.kill('SIGTERM');
        } catch {
          try {
            child.kill();
          } catch {
            finish();
            return;
          }
        }

        const forceTimer = setTimeout(() => {
          try {
            if (child.exitCode === null) {
              child.kill('SIGKILL');
            }
          } catch {
            // ignore
          }
          finish();
        }, 1500);
        if (typeof forceTimer.unref === 'function') {
          forceTimer.unref();
        }
      });
    }

    this._setStatus('disabled', {
      publicUrl: this.mode === 'named' ? this.configuredPublicUrl : null,
      error: null,
    });
    this._flushWaiters(this.getStatus());
  }
}
