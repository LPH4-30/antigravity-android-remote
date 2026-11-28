import crypto from 'node:crypto';
import { WebSocket } from 'ws';

const HTTP_PROXY_TIMEOUT_MS = 45_000;
const CONTROL_TIMEOUT_MS = 15_000;

/**
 * Manages live reverse WebSocket tunnels from user PC Bridges to this Relay.
 * Supports:
 *   1. Transparent HTTP request/response forwarding (/h/:hostId/*)
 *   2. Bidirectional WebSocket stream multiplexing (/h/:hostId/ws)
 *   3. Trusted control RPCs (host.mintToken) for 1-tap connect from Relay account
 */
export class HostTunnelHub {
  constructor(store) {
    this.store = store;
    /** @type {Map<string, { ws: WebSocket, hostId: string, userId: string, pendingHttp: Map<string, any>, pendingCtrl: Map<string, any>, clientSockets: Map<string, WebSocket>, connectedAt: number }>} */
    this.tunnels = new Map();
  }

  isOnline(hostId) {
    const entry = this.tunnels.get(hostId);
    return Boolean(entry && entry.ws.readyState === WebSocket.OPEN);
  }

  onlineCount() {
    let count = 0;
    for (const entry of this.tunnels.values()) {
      if (entry.ws.readyState === WebSocket.OPEN) count += 1;
    }
    return count;
  }

  attachHostSocket(host, ws) {
    // Replace any stale tunnel for the same hostId
    const previous = this.tunnels.get(host.id);
    if (previous && previous.ws !== ws) {
      this._cleanupTunnel(host.id, previous, 'Replaced by newer host connection');
      try {
        previous.ws.close(4001, 'Replaced');
      } catch {
        // ignore
      }
    }

    const entry = {
      ws,
      hostId: host.id,
      userId: host.userId,
      pendingHttp: new Map(),
      pendingCtrl: new Map(),
      clientSockets: new Map(),
      connectedAt: Date.now(),
    };
    this.tunnels.set(host.id, entry);
    this.store.updateHostMetadata(host.id, {});

    ws.on('message', (raw) => {
      let msg;
      try {
        msg = JSON.parse(raw.toString('utf8'));
      } catch {
        return;
      }
      this._handleHostMessage(entry, msg);
    });

    ws.on('close', () => {
      if (this.tunnels.get(host.id) === entry) {
        this._cleanupTunnel(host.id, entry, 'Host tunnel disconnected');
      }
    });

    ws.on('error', () => {
      if (this.tunnels.get(host.id) === entry) {
        this._cleanupTunnel(host.id, entry, 'Host tunnel error');
      }
    });

    this._sendJson(ws, {
      type: 'relay.welcome',
      hostId: host.id,
      hostName: host.name,
    });
  }

  _handleHostMessage(entry, msg) {
    if (!msg || typeof msg.type !== 'string') return;

    if (msg.type === 'host.hello') {
      this.store.updateHostMetadata(entry.hostId, {
        name: msg.name,
        lanUrl: msg.lanUrl,
        platform: msg.platform,
        engine: msg.engine,
      });
      return;
    }

    if (msg.type === 'host.ping') {
      this.store.updateHostMetadata(entry.hostId, {
        lanUrl: msg.lanUrl,
        engine: msg.engine,
      });
      this._sendJson(entry.ws, { type: 'relay.pong', ts: Date.now() });
      return;
    }

    if (msg.type === 'http.res') {
      const pending = entry.pendingHttp.get(msg.id);
      if (!pending) return;
      entry.pendingHttp.delete(msg.id);
      clearTimeout(pending.timer);
      pending.resolve(msg);
      return;
    }

    if (msg.type === 'ctrl.res') {
      const pending = entry.pendingCtrl.get(msg.id);
      if (!pending) return;
      entry.pendingCtrl.delete(msg.id);
      clearTimeout(pending.timer);
      if (msg.error) {
        pending.reject(new Error(msg.error));
      } else {
        pending.resolve(msg.result);
      }
      return;
    }

    if (msg.type === 'ws.msg') {
      const clientWs = entry.clientSockets.get(msg.connId);
      if (!clientWs || clientWs.readyState !== WebSocket.OPEN) return;
      if (msg.isBinary) {
        clientWs.send(Buffer.from(msg.data || '', 'base64'));
      } else {
        clientWs.send(String(msg.data ?? ''));
      }
      return;
    }

    if (msg.type === 'ws.close') {
      const clientWs = entry.clientSockets.get(msg.connId);
      if (!clientWs) return;
      entry.clientSockets.delete(msg.connId);
      try {
        clientWs.close(msg.code || 1000, msg.reason || '');
      } catch {
        // ignore
      }
    }
  }

