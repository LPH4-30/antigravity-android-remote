import fs from 'node:fs';
import path from 'node:path';
import { decodeFileUriToPath } from './desktopMonitor.js';

const MAX_TEXT_READ_BYTES = 1024 * 1024; // 1 MB cap for responsive mobile reading
const MAX_RAW_DOWNLOAD_BYTES = 200 * 1024 * 1024; // 200 MB cap for MP4 videos & PDF/Office docs

const MARKDOWN_EXTS = new Set(['.md', '.markdown', '.mdx']);
const IMAGE_EXTS = new Set(['.png', '.jpg', '.jpeg', '.webp', '.gif', '.bmp']);
const VIDEO_EXTS = new Set(['.mp4', '.mov', '.webm', '.mkv', '.m4v']);

const CODE_EXT_LANG = {
  '.kt': 'kotlin',
  '.kts': 'kotlin',
  '.java': 'java',
  '.js': 'javascript',
  '.mjs': 'javascript',
  '.cjs': 'javascript',
  '.ts': 'typescript',
  '.tsx': 'typescript',
  '.jsx': 'javascript',
  '.py': 'python',
  '.json': 'json',
  '.xml': 'xml',
  '.html': 'html',
  '.htm': 'html',
  '.css': 'css',
  '.yaml': 'yaml',
  '.yml': 'yaml',
  '.sh': 'bash',
  '.ps1': 'powershell',
  '.bat': 'batch',
  '.sql': 'sql',
  '.gradle': 'groovy',
  '.properties': 'properties',
  '.conf': 'nginx',
  '.toml': 'toml',
  '.ini': 'ini',
  '.c': 'c',
  '.cpp': 'cpp',
  '.h': 'c',
  '.go': 'go',
  '.rs': 'rust',
};

const TEXT_EXTS = new Set(['.txt', '.log', '.csv', '.tsv', '.env.example', '.gitignore', '.jsonl']);

const MIME_MAP = {
  '.pdf': 'application/pdf',
  '.doc': 'application/msword',
  '.docx': 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
  '.xls': 'application/vnd.ms-excel',
  '.xlsx': 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
  '.ppt': 'application/vnd.ms-powerpoint',
  '.pptx': 'application/vnd.openxmlformats-officedocument.presentationml.presentation',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.webp': 'image/webp',
  '.gif': 'image/gif',
  '.bmp': 'image/bmp',
  '.svg': 'image/svg+xml',
  '.mp4': 'video/mp4',
  '.m4v': 'video/mp4',
  '.mov': 'video/quicktime',
  '.webm': 'video/webm',
  '.mkv': 'video/x-matroska',
  '.mp3': 'audio/mpeg',
  '.wav': 'audio/wav',
  '.md': 'text/markdown; charset=utf-8',
  '.txt': 'text/plain; charset=utf-8',
};

function isInsideRoot(targetPath, rootPath) {
  if (!targetPath || !rootPath) return false;
  const resolvedTarget = path.resolve(targetPath);
  const resolvedRoot = path.resolve(rootPath);
  const cmpTarget = process.platform === 'win32' ? resolvedTarget.toLowerCase() : resolvedTarget;
  const cmpRoot = process.platform === 'win32' ? resolvedRoot.toLowerCase() : resolvedRoot;
  return cmpTarget === cmpRoot || cmpTarget.startsWith(cmpRoot + path.sep);
}

/**
 * Resolves a file:// URI or local file path and enforces that it lives strictly
 * inside either a registered workspace root or the Antigravity brain artifacts directory.
 */
