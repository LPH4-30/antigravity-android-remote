import fs from 'node:fs';
import { getLanAddresses } from './config.js';
import { resolveDesktopMediaFile } from './desktopMonitor.js';
import { inferModelProvider } from './drivers/base.js';
import { formatModelDisplayName } from './metricsMonitor.js';
import { isValidSwarmId } from './swarmMonitor.js';
import { readReadableDocument, resolveRawFileDownload } from './fileReader.js';

const DEFAULT_MAX_BODY_BYTES = 2 * 1024 * 1024; // 2 MB
const UPLOAD_MAX_BODY_BYTES = 35 * 1024 * 1024; // 35 MB (base64 for up to 25 MB raw)

function getClientIp(req) {
  const cfIp = req.headers['cf-connecting-ip'];
  if (cfIp && typeof cfIp === 'string' && cfIp.trim()) {
    return cfIp.trim();
  }
  const xff = req.headers['x-forwarded-for'];
  if (xff && typeof xff === 'string' && xff.trim()) {
    return xff.split(',')[0].trim();
  }
  return req.socket?.remoteAddress || 'unknown';
}

function getPrimaryLanUrl(port) {
  const lanAddrs = getLanAddresses();
  const primaryHost = lanAddrs[0]?.address || '127.0.0.1';
  return `http://${primaryHost}:${port}`;
}

function getTunnelSnapshot(tunnelManager) {
  if (!tunnelManager || typeof tunnelManager.getStatus !== 'function') {
    return { enabled: false, mode: 'none', status: 'disabled', publicUrl: null, error: null };
  }
  return tunnelManager.getStatus();
}

function sendJson(res, statusCode, body) {
  const payload = JSON.stringify(body);
  res.writeHead(statusCode, {
    'Content-Type': 'application/json; charset=utf-8',
    'Content-Length': Buffer.byteLength(payload),
    'Cache-Control': 'no-store',
    'Access-Control-Allow-Origin': '*',
    'Access-Control-Allow-Headers': 'Authorization, Content-Type, X-Confirmed',
    'Access-Control-Allow-Methods': 'GET, POST, PUT, DELETE, OPTIONS',
  });
  res.end(payload);
}

function sendError(res, statusCode, code, message, requiresConfirmation = false) {
  sendJson(res, statusCode, {
    error: {
      code,
      message,
      requiresConfirmation,
    },
  });
}

