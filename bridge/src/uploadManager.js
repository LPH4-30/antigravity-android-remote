import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';

export const MAX_UPLOAD_BYTES = 25 * 1024 * 1024; // 25 MB raw decoded limit
const UPLOAD_ID_RE = /^[A-Za-z0-9_-]+$/;
const SAFE_FILENAME_RE = /^[A-Za-z0-9._-]+$/;

const MIME_TO_EXT = Object.freeze({
  'image/jpeg': '.jpg',
  'image/jpg': '.jpg',
  'image/png': '.png',
  'image/webp': '.webp',
  'image/gif': '.gif',
  'image/heic': '.heic',
  'image/heif': '.heif',
  'image/bmp': '.bmp',
  'video/mp4': '.mp4',
  'video/quicktime': '.mov',
  'video/webm': '.webm',
  'video/x-matroska': '.mkv',
  'video/3gpp': '.3gp',
  'application/pdf': '.pdf',
  'text/plain': '.txt',
  'text/markdown': '.md',
  'application/json': '.json',
  'text/csv': '.csv',
  'application/zip': '.zip',
});

const EXT_TO_MIME = Object.freeze({
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.png': 'image/png',
  '.webp': 'image/webp',
  '.gif': 'image/gif',
  '.heic': 'image/heic',
  '.heif': 'image/heif',
  '.bmp': 'image/bmp',
  '.mp4': 'video/mp4',
  '.mov': 'video/quicktime',
  '.webm': 'video/webm',
  '.mkv': 'video/x-matroska',
  '.3gp': 'video/3gpp',
  '.pdf': 'application/pdf',
  '.txt': 'text/plain; charset=utf-8',
  '.md': 'text/markdown; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.csv': 'text/csv; charset=utf-8',
  '.zip': 'application/zip',
  '.js': 'text/javascript; charset=utf-8',
  '.ts': 'text/typescript; charset=utf-8',
  '.kt': 'text/plain; charset=utf-8',
  '.py': 'text/plain; charset=utf-8',
  '.java': 'text/plain; charset=utf-8',
  '.html': 'text/html; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.xml': 'application/xml; charset=utf-8',
});

function isPathInsideDir(childPath, parentDir) {
  const normChild = process.platform === 'win32' ? childPath.toLowerCase() : childPath;
  const normParent = process.platform === 'win32' ? parentDir.toLowerCase() : parentDir;
  const prefix = normParent.endsWith(path.sep) ? normParent : `${normParent}${path.sep}`;
  return normChild.startsWith(prefix);
}

/**
 * Infers attachment kind ("image" | "video" | "file") from MIME type or filename.
 */
export function inferAttachmentKind(mimeType, fileName = '') {
  const mime = String(mimeType || '').trim().toLowerCase();
  if (mime.startsWith('image/')) return 'image';
  if (mime.startsWith('video/')) return 'video';
  const ext = path.extname(String(fileName || '')).toLowerCase();
  if (['.jpg', '.jpeg', '.png', '.webp', '.gif', '.heic', '.heif', '.bmp'].includes(ext)) {
    return 'image';
  }
  if (['.mp4', '.mov', '.webm', '.mkv', '.3gp', '.avi'].includes(ext)) {
    return 'video';
  }
  return 'file';
}

/**
 * Sanitizes an uploaded filename into a display name and a strictly ASCII-safe
 * URL/filesystem basename matching `/^[A-Za-z0-9._-]+$/`.
 */
