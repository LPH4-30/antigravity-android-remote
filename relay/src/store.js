import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';

function sha256(value) {
  return crypto.createHash('sha256').update(String(value)).digest('hex');
}

function hashPassword(password, salt = crypto.randomBytes(16).toString('hex')) {
  const derived = crypto.scryptSync(String(password), salt, 64).toString('hex');
  return `${salt}:${derived}`;
}

function verifyPassword(password, storedHash) {
  if (!storedHash || !storedHash.includes(':')) return false;
  const [salt, expectedHex] = storedHash.split(':');
  const actualBuf = crypto.scryptSync(String(password), salt, 64);
  const expectedBuf = Buffer.from(expectedHex, 'hex');
  if (actualBuf.length !== expectedBuf.length) return false;
  return crypto.timingSafeEqual(actualBuf, expectedBuf);
}

/**
 * Lightweight persistent JSON store for users, sessions, and bound PC hosts.
 * Zero native dependencies so it installs cleanly on Debian 12 / Baota Panel.
 */
export class RelayStore {
  constructor(dataDir) {
    this.dataDir = dataDir;
    this.filePath = path.join(dataDir, 'relay-store.json');
    fs.mkdirSync(dataDir, { recursive: true });
    this.data = this._load();
  }

  _load() {
    try {
      if (fs.existsSync(this.filePath)) {
        const parsed = JSON.parse(fs.readFileSync(this.filePath, 'utf8'));
        return {
          users: Array.isArray(parsed.users) ? parsed.users : [],
          sessions: Array.isArray(parsed.sessions) ? parsed.sessions : [],
          hosts: Array.isArray(parsed.hosts) ? parsed.hosts : [],
        };
      }
    } catch {
      // Fallback to fresh store if corrupted
    }
    return { users: [], sessions: [], hosts: [] };
  }

  _save() {
    const tmpPath = `${this.filePath}.tmp`;
    fs.writeFileSync(tmpPath, JSON.stringify(this.data, null, 2), 'utf8');
    fs.renameSync(tmpPath, this.filePath);
  }

  userCount() {
    return this.data.users.length;
  }

  findUserByEmail(email) {
    const normalized = String(email || '').trim().toLowerCase();
    return this.data.users.find((u) => u.email === normalized) || null;
  }

  findUserById(userId) {
    return this.data.users.find((u) => u.id === userId) || null;
  }

  findUserByGoogleId(googleSub) {
    return this.data.users.find((u) => u.googleSub === googleSub) || null;
  }

  createEmailUser({ email, password, displayName }) {
    const normalized = String(email || '').trim().toLowerCase();
    if (!normalized || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(normalized)) {
      throw new Error('请输入有效的邮箱地址');
    }
    if (!password || String(password).length < 6) {
      throw new Error('密码长度至少为 6 位');
    }
    if (this.findUserByEmail(normalized)) {
      throw new Error('该邮箱已注册，请直接登录');
    }
    const user = {
      id: `usr_${crypto.randomBytes(8).toString('hex')}`,
      email: normalized,
      displayName: (displayName || normalized.split('@')[0]).trim().slice(0, 48),
      passwordHash: hashPassword(password),
      googleSub: null,
      avatarUrl: null,
      createdAt: new Date().toISOString(),
    };
    this.data.users.push(user);
    this._save();
    return this.toPublicUser(user);
  }

  authenticateEmail(email, password) {
    const user = this.findUserByEmail(email);
    if (!user || !user.passwordHash) return null;
    if (!verifyPassword(password, user.passwordHash)) return null;
    return this.toPublicUser(user);
  }

  upsertGoogleUser({ googleSub, email, displayName, avatarUrl }) {
    const normalized = String(email || '').trim().toLowerCase();
    let user = this.findUserByGoogleId(googleSub) || (normalized ? this.findUserByEmail(normalized) : null);
    if (user) {
      user.googleSub = googleSub;
      if (displayName) user.displayName = displayName.trim().slice(0, 48);
      if (avatarUrl) user.avatarUrl = avatarUrl;
      this._save();
      return this.toPublicUser(user);
    }
    user = {
      id: `usr_${crypto.randomBytes(8).toString('hex')}`,
      email: normalized || `${googleSub}@google.local`,
      displayName: (displayName || normalized.split('@')[0] || 'Google User').trim().slice(0, 48),
      passwordHash: null,
      googleSub,
      avatarUrl: avatarUrl || null,
      createdAt: new Date().toISOString(),
    };
    this.data.users.push(user);
    this._save();
    return this.toPublicUser(user);
  }

