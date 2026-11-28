import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';

const execFileAsync = promisify(execFile);

const MAX_DIFF_BYTES = 512 * 1024;
const MAX_PREVIEW_BYTES = 200 * 1024;
const WATCH_DEBOUNCE_MS = 400;
const RECENT_FILES_MAX_DEPTH = 6;
const RECENT_FILES_LIMIT = 40;
const NON_GIT_BRANCH_LABEL = '最近修改';

const SKIP_DIRS = new Set([
  'node_modules',
  '.git',
  'build',
  '.gradle',
  '.idea',
  '.data',
  'dist',
  'out',
  'target',
  '__pycache__',
  '.venv',
]);

const SKIP_BINARY_EXTS = new Set([
  '.apk',
  '.jar',
  '.png',
  '.jpg',
  '.jpeg',
  '.webp',
  '.gif',
  '.zip',
  '.pdf',
  '.exe',
  '.dll',
]);

function collectRecentFiles(root) {
  const found = [];

  const walk = (dir, depth) => {
    if (depth > RECENT_FILES_MAX_DEPTH) return;
    let entries;
    try {
      entries = fs.readdirSync(dir, { withFileTypes: true });
    } catch {
      return;
    }

    for (const dirent of entries) {
      if (dirent.isSymbolicLink()) continue;
      const name = dirent.name;
      const fullPath = path.join(dir, name);

      if (dirent.isDirectory()) {
        if (SKIP_DIRS.has(name.toLowerCase())) continue;
        walk(fullPath, depth + 1);
      } else if (dirent.isFile()) {
        const ext = path.extname(name).toLowerCase();
        if (SKIP_BINARY_EXTS.has(ext)) continue;
        try {
          const st = fs.statSync(fullPath);
          if (!st.isFile()) continue;
          const relPath = path.relative(root, fullPath).split(path.sep).join('/');
          if (!relPath || relPath.startsWith('..')) continue;
          found.push({
            absPath: fullPath,
            relPath,
            mtimeMs: st.mtimeMs,
            size: st.size,
          });
        } catch {
          // Skip unreadable files
        }
      }
    }
  };

  walk(root, 0);
  found.sort((a, b) => b.mtimeMs - a.mtimeMs);

  return found.slice(0, RECENT_FILES_LIMIT).map((item) => {
    let additions = 0;
    if (item.size > 0 && item.size <= MAX_PREVIEW_BYTES) {
      try {
        const buf = fs.readFileSync(item.absPath);
        if (!buf.includes(0)) {
          const text = buf.toString('utf8');
          additions = text.length === 0 ? 0 : text.split(/\r?\n/).length;
        }
      } catch {
        // ignore
      }
    }
    return {
      path: item.relPath,
      status: 'M',
      staged: false,
      additions,
      deletions: 0,
    };
  });
}

function buildFilePreviewDiff(absolutePath, relativePath) {
  let stat;
  try {
    stat = fs.statSync(absolutePath);
    if (!stat.isFile()) {
      return { ok: false, status: 404, code: 'NOT_FOUND', message: 'File not found' };
    }
  } catch {
    return { ok: false, status: 404, code: 'NOT_FOUND', message: 'File not found' };
  }

  if (stat.size > MAX_PREVIEW_BYTES) {
    return {
      ok: true,
      isBinary: false,
      diffText: `--- /dev/null\n+++ b/${relativePath}\n@@ -0,0 +1,1 @@\n+[File too large to display preview (${stat.size} bytes)]\n`,
    };
  }

  try {
    const buf = fs.readFileSync(absolutePath);
    if (buf.includes(0)) {
      return {
        ok: true,
        isBinary: true,
        diffText: `Binary file ${relativePath}`,
      };
    }
    const text = buf.toString('utf8');
    const lines = text.length === 0 ? [] : text.split(/\r?\n/);
    const header = [
      '--- /dev/null',
      `+++ b/${relativePath}`,
      `@@ -0,0 +1,${lines.length} @@`,
    ];
    const diffText = [...header, ...lines.map((l) => `+${l}`)].join('\n');
    return { ok: true, isBinary: false, diffText };
  } catch {
    return { ok: false, status: 404, code: 'NOT_FOUND', message: 'File not found' };
  }
}

function normalizeCompare(p) {
  const resolved = path.resolve(p);
  return process.platform === 'win32' ? resolved.toLowerCase() : resolved;
}

