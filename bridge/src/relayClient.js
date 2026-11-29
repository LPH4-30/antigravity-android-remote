import { EventEmitter } from 'node:events';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { WebSocket } from 'ws';

/**
 * Persistent reverse-tunnel client connecting the local PC Bridge
 * to the user's self-hosted Relay server (e.g. https://remoteagy.myzixi.xyz).
 */
export class RelayClient extends EventEmitter {
  constructor({
    dataDir,
    relayUrl = '',
    hostToken = '',
    hostName = '',
    localPort = 38472,
    getLanUrl = () => null,
    getEngineName = () => 'unknown',
    onMintToken = null,
  } = {}) {
    super();
    this.dataDir = dataDir;
    this.configFile = dataDir ? path.join(dataDir, 'relay.json') : null;
    this.localPort = localPort;
    this.getLanUrl = getLanUrl;
    this.getEngineName = getEngineName;
    this.onMintToken = onMintToken;

    const persisted = this._loadPersisted();
    this.relayUrl = String(relayUrl || persisted?.relayUrl || '').trim().replace(/\/+$/, '');
    this.hostToken = String(hostToken || persisted?.hostToken || '').trim();
    this.hostName = String(hostName || persisted?.hostName || os.hostname() || '我的电脑').trim();
    this.hostId = persisted?.hostId || null;

    if (relayUrl && hostToken && this.configFile) {
      this._savePersisted();
    }

    this.enabled = Boolean(this.relayUrl && this.hostToken);
    this.status = this.enabled ? 'starting' : 'disabled';
    this.error = null;
    this.ws = null;
    this.stopped = false;
    this.reconnectTimer = null;
    this.pingTimer = null;
    this.backoffMs = 1500;
    this.pingIntervalMs = 20_000;
    this.staleTimeoutMs = 55_000;
    this.sleepJumpThresholdMs = 45_000;
    this.lastActivityAt = 0;
    this.lastTickAt = 0;
    /** @type {Map<string, WebSocket>} */
    this.localSockets = new Map();
  }

  _loadPersisted() {
    try {
      if (this.configFile && fs.existsSync(this.configFile)) {
        return JSON.parse(fs.readFileSync(this.configFile, 'utf8'));
      }
    } catch {
      // ignore corrupted config
    }
    return null;
  }

  _savePersisted() {
    if (!this.configFile) return;
    fs.mkdirSync(this.dataDir, { recursive: true });
    const tmp = `${this.configFile}.tmp`;
    fs.writeFileSync(
      tmp,
      JSON.stringify(
        {
          relayUrl: this.relayUrl,
          hostToken: this.hostToken,
          hostName: this.hostName,
          hostId: this.hostId,
          updatedAt: new Date().toISOString(),
        },
        null,
        2
      ),
      'utf8'
    );
    fs.renameSync(tmp, this.configFile);
  }

  setLocalPort(port) {
    this.localPort = port;
  }

  getPublicUrl() {
    if (!this.enabled || !this.relayUrl || !this.hostId) return null;
    return `${this.relayUrl}/h/${this.hostId}`;
  }

  getStatus() {
    return {
      enabled: this.enabled,
      mode: this.enabled ? 'self-hosted-relay' : 'none',
      status: this.status,
      relayUrl: this.relayUrl || null,
      hostId: this.hostId,
      hostName: this.hostName,
      publicUrl: this.getPublicUrl(),
      error: this.error,
    };
  }

  async start() {
    if (!this.enabled) return;
    this.stopped = false;
    this._connect();
  }

  waitForReady(timeoutMs = 8000) {
    if (!this.enabled) return Promise.resolve(null);
    if (this.status === 'connected' && this.hostId) {
      return Promise.resolve(this.getPublicUrl());
    }
    return new Promise((resolve) => {
      const timer = setTimeout(() => {
        this.off('connected', onConnected);
        resolve(this.getPublicUrl());
      }, timeoutMs);
      const onConnected = (url) => {
        clearTimeout(timer);
        resolve(url);
      };
      this.once('connected', onConnected);
    });
  }