  toPublicUser(user) {
    if (!user) return null;
    return {
      id: user.id,
      email: user.email,
      displayName: user.displayName,
      avatarUrl: user.avatarUrl || null,
      hasGoogle: Boolean(user.googleSub),
      createdAt: user.createdAt,
    };
  }

  createSession(userId, deviceName = 'Android') {
    const rawToken = `agy_u_${crypto.randomBytes(32).toString('hex')}`;
    const record = {
      id: `ses_${crypto.randomBytes(8).toString('hex')}`,
      userId,
      tokenHash: sha256(rawToken),
      deviceName: String(deviceName || 'Android').slice(0, 64),
      createdAt: new Date().toISOString(),
      lastUsedAt: new Date().toISOString(),
    };
    this.data.sessions.push(record);
    // Keep at most 30 active sessions per user
    const userSessions = this.data.sessions.filter((s) => s.userId === userId);
    if (userSessions.length > 30) {
      const dropIds = new Set(userSessions.slice(0, userSessions.length - 30).map((s) => s.id));
      this.data.sessions = this.data.sessions.filter((s) => !dropIds.has(s.id));
    }
    this._save();
    return { token: rawToken, session: record };
  }

  verifySessionToken(rawToken) {
    if (!rawToken) return null;
    const hash = sha256(rawToken);
    const session = this.data.sessions.find((s) => s.tokenHash === hash);
    if (!session) return null;
    const user = this.findUserById(session.userId);
    if (!user) return null;
    session.lastUsedAt = new Date().toISOString();
    return { user: this.toPublicUser(user), session };
  }

  revokeSessionToken(rawToken) {
    if (!rawToken) return false;
    const hash = sha256(rawToken);
    const before = this.data.sessions.length;
    this.data.sessions = this.data.sessions.filter((s) => s.tokenHash !== hash);
    if (this.data.sessions.length !== before) {
      this._save();
      return true;
    }
    return false;
  }

  createHost(userId, name = '我的电脑') {
    const hostId = `h_${crypto.randomBytes(6).toString('hex')}`;
    const rawHostToken = `agy_h_${crypto.randomBytes(32).toString('hex')}`;
    const host = {
      id: hostId,
      userId,
      name: String(name || '我的电脑').trim().slice(0, 64),
      tokenHash: sha256(rawHostToken),
      lanUrl: null,
      platform: null,
      engine: null,
      createdAt: new Date().toISOString(),
      lastSeenAt: null,
    };
    this.data.hosts.push(host);
    this._save();
    return { host, hostToken: rawHostToken };
  }

  verifyHostToken(rawHostToken) {
    if (!rawHostToken) return null;
    const hash = sha256(rawHostToken);
    return this.data.hosts.find((h) => h.tokenHash === hash) || null;
  }

  getHostById(hostId) {
    return this.data.hosts.find((h) => h.id === hostId) || null;
  }

  listUserHosts(userId) {
    return this.data.hosts.filter((h) => h.userId === userId);
  }

  updateHostMetadata(hostId, patch = {}) {
    const host = this.getHostById(hostId);
    if (!host) return null;
    if (typeof patch.name === 'string' && patch.name.trim()) {
      host.name = patch.name.trim().slice(0, 64);
    }
    if (patch.lanUrl !== undefined) host.lanUrl = patch.lanUrl || null;
    if (patch.platform !== undefined) host.platform = patch.platform || null;
    if (patch.engine !== undefined) host.engine = patch.engine || null;
    host.lastSeenAt = new Date().toISOString();
    this._save();
    return host;
  }

  deleteHost(userId, hostId) {
    const before = this.data.hosts.length;
    this.data.hosts = this.data.hosts.filter((h) => !(h.id === hostId && h.userId === userId));
    if (this.data.hosts.length !== before) {
      this._save();
      return true;
    }
    return false;
  }
}