function makeWorkspaceId(absPath) {
  return `ws_${crypto.createHash('sha1').update(normalizeCompare(absPath)).digest('hex').slice(0, 8)}`;
}

async function runGit(cwd, args) {
  try {
    const { stdout } = await execFileAsync('git', args, {
      cwd,
      maxBuffer: 4 * 1024 * 1024,
      windowsHide: true,
    });
    return { ok: true, stdout };
  } catch (err) {
    return { ok: false, stdout: err.stdout || '', stderr: err.stderr || err.message };
  }
}

function mapPorcelainStatus(xy) {
  if (xy === '??') return { status: 'U', staged: false };
  const x = xy[0];
  const y = xy[1];
  const staged = x !== ' ' && x !== '?';
  const code = y !== ' ' ? y : x;
  if (code === 'A') return { status: 'A', staged };
  if (code === 'D') return { status: 'D', staged };
  if (code === 'R' || code === 'C') return { status: 'R', staged };
  return { status: 'M', staged };
}

/**
 * Manages registered local workspaces, strict path boundary validation,
 * git status / unified diff inspection, and debounced file change watching.
 */
export class WorkspaceManager {
  constructor(workspacePaths = [], { watch = true, onWorkspaceChanged = null } = {}) {
    this.roots = [];
    this.projectIds = new Map(); // normalized root -> projectId
    this.watchers = new Map();
    this.pendingChanges = new Map(); // rootPath -> { timer, files: Set }
    this.onWorkspaceChanged = onWorkspaceChanged;
    this.watchEnabled = watch;

    for (const p of workspacePaths) {
      this.registerWorkspace(p);
    }
  }

  registerWorkspace(dirPath, { projectId = null } = {}) {
    if (!dirPath || typeof dirPath !== 'string') return null;
    const abs = path.resolve(dirPath);
    if (!fs.existsSync(abs) || !fs.statSync(abs).isDirectory()) return null;
    const key = normalizeCompare(abs);
    if (projectId) {
      this.projectIds.set(key, String(projectId));
    }
    if (this.roots.some((r) => normalizeCompare(r) === key)) {
      return abs;
    }
    this.roots.push(abs);
    if (this.watchEnabled) {
      this._startWatcher(abs);
    }
    return abs;
  }

  getProjectIdForWorkspace(dirPath) {
    if (!dirPath || typeof dirPath !== 'string') return null;
    const key = normalizeCompare(dirPath);
    return this.projectIds.get(key) || null;
  }

  getDefaultWorkspace() {
    return this.roots[0] || null;
  }

  /**
   * Validates that `targetPath` is inside one of the registered workspace roots.
   * Returns the resolved absolute path, or null if outside boundaries.
   */
  resolveAllowedWorkspace(targetPath) {
    if (!targetPath || typeof targetPath !== 'string') return null;
    const resolved = path.resolve(targetPath);
    const normTarget = normalizeCompare(resolved);
    for (const root of this.roots) {
      const normRoot = normalizeCompare(root);
      if (normTarget === normRoot || normTarget.startsWith(normRoot + path.sep)) {
        return resolved;
      }
    }
    return null;
  }

  /**
   * Resolves a relative file path inside a validated workspace root,
   * strictly rejecting any path traversal (`..`, drive-letter escapes, etc.).
   */
  resolveFileInWorkspace(workspacePath, relativeFile) {
    const root = this.resolveAllowedWorkspace(workspacePath);
    if (!root) return null;
    if (!relativeFile || typeof relativeFile !== 'string') return null;
    if (path.isAbsolute(relativeFile)) return null;

    const candidate = path.resolve(root, relativeFile);
    const normRoot = normalizeCompare(root);
    const normCandidate = normalizeCompare(candidate);
    if (normCandidate !== normRoot && !normCandidate.startsWith(normRoot + path.sep)) {
      return null;
    }
    const rel = path.relative(root, candidate).split(path.sep).join('/');
    if (rel.startsWith('..') || rel === '') return null;
    return { root, absolutePath: candidate, relativePath: rel };
  }