export function sanitizeUploadFileName(rawName, mimeType = '') {
  const normalized = String(rawName || '').replace(/\\/g, '/');
  const rawBase = path.basename(normalized).replace(/[\x00-\x1f<>:"/\\|?*]/g, '_').trim();
  const displayBase = rawBase && rawBase !== '.' && rawBase !== '..' ? rawBase.slice(0, 120) : '';

  let ext = path.extname(displayBase).toLowerCase();
  if (!/^\.[a-z0-9]{1,10}$/.test(ext)) {
    const cleanMime = String(mimeType || '').split(';')[0].trim().toLowerCase();
    ext = MIME_TO_EXT[cleanMime] || '';
  }

  const rawStem = displayBase
    ? displayBase.slice(0, displayBase.length - path.extname(displayBase).length)
    : 'upload';
  const asciiStem = rawStem
    .replace(/[^A-Za-z0-9._-]/g, '_')
    .replace(/\.{2,}/g, '_')
    .replace(/_+/g, '_')
    .replace(/^[._-]+|[._-]+$/g, '')
    .slice(0, 64);

  const safeStem = asciiStem || 'file';
  const safeFileName = `${safeStem}${ext}`;
  const displayName = displayBase || safeFileName;

  return { displayName, safeFileName, ext };
}

export function isValidUploadId(id) {
  return typeof id === 'string' && UPLOAD_ID_RE.test(id) && id.length <= 64;
}

export function isValidUploadFilename(filename) {
  if (typeof filename !== 'string' || !filename || filename.length > 100) return false;
  if (!SAFE_FILENAME_RE.test(filename)) return false;
  if (filename.includes('..') || filename.startsWith('.')) return false;
  return path.basename(filename) === filename;
}

/**
 * Manages phone-to-PC uploaded files stored under `<dataDir>/uploads/` with a
 * server-side registry so clients never supply or spoof local filesystem paths.
 */
export class UploadManager {
  constructor(dataDir) {
    this.dataDir = dataDir;
    this.uploadsDir = path.join(dataDir, 'uploads');
    this.registryFile = path.join(this.uploadsDir, 'registry.json');
    this.registry = new Map(); // uploadId -> { id, name, safeFileName, mimeType, size, kind, url, localPath }
    this._loadRegistry();
  }

  _ensureUploadsDir() {
    fs.mkdirSync(this.uploadsDir, { recursive: true });
  }

  _loadRegistry() {
    try {
      if (!fs.existsSync(this.registryFile)) return;
      const raw = fs.readFileSync(this.registryFile, 'utf8');
      const parsed = JSON.parse(raw);
      if (parsed && Array.isArray(parsed.uploads)) {
        for (const item of parsed.uploads) {
          if (item && item.id && item.localPath) {
            this.registry.set(item.id, item);
          }
        }
      }
    } catch {
      this.registry.clear();
    }
  }

  _saveRegistry() {
    this._ensureUploadsDir();
    const payload = {
      version: 1,
      updatedAt: new Date().toISOString(),
      uploads: Array.from(this.registry.values()),
    };
    const tmp = `${this.registryFile}.tmp`;
    fs.writeFileSync(tmp, JSON.stringify(payload, null, 2), 'utf8');
    fs.renameSync(tmp, this.registryFile);
  }

  /**
   * Validates, decodes, and saves a base64 upload into `<dataDir>/uploads/<id>_<safeFileName>`.
   */
  saveUpload({ fileName, mimeType, dataBase64 } = {}) {
    if (typeof dataBase64 !== 'string' || !dataBase64.trim()) {
      return {
        ok: false,
        status: 400,
        code: 'BAD_REQUEST',
        message: 'dataBase64 is required and must be a non-empty base64 string',
      };
    }

    let rawB64 = dataBase64.trim();
    let dataUrlMime = '';
    const dataUrlMatch = /^data:([^;,]+);base64,(.*)$/is.exec(rawB64);
    if (dataUrlMatch) {
      dataUrlMime = dataUrlMatch[1].trim();
      rawB64 = dataUrlMatch[2];
    }

    const cleanB64 = rawB64.replace(/\s+/g, '');
    if (!cleanB64 || !/^[A-Za-z0-9+/]*={0,2}$/.test(cleanB64)) {
      return {
        ok: false,
        status: 400,
        code: 'BAD_REQUEST',
        message: 'Invalid base64 payload',
      };
    }

    // Fast pre-check before allocating full Buffer
    const estimatedBytes = Math.floor((cleanB64.length * 3) / 4);
    if (estimatedBytes > MAX_UPLOAD_BYTES + 4) {
      return {
        ok: false,
        status: 413,
        code: 'PAYLOAD_TOO_LARGE',
        message: `Uploaded file exceeds maximum size of ${Math.floor(MAX_UPLOAD_BYTES / (1024 * 1024))} MB`,
      };
    }

    const buffer = Buffer.from(cleanB64, 'base64');
    if (buffer.length === 0) {
      return {
        ok: false,
        status: 400,
        code: 'BAD_REQUEST',
        message: 'Uploaded file is empty',
      };
    }
    if (buffer.length > MAX_UPLOAD_BYTES) {
      return {
        ok: false,
        status: 413,
        code: 'PAYLOAD_TOO_LARGE',
        message: `Uploaded file exceeds maximum size of ${Math.floor(MAX_UPLOAD_BYTES / (1024 * 1024))} MB`,
      };
    }

    const rawMime = String(mimeType || dataUrlMime || '').trim();
    const { displayName, safeFileName, ext } = sanitizeUploadFileName(fileName, rawMime);
    const resolvedMime = rawMime || EXT_TO_MIME[ext] || 'application/octet-stream';
    const kind = inferAttachmentKind(resolvedMime, safeFileName);
    const id = `upl_${crypto.randomBytes(8).toString('hex')}`;

    this._ensureUploadsDir();
    const diskName = `${id}_${safeFileName}`;
    const localPath = path.join(this.uploadsDir, diskName);
    fs.writeFileSync(localPath, buffer);

    let realLocalPath = localPath;
    try {
      realLocalPath = fs.realpathSync(localPath);
    } catch {
      // keep localPath
    }

    const url = `/api/uploads/${id}/${safeFileName}`;
    const entry = {
      id,
      name: displayName,
      safeFileName,
      mimeType: resolvedMime,
      size: buffer.length,
      kind,
      url,
      localPath: realLocalPath,
      createdAt: new Date().toISOString(),
    };
    this.registry.set(id, entry);
    this._saveRegistry();

    return {
      ok: true,
      attachment: {
        id: entry.id,
        name: entry.name,
        mimeType: entry.mimeType,
        size: entry.size,
        kind: entry.kind,
        url: entry.url,
      },
    };
  }

  /**
   * Strictly validates and resolves an uploaded file inside `<dataDir>/uploads/`
   * using regex validation and `realpathSync` containment.
   */
  resolveUploadFile(id, filename) {
    if (!isValidUploadId(id)) {
      return { ok: false, status: 400, code: 'BAD_REQUEST', message: 'Invalid upload id' };
    }
    if (!isValidUploadFilename(filename)) {
      return { ok: false, status: 400, code: 'BAD_REQUEST', message: 'Invalid upload filename' };
    }
    if (!fs.existsSync(this.uploadsDir)) {
      return { ok: false, status: 404, code: 'NOT_FOUND', message: 'Uploaded file not found' };
    }

    let realUploadsDir;
    try {
      realUploadsDir = fs.realpathSync(this.uploadsDir);
    } catch {
      return { ok: false, status: 404, code: 'NOT_FOUND', message: 'Uploaded file not found' };
    }

    const candidate = path.join(realUploadsDir, `${id}_${filename}`);
    if (!fs.existsSync(candidate)) {
      return { ok: false, status: 404, code: 'NOT_FOUND', message: 'Uploaded file not found' };
    }

    let realFile;
    let stat;
    try {
      realFile = fs.realpathSync(candidate);
      stat = fs.statSync(realFile);
    } catch {
      return { ok: false, status: 404, code: 'NOT_FOUND', message: 'Uploaded file not found' };
    }

    if (!isPathInsideDir(realFile, realUploadsDir)) {
      return { ok: false, status: 403, code: 'FORBIDDEN', message: 'Upload path escapes uploads directory' };
    }
    if (!stat.isFile()) {
      return { ok: false, status: 404, code: 'NOT_FOUND', message: 'Uploaded file not found' };
    }

    const reg = this.registry.get(id);
    const ext = path.extname(filename).toLowerCase();
    const mimeType = reg?.mimeType || EXT_TO_MIME[ext] || 'application/octet-stream';

    return {
      ok: true,
      filePath: realFile,
      size: stat.size,
      mimeType,
      filename,
    };
  }

  /**
   * Resolves client-supplied attachment references strictly against the server-side
   * upload registry. Never trusts client-supplied `localPath`.
   */
  resolveAttachmentsForMessage(clientAttachments) {
    if (clientAttachments === undefined || clientAttachments === null) {
      return { ok: true, publicAttachments: [], resolvedAttachments: [] };
    }
    if (!Array.isArray(clientAttachments)) {
      return {
        ok: false,
        status: 400,
        code: 'BAD_REQUEST',
        message: 'attachments must be an array',
      };
    }
    if (clientAttachments.length === 0) {
      return { ok: true, publicAttachments: [], resolvedAttachments: [] };
    }

    let realUploadsDir = null;
    try {
      if (fs.existsSync(this.uploadsDir)) {
        realUploadsDir = fs.realpathSync(this.uploadsDir);
      }
    } catch {
      realUploadsDir = null;
    }

    const publicAttachments = [];
    const resolvedAttachments = [];
    const seen = new Set();

    for (const item of clientAttachments) {
      const id = String(item?.id || '').trim();
      if (!isValidUploadId(id)) {
        return {
          ok: false,
          status: 400,
          code: 'BAD_REQUEST',
          message: 'Invalid attachment id',
        };
      }
      if (seen.has(id)) continue;

      const entry = this.registry.get(id);
      if (!entry || !entry.localPath || !fs.existsSync(entry.localPath)) {
        return {
          ok: false,
          status: 400,
          code: 'BAD_REQUEST',
          message: `Attachment not found on server: ${id}`,
        };
      }

      let realFile;
      try {
        realFile = fs.realpathSync(entry.localPath);
      } catch {
        return {
          ok: false,
          status: 400,
          code: 'BAD_REQUEST',
          message: `Attachment not accessible on server: ${id}`,
        };
      }

      if (!realUploadsDir || !isPathInsideDir(realFile, realUploadsDir)) {
        return {
          ok: false,
          status: 403,
          code: 'FORBIDDEN',
          message: 'Attachment path escapes uploads directory',
        };
      }

      seen.add(id);
      publicAttachments.push({
        id: entry.id,
        name: entry.name,
        mimeType: entry.mimeType,
        size: entry.size,
        kind: entry.kind,
        url: entry.url,
      });
      resolvedAttachments.push({
        id: entry.id,
        name: entry.name,
        mimeType: entry.mimeType,
        size: entry.size,
        kind: entry.kind,
        localPath: realFile,
      });
    }

    return { ok: true, publicAttachments, resolvedAttachments };
  }
}
