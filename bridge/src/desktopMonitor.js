import fs from 'node:fs';
import path from 'node:path';

const MAX_TRANSCRIPT_BYTES = 2 * 1024 * 1024; // 2 MB cap per read for responsiveness
const DEFAULT_DESKTOP_TITLE = '桌面会话';
const DEFAULT_PREVIEW_FALLBACK = '点击查看对话详情';
const MAX_TITLE_CHARS = 36;
const MAX_PREVIEW_CHARS = 140;
const DEFAULT_METADATA_CACHE_TTL_MS = 15_000;
const LIST_CONVERSATIONS_TIMEOUT_MS = 2500;

const DESKTOP_CONV_ID_RE = /^[A-Za-z0-9_-]+$/;
const DESKTOP_MEDIA_FILENAME_RE = /^[A-Za-z0-9._-]+$/;

const IGNORED_PATH_SEGMENTS = new Set([
  '.gemini',
  '.codex',
  '.vscode',
  '.antigravity',
  'node_modules',
]);

const IGNORED_WIN_ROOT_SEGMENTS = new Set([
  'windows',
  'program files',
  'program files (x86)',
  'programdata',
  'system volume information',
  '$recycle.bin',
  'recovery',
]);

function normalizePathKey(p) {
  const resolved = path.resolve(p);
  return process.platform === 'win32' ? resolved.toLowerCase() : resolved;
}

/**
 * Decodes a `file:///...` URI (including Windows percent-encoded drive letters like
 * `file:///d%3A/%E6%AF%94%E8%B5%9B...`) into a local filesystem path.
 */