  async listWorkspaces() {
    const results = [];
    for (const root of this.roots) {
      let lastModified = new Date().toISOString();
      try {
        lastModified = fs.statSync(root).mtime.toISOString();
      } catch {
        // ignore
      }
      const gitCheck = await runGit(root, ['rev-parse', '--is-inside-work-tree']);
      const isGitRepo = gitCheck.ok && gitCheck.stdout.trim() === 'true';
      let branch = null;
      let dirtyCount = 0;

      if (isGitRepo) {
        const br = await runGit(root, ['rev-parse', '--abbrev-ref', 'HEAD']);
        branch = br.ok ? br.stdout.trim() : null;
        const st = await runGit(root, ['status', '--porcelain']);
        if (st.ok) {
          dirtyCount = st.stdout
            .split(/\r?\n/)
            .filter((line) => line.trim().length > 0).length;
        }
      }

      results.push({
        id: makeWorkspaceId(root),
        name: path.basename(root) || root,
        path: root,
        projectId: this.getProjectIdForWorkspace(root),
        isGitRepo,
        branch,
        dirtyCount,
        lastModified,
      });
    }
    return results;
  }

  async getChanges(workspacePath) {
    const root = this.resolveAllowedWorkspace(workspacePath);
    if (!root) {
      return { ok: false, status: 403, code: 'FORBIDDEN', message: 'Workspace path is not registered' };
    }

    const gitCheck = await runGit(root, ['rev-parse', '--is-inside-work-tree']);
    const isGitRepo = gitCheck.ok && gitCheck.stdout.trim() === 'true';
    const updatedAt = new Date().toISOString();

    if (!isGitRepo) {
      const files = collectRecentFiles(root);
      return {
        ok: true,
        data: {
          workspacePath: root,
          isGitRepo: false,
          branch: NON_GIT_BRANCH_LABEL,
          files,
          updatedAt,
        },
      };
    }

    const [branchRes, statusRes, numstatRes, cachedNumstatRes] = await Promise.all([
      runGit(root, ['rev-parse', '--abbrev-ref', 'HEAD']),
      runGit(root, ['status', '--porcelain', '-uall']),
      runGit(root, ['diff', '--numstat']),
      runGit(root, ['diff', '--cached', '--numstat']),
    ]);

    const statsMap = new Map();
    const parseNumstat = (out) => {
      for (const line of out.split(/\r?\n/)) {
        if (!line.trim()) continue;
        const parts = line.split('\t');
        if (parts.length < 3) continue;
        const add = parts[0] === '-' ? 0 : Number.parseInt(parts[0], 10) || 0;
        const del = parts[1] === '-' ? 0 : Number.parseInt(parts[1], 10) || 0;
        const filePath = parts.slice(2).join('\t').replace(/^"|"$/g, '');
        const prev = statsMap.get(filePath) || { additions: 0, deletions: 0 };
        statsMap.set(filePath, {
          additions: prev.additions + add,
          deletions: prev.deletions + del,
        });
      }
    };
    if (numstatRes.ok) parseNumstat(numstatRes.stdout);
    if (cachedNumstatRes.ok) parseNumstat(cachedNumstatRes.stdout);

    const files = [];
    if (statusRes.ok) {
      for (const line of statusRes.stdout.split(/\r?\n/)) {
        if (line.length < 4) continue;
        const xy = line.slice(0, 2);
        let filePath = line.slice(3).trim();
        if (filePath.includes(' -> ')) {
          filePath = filePath.split(' -> ').pop().trim();
        }
        filePath = filePath.replace(/^"|"$/g, '');
        const { status, staged } = mapPorcelainStatus(xy);
        let { additions, deletions } = statsMap.get(filePath) || { additions: 0, deletions: 0 };

        // Estimate line count for untracked text files
        if (status === 'U') {
          try {
            const absFile = path.join(root, filePath);
            const st = fs.statSync(absFile);
            if (st.isFile() && st.size <= MAX_DIFF_BYTES) {
              const content = fs.readFileSync(absFile, 'utf8');
              if (!content.includes('\u0000')) {
                additions = content.length === 0 ? 0 : content.split(/\r?\n/).length;
              }
            }
          } catch {
            // ignore
          }
        }

        files.push({
          path: filePath.split(path.sep).join('/'),
          status,
          staged,
          additions,
          deletions,
        });
      }
    }

    return {
      ok: true,
      data: {
        workspacePath: root,
        isGitRepo: true,
        branch: branchRes.ok ? branchRes.stdout.trim() : null,
        files,
        updatedAt,
      },
    };
  }

