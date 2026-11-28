import { WebSocketServer } from 'ws';

const MAX_EVENT_BUFFER = 500;

/**
 * Manages authenticated WebSocket connections, monotonic event buffering,
 * reconnect catch-up via lastEventId, and heartbeat ping/pong.
 */
export class WsHub {
  constructor(authManager) {
    this.authManager = authManager;
    this.wss = new WebSocketServer({ noServer: true });
    this.clients = new Set(); // { ws, deviceId, subscribedSessionId }
    this.nextEventId = 1;
    this.eventBuffer = [];
  }

  /**
   * Handles HTTP Upgrade requests for `/ws`.
   */
  handleUpgrade(req, socket, head) {
    let parsedUrl;
    try {
      parsedUrl = new URL(req.url, 'http://localhost');
    } catch {
      this._rejectUpgrade(socket, 400, 'Bad Request');
      return;
    }

    if (parsedUrl.pathname !== '/ws') {
      this._rejectUpgrade(socket, 404, 'Not Found');
      return;
    }

    const queryToken = parsedUrl.searchParams.get('token');
    const device =
      (queryToken && this.authManager.verifyToken(queryToken)) ||
      this.authManager.verifyAuthHeader(req.headers.authorization);

    if (!device) {
      this._rejectUpgrade(socket, 401, 'Unauthorized');
      return;
    }

    const lastEventIdParam = parsedUrl.searchParams.get('lastEventId');
    const lastEventId =
      lastEventIdParam !== null && /^\d+$/.test(lastEventIdParam)
        ? Number.parseInt(lastEventIdParam, 10)
        : null;

    this.wss.handleUpgrade(req, socket, head, (ws) => {
      this._onConnection(ws, device, lastEventId);
    });
  }

  _rejectUpgrade(socket, statusCode, reason) {
    try {
      socket.write(
        `HTTP/1.1 ${statusCode} ${reason}\r\n` +
          `Content-Type: application/json\r\n` +
          `Connection: close\r\n\r\n` +
          JSON.stringify({ error: { code: statusCode === 401 ? 'UNAUTHORIZED' : 'ERROR', message: reason } })
      );
    } finally {
      socket.destroy();
    }
  }

  _onConnection(ws, device, lastEventId) {
    const client = {
      ws,
      deviceId: device.deviceId,
      subscribedSessionId: null,
    };
    this.clients.add(client);

    // Replay missed events if lastEventId was supplied
    let replayCount = 0;
    let replayTruncated = false;
    if (lastEventId !== null) {
      const oldestBuffered = this.eventBuffer.length > 0 ? this.eventBuffer[0].eventId : this.nextEventId;
      if (this.eventBuffer.length > 0 && lastEventId < oldestBuffered - 1) {
        replayTruncated = true;
      }
      for (const evt of this.eventBuffer) {
        if (evt.eventId > lastEventId) {
          this._sendRaw(ws, evt);
          replayCount += 1;
        }
      }
    }

    // Send connection.ready envelope
    this._sendRaw(ws, {
      eventId: 0,
      type: 'connection.ready',
      timestamp: new Date().toISOString(),
      sessionId: null,
      payload: {
        latestEventId: this.nextEventId - 1,
        replayCount,
        replayTruncated,
      },
    });

    ws.on('message', (data) => {
      this._handleClientMessage(client, data);
    });

    ws.on('close', () => {
      this.clients.delete(client);
    });

    ws.on('error', () => {
      this.clients.delete(client);
    });
  }

  _handleClientMessage(client, data) {
    let msg;
    try {
      msg = JSON.parse(data.toString('utf8'));
    } catch {
      return;
    }
    if (!msg || typeof msg.type !== 'string') return;

    if (msg.type === 'ping') {
      this._sendRaw(client.ws, {
        eventId: 0,
        type: 'pong',
        timestamp: new Date().toISOString(),
        sessionId: null,
        payload: { ts: msg.ts ?? Date.now() },
      });
    } else if (msg.type === 'subscribe') {
      client.subscribedSessionId = typeof msg.sessionId === 'string' && msg.sessionId ? msg.sessionId : null;
    }
  }

  _sendRaw(ws, envelope) {
    if (ws.readyState === 1 /* OPEN */) {
      try {
        ws.send(JSON.stringify(envelope));
      } catch {
        // Ignore write errors on closing sockets
      }
    }
  }

  /**
   * Broadcasts an event to all authenticated clients and records it in the replay buffer.
   */
  broadcast(type, sessionId, payload) {
    const envelope = {
      eventId: this.nextEventId++,
      type,
      timestamp: new Date().toISOString(),
      sessionId: sessionId ?? null,
      payload: payload ?? {},
    };

    this.eventBuffer.push(envelope);
    if (this.eventBuffer.length > MAX_EVENT_BUFFER) {
      this.eventBuffer.shift();
    }

    const serialized = JSON.stringify(envelope);
    for (const client of this.clients) {
      if (
        client.subscribedSessionId &&
        envelope.sessionId &&
        client.subscribedSessionId !== envelope.sessionId
      ) {
        continue;
      }
      if (client.ws.readyState === 1) {
        try {
          client.ws.send(serialized);
        } catch {
          // Ignore send failures
        }
      }
    }

    return envelope;
  }

  /**
   * Disconnects all sockets owned by a revoked deviceId.
   */
  disconnectDevice(deviceId) {
    for (const client of Array.from(this.clients)) {
      if (client.deviceId === deviceId) {
        try {
          client.ws.close(4001, 'Token revoked');
        } catch {
          // ignore
        }
        this.clients.delete(client);
      }
    }
  }

  close() {
    for (const client of Array.from(this.clients)) {
      try {
        client.ws.close(1001, 'Server shutting down');
      } catch {
        // ignore
      }
    }
    this.clients.clear();
    this.wss.close();
  }
}