export function resolveSafeReadablePath(rawInput, { workspaceRoots = [], brainDir = null } = {}) {
  if (!rawInput || typeof rawInput !== 'string') {
    return { ok: false, status: 400, code: 'BAD_REQUEST', message: 'Missing file path' };
  }
  let cleaned = rawInput.trim();
  // Strip line anchor (#L10-L20) and query params
  const hashIdx = cleaned.indexOf('#');
  let lineAnchor = null;
  if (hashIdx >= 0) {
    lineAnchor = cleaned.slice(hashIdx + 1).trim() || null;
    cleaned = cleaned.slice(0, hashIdx);
  }
  const qIdx = cleaned.indexOf('?');
  if (qIdx >= 0) {
    cleaned = cleaned.slice(0, qIdx);
  }

  let fsPath = cleaned;
  if (/^file:\/\//i.test(cleaned)) {
    const decoded = decodeFileUriToPath(cleaned);
    if (!decoded) {
      return { ok: false, status: 400, code: 'BAD_REQUEST', message: 'Invalid file:// URI' };
    }
    fsPath = decoded;
  }

  const resolved = path.resolve(fsPath);
  const allowedRoots = [...workspaceRoots];
  if (brainDir) allowedRoots.push(brainDir);

  const permitted = allowedRoots.some((root) => isInsideRoot(resolved, root));
  if (!permitted) {
    return {
      ok: false,
      status: 403,
      code: 'FORBIDDEN',
      message: 'File path is outside allowed workspaces and artifacts directories',
    };
  }

  // Block sensitive hidden credential files even inside workspaces
  const baseName = path.basename(resolved).toLowerCase();
  if (baseName === '.env' || baseName === 'tokens.json' || baseName === 'relay.json' || baseName === 'relay-store.json') {
    return { ok: false, status: 403, code: 'FORBIDDEN', message: 'Access to sensitive credential files is blocked' };
  }

  if (!fs.existsSync(resolved)) {
    return { ok: false, status: 404, code: 'NOT_FOUND', message: 'File not found' };
  }

  const stat = fs.statSync(resolved);
  if (!stat.isFile()) {
    return { ok: false, status: 400, code: 'BAD_REQUEST', message: 'Path is not a file' };
  }

  return {
    ok: true,
    path: resolved,
    name: path.basename(resolved),
    size: stat.size,
    mtimeMs: stat.mtimeMs,
    lineAnchor,
  };
}

/**
 * Reads a Markdown / text / code file directly or returns metadata + downloadUrl for binary docs (PDF/Word/etc.).
 */
export function readReadableDocument(rawInput, { workspaceRoots = [], brainDir = null } = {}) {
  const resolved = resolveSafeReadablePath(rawInput, { workspaceRoots, brainDir });
  if (!resolved.ok) return resolved;

  const ext = path.extname(resolved.name).toLowerCase();
  const baseUpper = resolved.name.toUpperCase();
  const mimeType = MIME_MAP[ext] || 'application/octet-stream';
  const downloadUrl = `/api/files/raw?path=${encodeURIComponent(resolved.path)}`;

  const isMarkdown = MARKDOWN_EXTS.has(ext);
  const isImage = IMAGE_EXTS.has(ext);
  const isVideo = VIDEO_EXTS.has(ext);
  const codeLang = CODE_EXT_LANG[ext] || null;
  const isText = TEXT_EXTS.has(ext) || baseUpper === 'LICENSE' || baseUpper === 'README' || baseUpper === 'DOCKERFILE';

  if (isImage || isVideo) {
    return {
      ok: true,
      document: {
        kind: isImage ? 'image' : 'video',
        name: resolved.name,
        path: resolved.path,
        size: resolved.size,
        mimeType,
        downloadUrl,
        lineAnchor: resolved.lineAnchor,
        content: null,
        truncated: false,
      },
    };
  }

  if (!isMarkdown && !codeLang && !isText) {
    return {
      ok: true,
      document: {
        kind: 'binary',
        name: resolved.name,
        path: resolved.path,
        size: resolved.size,
        mimeType,
        downloadUrl,
        lineAnchor: resolved.lineAnchor,
        content: null,
        truncated: false,
      },
    };
  }

  const readLen = Math.min(resolved.size, MAX_TEXT_READ_BYTES);
  const buf = Buffer.alloc(readLen);
  const fd = fs.openSync(resolved.path, 'r');
  try {
    fs.readSync(fd, buf, 0, readLen, 0);
  } finally {
    fs.closeSync(fd);
  }

  return {
    ok: true,
    document: {
      kind: isMarkdown ? 'markdown' : codeLang ? 'code' : 'text',
      language: codeLang,
      name: resolved.name,
      path: resolved.path,
      size: resolved.size,
      mimeType,
      downloadUrl,
      lineAnchor: resolved.lineAnchor,
      content: buf.toString('utf8'),
      truncated: resolved.size > MAX_TEXT_READ_BYTES,
    },
  };
}

export function resolveRawFileDownload(rawInput, { workspaceRoots = [], brainDir = null } = {}) {
  const resolved = resolveSafeReadablePath(rawInput, { workspaceRoots, brainDir });
  if (!resolved.ok) return resolved;
  if (resolved.size > MAX_RAW_DOWNLOAD_BYTES) {
    return { ok: false, status: 413, code: 'PAYLOAD_TOO_LARGE', message: 'File exceeds 50 MB download limit' };
  }
  const ext = path.extname(resolved.name).toLowerCase();
  return {
    ok: true,
    path: resolved.path,
    name: resolved.name,
    size: resolved.size,
    mimeType: MIME_MAP[ext] || 'application/octet-stream',
  };
}