export function decodeFileUriToPath(uri) {
  if (typeof uri !== 'string' || !uri.trim().toLowerCase().startsWith('file://')) {
    return null;
  }
  try {
    const parsed = new URL(uri.trim());
    if (parsed.protocol !== 'file:') return null;
    let decoded = decodeURIComponent(parsed.pathname || '');
    if (!decoded) return null;
    // Windows drive URI: /d:/foo/bar -> D:\foo\bar
    if (/^\/[A-Za-z]:[\\/]/.test(decoded)) {
      decoded = decoded.slice(1);
      decoded = decoded[0].toUpperCase() + decoded.slice(1);
      return path.win32.normalize(decoded.replace(/\//g, '\\'));
    }
    return path.normalize(decoded);
  } catch {
    return null;
  }
}

/**
 * Infers the top-level project directory from a decoded file/directory path.
 * Skips internal agent/tool dot-directories (`.gemini`, `.codex`, `AppData\Roaming\Antigravity`).
 */
export function inferProjectRootFromPath(
  fsPath,
  { knownRoots = [], requireExists = true } = {}
) {
  if (!fsPath || typeof fsPath !== 'string') return null;
  const raw = fsPath.trim();
  if (!raw) return null;

  const isWinPath = /^[A-Za-z]:[\\/]/.test(raw);
  const normalized = isWinPath
    ? path.win32.normalize(raw.replace(/\//g, '\\'))
    : path.normalize(raw);

  // 1. Check against known registered workspace roots first
  for (const root of knownRoots) {
    if (!root || typeof root !== 'string') continue;
    const normRoot = isWinPath
      ? path.win32.normalize(root.replace(/\//g, '\\'))
      : path.normalize(root);
    const cmpPath = isWinPath ? normalized.toLowerCase() : normalized;
    const cmpRoot = isWinPath ? normRoot.toLowerCase() : normRoot;
    const sep = isWinPath ? '\\' : '/';
    if (cmpPath === cmpRoot || cmpPath.startsWith(cmpRoot.endsWith(sep) ? cmpRoot : cmpRoot + sep)) {
      return normRoot;
    }
  }

  // 2. Reject internal hidden/system directories
  const segments = normalized.split(/[\\/]+/).filter(Boolean);
  for (const seg of segments) {
    if (IGNORED_PATH_SEGMENTS.has(seg.toLowerCase())) {
      return null;
    }
  }
  if (/appdata[\\/]roaming[\\/]antigravity/i.test(normalized)) {
    return null;
  }

  let candidate = null;
  if (isWinPath) {
    const drive = `${segments[0].toUpperCase()}\\`;
    const rest = segments.slice(1);
    if (rest.length === 0) return null;

    const firstLower = rest[0].toLowerCase();
    if (IGNORED_WIN_ROOT_SEGMENTS.has(firstLower) || rest[0].startsWith('.')) {
      return null;
    }

    if (firstLower === 'temp' || firstLower === 'tmp') {
      // <Drive>:\temp\<tmpRoot>\<projDir>\... (used in automated tests; never treat bare \temp as a project)
      if (rest.length >= 3 && !rest[2].startsWith('.')) {
        candidate = path.win32.join(drive, rest[0], rest[1], rest[2]);
      } else {
        return null;
      }
    } else if (firstLower === 'users') {
      // C:\Users\<user>\<topDir>
      if (rest.length < 3) return null;
      const topDir = rest[2];
      const topLower = topDir.toLowerCase();
      if (topDir.startsWith('.')) return null;
      if (topLower === 'appdata') {
        // Only allow AppData\Local\Temp\<tmpRoot>\<projDir> (e.g. automated tests)
        if (
          rest.length >= 6 &&
          rest[3].toLowerCase() === 'local' &&
          rest[4].toLowerCase() === 'temp'
        ) {
          candidate = path.win32.join(drive, 'Users', rest[1], 'AppData', 'Local', 'Temp', rest[5], rest[6] || '');
          if (rest.length < 7) {
            candidate = path.win32.join(drive, 'Users', rest[1], 'AppData', 'Local', 'Temp', rest[5]);
          }
        } else {
          return null;
        }
      } else if (
        ['desktop', 'documents', 'downloads', 'projects', 'workspace', 'workspaces'].includes(topLower) &&
        rest.length >= 4 &&
        !rest[3].startsWith('.')
      ) {
        candidate = path.win32.join(drive, 'Users', rest[1], topDir, rest[3]);
      } else {
        candidate = path.win32.join(drive, 'Users', rest[1], topDir);
      }
    } else {
      // Top-level drive project folder: e.g. D:\反重力手机端, D:\比赛提交文件, D:\antigravity_workspace
      candidate = path.win32.join(drive, rest[0]);
    }
  } else {
    // POSIX path: prefer directory (dirname if it looks like a file)
    if (segments.length < 2) return null;
    if (segments[0] === 'home' && segments.length >= 3) {
      if (segments[2].startsWith('.')) return null;
      candidate = `/${segments[0]}/${segments[1]}/${segments[2]}`;
    } else {
      candidate = path.extname(normalized) ? path.dirname(normalized) : normalized;
    }
  }

  if (!candidate) return null;

  if (requireExists) {
    try {
      if (!fs.existsSync(candidate) || !fs.statSync(candidate).isDirectory()) {
        return null;
      }
    } catch {
      return null;
    }
  }

  return candidate;
}

/**
 * Parses `%APPDATA%\Antigravity\app_storage.json` (`aux-pane-v2-session`) to infer
 * the top-level project directory for each Desktop conversation ID.
 */
export function parseAppStorageConversationPaths(
  appStoragePath,
  { knownRoots = [], requireExists = true } = {}
) {
  const result = new Map();
  if (!appStoragePath || typeof appStoragePath !== 'string' || !fs.existsSync(appStoragePath)) {
    return result;
  }

  let parsed;
  try {
    const raw = fs.readFileSync(appStoragePath, 'utf8');
    parsed = JSON.parse(raw);
  } catch {
    return result;
  }

  if (!parsed || typeof parsed !== 'object') return result;

  let aux = parsed['aux-pane-v2-session'];
  if (typeof aux === 'string') {
    try {
      aux = JSON.parse(aux);
    } catch {
      aux = null;
    }
  }
  const panes = aux?.conversationPanes;
  if (!panes || typeof panes !== 'object') return result;

  const collectUris = (node, out) => {
    if (!node || typeof node !== 'object') return;
    if (Array.isArray(node)) {
      for (const item of node) collectUris(item, out);
      return;
    }
    for (const [key, value] of Object.entries(node)) {
      if ((key === 'fileUri' || key === 'directoryUri') && typeof value === 'string') {
        out.push(value);
      } else if (typeof value === 'object' && value !== null) {
        collectUris(value, out);
      }
    }
  };

  for (const [convId, pane] of Object.entries(panes)) {
    if (!isValidDesktopConvId(convId)) continue;
    const uris = [];
    collectUris(pane, uris);
    if (uris.length === 0) continue;

    const counts = new Map(); // normKey -> { path, count }
    for (const uri of uris) {
      const decoded = decodeFileUriToPath(uri);
      if (!decoded) continue;
      const root = inferProjectRootFromPath(decoded, { knownRoots, requireExists });
      if (!root) continue;
      const key = process.platform === 'win32' ? root.toLowerCase() : root;
      const prev = counts.get(key) || { path: root, count: 0 };
      prev.count += 1;
      counts.set(key, prev);
    }

    let best = null;
    for (const entry of counts.values()) {
      if (!best || entry.count > best.count) {
        best = entry;
      }
    }
    if (best) {
      result.set(convId, best.path);
    }
  }

  return result;
}

export const DESKTOP_MEDIA_MIME_TYPES = Object.freeze({
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.png': 'image/png',
  '.webp': 'image/webp',
  '.gif': 'image/gif',
});

export function isValidDesktopConvId(convId) {
  return typeof convId === 'string' && DESKTOP_CONV_ID_RE.test(convId);
}

export function getDesktopMediaMimeType(filename) {
  if (typeof filename !== 'string') return null;
  const ext = path.extname(filename).toLowerCase();
  return DESKTOP_MEDIA_MIME_TYPES[ext] || null;
}

export function isValidDesktopMediaFilename(filename) {
  if (typeof filename !== 'string' || !filename) return false;
  if (!DESKTOP_MEDIA_FILENAME_RE.test(filename)) return false;
  if (filename.includes('..') || filename.startsWith('.')) return false;
  if (path.basename(filename) !== filename) return false;
  return Boolean(getDesktopMediaMimeType(filename));
}

function isPathInsideDir(childPath, parentDir) {
  const normChild = process.platform === 'win32' ? childPath.toLowerCase() : childPath;
  const normParent = process.platform === 'win32' ? parentDir.toLowerCase() : parentDir;
  const prefix = normParent.endsWith(path.sep) ? normParent : `${normParent}${path.sep}`;
  return normChild.startsWith(prefix);
}

/**
 * Strictly validates and resolves a desktop uploaded image file inside
 * `<brainDir>/<convId>/.user_uploaded/<filename>` using realpath containment checks.
 */
export function resolveDesktopMediaFile(brainDir, convId, filename) {
  if (!isValidDesktopConvId(convId)) {
    return { ok: false, status: 400, code: 'BAD_REQUEST', message: 'Invalid conversation id' };
  }
  if (!isValidDesktopMediaFilename(filename)) {
    return { ok: false, status: 400, code: 'BAD_REQUEST', message: 'Invalid media filename' };
  }
  if (!brainDir || !fs.existsSync(brainDir)) {
    return { ok: false, status: 404, code: 'NOT_FOUND', message: 'Media file not found' };
  }

  let realBrainDir;
  try {
    realBrainDir = fs.realpathSync(brainDir);
  } catch {
    return { ok: false, status: 404, code: 'NOT_FOUND', message: 'Media file not found' };
  }

  const uploadDir = path.join(realBrainDir, convId, '.user_uploaded');
  if (!fs.existsSync(uploadDir)) {
    return { ok: false, status: 404, code: 'NOT_FOUND', message: 'Media file not found' };
  }

  let realUploadDir;
  try {
    realUploadDir = fs.realpathSync(uploadDir);
  } catch {
    return { ok: false, status: 404, code: 'NOT_FOUND', message: 'Media file not found' };
  }

  if (!isPathInsideDir(realUploadDir, realBrainDir)) {
    return { ok: false, status: 403, code: 'FORBIDDEN', message: 'Media path escapes brain directory' };
  }

  const candidate = path.join(realUploadDir, filename);
  if (!fs.existsSync(candidate)) {
    return { ok: false, status: 404, code: 'NOT_FOUND', message: 'Media file not found' };
  }

  let realFile;
  let stat;
  try {
    realFile = fs.realpathSync(candidate);
    stat = fs.statSync(realFile);
  } catch {
    return { ok: false, status: 404, code: 'NOT_FOUND', message: 'Media file not found' };
  }

  if (!isPathInsideDir(realFile, realUploadDir) || !isPathInsideDir(realFile, realBrainDir)) {
    return { ok: false, status: 403, code: 'FORBIDDEN', message: 'Media path escapes upload directory' };
  }

  if (!stat.isFile()) {
    return { ok: false, status: 404, code: 'NOT_FOUND', message: 'Media file not found' };
  }

  const mimeType = getDesktopMediaMimeType(filename);
  if (!mimeType) {
    return { ok: false, status: 400, code: 'BAD_REQUEST', message: 'Unsupported media type' };
  }

  return {
    ok: true,
    filePath: realFile,
    size: stat.size,
    mimeType,
    filename,
  };
}

const ADDITIONAL_METADATA_BLOCK_RE = /<ADDITIONAL_METADATA\b[^>]*>([\s\S]*?)(?:<\/ADDITIONAL_METADATA>|$)/gi;

/**
 * Extracts verified uploaded image attachments referenced in `<ADDITIONAL_METADATA>`
 * for a given desktop conversation, validating existence inside `<brainDir>/<convId>/.user_uploaded/`.
 */
export function extractUploadedAttachments(rawContent, { brainDir, convId } = {}) {
  const raw = safeString(rawContent, '');
  if (!raw || !brainDir || !isValidDesktopConvId(convId)) return [];

  const metaBlocks = [...raw.matchAll(ADDITIONAL_METADATA_BLOCK_RE)].map((m) => m[1] || '');
  const searchSource = metaBlocks.length > 0 ? metaBlocks.join('\n') : raw;
  const lines = searchSource.split(/\r?\n/);

  const seen = new Set();
  const attachments = [];

  for (const line of lines) {
    const trimmed = line.trim();
    if (!trimmed) continue;
    const match = /(?:^[-*]\s+)?(?:[A-Za-z]:)?[^\r\n]*?[\\/]\.user_uploaded[\\/](.+)$/.exec(trimmed);
    if (!match) continue;

    const candidateName = match[1].trim().replace(/^['"`]|['"`]$/g, '');
    if (!isValidDesktopMediaFilename(candidateName)) continue;

    const dedupeKey = process.platform === 'win32' ? candidateName.toLowerCase() : candidateName;
    if (seen.has(dedupeKey)) continue;

    const resolved = resolveDesktopMediaFile(brainDir, convId, candidateName);
    if (!resolved.ok) continue;

    seen.add(dedupeKey);
    attachments.push({
      id: `att_${convId}_${attachments.length + 1}`,
      name: resolved.filename,
      url: `/api/desktop/media/${convId}/${resolved.filename}`,
      mimeType: resolved.mimeType,
    });
  }

  return attachments;
}

const INTERNAL_WORKER_PROMPT_PATTERNS = [
  /<swarm_worker\b[^>]*>[\s\S]*<\/swarm_worker>/i,
  /^\s*<swarm_worker\b/i,
  /^\s*You have just started\.\s+Your assignment\s+\(recorded on the board as #\d+/i,
  /^\s*\[(?:swarm|board)\]\s/i,
  /^\s*\[Message\]\s+timestamp=/i,
  /^\s*You are [a-z0-9_-]+,\s+one agent in a swarm working together on one task\./i,
];

const WRAPPER_BLOCK_TAGS = [
  'ADDITIONAL_METADATA',
  'SYSTEM_MESSAGE',
  'USER_SETTINGS_CHANGE',
  'EPHEMERAL_MESSAGE',
];

const ALL_RESIDUAL_WRAPPER_TAGS = [
  'USER_REQUEST',
  'SKILL',
  ...WRAPPER_BLOCK_TAGS,
];

const SYSTEM_PREAMBLE_RE =
  /The following is a <SYSTEM_MESSAGE> not actually sent by the user\.[^\n]*\n*(?:<SYSTEM_MESSAGE\b[^>]*>[\s\S]*?<\/SYSTEM_MESSAGE>)?/gi;

const STANDALONE_SYSTEM_PREAMBLE_RE =
  /(?:^|\n)The following is a <SYSTEM_MESSAGE> not actually sent by the user\.[^\n]*\n*(?:<SYSTEM_MESSAGE\b[^>]*>[\s\S]*?<\/SYSTEM_MESSAGE>)?/gi;

const PAIRED_WRAPPER_BLOCKS_RE = new RegExp(
  `<(?:${WRAPPER_BLOCK_TAGS.join('|')})\\b[^>]*>[\\s\\S]*?<\\/(?:${WRAPPER_BLOCK_TAGS.join('|')})>`,
  'gi'
);

const UNCLOSED_WRAPPER_BLOCKS_RE = new RegExp(
  `<(?:${WRAPPER_BLOCK_TAGS.join('|')})\\b[^>]*>[\\s\\S]*$`,
  'gi'
);

const STANDALONE_WRAPPER_BLOCKS_RE = new RegExp(
  `(?:^|\\n)<(?:${WRAPPER_BLOCK_TAGS.join('|')})\\b[^>]*>[\\s\\S]*?<\\/(?:${WRAPPER_BLOCK_TAGS.join('|')})>(?=\\s*(?:\\n|$))`,
  'gi'
);

const RESIDUAL_WRAPPER_TAG_RE = new RegExp(
  `<\\/?(?:${ALL_RESIDUAL_WRAPPER_TAGS.join('|')})\\b[^>]*>`,
  'gi'
);

const USER_REQUEST_BLOCK_RE = /<USER_REQUEST\b[^>]*>([\s\S]*?)<\/USER_REQUEST>/gi;

function safeString(value, fallback = '') {
  if (typeof value === 'string') return value;
  if (value === null || value === undefined) return fallback;
  try {
    return JSON.stringify(value);
  } catch {
    return fallback;
  }
}

function normalizeWhitespace(text) {
  return text
    .replace(/\r\n?/g, '\n')
    .replace(/[ \t]+\n/g, '\n')
    .replace(/\n{3,}/g, '\n\n')
    .trim();
}

function stripUserWrapperNoise(text) {
  return normalizeWhitespace(
    text
      .replace(SYSTEM_PREAMBLE_RE, '')
      .replace(PAIRED_WRAPPER_BLOCKS_RE, '')
      .replace(UNCLOSED_WRAPPER_BLOCKS_RE, '')
      .replace(RESIDUAL_WRAPPER_TAG_RE, '')
  );
}

function extractUploadedImageCount(rawText) {
  const match = rawText.match(/The user has uploaded\s+(\d+)\s+image\(s\):/i);
  if (!match) return 0;
  const count = Number.parseInt(match[1], 10);
  return Number.isFinite(count) && count > 0 ? count : 0;
}

/**
 * Cleans Antigravity Desktop transcript content by extracting human text from
 * `<USER_REQUEST>` blocks and stripping system/metadata XML wrappers.
 */
export function cleanTranscriptMessage(rawContent, { role = 'user', hasAttachments = false } = {}) {
  const raw = safeString(rawContent, '').replace(/\r\n?/g, '\n');
  if (!raw.trim()) return '';

  if (role === 'assistant') {
    const cleaned = raw
      .replace(STANDALONE_SYSTEM_PREAMBLE_RE, '\n')
      .replace(STANDALONE_WRAPPER_BLOCKS_RE, '\n');
    return normalizeWhitespace(cleaned);
  }

  const uploadedImages = extractUploadedImageCount(raw);
  const requestMatches = [...raw.matchAll(USER_REQUEST_BLOCK_RE)];

  if (requestMatches.length > 0) {
    const extracted = requestMatches
      .map((match) => stripUserWrapperNoise(match[1] || ''))
      .filter(Boolean)
      .join('\n\n');

    if (extracted) {
      return extracted;
    }

    if (hasAttachments) {
      return '';
    }
    if (uploadedImages > 0) {
      return `[上传了 ${uploadedImages} 张图片]`;
    }
    if (/The user has approved this document\./i.test(raw)) {
      return '[已批准文档]';
    }
    return '';
  }

  const cleaned = stripUserWrapperNoise(raw);
  if (cleaned) {
    return cleaned;
  }

  if (hasAttachments) {
    return '';
  }
  if (uploadedImages > 0) {
    return `[上传了 ${uploadedImages} 张图片]`;
  }
  return '';
}

function extractTitleLine(cleanedContent) {
  const lines = cleanedContent
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter(Boolean);

  if (lines.length === 0) return '';

  // Prefer the first line that is not purely an `@[path]` attachment token
  let chosen = lines.find((line) => !/^@\[[^\]]+\]$/.test(line)) || '';

  if (!chosen) {
    // Only attachment tokens exist; extract a readable filename when possible
    const firstAttachment = lines[0].match(/^@\[([^\]]+)\]$/);
    if (firstAttachment) {
      const inner = firstAttachment[1].trim();
      if (inner.toLowerCase() !== 'quote') {
        const base = path.basename(inner.replace(/\\/g, '/'));
        chosen = base || inner;
      }
    }
  } else {
    // Strip leading `@[path]` tokens when followed by actual human text on the same line
    const withoutLeadingAttachments = chosen.replace(/^(?:@\[[^\]]+\]\s*)+/, '').trim();
    if (withoutLeadingAttachments) {
      chosen = withoutLeadingAttachments;
    }
  }

  // Strip leading markdown heading / quote / bullet markers for crisp titles
  chosen = chosen
    .replace(/^(?:#{1,6}\s+|>\s+|[-*+]\s+)/, '')
    .replace(/\s+/g, ' ')
    .trim();

  return chosen;
}

function isLowSignalTitleLine(line) {
  return (
    /^\/[a-zA-Z0-9_-]+$/.test(line) ||
    /^\[上传了 \d+ 张图片\]$/.test(line) ||
    line === '[已批准文档]'
  );
}

function truncateTitle(text, maxChars = MAX_TITLE_CHARS) {
  const chars = Array.from(text);
  if (chars.length <= maxChars) return text;
  return `${chars.slice(0, Math.max(1, maxChars - 1)).join('').trimEnd()}…`;
}

/**
 * Derives a crisp, human-readable title from the first non-empty cleaned user message.
 */
export function deriveTitleFromMessages(messages, maxChars = MAX_TITLE_CHARS) {
  let fallbackCandidate = '';

  for (const msg of messages) {
    if (!msg || msg.role !== 'user') continue;
    const cleaned = cleanTranscriptMessage(msg.content, { role: 'user' });
    if (!cleaned) {
      if (!fallbackCandidate && Array.isArray(msg.attachments) && msg.attachments.length > 0) {
        fallbackCandidate = `[上传了 ${msg.attachments.length} 张图片]`;
      }
      continue;
    }

    const line = extractTitleLine(cleaned);
    if (!line) continue;

    if (!fallbackCandidate) {
      fallbackCandidate = line;
    }

    if (!isLowSignalTitleLine(line)) {
      return truncateTitle(line, maxChars);
    }
  }

  if (fallbackCandidate) {
    return truncateTitle(fallbackCandidate, maxChars);
  }

  return DEFAULT_DESKTOP_TITLE;
}

/**
 * Detects whether a prompt string belongs to an internal swarm worker or subagent
 * rather than a genuine human user turn.
 */
export function isInternalWorkerPrompt(text) {
  const raw = safeString(text, '');
  if (!raw.trim()) return false;
  return INTERNAL_WORKER_PROMPT_PATTERNS.some((pattern) => pattern.test(raw));
}

/**
 * Formats visible message content into a crisp plain-text preview line by stripping
 * markdown links, emphasis, code fences/backticks, and heading/list markers.
 */
export function formatPreviewText(rawText, maxChars = MAX_PREVIEW_CHARS) {
  const text = safeString(rawText, '').replace(/\r\n?/g, '\n');
  if (!text.trim()) return '';

  const plain = text
    // Remove fenced code block markers while preserving readable content
    .replace(/```[a-zA-Z0-9_+-]*\n?/g, ' ')
    .replace(/```/g, ' ')
    // Markdown images ![alt](url) -> alt
    .replace(/!\[([^\]]*)\]\((?:[^()\n]+|\([^)\n]*\))+\)/g, '$1')
    // Markdown links [label](url) -> label
    .replace(/\[([^\]]+)\]\((?:[^()\n]+|\([^)\n]*\))+\)/g, '$1')
    // Inline code `code` -> code
    .replace(/`+([^`\n]+?)`+/g, '$1')
    .replace(/`/g, '')
    // Bold / italic / strikethrough (preserve snake_case identifiers)
    .replace(/\*\*\*([^*\n]+?)\*\*\*/g, '$1')
    .replace(/\*\*([^*\n]+?)\*\*/g, '$1')
    .replace(/__([^_\n]+?)__/g, '$1')
    .replace(/~~([^~\n]+?)~~/g, '$1')
    .replace(
      /(^|[\s「『（(“"'‘—–-])\*([^*\n]+?)\*(?=$|[\s」』）)”"'’.,!?;:，。！？；：—–-])/g,
      '$1$2'
    )
    // Strip leading markdown heading / blockquote / bullet prefixes
    .replace(/^[ \t]*(?:#{1,6}\s+|>\s?|[-*+]\s+)/gm, '')
    .replace(/\s+/g, ' ')
    .trim();

  if (!plain) return '';
  return truncateTitle(plain, maxChars);
}

/**
 * Derives a human-friendly session preview from visible message content ONLY.
 * Never uses internal `thinking`: prefers latest visible assistant `content`,
 * then latest cleaned user message, falling back to "点击查看对话详情".
 */
export function derivePreviewFromMessages(messages, maxChars = MAX_PREVIEW_CHARS) {
  for (let i = messages.length - 1; i >= 0; i -= 1) {
    const msg = messages[i];
    if (!msg || msg.role !== 'assistant') continue;
    const preview = formatPreviewText(msg.content, maxChars);
    if (preview) return preview;
  }

  for (let i = messages.length - 1; i >= 0; i -= 1) {
    const msg = messages[i];
    if (!msg || msg.role !== 'user') continue;
    const cleaned = cleanTranscriptMessage(msg.content, { role: 'user' });
    const preview = formatPreviewText(cleaned, maxChars);
    if (preview) return preview;
    if (Array.isArray(msg.attachments) && msg.attachments.length > 0) {
      return `[上传了 ${msg.attachments.length} 张图片]`;
    }
  }

  return DEFAULT_PREVIEW_FALLBACK;
}

const COMMAND_RESULT_RE =
  /(?:^|\n)(?:Command exited with code -?\d+\.?|Command output:|No output from the command\.?|Tool is running as a background task\b)/i;

function unquoteArgString(value) {
  if (typeof value !== 'string') return '';
  const trimmed = value.trim();
  if (!trimmed) return '';
  if (trimmed.length >= 2 && trimmed.startsWith('"') && trimmed.endsWith('"')) {
    try {
      const parsed = JSON.parse(trimmed);
      if (typeof parsed === 'string') return parsed.trim();
    } catch {
      // Keep original trimmed string if not valid JSON string
    }
  }
  return trimmed;
}

function isRunCommandToolName(name) {
  if (typeof name !== 'string') return false;
  const lower = name.trim().toLowerCase();
  return lower === 'run_command' || lower.endsWith(':run_command');
}

function extractRunCommandFromToolCall(tc) {
  const args = tc?.args ?? tc?.arguments ?? {};
  const command =
    unquoteArgString(args.CommandLine) ||
    unquoteArgString(args.command) ||
    unquoteArgString(args.toolSummary) ||
    'run_command';
  const cwd = unquoteArgString(args.Cwd || args.cwd || '');
  return { command, cwd };
}

function parseCommandResultContent(rawOutput) {
  const normalized = safeString(rawOutput, '').replace(/\r\n?/g, '\n');
  if (!normalized.trim() || !COMMAND_RESULT_RE.test(normalized)) {
    return { isCommandResult: false };
  }

  const createdMatches = [...normalized.matchAll(/^Created At:\s*(.+)$/gim)];
  const completedMatches = [...normalized.matchAll(/^Completed At:\s*(.+)$/gim)];
  const startedAt = createdMatches.length > 0 ? createdMatches[0][1].trim() : null;
  const completedAt =
    completedMatches.length > 0 ? completedMatches[completedMatches.length - 1][1].trim() : null;

  // Strip leading duplicated Created At / Completed At headers
  const body = normalized.replace(/^(?:(?:Created At|Completed At):[^\n]*\n)+/i, '').trim();

  const exitMatch = body.match(/(?:^|\n)Command exited with code (-?\d+)\.?/i);
  const exitCode = exitMatch ? Number.parseInt(exitMatch[1], 10) : 0;
  const isBackground = /^Tool is running as a background task\b/i.test(body);

  let taskDescription = null;
  const descMatch = body.match(/^Task Description:\s*(.+)$/im);
  if (descMatch) {
    taskDescription = descMatch[1].trim();
  }

  let output = '';
  const outputMarker = /(?:^|\n)Command output:\n?/i.exec(body);
  if (outputMarker) {
    output = body.slice(outputMarker.index + outputMarker[0].length).trimEnd();
  } else if (/(?:^|\n)No output from the command\.?(?:\n|$)/i.test(body)) {
    output = '';
  } else if (isBackground) {
    output = body;
  } else {
    output = body.replace(/^Command exited with code -?\d+\.?\n*/i, '').trimEnd();
  }

  const status = isBackground ? 'running' : exitCode !== 0 ? 'failed' : 'completed';
  const stdout = exitCode !== 0 ? '' : output.slice(0, 8000);
  const stderr = exitCode !== 0 ? output.slice(0, 4000) : '';

  return {
    isCommandResult: true,
    exitCode,
    stdout,
    stderr,
    status,
    startedAt,
    completedAt,
    taskDescription,
  };
}

/**
 * Parses a single Antigravity Desktop transcript.jsonl file safely.
 * Tolerates malformed lines, missing fields, and partial writes.
 */
export function parseTranscriptFile(sessionId, transcriptPath, { brainDir } = {}) {
  const resolvedBrainDir =
    brainDir || path.resolve(path.dirname(transcriptPath), '..', '..', '..');
  let stat;
  try {
    stat = fs.statSync(transcriptPath);
  } catch {
    return null;
  }

  let raw = '';
  try {
    if (stat.size <= MAX_TRANSCRIPT_BYTES) {
      raw = fs.readFileSync(transcriptPath, 'utf8');
    } else {
      // Read the tail slice when transcript is huge
      const fd = fs.openSync(transcriptPath, 'r');
      try {
        const buf = Buffer.alloc(MAX_TRANSCRIPT_BYTES);
        fs.readSync(fd, buf, 0, MAX_TRANSCRIPT_BYTES, stat.size - MAX_TRANSCRIPT_BYTES);
        raw = buf.toString('utf8');
        const firstNewline = raw.indexOf('\n');
        if (firstNewline >= 0) raw = raw.slice(firstNewline + 1);
      } finally {
        fs.closeSync(fd);
      }
    }
  } catch {
    return null;
  }

  const messages = [];
  const terminalEntries = [];
  const pendingRunCommands = [];
  let createdAt = stat.birthtime?.toISOString?.() || stat.mtime.toISOString();
  let updatedAt = stat.mtime.toISOString();
  let hasCreatedAt = false;
  let hasGenuineUserTurn = false;
  let model = null;
  let lastStatus = 'idle';
  let usageInputTokens = 0;
  let usageCacheReadTokens = 0;
  let usageOutputTokens = 0;

  const lines = raw.split(/\r?\n/);
  let msgIdx = 0;

  for (const line of lines) {
    const trimmed = line.trim();
    if (!trimmed) continue;

    let entry;
    try {
      entry = JSON.parse(trimmed);
    } catch {
      // Gracefully skip malformed JSONL lines
      continue;
    }
    if (!entry || typeof entry !== 'object') continue;

    const ts = typeof entry.created_at === 'string' ? entry.created_at : updatedAt;
    if (!hasCreatedAt && typeof entry.created_at === 'string') {
      createdAt = entry.created_at;
      hasCreatedAt = true;
    }
    if (typeof entry.created_at === 'string') {
      updatedAt = entry.created_at;
    }

    const source = String(entry.source || '').toUpperCase();
    const type = String(entry.type || '').toUpperCase();
    const status = String(entry.status || '').toUpperCase();

    if (status === 'RUNNING' || status === 'PENDING' || status === 'IN_PROGRESS') {
      lastStatus = 'running';
    } else if (status === 'ERROR' || status === 'FAILED') {
      lastStatus = 'error';
    } else if (status === 'COMPLETED' || status === 'DONE') {
      lastStatus = 'idle';
    }

    // Explicitly skip pure system / control entries so raw system XML never clutters chat
    if (
      source === 'SYSTEM' ||
      type === 'SYSTEM_MESSAGE' ||
      type === 'CHECKPOINT' ||
      type === 'ERROR_MESSAGE'
    ) {
      continue;
    }

    if (source === 'USER_EXPLICIT' || type === 'USER_INPUT') {
      const rawContent = safeString(entry.content || entry.text || '');
      const attachments = extractUploadedAttachments(rawContent, {
        brainDir: resolvedBrainDir,
        convId: sessionId,
      });
      const content = cleanTranscriptMessage(rawContent, {
        role: 'user',
        hasAttachments: attachments.length > 0,
      });
      if (
        (content || attachments.length > 0) &&
        !isInternalWorkerPrompt(rawContent) &&
        !isInternalWorkerPrompt(content)
      ) {
        hasGenuineUserTurn = true;
        msgIdx += 1;
        messages.push({
          id: `dmsg_${msgIdx}`,
          role: 'user',
          content,
          thinking: null,
          toolCalls: [],
          attachments,
          status: 'completed',
          createdAt: ts,
          updatedAt: ts,
        });
      }
    } else if (source === 'MODEL' && type === 'PLANNER_RESPONSE') {
      if (entry.model && typeof entry.model === 'string') {
        model = entry.model;
      }
      const stepIn = Number(entry.input_tokens);
      const stepCache = Number(entry.cache_read_tokens);
      const stepOut = Number(entry.output_tokens);
      if (Number.isFinite(stepIn) && stepIn > 0) usageInputTokens += Math.floor(stepIn);
      if (Number.isFinite(stepCache) && stepCache > 0) usageCacheReadTokens += Math.floor(stepCache);
      if (Number.isFinite(stepOut) && stepOut > 0) usageOutputTokens += Math.floor(stepOut);
      const toolCalls = Array.isArray(entry.tool_calls)
        ? entry.tool_calls.map((tc, idx) => {
            const toolName = String(tc.name || tc.tool || 'tool');
            if (isRunCommandToolName(toolName)) {
              const { command, cwd } = extractRunCommandFromToolCall(tc);
              pendingRunCommands.push({ command, cwd, startedAt: ts });
            }
            return {
              id: tc.id || `dtc_${msgIdx}_${idx}`,
              name: toolName,
              args: tc.args ?? tc.arguments ?? {},
              status: 'completed',
              output: null,
              error: null,
              startedAt: ts,
              completedAt: ts,
            };
          })
        : [];
      const content = cleanTranscriptMessage(safeString(entry.content || ''), { role: 'assistant' });
      const thinkingRaw = entry.thinking ? safeString(entry.thinking) : '';
      const thinking = thinkingRaw ? cleanTranscriptMessage(thinkingRaw, { role: 'assistant' }) || null : null;

      if (content || thinking || toolCalls.length > 0) {
        msgIdx += 1;
        messages.push({
          id: `dmsg_${msgIdx}`,
          role: 'assistant',
          content,
          thinking,
          toolCalls,
          attachments: [],
          status: status === 'RUNNING' ? 'streaming' : 'completed',
          createdAt: ts,
          updatedAt: ts,
        });
      }
    } else if (source === 'MODEL' && type === 'GENERIC') {
      // Attach tool output to the most recent assistant message's matching tool call if possible
      const outputText = safeString(entry.output ?? entry.content ?? entry.result ?? '');
      const command = entry.command || entry.args?.CommandLine || entry.args?.command || null;
      const lastAssistant = [...messages].reverse().find((m) => m.role === 'assistant');

      if (lastAssistant && lastAssistant.toolCalls.length > 0) {
        const pendingCall =
          lastAssistant.toolCalls.find((tc) => tc.output === null) ||
          lastAssistant.toolCalls[lastAssistant.toolCalls.length - 1];
        pendingCall.output = outputText.slice(0, 4000);
        if (entry.error) {
          pendingCall.status = 'error';
          pendingCall.error = safeString(entry.error);
        }
      }

      const hasExplicitTerminalFields = Boolean(
        command ||
          entry.stdout !== undefined ||
          entry.stderr !== undefined ||
          entry.exit_code !== undefined
      );

      if (hasExplicitTerminalFields) {
        const pending = pendingRunCommands.length > 0 ? pendingRunCommands.shift() : null;
        terminalEntries.push({
          id: `dterm_${terminalEntries.length + 1}`,
          command: command ? unquoteArgString(String(command)) : pending?.command || 'command',
          cwd: entry.cwd || pending?.cwd || '',
          stdout: safeString(entry.stdout ?? outputText).slice(0, 8000),
          stderr: safeString(entry.stderr ?? '').slice(0, 4000),
          exitCode: typeof entry.exit_code === 'number' ? entry.exit_code : 0,
          status:
            entry.error || (typeof entry.exit_code === 'number' && entry.exit_code !== 0)
              ? 'failed'
              : 'completed',
          startedAt: pending?.startedAt || ts,
          completedAt: ts,
          durationMs: 0,
        });
      } else {
        const parsedCmd = parseCommandResultContent(outputText);
        if (parsedCmd.isCommandResult) {
          const pending = pendingRunCommands.length > 0 ? pendingRunCommands.shift() : null;
          const startedAt = parsedCmd.startedAt || pending?.startedAt || ts;
          const completedAt = parsedCmd.completedAt || ts;
          const startMs = Date.parse(startedAt);
          const endMs = Date.parse(completedAt);
          const durationMs =
            Number.isFinite(startMs) && Number.isFinite(endMs) && endMs >= startMs
              ? endMs - startMs
              : 0;
          terminalEntries.push({
            id: `dterm_${terminalEntries.length + 1}`,
            command: pending?.command || parsedCmd.taskDescription || 'run_command',
            cwd: pending?.cwd || entry.cwd || '',
            stdout: parsedCmd.stdout,
            stderr: parsedCmd.stderr,
            exitCode: parsedCmd.exitCode,
            status: parsedCmd.status,
            startedAt,
            completedAt,
            durationMs,
          });
        }
      }
    }
  }

  // If transcript file was modified within the last 30 seconds and last status was running, treat as running
  const ageMs = Date.now() - stat.mtimeMs;
  const runState = lastStatus === 'running' && ageMs < 30_000 ? 'running' : lastStatus === 'error' ? 'error' : 'idle';

  const lastMessagePreview = derivePreviewFromMessages(messages);
  const isInternal = !hasGenuineUserTurn;
  const usageTotalTokens = usageInputTokens + usageCacheReadTokens + usageOutputTokens;
  const usageCacheDenom = usageInputTokens + usageCacheReadTokens;
  const usage =
    usageTotalTokens > 0
      ? {
          inputTokens: usageInputTokens,
          cacheReadTokens: usageCacheReadTokens,
          outputTokens: usageOutputTokens,
          totalTokens: usageTotalTokens,
          cacheHitRate:
            usageCacheDenom > 0
              ? Math.round((usageCacheReadTokens / usageCacheDenom) * 10_000) / 10_000
              : 0,
        }
      : null;

  return {
    summary: {
      id: `desktop_${sessionId}`,
      title: deriveTitleFromMessages(messages),
      source: 'desktop',
      readOnly: true,
      workspacePath: null,
      projectId: null,
      projectName: null,
      model,
      runState,
      createdAt,
      updatedAt,
      messageCount: messages.length,
      lastMessagePreview,
      usage,
    },
    messages,
    terminalEntries,
    isInternal,
  };
}

/**
 * Read-only monitor for Antigravity Desktop conversations stored in brain/<id>/.system_generated/logs/transcript.jsonl.
 * Also discovers real Desktop projects (workspaces) from `ConversationService/ListConversations`
 * and `%APPDATA%\Antigravity\app_storage.json` (`aux-pane-v2-session`).
 */
export class DesktopMonitor {
  constructor(brainDir, options = {}) {
    this.brainDir = brainDir;
    this.appStoragePath = options.appStoragePath || null;
    this.defaultWorkspacePath = options.defaultWorkspacePath || null;
    this.defaultProjectId = options.defaultProjectId || null;
    this.desktopApiAddress = String(options.desktopApiAddress || '').trim();
    this.desktopApiCsrfToken = String(options.desktopApiCsrfToken || '').trim();
    this.workspaceManager = options.workspaceManager || null;
    this.fetchImpl = options.fetchImpl || globalThis.fetch;
    this.cacheTtlMs = Math.max(1000, Number(options.cacheTtlMs) || DEFAULT_METADATA_CACHE_TTL_MS);
    this.requireProjectExists = options.requireProjectExists !== false;
    this.discoverProjects =
      options.discoverProjects !== undefined
        ? Boolean(options.discoverProjects)
        : Boolean(this.appStoragePath || (this.desktopApiAddress && this.desktopApiCsrfToken));

    this._lastMetadataRefreshMs = 0;
    this._refreshPromise = null;
    this._appStorageLoadedSync = false;
    this.conversationMeta = new Map(); // convId -> { projectId, title, runState }
    this.appStoragePaths = new Map(); // convId -> workspacePath
    this.projectWorkspaces = new Map(); // projectId -> workspacePath
    this.workspaceProjectIds = new Map(); // normalized workspacePath -> projectId

    if (this.defaultProjectId && this.defaultWorkspacePath) {
      this._bindProjectWorkspace(this.defaultProjectId, this.defaultWorkspacePath);
    }
  }

  _bindProjectWorkspace(projectId, workspacePath) {
    if (!workspacePath) return;
    const resolved = path.resolve(workspacePath);
    if (this.requireProjectExists) {
      try {
        if (!fs.existsSync(resolved) || !fs.statSync(resolved).isDirectory()) return;
      } catch {
        return;
      }
    }
    if (projectId) {
      this.projectWorkspaces.set(projectId, resolved);
      this.workspaceProjectIds.set(normalizePathKey(resolved), projectId);
    }
    if (this.workspaceManager && typeof this.workspaceManager.registerWorkspace === 'function') {
      this.workspaceManager.registerWorkspace(resolved, { projectId: projectId || null });
    }
  }

  _buildListConversationsUrl() {
    const base = /^https?:\/\//i.test(this.desktopApiAddress)
      ? this.desktopApiAddress.replace(/\/+$/, '')
      : `http://${this.desktopApiAddress.replace(/\/+$/, '')}`;
    return `${base}/product.v1.ConversationService/ListConversations`;
  }

  _loadAppStorageSync() {
    if (!this.discoverProjects || !this.appStoragePath) return;
    const knownRoots = Array.isArray(this.workspaceManager?.roots) ? this.workspaceManager.roots : [];
    const parsed = parseAppStorageConversationPaths(this.appStoragePath, {
      knownRoots,
      requireExists: this.requireProjectExists,
    });
    this.appStoragePaths = parsed;
    this._appStorageLoadedSync = true;
    for (const dirPath of parsed.values()) {
      this._bindProjectWorkspace(null, dirPath);
    }
  }

  /**
   * Refreshes Desktop conversation metadata (`ListConversations` + `app_storage.json`)
   * with a ~15s TTL cache. Gracefully falls back when Desktop is offline or in tests.
   */
  async refreshDesktopMetadata({ force = false } = {}) {
    if (!this.discoverProjects) return;
    const now = Date.now();
    if (!force && this._lastMetadataRefreshMs > 0 && now - this._lastMetadataRefreshMs < this.cacheTtlMs) {
      return;
    }
    if (this._refreshPromise) {
      return this._refreshPromise;
    }

    this._refreshPromise = (async () => {
      try {
        // 1. Parse app_storage.json for fileUri/directoryUri -> top-level project path
        this._loadAppStorageSync();

        // 2. Fetch ConversationService/ListConversations if env credentials are configured
        if (this.desktopApiAddress && this.desktopApiCsrfToken && typeof this.fetchImpl === 'function') {
          const controller = new AbortController();
          const timer = setTimeout(() => controller.abort(), LIST_CONVERSATIONS_TIMEOUT_MS);
          try {
            const res = await this.fetchImpl(this._buildListConversationsUrl(), {
              method: 'POST',
              headers: {
                'Content-Type': 'application/json',
                'Connect-Protocol-Version': '1',
                'x-antigravity-csrf-token': this.desktopApiCsrfToken,
              },
              body: JSON.stringify({ includeArchived: false }),
              signal: controller.signal,
            });
            if (res && res.ok) {
              const data = await res.json();
              const list = Array.isArray(data?.conversations) ? data.conversations : [];
              const nextMeta = new Map();
              for (const c of list) {
                const id = String(c?.id || '').trim();
                if (!id) continue;
                const projectId =
                  String(c?.metadata?.projectId || c?.projectId || '').trim() || null;
                const title = String(c?.annotations?.title || c?.title || '').trim() || null;
                const runState = String(c?.state?.runState || c?.runState || '').trim() || null;
                nextMeta.set(id, { projectId, title, runState });
              }
              this.conversationMeta = nextMeta;
            }
          } catch {
            // Gracefully ignore when Antigravity Desktop is offline or unreachable
          } finally {
            clearTimeout(timer);
          }
        }

        // 3. Infer projectId -> workspacePath mapping from defaultProjectId + app_storage voting
        if (this.defaultProjectId && this.defaultWorkspacePath) {
          this._bindProjectWorkspace(this.defaultProjectId, this.defaultWorkspacePath);
        }

        const votesByProject = new Map(); // projectId -> Map<normPath, { path, count }>
        for (const [convId, meta] of this.conversationMeta.entries()) {
          if (!meta.projectId) continue;
          const inferredDir = this.appStoragePaths.get(convId);
          if (!inferredDir) continue;
          let tally = votesByProject.get(meta.projectId);
          if (!tally) {
            tally = new Map();
            votesByProject.set(meta.projectId, tally);
          }
          const key = normalizePathKey(inferredDir);
          const prev = tally.get(key) || { path: inferredDir, count: 0 };
          prev.count += 1;
          tally.set(key, prev);
        }

        for (const [projectId, tally] of votesByProject.entries()) {
          let winner = null;
          for (const entry of tally.values()) {
            if (!winner || entry.count > winner.count) {
              winner = entry;
            }
          }
          if (winner) {
            this._bindProjectWorkspace(projectId, winner.path);
          }
        }
      } finally {
        this._lastMetadataRefreshMs = Date.now();
        this._refreshPromise = null;
      }
    })();

    return this._refreshPromise;
  }

  getProjectIdForWorkspace(workspacePath) {
    if (!workspacePath || typeof workspacePath !== 'string') return null;
    return this.workspaceProjectIds.get(normalizePathKey(workspacePath)) || null;
  }

  getWorkspaceForProjectId(projectId) {
    if (!projectId || typeof projectId !== 'string') return null;
    return this.projectWorkspaces.get(projectId) || null;
  }

  resolveProjectInfo(rawId) {
    if (this.discoverProjects && !this._appStorageLoadedSync && this.appStoragePath) {
      this._loadAppStorageSync();
    }
    const meta = this.conversationMeta.get(rawId) || null;
    let projectId = meta?.projectId || null;
    let workspacePath =
      (projectId ? this.projectWorkspaces.get(projectId) : null) ||
      this.appStoragePaths.get(rawId) ||
      null;

    if (!projectId && workspacePath) {
      projectId = this.getProjectIdForWorkspace(workspacePath);
    }
    const projectName = workspacePath ? path.basename(workspacePath) || workspacePath : null;
    return { projectId, projectName, workspacePath, meta };
  }

  _enrichSummary(rawId, summary) {
    const { projectId, projectName, workspacePath, meta } = this.resolveProjectInfo(rawId);
    let title = summary.title;
    if ((!title || title === DEFAULT_DESKTOP_TITLE) && meta?.title) {
      title = meta.title;
    }
    let runState = summary.runState;
    const upperState = String(meta?.runState || '').toUpperCase();
    if (
      upperState.includes('RUNNING') ||
      upperState.includes('IN_PROGRESS') ||
      upperState.includes('EXECUTING') ||
      upperState.includes('STREAMING')
    ) {
      runState = 'running';
    }
    return {
      ...summary,
      title,
      runState,
      workspacePath,
      projectId,
      projectName,
    };
  }

  _buildDeleteConversationUrl() {
    const base = /^https?:\/\//i.test(this.desktopApiAddress)
      ? this.desktopApiAddress.replace(/\/+$/, '')
      : `http://${this.desktopApiAddress.replace(/\/+$/, '')}`;
    return `${base}/product.v1.ConversationService/DeleteConversation`;
  }

  async deleteSession(sessionId) {
    if (!sessionId || !sessionId.startsWith('desktop_')) {
      return { ok: false, status: 400, code: 'BAD_REQUEST', message: 'Invalid desktop session id' };
    }
    const rawId = sessionId.slice('desktop_'.length);
    if (!rawId || !DESKTOP_CONV_ID_RE.test(rawId)) {
      return { ok: false, status: 400, code: 'BAD_REQUEST', message: 'Invalid desktop session id' };
    }
    const transcriptPath = this._findTranscriptPath(rawId);
    if (!transcriptPath) {
      return { ok: false, status: 404, code: 'NOT_FOUND', message: 'Desktop session not found' };
    }

    // 1. Notify Desktop ConversationService if available
    if (this.desktopApiAddress && this.desktopApiCsrfToken && typeof this.fetchImpl === 'function') {
      try {
        const controller = new AbortController();
        const timer = setTimeout(() => controller.abort(), LIST_CONVERSATIONS_TIMEOUT_MS);
        try {
          await this.fetchImpl(this._buildDeleteConversationUrl(), {
            method: 'POST',
            headers: {
              'Content-Type': 'application/json',
              'Connect-Protocol-Version': '1',
              'x-antigravity-csrf-token': this.desktopApiCsrfToken,
            },
            body: JSON.stringify({ id: rawId }),
            signal: controller.signal,
          });
        } finally {
          clearTimeout(timer);
        }
      } catch {
        // Proceed with local cleanup even if Desktop API is offline
      }
    }

    // 2. Remove local brain folder inside brainDir safely
    const targetDir = path.resolve(this.brainDir, rawId);
    const rootDir = path.resolve(this.brainDir);
    if (!targetDir.startsWith(rootDir + path.sep)) {
      return { ok: false, status: 403, code: 'FORBIDDEN', message: 'Path outside brain directory' };
    }
    fs.rmSync(targetDir, { recursive: true, force: true });
    this.conversationMeta.delete(rawId);
    this.appStoragePaths.delete(rawId);

    return { ok: true, data: { deleted: true, sessionId } };
  }

  _findTranscriptPath(rawId) {
    if (!this.brainDir || !fs.existsSync(this.brainDir)) return null;
    // Reject path traversal
    if (!rawId || rawId.includes('/') || rawId.includes('\\') || rawId.includes('..')) {
      return null;
    }
    const candidate = path.join(this.brainDir, rawId, '.system_generated', 'logs', 'transcript.jsonl');
    return fs.existsSync(candidate) ? candidate : null;
  }

  listSessions(limit = 30) {
    if (!this.brainDir || !fs.existsSync(this.brainDir)) return [];

    let entries;
    try {
      entries = fs.readdirSync(this.brainDir, { withFileTypes: true });
    } catch {
      return [];
    }

    const candidates = [];
    for (const dirent of entries) {
      if (!dirent.isDirectory()) continue;
      const transcriptPath = path.join(
        this.brainDir,
        dirent.name,
        '.system_generated',
        'logs',
        'transcript.jsonl'
      );
      try {
        const stat = fs.statSync(transcriptPath);
        if (stat.isFile()) {
          candidates.push({ rawId: dirent.name, transcriptPath, mtimeMs: stat.mtimeMs });
        }
      } catch {
        // Folder has no transcript.jsonl yet
      }
    }

    candidates.sort((a, b) => b.mtimeMs - a.mtimeMs);
    const summaries = [];
    for (const item of candidates) {
      if (summaries.length >= limit) break;
      const parsed = parseTranscriptFile(item.rawId, item.transcriptPath, {
        brainDir: this.brainDir,
      });
      if (!parsed || parsed.isInternal) continue;
      summaries.push(this._enrichSummary(item.rawId, parsed.summary));
    }
    return summaries;
  }

  getSession(sessionId) {
    if (!sessionId || !sessionId.startsWith('desktop_')) return null;
    const rawId = sessionId.slice('desktop_'.length);
    const transcriptPath = this._findTranscriptPath(rawId);
    if (!transcriptPath) return null;
    const parsed = parseTranscriptFile(rawId, transcriptPath, {
      brainDir: this.brainDir,
    });
    if (!parsed) return null;
    return {
      ...this._enrichSummary(rawId, parsed.summary),
      messages: parsed.messages,
    };
  }

  getTerminalEntries(sessionId, limit = 100) {
    if (!sessionId || !sessionId.startsWith('desktop_')) return null;
    const rawId = sessionId.slice('desktop_'.length);
    const transcriptPath = this._findTranscriptPath(rawId);
    if (!transcriptPath) return null;
    const parsed = parseTranscriptFile(rawId, transcriptPath, {
      brainDir: this.brainDir,
    });
    if (!parsed) return null;
    return parsed.terminalEntries.slice(-limit);
  }
}
