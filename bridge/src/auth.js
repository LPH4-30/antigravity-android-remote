import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';

/**
 * Computes a hex SHA-256 hash of a raw bearer token.
 */
export function hashToken(token) {
  return crypto.createHash('sha256').update(String(token)).digest('hex');
}

/**
 * Generates a cryptographically secure 6-digit numeric pairing code.
 */
export function generatePairingCode() {
  const num = crypto.randomInt(0, 1_000_000);
  return String(num).padStart(6, '0');
}

export const PAIRING_CODE_TTL_MS = 15 * 60 * 1000; // 15 minutes
export const PAIR_RATE_LIMIT_MAX_FAILS = 5;
export const PAIR_RATE_LIMIT_WINDOW_MS = 5 * 60 * 1000; // 5 minutes

/**
 * Manages one-time 6-digit pairing codes and persisted SHA-256 hashed Bearer tokens.
 */
export class AuthManager {
  constructor(
    dataDir,
    {
      initialCode,
      codeTtlMs = PAIRING_CODE_TTL_MS,
      maxFailedAttempts = PAIR_RATE_LIMIT_MAX_FAILS,
      rateLimitWindowMs = PAIR_RATE_LIMIT_WINDOW_MS,
      nowFn = () => Date.now(),
    } = {}
  ) {
    this.dataDir = dataDir;
    this.tokensFile = path.join(dataDir, 'tokens.json');
    this.tokens = new Map(); // tokenHash -> { deviceId, deviceName, createdAt, lastUsedAt }
    this.codeTtlMs = codeTtlMs;
    this.maxFailedAttempts = maxFailedAttempts;
    this.rateLimitWindowMs = rateLimitWindowMs;
    this.nowFn = nowFn;
    this.failedAttempts = new Map(); // clientIp -> number[] timestamps

    const nowMs = this.nowFn();
    this.currentCode = initialCode || generatePairingCode();
    this.codeCreatedAt = new Date(nowMs).toISOString();
    this.codeExpiresAt = nowMs + this.codeTtlMs;
    this._loadTokens();
  }

  _ensureDataDir() {
    fs.mkdirSync(this.dataDir, { recursive: true });
  }

  _loadTokens() {
    try {
      if (!fs.existsSync(this.tokensFile)) return;
      const raw = fs.readFileSync(this.tokensFile, 'utf8');
      const parsed = JSON.parse(raw);
      if (parsed && Array.isArray(parsed.devices)) {
        for (const item of parsed.devices) {
          if (item && item.tokenHash && item.deviceId) {
            this.tokens.set(item.tokenHash, item);
          }
        }
      }
    } catch {
      // Corrupt or unreadable token store starts empty rather than crashing
      this.tokens.clear();
    }
  }

  _saveTokens() {
    this._ensureDataDir();
    const payload = {
      version: 1,
      updatedAt: new Date().toISOString(),
      devices: Array.from(this.tokens.values()),
    };
    const tmp = `${this.tokensFile}.tmp`;
    fs.writeFileSync(tmp, JSON.stringify(payload, null, 2), 'utf8');
    fs.renameSync(tmp, this.tokensFile);
  }

  getPairingCode() {
    return this.currentCode;
  }

  getPairingCodeExpiresAt() {
    return new Date(this.codeExpiresAt).toISOString();
  }

  rotatePairingCode() {
    const nowMs = this.nowFn();
    this.currentCode = generatePairingCode();
    this.codeCreatedAt = new Date(nowMs).toISOString();
    this.codeExpiresAt = nowMs + this.codeTtlMs;
    return this.currentCode;
  }

  _pruneFailedAttempts(clientIp, nowMs) {
    const key = String(clientIp || 'unknown');
    const entries = this.failedAttempts.get(key);
    if (!entries || entries.length === 0) return [];
    const cutoff = nowMs - this.rateLimitWindowMs;
    const recent = entries.filter((ts) => ts > cutoff);
    if (recent.length === 0) {
      this.failedAttempts.delete(key);
    } else {
      this.failedAttempts.set(key, recent);
    }
    return recent;
  }

  _recordFailedAttempt(clientIp, nowMs) {
    const key = String(clientIp || 'unknown');
    const recent = this._pruneFailedAttempts(key, nowMs);
    recent.push(nowMs);
    this.failedAttempts.set(key, recent);
  }