function readJsonBody(req, maxBytes = DEFAULT_MAX_BODY_BYTES) {
  return new Promise((resolve, reject) => {
    let size = 0;
    let rejected = false;
    const chunks = [];
    req.on('data', (chunk) => {
      if (rejected) return;
      size += chunk.length;
      if (size > maxBytes) {
        rejected = true;
        reject(
          Object.assign(new Error('Request body too large'), {
            statusCode: 413,
            code: 'PAYLOAD_TOO_LARGE',
          })
        );
        req.resume();
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => {
      if (rejected) return;
      if (chunks.length === 0) {
        resolve({});
        return;
      }
      const raw = Buffer.concat(chunks).toString('utf8').trim();
      if (!raw) {
        resolve({});
        return;
      }
      try {
        resolve(JSON.parse(raw));
      } catch {
        reject(Object.assign(new Error('Invalid JSON request body'), { statusCode: 400, code: 'BAD_REQUEST' }));
      }
    });
    req.on('error', (err) => {
      if (!rejected) reject(err);
    });
  });
}

function isConfirmed(body, url, req) {
  if (body && body.confirmed === true) return true;
  if (url.searchParams.get('confirmed') === 'true') return true;
  if (String(req.headers['x-confirmed'] || '').toLowerCase() === 'true') return true;
  return false;
}

/**
 * Creates the HTTP request handler implementing docs/protocol.md.
 */
export function createHttpHandler({
  config,
  authManager,
  workspaceManager,
  desktopMonitor,
  uploadManager,
  sessionManager,
  metricsMonitor,
  quotaProvider,
  swarmMonitor,
  tunnelManager,
  relayClient,
  driver,
  wsHub,
  startedAt,
}) {
  return async function handleRequest(req, res) {
    if (req.method === 'OPTIONS') {
      res.writeHead(204, {
        'Access-Control-Allow-Origin': '*',
        'Access-Control-Allow-Headers': 'Authorization, Content-Type, X-Confirmed',
        'Access-Control-Allow-Methods': 'GET, POST, PUT, DELETE, OPTIONS',
      });
      res.end();
      return;
    }

    let url;
    try {
      url = new URL(req.url, `http://${req.headers.host || 'localhost'}`);
    } catch {
      sendError(res, 400, 'BAD_REQUEST', 'Malformed URL');
      return;
    }

    const pathname = url.pathname;
    const method = req.method || 'GET';

    try {
      // --- Public endpoints ---
      if (method === 'GET' && pathname === '/api/health') {
        const engineStatus = driver.getStatus();
        sendJson(res, 200, {
          ok: true,
          service: 'antigravity-bridge',
          version: config.version,
          protocolVersion: config.protocolVersion,
          uptimeSec: Math.floor((Date.now() - startedAt) / 1000),
          pairingRequired: true,
          engine: engineStatus,
        });
        return;
      }

      if (method === 'POST' && pathname === '/api/pair') {
        const body = await readJsonBody(req);
        const result = authManager.pair(body.code, body.deviceName, getClientIp(req));
        if (!result.ok) {
          sendError(res, result.status, result.code, result.message);
          return;
        }
        const engineStatus = driver.getStatus();
        const tunnelStatus = getTunnelSnapshot(tunnelManager);
        const relayPublicUrl = relayClient?.getPublicUrl?.() || null;
        sendJson(res, 200, {
          token: result.token,
          deviceId: result.deviceId,
          serverInfo: {
            name: config.hostname,
            hostname: config.hostname,
            version: config.version,
            protocolVersion: config.protocolVersion,
            port: config.port,
            lanUrl: getPrimaryLanUrl(config.port),
            remoteUrl: relayPublicUrl || tunnelStatus.publicUrl || null,
            engine: {
              driver: engineStatus.driver,
              ready: engineStatus.ready,
              supportsExecutionPolicy: Boolean(engineStatus.supportsExecutionPolicy),
            },
          },
        });
        return;
      }

      // --- Authentication guard for all other /api/* routes ---
      if (!pathname.startsWith('/api/')) {
        sendError(res, 404, 'NOT_FOUND', `Route not found: ${method} ${pathname}`);
        return;
      }

      // --- Desktop Uploaded Media (Bearer header OR ?token= query param) ---
      if (method === 'GET' && pathname.startsWith('/api/desktop/media/')) {
        const mediaDevice =
          authManager.verifyAuthHeader(req.headers.authorization) ||
          authManager.verifyToken(url.searchParams.get('token'));
        if (!mediaDevice) {
          sendError(res, 401, 'UNAUTHORIZED', 'Valid Bearer token required');
          return;
        }

        const mediaSegments = pathname.slice('/api/desktop/media/'.length).split('/');
        if (mediaSegments.length !== 2 || !mediaSegments[0] || !mediaSegments[1]) {
          sendError(res, 400, 'BAD_REQUEST', 'Invalid desktop media path');
          return;
        }

        let convId;
        let filename;
        try {
          convId = decodeURIComponent(mediaSegments[0]);
          filename = decodeURIComponent(mediaSegments[1]);
        } catch {
          sendError(res, 400, 'BAD_REQUEST', 'Invalid desktop media path');
          return;
        }

        const resolved = resolveDesktopMediaFile(config.brainDir, convId, filename);
        if (!resolved.ok) {
          sendError(res, resolved.status, resolved.code, resolved.message);
          return;
        }

        res.writeHead(200, {
          'Content-Type': resolved.mimeType,
          'Content-Length': resolved.size,
          'Cache-Control': 'private, max-age=3600',
          'X-Content-Type-Options': 'nosniff',
          'Access-Control-Allow-Origin': '*',
          'Access-Control-Allow-Headers': 'Authorization, Content-Type, X-Confirmed',
          'Access-Control-Allow-Methods': 'GET, POST, PUT, DELETE, OPTIONS',
        });

        const stream = fs.createReadStream(resolved.filePath);
        stream.on('error', () => {
          if (!res.headersSent) {
            sendError(res, 500, 'INTERNAL_ERROR', 'Failed to read media file');
          } else {
            res.destroy();
          }
        });
        stream.pipe(res);
        return;
      }

      // --- Phone-to-PC Uploaded Files (Bearer header OR ?token= query param) ---
      if (method === 'GET' && pathname.startsWith('/api/uploads/')) {
        const uploadDevice =
          authManager.verifyAuthHeader(req.headers.authorization) ||
          authManager.verifyToken(url.searchParams.get('token'));
        if (!uploadDevice) {
          sendError(res, 401, 'UNAUTHORIZED', 'Valid Bearer token required');
          return;
        }
        if (!uploadManager) {
          sendError(res, 404, 'NOT_FOUND', 'Uploads are not enabled');
          return;
        }

        const uploadSegments = pathname.slice('/api/uploads/'.length).split('/');
        if (uploadSegments.length !== 2 || !uploadSegments[0] || !uploadSegments[1]) {
          sendError(res, 400, 'BAD_REQUEST', 'Invalid upload file path');
          return;
        }

        let uploadId;
        let filename;
        try {
          uploadId = decodeURIComponent(uploadSegments[0]);
          filename = decodeURIComponent(uploadSegments[1]);
        } catch {
          sendError(res, 400, 'BAD_REQUEST', 'Invalid upload file path');
          return;
        }

        const resolved = uploadManager.resolveUploadFile(uploadId, filename);
        if (!resolved.ok) {
          sendError(res, resolved.status, resolved.code, resolved.message);
          return;
        }

        res.writeHead(200, {
          'Content-Type': resolved.mimeType,
          'Content-Length': resolved.size,
          'Cache-Control': 'private, max-age=3600',
          'X-Content-Type-Options': 'nosniff',
          'Access-Control-Allow-Origin': '*',
          'Access-Control-Allow-Headers': 'Authorization, Content-Type, X-Confirmed',
          'Access-Control-Allow-Methods': 'GET, POST, PUT, DELETE, OPTIONS',
        });

        const stream = fs.createReadStream(resolved.filePath);
        stream.on('error', () => {
          if (!res.headersSent) {
            sendError(res, 500, 'INTERNAL_ERROR', 'Failed to read uploaded file');
          } else {
            res.destroy();
          }
        });
        stream.pipe(res);
        return;
      }

      // --- Raw File Download for Mobile Document Reader (Bearer header OR ?token= query param) ---
      if (method === 'GET' && pathname === '/api/files/raw') {
        const fileDevice =
          authManager.verifyAuthHeader(req.headers.authorization) ||
          authManager.verifyToken(url.searchParams.get('token'));
        if (!fileDevice) {
          sendError(res, 401, 'UNAUTHORIZED', 'Valid Bearer token required');
          return;
        }
        const rawPath = url.searchParams.get('path') || '';
        const resolved = resolveRawFileDownload(rawPath, {
          workspaceRoots: workspaceManager.roots || [],
          brainDir: config.brainDir,
        });
        if (!resolved.ok) {
          sendError(res, resolved.status, resolved.code, resolved.message);
          return;
        }
        const baseHeaders = {
          'Content-Type': resolved.mimeType,
          'Content-Disposition': `inline; filename*=UTF-8''${encodeURIComponent(resolved.name)}`,
          'Accept-Ranges': 'bytes',
          'Cache-Control': 'private, max-age=300',
          'X-Content-Type-Options': 'nosniff',
          'Access-Control-Allow-Origin': '*',
        };
        const rangeHeader = req.headers.range;
        if (rangeHeader && typeof rangeHeader === 'string' && rangeHeader.startsWith('bytes=')) {
          const match = /^bytes=(\d*)-(\d*)$/.exec(rangeHeader.trim());
          if (match) {
            const start = match[1] ? Number(match[1]) : 0;
            const end = match[2] ? Math.min(Number(match[2]), resolved.size - 1) : resolved.size - 1;
            if (!Number.isNaN(start) && !Number.isNaN(end) && start <= end && start < resolved.size) {
              res.writeHead(206, {
                ...baseHeaders,
                'Content-Range': `bytes ${start}-${end}/${resolved.size}`,
                'Content-Length': end - start + 1,
              });
              const stream = fs.createReadStream(resolved.path, { start, end });
              stream.on('error', () => res.destroy());
              stream.pipe(res);
              return;
            }
          }
        }
        res.writeHead(200, {
          ...baseHeaders,
          'Content-Length': resolved.size,
        });
        const stream = fs.createReadStream(resolved.path);
        stream.on('error', () => {
          if (!res.headersSent) {
            sendError(res, 500, 'INTERNAL_ERROR', 'Failed to read file');
          } else {
            res.destroy();
          }
        });
        stream.pipe(res);
        return;
      }

      const device = authManager.verifyAuthHeader(req.headers.authorization);
      if (!device) {
        sendError(res, 401, 'UNAUTHORIZED', 'Valid Bearer token required');
        return;
      }

      // --- Phone-to-PC File Upload (35 MB JSON body limit for up to 25 MB raw) ---
      if (method === 'POST' && pathname === '/api/uploads') {
        if (!uploadManager) {
          sendError(res, 500, 'INTERNAL_ERROR', 'Upload manager not configured');
          return;
        }
        const body = await readJsonBody(req, UPLOAD_MAX_BODY_BYTES);
        const result = uploadManager.saveUpload(body);
        if (!result.ok) {
          sendError(res, result.status, result.code, result.message);
          return;
        }
        sendJson(res, 201, { attachment: result.attachment });
        return;
      }

      // --- Server & Tunnel Info ---
      if (method === 'GET' && pathname === '/api/server/info') {
        const tunnelStatus = getTunnelSnapshot(tunnelManager);
        const relayStatus = relayClient?.getStatus?.() || { enabled: false, status: 'disabled', publicUrl: null };
        const resolvedRemote = relayStatus.publicUrl || tunnelStatus.publicUrl || null;
        sendJson(res, 200, {
          lanUrl: getPrimaryLanUrl(config.port),
          remoteUrl: resolvedRemote,
          tunnel: {
            enabled: relayStatus.enabled || tunnelStatus.enabled,
            mode: relayStatus.enabled ? 'self-hosted-relay' : tunnelStatus.mode,
            status: relayStatus.enabled ? relayStatus.status : tunnelStatus.status,
            publicUrl: resolvedRemote,
          },
        });
        return;
      }

      // --- Auth revoke (High-Risk) ---
      if (method === 'POST' && pathname === '/api/auth/revoke') {
        const body = await readJsonBody(req);
        if (body.confirmed !== true) {
          sendError(res, 409, 'CONFIRMATION_REQUIRED', 'Revoking a device token requires confirmed: true', true);
          return;
        }
        const targetId = body.deviceId || device.deviceId;
        const revoked = authManager.revokeDevice(targetId);
        if (!revoked) {
          sendError(res, 404, 'NOT_FOUND', 'Device token not found');
          return;
        }
        wsHub.disconnectDevice(targetId);
        sendJson(res, 200, { ok: true, revokedDeviceId: targetId });
        return;
      }

      if (method === 'GET' && pathname === '/api/files/read') {
        const rawPath = url.searchParams.get('path') || '';
        const result = readReadableDocument(rawPath, {
          workspaceRoots: workspaceManager.roots || [],
          brainDir: config.brainDir,
        });
        if (!result.ok) {
          sendError(res, result.status, result.code, result.message);
          return;
        }
        sendJson(res, 200, { document: result.document });
        return;
      }

      // --- Workspaces & Models ---
      if (method === 'GET' && pathname === '/api/workspaces') {
        if (desktopMonitor && typeof desktopMonitor.refreshDesktopMetadata === 'function') {
          await desktopMonitor.refreshDesktopMetadata();
        }
        const workspaces = await workspaceManager.listWorkspaces();
        const parentRoots =
          typeof workspaceManager.getAllowedParentRoots === 'function'
            ? workspaceManager.getAllowedParentRoots()
            : [];
        sendJson(res, 200, { workspaces, parentRoots });
        return;
      }

      if (method === 'POST' && pathname === '/api/workspaces') {
        const body = await readJsonBody(req);
        const result = await workspaceManager.createWorkspaceFolder({
          parentPath: body?.parentPath,
          name: body?.name,
        });
        if (!result.ok) {
          sendError(res, result.status, result.code, result.message);
          return;
        }
        sendJson(res, 201, result.data);
        return;
      }

      if (method === 'GET' && pathname === '/api/workspaces/changes') {
        const wsPath = url.searchParams.get('path') || workspaceManager.getDefaultWorkspace();
        const result = await workspaceManager.getChanges(wsPath);
        if (!result.ok) {
          sendError(res, result.status, result.code, result.message);
          return;
        }
        sendJson(res, 200, result.data);
        return;
      }

      if (method === 'GET' && pathname === '/api/workspaces/diff') {
        const wsPath = url.searchParams.get('path') || workspaceManager.getDefaultWorkspace();
        const file = url.searchParams.get('file');
        if (!file) {
          sendError(res, 400, 'BAD_REQUEST', 'Query parameter "file" is required');
          return;
        }
        const result = await workspaceManager.getDiff(wsPath, file);
        if (!result.ok) {
          sendError(res, result.status, result.code, result.message);
          return;
        }
        sendJson(res, 200, result.data);
        return;
      }

      if (method === 'GET' && pathname === '/api/models') {
        const base = driver.getModels();
        const models = Array.isArray(base.models) ? base.models.map((m) => ({ ...m })) : [];
        const seenIds = new Set(models.map((m) => String(m.id || '').toLowerCase()));

        if (metricsMonitor && typeof metricsMonitor.getDiscoveredModels === 'function') {
          for (const discovered of metricsMonitor.getDiscoveredModels()) {
            const rawId = String(discovered.id || '').trim();
            if (!rawId) continue;
            const lowerId = rawId.toLowerCase();
            const canonicalId = lowerId.replace(/-tiered(?=-|$)/g, '');
            if (seenIds.has(lowerId) || seenIds.has(canonicalId)) {
              continue;
            }
            seenIds.add(lowerId);
            seenIds.add(canonicalId);
            const displayName = formatModelDisplayName(rawId);
            models.push({
              id: rawId,
              name: displayName,
              label: displayName,
              provider: inferModelProvider(rawId),
              description: '本地对话记录自动发现',
              capabilities: ['streaming', 'thinking', 'tools'],
            });
          }
        }

        sendJson(res, 200, {
          ...base,
          models,
        });
        return;
      }

      // --- Swarm Boards (Read-Only) ---
      if (method === 'GET' && pathname === '/api/swarms') {
        const swarms = swarmMonitor ? swarmMonitor.listSwarms() : [];
        sendJson(res, 200, { swarms });
        return;
      }

      if (method === 'GET' && pathname.startsWith('/api/swarms/')) {
        let rawId;
        try {
          rawId = decodeURIComponent(pathname.slice('/api/swarms/'.length));
        } catch {
          sendError(res, 400, 'BAD_REQUEST', 'Invalid swarm id');
          return;
        }
        if (!isValidSwarmId(rawId)) {
          sendError(res, 400, 'BAD_REQUEST', 'Invalid swarm id');
          return;
        }
        const limitParam = url.searchParams.get('limit');
        const swarm = swarmMonitor
          ? swarmMonitor.getSwarm(rawId, limitParam ? { limit: limitParam } : {})
          : null;
        if (!swarm) {
          sendError(res, 404, 'NOT_FOUND', 'Swarm not found');
          return;
        }
        sendJson(res, 200, { swarm });
        return;
      }

      // --- Tasks & Usage Metrics ---
      if (method === 'GET' && pathname === '/api/tasks') {
        if (desktopMonitor && typeof desktopMonitor.refreshDesktopMetadata === 'function') {
          await desktopMonitor.refreshDesktopMetadata();
        }
        sendJson(res, 200, { tasks: sessionManager.listTasks() });
        return;
      }

      if (method === 'GET' && pathname === '/api/metrics/usage') {
        const bridgeStats = sessionManager.getBridgeSessionStats();
        const metrics = metricsMonitor.getUsageMetrics({
          activeBridgeSessions: bridgeStats.activeCount,
          totalBridgeSessions: bridgeStats.totalCount,
        });
        const forceRefresh =
          url.searchParams.get('refresh') === '1' ||
          url.searchParams.get('refresh') === 'true';
        const externalQuota =
          quotaProvider && typeof quotaProvider.getSnapshot === 'function'
            ? await quotaProvider.getSnapshot({ forceRefresh })
            : {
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
        sendJson(res, 200, { ...metrics, externalQuota });
        return;
      }

      if (method === 'PUT' && pathname === '/api/metrics/budget') {
        const body = await readJsonBody(req);
        const result = metricsMonitor.setBudgets(body);
        if (!result.ok) {
          sendError(res, result.status, result.code, result.message);
          return;
        }
        sendJson(res, 200, result.data);
        return;
      }

      // --- Sessions ---
      if (method === 'GET' && pathname === '/api/sessions') {
        if (desktopMonitor && typeof desktopMonitor.refreshDesktopMetadata === 'function') {
          await desktopMonitor.refreshDesktopMetadata();
        }
        const source = url.searchParams.get('source') || 'all';
        const limit = url.searchParams.get('limit') || '50';
        const sessions = sessionManager.listSessions({ source, limit });
        sendJson(res, 200, { sessions });
        return;
      }

      if (method === 'POST' && pathname === '/api/sessions') {
        const body = await readJsonBody(req);
        const result = sessionManager.createSession(body);
        if (!result.ok) {
          sendError(res, result.status, result.code, result.message);
          return;
        }
        sendJson(res, 201, { session: result.session });
        return;
      }

      // --- Delete Desktop Session (High-Risk: requires confirmed: true) ---
      const desktopDeleteMatch = /^\/api\/desktop\/sessions\/([^/]+)$/.exec(pathname);
      if (desktopDeleteMatch && method === 'DELETE') {
        const desktopSessionId = decodeURIComponent(desktopDeleteMatch[1]);
        const body = await readJsonBody(req);
        const confirmed = isConfirmed(body, url, req);
        if (!confirmed) {
          sendError(res, 409, 'CONFIRMATION_REQUIRED', 'Deleting a desktop conversation requires confirmed: true', true);
          return;
        }
        const result = await desktopMonitor.deleteSession(desktopSessionId);
        if (!result.ok) {
          sendError(res, result.status, result.code, result.message);
          return;
        }
        wsHub.broadcast('session.deleted', desktopSessionId, { sessionId: desktopSessionId });
        sendJson(res, 200, result.data);
        return;
      }

      // Dynamic session approval sub-route: POST /api/sessions/:id/approvals/:approvalId
      const approvalMatch = /^\/api\/sessions\/([^/]+)\/approvals\/([^/]+)$/.exec(pathname);
      if (approvalMatch && method === 'POST') {
        const sessionId = decodeURIComponent(approvalMatch[1]);
        const approvalId = decodeURIComponent(approvalMatch[2]);
        const body = await readJsonBody(req);
        const result = sessionManager.resolveApproval(sessionId, approvalId, body);
        if (!result.ok) {
          sendError(res, result.status, result.code, result.message);
          return;
        }
        sendJson(res, 200, result.data);
        return;
      }

      // Dynamic session sub-routes
      const sessionMatch = /^\/api\/sessions\/([^/]+)(?:\/(messages|cancel|pause|resume|terminal|takeover|policy))?$/.exec(pathname);
      if (sessionMatch) {
        const sessionId = decodeURIComponent(sessionMatch[1]);
        const sub = sessionMatch[2] || null;

        if (!sub && method === 'GET') {
          if (
            sessionId.startsWith('desktop_') &&
            desktopMonitor &&
            typeof desktopMonitor.refreshDesktopMetadata === 'function'
          ) {
            await desktopMonitor.refreshDesktopMetadata();
          }
          const session = sessionManager.getSession(sessionId);
          if (!session) {
            sendError(res, 404, 'NOT_FOUND', 'Session not found');
            return;
          }
          sendJson(res, 200, { session });
          return;
        }

        if (!sub && method === 'DELETE') {
          const body = await readJsonBody(req);
          const confirmed = isConfirmed(body, url, req);
          const result = sessionManager.deleteSession(sessionId, { confirmed });
          if (!result.ok) {
            sendError(res, result.status, result.code, result.message, Boolean(result.requiresConfirmation));
            return;
          }
          sendJson(res, 200, result.data);
          return;
        }

        if (sub === 'messages' && method === 'POST') {
          const body = await readJsonBody(req);
          const result = sessionManager.sendMessage(sessionId, body);
          if (!result.ok) {
            sendError(res, result.status, result.code, result.message);
            return;
          }
          sendJson(res, 202, result.data);
          return;
        }

        if (sub === 'cancel' && method === 'POST') {
          const body = await readJsonBody(req);
          const confirmed = isConfirmed(body, url, req);
          const result = sessionManager.cancelSession(sessionId, { confirmed });
          if (!result.ok) {
            sendError(res, result.status, result.code, result.message, Boolean(result.requiresConfirmation));
            return;
          }
          sendJson(res, 200, result.data);
          return;
        }

        if (sub === 'pause' && method === 'POST') {
          const result = sessionManager.pauseSession(sessionId);
          if (!result.ok) {
            sendError(res, result.status, result.code, result.message);
            return;
          }
          sendJson(res, 200, result.data);
          return;
        }

        if (sub === 'resume' && method === 'POST') {
          const result = sessionManager.resumeSession(sessionId);
          if (!result.ok) {
            sendError(res, result.status, result.code, result.message);
            return;
          }
          sendJson(res, 200, result.data);
          return;
        }

        if (sub === 'takeover' && method === 'POST') {
          if (desktopMonitor && typeof desktopMonitor.refreshDesktopMetadata === 'function') {
            await desktopMonitor.refreshDesktopMetadata();
          }
          const body = await readJsonBody(req);
          const result = sessionManager.takeoverSession(sessionId, body);
          if (!result.ok) {
            sendError(res, result.status, result.code, result.message);
            return;
          }
          sendJson(res, 201, result.data);
          return;
        }

        if (sub === 'policy' && method === 'PUT') {
          const body = await readJsonBody(req);
          const result = sessionManager.setExecutionPolicy(sessionId, body);
          if (!result.ok) {
            sendError(res, result.status, result.code, result.message);
            return;
          }
          sendJson(res, 200, result.data);
          return;
        }

        if (sub === 'terminal' && method === 'GET') {
          const limit = url.searchParams.get('limit') || '100';
          const entries = sessionManager.getTerminalEntries(sessionId, limit);
          if (entries === null) {
            sendError(res, 404, 'NOT_FOUND', 'Session not found');
            return;
          }
          sendJson(res, 200, { sessionId, entries });
          return;
        }
      }

      sendError(res, 404, 'NOT_FOUND', `Route not found: ${method} ${pathname}`);
    } catch (err) {
      if (err && err.statusCode) {
        sendError(res, err.statusCode, err.code || 'BAD_REQUEST', err.message);
        return;
      }
      sendError(res, 500, 'INTERNAL_ERROR', err?.message || 'Internal server error');
    }
  };
}