  async proxyHttp(hostId, { method, path, headers, bodyBuffer }) {
    const entry = this.tunnels.get(hostId);
    if (!entry || entry.ws.readyState !== WebSocket.OPEN) {
      const err = new Error('目标电脑当前离线，请确认电脑端伴侣服务已启动');
      err.statusCode = 502;
      throw err;
    }
    const id = `req_${crypto.randomBytes(8).toString('hex')}`;
    const safeHeaders = {};
    for (const [k, v] of Object.entries(headers || {})) {
      const lower = k.toLowerCase();
      if (lower === 'host' || lower === 'connection' || lower === 'transfer-encoding' || lower === 'content-length') {
        continue;
      }
      safeHeaders[lower] = v;
    }

    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        entry.pendingHttp.delete(id);
        const err = new Error('电脑端响应超时');
        err.statusCode = 504;
        reject(err);
      }, HTTP_PROXY_TIMEOUT_MS);

      entry.pendingHttp.set(id, { resolve, reject, timer });
      this._sendJson(entry.ws, {
        type: 'http.req',
        id,
        method,
        path,
        headers: safeHeaders,
        bodyBase64: bodyBuffer && bodyBuffer.length > 0 ? bodyBuffer.toString('base64') : '',
      });
    });
  }

  async mintBridgeToken(hostId, deviceName = 'Android 手机') {
    const entry = this.tunnels.get(hostId);
    if (!entry || entry.ws.readyState !== WebSocket.OPEN) {
      const err = new Error('目标电脑当前离线，无法建立连接');
      err.statusCode = 502;
      throw err;
    }
    const id = `ctrl_${crypto.randomBytes(8).toString('hex')}`;
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        entry.pendingCtrl.delete(id);
        const err = new Error('电脑端授权超时');
        err.statusCode = 504;
        reject(err);
      }, CONTROL_TIMEOUT_MS);

      entry.pendingCtrl.set(id, { resolve, reject, timer });
      this._sendJson(entry.ws, {
        type: 'ctrl.mintToken',
        id,
        deviceName,
      });
    });
  }

  proxyClientWebSocket(hostId, clientWs, pathWithQuery, headers = {}) {
    const entry = this.tunnels.get(hostId);
    if (!entry || entry.ws.readyState !== WebSocket.OPEN) {
      try {
        clientWs.close(1013, 'Host offline');
      } catch {
        // ignore
      }
      return;
    }

    const connId = `ws_${crypto.randomBytes(8).toString('hex')}`;
    entry.clientSockets.set(connId, clientWs);

    const safeHeaders = {};
    if (headers.authorization) safeHeaders.authorization = headers.authorization;

    this._sendJson(entry.ws, {
      type: 'ws.open',
      connId,
      path: pathWithQuery,
      headers: safeHeaders,
    });

    clientWs.on('message', (data, isBinary) => {
      if (entry.ws.readyState !== WebSocket.OPEN) return;
      this._sendJson(entry.ws, {
        type: 'ws.msg',
        connId,
        isBinary: Boolean(isBinary),
        data: isBinary ? Buffer.from(data).toString('base64') : data.toString('utf8'),
      });
    });

    clientWs.on('close', (code, reason) => {
      entry.clientSockets.delete(connId);
      if (entry.ws.readyState === WebSocket.OPEN) {
        this._sendJson(entry.ws, {
          type: 'ws.close',
          connId,
          code: code || 1000,
          reason: reason ? reason.toString('utf8') : '',
        });
      }
    });

    clientWs.on('error', () => {
      entry.clientSockets.delete(connId);
    });
  }

  _cleanupTunnel(hostId, entry, reason) {
    this.tunnels.delete(hostId);
    for (const pending of entry.pendingHttp.values()) {
      clearTimeout(pending.timer);
      const err = new Error(reason);
      err.statusCode = 502;
      pending.reject(err);
    }
    entry.pendingHttp.clear();
    for (const pending of entry.pendingCtrl.values()) {
      clearTimeout(pending.timer);
      const err = new Error(reason);
      err.statusCode = 502;
      pending.reject(err);
    }
    entry.pendingCtrl.clear();
    for (const clientWs of entry.clientSockets.values()) {
      try {
        clientWs.close(1012, reason);
      } catch {
        // ignore
      }
    }
    entry.clientSockets.clear();
  }

  _sendJson(ws, payload) {
    if (ws.readyState === WebSocket.OPEN) {
      ws.send(JSON.stringify(payload));
    }
  }

  closeAll() {
    for (const [hostId, entry] of this.tunnels.entries()) {
      this._cleanupTunnel(hostId, entry, 'Relay shutting down');
      try {
        entry.ws.close(1001, 'Server shutdown');
      } catch {
        // ignore
      }
    }
  }
}