  _buildWsUrl() {
    const wsBase = this.relayUrl.replace(/^http:\/\//i, 'ws://').replace(/^https:\/\//i, 'wss://');
    return `${wsBase}/ws/host`;
  }

  _connect() {
    if (this.stopped || !this.enabled) return;
    if (this.ws) {
      try {
        this.ws.terminate();
      } catch {
        // ignore
      }
      this.ws = null;
    }
    this.status = 'connecting';
    const ws = new WebSocket(this._buildWsUrl(), {
      handshakeTimeout: 10_000,
      headers: {
        Authorization: `Bearer ${this.hostToken}`,
      },
    });
    this.ws = ws;

    ws.on('open', () => {
      if (this.ws !== ws) return;
      this.backoffMs = 1500;
      this.error = null;
      const now = Date.now();
      this.lastActivityAt = now;
      this.lastTickAt = now;
      this._sendHello();
      this._startPing();
    });

    ws.on('pong', () => {
      if (this.ws === ws) {
        this.lastActivityAt = Date.now();
      }
    });

    ws.on('message', (raw) => {
      if (this.ws === ws) {
        this.lastActivityAt = Date.now();
      }
      let msg;
      try {
        msg = JSON.parse(raw.toString('utf8'));
      } catch {
        return;
      }
      this._handleRelayMessage(msg).catch(() => {});
    });

    ws.on('close', (code, reason) => {
      if (this.ws !== ws && this.ws !== null) return;
      this._stopPing();
      this._closeAllLocalSockets();
      if (this.ws === ws) this.ws = null;
      if (this.stopped) {
        this.status = 'stopped';
        return;
      }
      this.status = 'reconnecting';
      this.error = reason ? reason.toString('utf8') : `Closed (${code})`;
      this._scheduleReconnect();
    });

    ws.on('error', (err) => {
      this.error = err?.message || 'Relay connection failed';
    });
  }

  _sendHello() {
    this._send({
      type: 'host.hello',
      name: this.hostName,
      lanUrl: this.getLanUrl(),
      platform: process.platform,
      engine: this.getEngineName(),
    });
  }

  _startPing() {
    this._stopPing();
    this.lastTickAt = Date.now();
    this.pingTimer = setInterval(() => {
      const ws = this.ws;
      if (!ws) return;
      const now = Date.now();
      const tickDelta = now - this.lastTickAt;
      this.lastTickAt = now;

      // Detect OS sleep/hibernate wake-up or half-open silent zombie tunnel
      const wokeFromSleep = tickDelta > this.pingIntervalMs + this.sleepJumpThresholdMs;
      const timedOut = this.lastActivityAt > 0 && now - this.lastActivityAt > this.staleTimeoutMs;
      if (wokeFromSleep || timedOut) {
        this.error = wokeFromSleep
          ? 'System wake detected; reconnecting relay tunnel'
          : 'Relay heartbeat timed out; reconnecting';
        this.backoffMs = 1000;
        try {
          ws.terminate();
        } catch {
          // ignore
        }
        return;
      }

      if (ws.readyState === WebSocket.OPEN) {
        try {
          ws.ping();
        } catch {
          // ignore
        }
        this._send({
          type: 'host.ping',
          lanUrl: this.getLanUrl(),
          engine: this.getEngineName(),
        });
      }
    }, this.pingIntervalMs);
  }

  _stopPing() {
    if (this.pingTimer) {
      clearInterval(this.pingTimer);
      this.pingTimer = null;
    }
  }

  _scheduleReconnect() {
    if (this.stopped || this.reconnectTimer) return;
    const delay = this.backoffMs;
    this.backoffMs = Math.min(this.backoffMs * 1.8, 15_000);
    this.reconnectTimer = setTimeout(() => {
      this.reconnectTimer = null;
      this._connect();
    }, delay);
  }

  async _handleRelayMessage(msg) {
    if (!msg || typeof msg.type !== 'string') return;

    if (msg.type === 'relay.welcome') {
      this.hostId = msg.hostId || this.hostId;
      if (msg.hostName) this.hostName = msg.hostName;
      this.status = 'connected';
      this.error = null;
      this._savePersisted();
      this._sendHello();
      this.emit('connected', this.getPublicUrl());
      return;
    }

    if (msg.type === 'ctrl.mintToken') {
      try {
        if (typeof this.onMintToken !== 'function') {
          throw new Error('Bridge does not support token minting');
        }
        const result = await this.onMintToken(msg.deviceName || 'Android 手机');
        this._send({
          type: 'ctrl.res',
          id: msg.id,
          result,
        });
      } catch (err) {
        this._send({
          type: 'ctrl.res',
          id: msg.id,
          error: err?.message || 'Mint token failed',
        });
      }
      return;
    }

    if (msg.type === 'http.req') {
      await this._proxyHttpRequest(msg);
      return;
    }

    if (msg.type === 'ws.open') {
      this._openLocalWs(msg);
      return;
    }

    if (msg.type === 'ws.msg') {
      const localWs = this.localSockets.get(msg.connId);
      if (!localWs || localWs.readyState !== WebSocket.OPEN) return;
      if (msg.isBinary) {
        localWs.send(Buffer.from(msg.data || '', 'base64'));
      } else {
        localWs.send(String(msg.data ?? ''));
      }
      return;
    }

    if (msg.type === 'ws.close') {
      const localWs = this.localSockets.get(msg.connId);
      if (!localWs) return;
      this.localSockets.delete(msg.connId);
      try {
        localWs.close(msg.code || 1000, msg.reason || '');
      } catch {
        // ignore
      }
    }
  }

  async _proxyHttpRequest(msg) {
    try {
      const targetUrl = `http://127.0.0.1:${this.localPort}${msg.path || '/'}`;
      const method = (msg.method || 'GET').toUpperCase();
      const headers = { ...(msg.headers || {}) };
      delete headers.host;
      delete headers.connection;
      delete headers['content-length'];

      const body =
        method !== 'GET' && method !== 'HEAD' && msg.bodyBase64
          ? Buffer.from(msg.bodyBase64, 'base64')
          : undefined;

      const resp = await fetch(targetUrl, {
        method,
        headers,
        body,
      });
      const outBuf = Buffer.from(await resp.arrayBuffer());
      const outHeaders = {};
      resp.headers.forEach((value, key) => {
        const lower = key.toLowerCase();
        if (lower !== 'transfer-encoding' && lower !== 'connection') {
          outHeaders[lower] = value;
        }
      });

      this._send({
        type: 'http.res',
        id: msg.id,
        status: resp.status,
        headers: outHeaders,
        bodyBase64: outBuf.length > 0 ? outBuf.toString('base64') : '',
      });
    } catch (err) {
      const payload = JSON.stringify({ error: { code: 'RELAY_LOCAL_ERROR', message: err?.message || 'Bridge error' } });
      this._send({
        type: 'http.res',
        id: msg.id,
        status: 502,
        headers: { 'content-type': 'application/json; charset=utf-8' },
        bodyBase64: Buffer.from(payload).toString('base64'),
      });
    }
  }

  _openLocalWs(msg) {
    const connId = msg.connId;
    const localUrl = `ws://127.0.0.1:${this.localPort}${msg.path || '/ws'}`;
    const localWs = new WebSocket(localUrl, {
      headers: msg.headers || {},
    });
    this.localSockets.set(connId, localWs);

    localWs.on('message', (data, isBinary) => {
      this._send({
        type: 'ws.msg',
        connId,
        isBinary: Boolean(isBinary),
        data: isBinary ? Buffer.from(data).toString('base64') : data.toString('utf8'),
      });
    });

    localWs.on('close', (code, reason) => {
      this.localSockets.delete(connId);
      this._send({
        type: 'ws.close',
        connId,
        code: code || 1000,
        reason: reason ? reason.toString('utf8') : '',
      });
    });

    localWs.on('error', () => {
      this.localSockets.delete(connId);
      this._send({
        type: 'ws.close',
        connId,
        code: 1011,
        reason: 'Local bridge WS error',
      });
    });
  }

  _closeAllLocalSockets() {
    for (const ws of this.localSockets.values()) {
      try {
        ws.close(1012, 'Relay disconnected');
      } catch {
        // ignore
      }
    }
    this.localSockets.clear();
  }

  _send(payload) {
    if (this.ws && this.ws.readyState === WebSocket.OPEN) {
      this.ws.send(JSON.stringify(payload));
    }
  }

  async stop() {
    this.stopped = true;
    this._stopPing();
    if (this.reconnectTimer) {
      clearTimeout(this.reconnectTimer);
      this.reconnectTimer = null;
    }
    this._closeAllLocalSockets();
    if (this.ws) {
      try {
        this.ws.close(1000, 'Bridge stopping');
      } catch {
        // ignore
      }
      this.ws = null;
    }
    this.status = 'stopped';
  }
}