  async getDiff(workspacePath, relativeFile) {
    const resolved = this.resolveFileInWorkspace(workspacePath, relativeFile);
    if (!resolved) {
      return {
        ok: false,
        status: 403,
        code: 'FORBIDDEN',
        message: 'File path is invalid or outside registered workspace',
      };
    }

    const { root, absolutePath, relativePath } = resolved;
    const gitCheck = await runGit(root, ['rev-parse', '--is-inside-work-tree']);
    const isGitRepo = gitCheck.ok && gitCheck.stdout.trim() === 'true';

    let status = 'M';
    let diffText = '';
    let isBinary = false;

    if (!isGitRepo) {
      const preview = buildFilePreviewDiff(absolutePath, relativePath);
      if (!preview.ok) return preview;
      diffText = preview.diffText;
      isBinary = preview.isBinary;
    } else {
      const statusRes = await runGit(root, ['status', '--porcelain', '--', relativePath]);
      const statusLine = statusRes.ok
        ? statusRes.stdout.split(/\r?\n/).find((l) => l.length >= 4)
        : null;
      status = statusLine ? mapPorcelainStatus(statusLine.slice(0, 2)).status : 'M';

      if (status === 'U') {
        const preview = buildFilePreviewDiff(absolutePath, relativePath);
        if (!preview.ok) return preview;
        diffText = preview.diffText;
        isBinary = preview.isBinary;
      } else {
        // Combine unstaged + staged diff (prefer HEAD diff if HEAD exists)
        const headDiff = await runGit(root, ['diff', 'HEAD', '--', relativePath]);
        if (headDiff.ok && headDiff.stdout.trim().length > 0) {
          diffText = headDiff.stdout;
        } else {
          const unstaged = await runGit(root, ['diff', '--', relativePath]);
          const staged = await runGit(root, ['diff', '--cached', '--', relativePath]);
          diffText = [staged.ok ? staged.stdout : '', unstaged.ok ? unstaged.stdout : '']
            .filter(Boolean)
            .join('\n');
        }
        if (diffText.includes('Binary files ')) {
          isBinary = true;
        }
        // Fallback to clean file preview when git diff is empty for an existing non-deleted file
        if (!diffText.trim() && status !== 'D') {
          const preview = buildFilePreviewDiff(absolutePath, relativePath);
          if (preview.ok) {
            diffText = preview.diffText;
            isBinary = preview.isBinary;
          }
        }
      }
    }

    let additions = 0;
    let deletions = 0;
    for (const line of diffText.split(/\r?\n/)) {
      if (line.startsWith('+') && !line.startsWith('+++')) additions += 1;
      else if (line.startsWith('-') && !line.startsWith('---')) deletions += 1;
    }

    return {
      ok: true,
      data: {
        workspacePath: root,
        file: relativePath,
        status,
        additions,
        deletions,
        isBinary,
        diff: diffText.slice(0, MAX_DIFF_BYTES),
      },
    };
  }

  async getFileDiff(workspacePath, relativeFile) {
    return this.getDiff(workspacePath, relativeFile);
  }

  _startWatcher(root) {
    if (this.watchers.has(root)) return;
    try {
      const watcher = fs.watch(root, { recursive: true }, (_eventType, filename) => {
        if (!filename) return;
        const normalized = String(filename).split(path.sep).join('/');
        if (
          normalized.startsWith('.git/') ||
          normalized.includes('/.git/') ||
          normalized.startsWith('node_modules/') ||
          normalized.includes('/node_modules/') ||
          normalized.includes('/.data/')
        ) {
          return;
        }
        this._queueChange(root, normalized);
      });
      watcher.on('error', () => {
        // Ignore transient OS watcher errors
      });
      this.watchers.set(root, watcher);
    } catch {
      // Fallback gracefully if OS does not support recursive fs.watch
    }
  }

  _queueChange(root, relativeFile) {
    let entry = this.pendingChanges.get(root);
    if (!entry) {
      entry = { timer: null, files: new Set() };
      this.pendingChanges.set(root, entry);
    }
    entry.files.add(relativeFile);
    if (entry.timer) clearTimeout(entry.timer);
    entry.timer = setTimeout(() => {
      const changedFiles = Array.from(entry.files);
      entry.files.clear();
      entry.timer = null;
      if (this.onWorkspaceChanged && changedFiles.length > 0) {
        this.onWorkspaceChanged({
          workspacePath: root,
          changedFiles,
          timestamp: new Date().toISOString(),
        });
      }
    }, WATCH_DEBOUNCE_MS);
  }

  close() {
    for (const entry of this.pendingChanges.values()) {
      if (entry.timer) clearTimeout(entry.timer);
    }
    this.pendingChanges.clear();
    for (const watcher of this.watchers.values()) {
      try {
        watcher.close();
      } catch {
        // ignore
      }
    }
    this.watchers.clear();
  }
}
