import http from 'node:http';
import crypto from 'node:crypto';
import { URL } from 'node:url';
import { WebSocketServer } from 'ws';
import { RelayStore } from './store.js';
import { HostTunnelHub } from './tunnelHub.js';

const MAX_BODY_BYTES = 30 * 1024 * 1024; // 30 MB for image/file uploads

function sendJson(res, statusCode, payload) {
  const body = JSON.stringify(payload);
  res.writeHead(statusCode, {
    'Content-Type': 'application/json; charset=utf-8',
    'Content-Length': Buffer.byteLength(body),
    'Cache-Control': 'no-store',
  });
  res.end(body);
}

function sendHtml(res, statusCode, html) {
  res.writeHead(statusCode, {
    'Content-Type': 'text/html; charset=utf-8',
    'Content-Length': Buffer.byteLength(html),
    'Cache-Control': 'no-store',
  });
  res.end(html);
}

function escapeHtml(str) {
  return String(str || '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

function readRawBody(req, maxBytes = MAX_BODY_BYTES) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let total = 0;
    req.on('data', (chunk) => {
      total += chunk.length;
      if (total > maxBytes) {
        const err = new Error('Payload too large');
        err.statusCode = 413;
        reject(err);
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => resolve(Buffer.concat(chunks)));
    req.on('error', reject);
  });
}

async function readJsonBody(req) {
  const buf = await readRawBody(req, 1024 * 1024);
  if (!buf.length) return {};
  try {
    return JSON.parse(buf.toString('utf8'));
  } catch {
    const err = new Error('Invalid JSON payload');
    err.statusCode = 400;
    throw err;
  }
}

function extractBearerToken(req, urlObj) {
  const auth = req.headers.authorization || '';
  if (auth.startsWith('Bearer ')) {
    return auth.slice(7).trim();
  }
  const queryToken = urlObj?.searchParams?.get('token');
  return queryToken ? queryToken.trim() : null;
}

/**
 * Creates a self-hosted Antigravity Remote Relay server.
 */
export function createRelayServer(options = {}) {
  const port = Number(options.port ?? process.env.PORT ?? 39472);
  const host = options.host ?? process.env.HOST ?? '0.0.0.0';
  const publicUrl = String(options.publicUrl ?? process.env.RELAY_PUBLIC_URL ?? 'https://remoteagy.myzixi.xyz').replace(/\/+$/, '');
  const dataDir = options.dataDir ?? process.env.RELAY_DATA_DIR ?? './.data';
  const allowSignup = String(options.allowSignup ?? process.env.RELAY_ALLOW_SIGNUP ?? 'false').toLowerCase() === 'true';
  const inviteCode = String(options.inviteCode ?? process.env.RELAY_INVITE_CODE ?? '').trim();
  const allowedEmails = String(options.allowedEmails ?? process.env.RELAY_ALLOWED_EMAILS ?? '')
    .split(',')
    .map((s) => s.trim().toLowerCase())
    .filter(Boolean);

  const googleClientId = String(options.googleClientId ?? process.env.GOOGLE_CLIENT_ID ?? '').trim();
  const googleClientSecret = String(options.googleClientSecret ?? process.env.GOOGLE_CLIENT_SECRET ?? '').trim();
  const googleEnabled = Boolean(googleClientId && googleClientSecret);
  const fetchImpl = options.fetchImpl || globalThis.fetch;

  const store = new RelayStore(dataDir);
  const tunnelHub = new HostTunnelHub(store);
  const oauthStates = new Map(); // state -> { createdAt, client }

  const wss = new WebSocketServer({ noServer: true, maxPayload: MAX_BODY_BYTES });

  function isEmailAllowed(email) {
    if (allowedEmails.length === 0) return true;
    return allowedEmails.includes(String(email || '').trim().toLowerCase());
  }

  function formatHostPublic(record) {
    return {
      id: record.id,
      name: record.name,
      online: tunnelHub.isOnline(record.id),
      lanUrl: record.lanUrl || null,
      relayBaseUrl: `${publicUrl}/h/${record.id}`,
      platform: record.platform || null,
      engine: record.engine || null,
      createdAt: record.createdAt,
      lastSeenAt: record.lastSeenAt,
    };
  }

  function requireUser(req, urlObj) {
    const token = extractBearerToken(req, urlObj);
    const verified = store.verifySessionToken(token);
    if (!verified) return null;
    return { ...verified, token };
  }

  function renderOAuthCallbackPage({ ok, token, email, displayName, error }) {
    if (!ok) {
      return `<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Google 登录失败</title>
<style>body{font-family:system-ui,sans-serif;background:#faf8f3;color:#1b1b1b;display:flex;align-items:center;justify-content:center;min-height:100vh;margin:0;padding:24px;}
.card{max-width:420px;width:100%;background:#fff;border:2px solid #1b1b1b;border-radius:20px;padding:24px;box-shadow:0 4px 0 #1b1b1b;text-align:center;}
h2{margin:0 0 12px;color:#e05252;}p{color:#555;line-height:1.5;}</style></head>
<body><div class="card"><h2>登录未完成</h2><p>${escapeHtml(error || 'Google 登录校验失败，请返回 App 重试。')}</p></div></body></html>`;
    }

    const deepLink =
      `antigravity-remote://oauth?relay=${encodeURIComponent(publicUrl)}` +
      `&token=${encodeURIComponent(token)}` +
      `&email=${encodeURIComponent(email || '')}` +
      `&name=${encodeURIComponent(displayName || '')}`;

    return `<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>登录成功 - Antigravity 遥控端</title>
<style>body{font-family:system-ui,sans-serif;background:#faf8f3;color:#1b1b1b;display:flex;align-items:center;justify-content:center;min-height:100vh;margin:0;padding:24px;}
.card{max-width:420px;width:100%;background:#fff;border:2px solid #1b1b1b;border-radius:20px;padding:24px;box-shadow:0 4px 0 #1b1b1b;text-align:center;}
h2{margin:0 0 8px;}p{color:#555;margin:8px 0 20px;line-height:1.5;}
a.btn{display:inline-block;background:#f46036;color:#fff;text-decoration:none;font-weight:700;padding:12px 24px;border-radius:999px;border:2px solid #1b1b1b;box-shadow:0 3px 0 #1b1b1b;}</style></head>
<body><div class="card"><h2>Google 登录成功</h2><p>已登录账号：${escapeHtml(email || displayName)}<br>正在自动返回 Antigravity 遥控端…</p>
<a class="btn" href="${escapeHtml(deepLink)}">打开 Antigravity 遥控端</a></div>
<script>setTimeout(function(){window.location.href=${JSON.stringify(deepLink)};},150);</script></body></html>`;
  }

  const httpServer = http.createServer(async (req, res) => {
    try {
      const urlObj = new URL(req.url || '/', `http://${req.headers.host || 'localhost'}`);
      const pathname = urlObj.pathname;
      const method = (req.method || 'GET').toUpperCase();

      // Basic CORS for web/mobile calls
      res.setHeader('Access-Control-Allow-Origin', '*');
      res.setHeader('Access-Control-Allow-Headers', 'Authorization, Content-Type');
      res.setHeader('Access-Control-Allow-Methods', 'GET, POST, PUT, DELETE, OPTIONS');
      if (method === 'OPTIONS') {
        res.writeHead(204);
        res.end();
        return;
      }

      // 0. Public Homepage, Privacy Policy & Terms of Service (for Google OAuth Branding)
      if (method === 'GET' && pathname === '/') {
        return sendHtml(
          res,
          200,
          `<!doctype html><html lang="zh-CN"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Antigravity Remote</title><style>body{font-family:system-ui,sans-serif;background:#faf8f3;color:#1b1b1b;max-width:680px;margin:48px auto;padding:0 20px;line-height:1.7}a{color:#f46036}</style></head><body><h1>Antigravity Remote Relay</h1><p>Open-source remote companion relay for Antigravity Android Remote.</p><p><a href="/privacy">Privacy Policy (隐私政策)</a> · <a href="/terms">Terms of Service (服务条款)</a></p></body></html>`
        );
      }
      if (method === 'GET' && pathname === '/privacy') {
        return sendHtml(
          res,
          200,
          `<!doctype html><html lang="zh-CN"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Privacy Policy - Antigravity Remote</title><style>body{font-family:system-ui,sans-serif;background:#faf8f3;color:#1b1b1b;max-width:680px;margin:48px auto;padding:0 20px;line-height:1.7}</style></head><body><h1>Privacy Policy / 隐私政策</h1><p>Antigravity Remote uses Google Sign-In solely to authenticate your account (email address and basic display name) and associate your bound desktop hosts with your mobile device.</p><p>We do not sell, share, or log the contents of your conversations. All conversation data stays on your own desktop computer and is only forwarded in real time while your mobile app is connected. You may delete your hosts or revoke access at any time.</p><p>Contact: lph20090430@gmail.com</p></body></html>`
        );
      }
      if (method === 'GET' && pathname === '/terms') {
        return sendHtml(
          res,
          200,
          `<!doctype html><html lang="zh-CN"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Terms of Service - Antigravity Remote</title><style>body{font-family:system-ui,sans-serif;background:#faf8f3;color:#1b1b1b;max-width:680px;margin:48px auto;padding:0 20px;line-height:1.7}</style></head><body><h1>Terms of Service / 服务条款</h1><p>Antigravity Remote is provided as-is for personal remote control of your own desktop development environment. Users are responsible for securing their own desktop devices and complying with applicable laws.</p><p>Contact: lph20090430@gmail.com</p></body></html>`
        );
      }

      // 1. Health & capabilities discovery
      if (method === 'GET' && (pathname === '/health' || pathname === '/api/relay/info')) {
        return sendJson(res, 200, {
          ok: true,
          service: 'antigravity-relay',
          version: '1.0.0',
          publicUrl,
          googleEnabled,
          allowSignup: allowSignup || store.userCount() === 0,
          inviteRequired: !allowSignup && store.userCount() > 0 && Boolean(inviteCode),
          onlineHosts: tunnelHub.onlineCount(),
        });
      }

      // 2. Email registration (first user always allowed as owner; later users require allowSignup or inviteCode)
      if (method === 'POST' && pathname === '/api/auth/register') {
        const body = await readJsonBody(req);
        const isFirstUser = store.userCount() === 0;
        if (!isFirstUser && !allowSignup) {
          if (!inviteCode || String(body.inviteCode || '').trim() !== inviteCode) {
            return sendJson(res, 403, { error: '当前服务器已关闭公开注册，仅限管理员账号登录' });
          }
        }
        if (!isEmailAllowed(body.email)) {
          return sendJson(res, 403, { error: '该邮箱不在允许登录的白名单内' });
        }
        try {
          const user = store.createEmailUser({
            email: body.email,
            password: body.password,
            displayName: body.displayName,
          });
          const { token } = store.createSession(user.id, body.deviceName || 'Android');
          return sendJson(res, 200, { token, user });
        } catch (err) {
          return sendJson(res, 400, { error: err.message });
        }
      }

      // 3. Email login
      if (method === 'POST' && pathname === '/api/auth/login') {
        const body = await readJsonBody(req);
        const user = store.authenticateEmail(body.email, body.password);
        if (!user) {
          return sendJson(res, 401, { error: '邮箱或密码错误' });
        }
        const { token } = store.createSession(user.id, body.deviceName || 'Android');
        return sendJson(res, 200, { token, user });
      }

      // 4. Current account info & logout
      if (method === 'GET' && pathname === '/api/auth/me') {
        const auth = requireUser(req, urlObj);
        if (!auth) return sendJson(res, 401, { error: '未登录或登录已失效' });
        return sendJson(res, 200, { user: auth.user });
      }

      if (method === 'POST' && pathname === '/api/auth/logout') {
        const token = extractBearerToken(req, urlObj);
        store.revokeSessionToken(token);
        return sendJson(res, 200, { ok: true });
      }

      // 5. Google OAuth 2.0 start
      if (method === 'GET' && pathname === '/auth/google') {
        if (!googleEnabled) {
          return sendHtml(
            res,
            503,
            renderOAuthCallbackPage({
              ok: false,
              error: '服务器尚未配置 Google 登录密钥（GOOGLE_CLIENT_ID / GOOGLE_CLIENT_SECRET），请先在服务器 .env 中填写后重启。',
            })
          );
        }
        const state = crypto.randomBytes(20).toString('hex');
        oauthStates.set(state, { createdAt: Date.now(), client: urlObj.searchParams.get('client') || 'android' });
        // Prune expired states (> 10 minutes)
        const cutoff = Date.now() - 10 * 60 * 1000;
        for (const [k, v] of oauthStates.entries()) {
          if (v.createdAt < cutoff) oauthStates.delete(k);
        }

        const redirectUri = `${publicUrl}/auth/google/callback`;
        const params = new URLSearchParams({
          client_id: googleClientId,
          redirect_uri: redirectUri,
          response_type: 'code',
          scope: 'openid email profile',
          state,
          prompt: 'select_account',
        });
        res.writeHead(302, { Location: `https://accounts.google.com/o/oauth2/v2/auth?${params.toString()}` });
        res.end();
        return;
      }

      // 6. Google OAuth 2.0 callback
      if (method === 'GET' && pathname === '/auth/google/callback') {
        if (!googleEnabled) {
          return sendHtml(res, 503, renderOAuthCallbackPage({ ok: false, error: 'Google 登录未启用' }));
        }
        const errorParam = urlObj.searchParams.get('error');
        if (errorParam) {
          return sendHtml(res, 400, renderOAuthCallbackPage({ ok: false, error: `Google 授权已取消（${errorParam}）` }));
        }
        const code = urlObj.searchParams.get('code');
        const state = urlObj.searchParams.get('state');
        if (!code || !state || !oauthStates.has(state)) {
          return sendHtml(res, 400, renderOAuthCallbackPage({ ok: false, error: '登录状态已过期，请返回 App 重新点击 Google 登录' }));
        }
        oauthStates.delete(state);

        const redirectUri = `${publicUrl}/auth/google/callback`;
        const tokenResp = await fetchImpl('https://oauth2.googleapis.com/token', {
          method: 'POST',
          headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
          body: new URLSearchParams({
            code,
            client_id: googleClientId,
            client_secret: googleClientSecret,
            redirect_uri: redirectUri,
            grant_type: 'authorization_code',
          }),
        });
        if (!tokenResp.ok) {
          return sendHtml(res, 502, renderOAuthCallbackPage({ ok: false, error: '向 Google 交换登录令牌失败，请检查服务器回调地址配置' }));
        }
        const tokenJson = await tokenResp.json();
        const userResp = await fetchImpl('https://www.googleapis.com/oauth2/v2/userinfo', {
          headers: { Authorization: `Bearer ${tokenJson.access_token}` },
        });
        if (!userResp.ok) {
          return sendHtml(res, 502, renderOAuthCallbackPage({ ok: false, error: '获取 Google 账号信息失败' }));
        }
        const profile = await userResp.json();
        if (!isEmailAllowed(profile.email)) {
          return sendHtml(res, 403, renderOAuthCallbackPage({ ok: false, error: `账号 ${profile.email || ''} 未在服务器允许列表中` }));
        }

        const isFirstUser = store.userCount() === 0;
        const existingUser = store.findUserByGoogleId(profile.id) || store.findUserByEmail(profile.email);
        if (!existingUser && !isFirstUser && !allowSignup && allowedEmails.length === 0) {
          return sendHtml(
            res,
            403,
            renderOAuthCallbackPage({
              ok: false,
              error: '服务器已锁定为仅管理员本人使用，如需允许此 Google 账号请将其邮箱加入 RELAY_ALLOWED_EMAILS。',
            })
          );
        }

        const user = store.upsertGoogleUser({
          googleSub: profile.id,
          email: profile.email,
          displayName: profile.name || profile.email,
          avatarUrl: profile.picture || null,
        });
        const { token } = store.createSession(user.id, 'Android (Google)');
        return sendHtml(
          res,
          200,
          renderOAuthCallbackPage({
            ok: true,
            token,
            email: user.email,
            displayName: user.displayName,
          })
        );
      }

      // 7. Authenticated Host management APIs
      if (method === 'GET' && pathname === '/api/hosts') {
        const auth = requireUser(req, urlObj);
        if (!auth) return sendJson(res, 401, { error: '请先登录中转服务器账号' });
        const hosts = store.listUserHosts(auth.user.id).map(formatHostPublic);
        return sendJson(res, 200, { hosts });
      }

      if (method === 'POST' && pathname === '/api/hosts') {
        const auth = requireUser(req, urlObj);
        if (!auth) return sendJson(res, 401, { error: '请先登录中转服务器账号' });
        const body = await readJsonBody(req);
        const { host: hostRec, hostToken } = store.createHost(auth.user.id, body.name || '我的电脑');
        return sendJson(res, 200, {
          host: formatHostPublic(hostRec),
          hostToken,
          connectCommand: `node src/index.js --relay ${publicUrl} --host-token ${hostToken}`,
        });
      }

      // One-tap connect from logged-in mobile user -> mints a real local Bridge token over the PC's reverse tunnel
      const connectMatch = pathname.match(/^\/api\/hosts\/([^/]+)\/connect$/);
      if (method === 'POST' && connectMatch) {
        const auth = requireUser(req, urlObj);
        if (!auth) return sendJson(res, 401, { error: '请先登录中转服务器账号' });
        const hostId = decodeURIComponent(connectMatch[1]);
        const hostRec = store.getHostById(hostId);
        if (!hostRec || hostRec.userId !== auth.user.id) {
          return sendJson(res, 404, { error: '未找到该主机' });
        }
        const body = await readJsonBody(req);
        const result = await tunnelHub.mintBridgeToken(hostId, body.deviceName || 'Android 手机');
        return sendJson(res, 200, {
          host: formatHostPublic(hostRec),
          token: result.token,
          lanUrl: result.lanUrl || hostRec.lanUrl || null,
          remoteBaseUrl: `${publicUrl}/h/${hostId}`,
          serverInfo: result.serverInfo || null,
        });
      }

      const deleteHostMatch = pathname.match(/^\/api\/hosts\/([^/]+)$/);
      if (method === 'DELETE' && deleteHostMatch) {
        const auth = requireUser(req, urlObj);
        if (!auth) return sendJson(res, 401, { error: '请先登录中转服务器账号' });
        const hostId = decodeURIComponent(deleteHostMatch[1]);
        const deleted = store.deleteHost(auth.user.id, hostId);
        if (!deleted) return sendJson(res, 404, { error: '未找到该主机' });
        return sendJson(res, 200, { ok: true });
      }

      // 8. Transparent HTTP proxy to a specific bound PC Bridge: /h/:hostId/<rest>
      const proxyMatch = pathname.match(/^\/h\/([^/]+)(\/.*)?$/);
      if (proxyMatch) {
        const hostId = decodeURIComponent(proxyMatch[1]);
        const restPath = (proxyMatch[2] || '/') + (urlObj.search || '');
        const bodyBuffer = method === 'GET' || method === 'HEAD' ? Buffer.alloc(0) : await readRawBody(req);
        const proxied = await tunnelHub.proxyHttp(hostId, {
          method,
          path: restPath,
          headers: req.headers,
          bodyBuffer,
        });
        const outBuf = proxied.bodyBase64 ? Buffer.from(proxied.bodyBase64, 'base64') : Buffer.alloc(0);
        const outHeaders = { ...(proxied.headers || {}) };
        delete outHeaders['transfer-encoding'];
        outHeaders['content-length'] = String(outBuf.length);
        res.writeHead(proxied.status || 200, outHeaders);
        res.end(outBuf);
        return;
      }

      return sendJson(res, 404, { error: 'Not found' });
    } catch (err) {
      const code = err?.statusCode || 500;
      if (!res.headersSent) {
        sendJson(res, code, { error: err?.message || 'Internal relay error' });
      }
    }
  });

  httpServer.on('upgrade', (req, socket, head) => {
    const urlObj = new URL(req.url || '/', `http://${req.headers.host || 'localhost'}`);
    const pathname = urlObj.pathname;

    // A. PC Bridge reverse tunnel connection: /ws/host
    if (pathname === '/ws/host') {
      const hostToken = extractBearerToken(req, urlObj);
      const hostRec = store.verifyHostToken(hostToken);
      if (!hostRec) {
        socket.write('HTTP/1.1 401 Unauthorized\r\n\r\n');
        socket.destroy();
        return;
      }
      wss.handleUpgrade(req, socket, head, (ws) => {
        tunnelHub.attachHostSocket(hostRec, ws);
      });
      return;
    }

    // B. Mobile client WebSocket proxied to PC Bridge: /h/:hostId/ws
    const wsProxyMatch = pathname.match(/^\/h\/([^/]+)(\/.*)$/);
    if (wsProxyMatch) {
      const hostId = decodeURIComponent(wsProxyMatch[1]);
      const restPath = wsProxyMatch[2] + (urlObj.search || '');
      if (!tunnelHub.isOnline(hostId)) {
        socket.write('HTTP/1.1 502 Bad Gateway\r\n\r\n');
        socket.destroy();
        return;
      }
      wss.handleUpgrade(req, socket, head, (clientWs) => {
        tunnelHub.proxyClientWebSocket(hostId, clientWs, restPath, req.headers);
      });
      return;
    }

    socket.write('HTTP/1.1 404 Not Found\r\n\r\n');
    socket.destroy();
  });

  return {
    store,
    tunnelHub,
    httpServer,
    publicUrl,
    async start() {
      await new Promise((resolve, reject) => {
        httpServer.once('error', reject);
        httpServer.listen(port, host, () => {
          httpServer.off('error', reject);
          resolve();
        });
      });
      const addr = httpServer.address();
      return { host, port: typeof addr === 'object' && addr ? addr.port : port };
    },
    async stop() {
      tunnelHub.closeAll();
      await new Promise((resolve) => wss.close(() => resolve()));
      await new Promise((resolve) => httpServer.close(() => resolve()));
    },
  };
}