  /**
   * Constant-time verification of the 6-digit pairing code with per-IP rate limiting
   * and 15-minute code expiry.
   * On success, issues a persistent Bearer token and rotates the one-time code.
   */
  pair(code, deviceName = 'Android Device', clientIp = 'unknown') {
    const nowMs = this.nowFn();
    const recentFails = this._pruneFailedAttempts(clientIp, nowMs);
    if (recentFails.length >= this.maxFailedAttempts) {
      return {
        ok: false,
        status: 429,
        code: 'RATE_LIMITED',
        message: 'Too many failed pairing attempts. Please try again in 5 minutes.',
      };
    }

    const normalized = String(code ?? '').trim();
    if (!/^\d{6}$/.test(normalized)) {
      this._recordFailedAttempt(clientIp, nowMs);
      return { ok: false, status: 400, code: 'BAD_REQUEST', message: 'Pairing code must be 6 digits' };
    }

    if (nowMs > this.codeExpiresAt) {
      this._recordFailedAttempt(clientIp, nowMs);
      return {
        ok: false,
        status: 401,
        code: 'INVALID_PAIRING_CODE',
        message: 'Invalid or expired pairing code',
      };
    }

    const expectedBuf = Buffer.from(this.currentCode, 'utf8');
    const actualBuf = Buffer.from(normalized, 'utf8');
    if (expectedBuf.length !== actualBuf.length || !crypto.timingSafeEqual(expectedBuf, actualBuf)) {
      this._recordFailedAttempt(clientIp, nowMs);
      return { ok: false, status: 401, code: 'INVALID_PAIRING_CODE', message: 'Invalid or expired pairing code' };
    }

    // Clear failed attempts for this IP on successful pairing
    this.failedAttempts.delete(String(clientIp || 'unknown'));

    const rawToken = `agb_${crypto.randomBytes(32).toString('hex')}`;
    const tokenHash = hashToken(rawToken);
    const deviceId = `dev_${crypto.randomBytes(6).toString('hex')}`;
    const now = new Date(nowMs).toISOString();

    this.tokens.set(tokenHash, {
      deviceId,
      deviceName: String(deviceName || 'Android Device').slice(0, 80),
      tokenHash,
      createdAt: now,
      lastUsedAt: now,
    });
    this._saveTokens();

    // Rotate one-time code so it cannot be replayed
    this.rotatePairingCode();

    return {
      ok: true,
      token: rawToken,
      deviceId,
    };
  }

  /**
   * Issues a persisted Bearer token for a pre-authenticated owner device
   * (e.g. authorized via the user's self-hosted Relay account).
   */
  issueTrustedToken(deviceName = 'Android Device') {
    const nowMs = this.nowFn();
    const rawToken = `agb_${crypto.randomBytes(32).toString('hex')}`;
    const tokenHash = hashToken(rawToken);
    const deviceId = `dev_${crypto.randomBytes(6).toString('hex')}`;
    const now = new Date(nowMs).toISOString();

    this.tokens.set(tokenHash, {
      deviceId,
      deviceName: String(deviceName || 'Android Device').slice(0, 80),
      tokenHash,
      createdAt: now,
      lastUsedAt: now,
    });
    this._saveTokens();

    return {
      token: rawToken,
      deviceId,
    };
  }

  /**
   * Validates a Bearer token and returns the device record or null.
   */
  verifyToken(token) {
    if (!token || typeof token !== 'string') return null;
    const h = hashToken(token.trim());
    const entry = this.tokens.get(h);
    if (!entry) return null;
    entry.lastUsedAt = new Date().toISOString();
    return entry;
  }

  /**
   * Extracts Bearer token from an Authorization header value.
   */
  verifyAuthHeader(authHeader) {
    if (!authHeader || typeof authHeader !== 'string') return null;
    const match = /^Bearer\s+(.+)$/i.exec(authHeader.trim());
    if (!match) return null;
    return this.verifyToken(match[1]);
  }

  /**
   * Revokes a device token by deviceId.
   */
  revokeDevice(deviceId) {
    for (const [hash, record] of this.tokens.entries()) {
      if (record.deviceId === deviceId) {
        this.tokens.delete(hash);
        this._saveTokens();
        return true;
      }
    }
    return false;
  }

  listDevices() {
    return Array.from(this.tokens.values()).map(({ deviceId, deviceName, createdAt, lastUsedAt }) => ({
      deviceId,
      deviceName,
      createdAt,
      lastUsedAt,
    }));
  }
}
