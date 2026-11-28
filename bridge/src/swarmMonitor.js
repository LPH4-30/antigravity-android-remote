import fs from 'node:fs';
import path from 'node:path';
import { formatModelDisplayName } from './metricsMonitor.js';

export const SWARM_ID_RE = /^[A-Za-z0-9_-]+$/;
const DEFAULT_MESSAGE_LIMIT = 80;
const MAX_MESSAGE_LIMIT = 500;

const STATE_SORT_ORDER = {
  working: 0,
  waiting: 1,
  stopped: 2,
  killed: 3,
};

export function isValidSwarmId(id) {
  return typeof id === 'string' && SWARM_ID_RE.test(id);
}

/**
 * Maps an Antigravity `members.json` member entry to a normalized UI state:
 * `"working" | "waiting" | "stopped" | "killed"`.
 */
export function mapMemberState(member) {
  if (!member || typeof member !== 'object') return 'waiting';
  const phase = String(member.phase || '').toUpperCase();
  const wakeMode = String(member.wake_mode || '').toLowerCase();
  const desiredState = String(member.desired_state || '').toUpperCase();

  if (member.killed === true || phase === 'KILLED' || desiredState === 'KILLED') {
    return 'killed';
  }
  if (phase === 'STOPPED' || desiredState === 'STOPPED') {
    return 'stopped';
  }
  if (wakeMode === 'working') {
    return 'working';
  }
  if (wakeMode === 'mentions' || wakeMode === 'all' || wakeMode === 'waiting' || wakeMode === 'idle') {
    return 'waiting';
  }
  if (phase === 'RUNNING') {
    return 'working';
  }
  return 'waiting';
}

/**
 * Extracts unique `@mention` handles from a swarm board message, ignoring email addresses
 * and code-quoted backtick examples.
 */
export function extractMentions(text) {
  const raw = String(text || '');
  if (!raw) return [];
  const matches = [];
  const seen = new Set();
  const re = /(?:^|[^\w`])(@[\w-]+)/g;
  let m;
  while ((m = re.exec(raw)) !== null) {
    const handle = m[1];
    if (!seen.has(handle)) {
      seen.add(handle);
      matches.push(handle);
    }
  }
  return matches;
}

/**
 * Returns true when a board message represents an actual `[done]` completion post
 * (ignoring coordinator assignment briefs and backtick-quoted instructions like `` `[done]` ``).
 */
export function isDoneMessage(text, kind = 'post') {
  if (String(kind || '').toLowerCase() === 'brief') return false;
  const raw = String(text || '');
  if (!raw) return false;
  return /(?:^|\s)\[done\](?=$|\s|[:：,，.。!！?？;-])/i.test(raw);
}

function readJsonSafe(filePath) {
  try {
    if (!fs.existsSync(filePath)) return null;
    const raw = fs.readFileSync(filePath, 'utf8');
    const parsed = JSON.parse(raw);
    return parsed && typeof parsed === 'object' ? parsed : null;
  } catch {
    return null;
  }
}

function getMtimeMsSafe(filePath) {
  try {
    const stat = fs.statSync(filePath);
    return stat.isFile() ? stat.mtimeMs : 0;
  } catch {
    return 0;
  }
}

function parseBoardMessages(boardPath) {
  if (!fs.existsSync(boardPath)) return [];
  let raw = '';
  try {
    raw = fs.readFileSync(boardPath, 'utf8');
  } catch {
    return [];
  }

  const messages = [];
  for (const line of raw.split(/\r?\n/)) {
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
    const seq = Number(entry.seq);
    if (!Number.isFinite(seq)) continue;

    const text = typeof entry.text === 'string' ? entry.text : '';
    const kind = typeof entry.kind === 'string' && entry.kind.trim() ? entry.kind.trim() : 'post';
    messages.push({
      seq: Math.floor(seq),
      agent: typeof entry.agent === 'string' ? entry.agent : 'unknown',
      text,
      time: typeof entry.time === 'string' ? entry.time : '',
      kind,
      isDone: isDoneMessage(text, kind),
      mentions: extractMentions(text),
    });
  }

  messages.sort((a, b) => a.seq - b.seq);
  return messages;
}

function parseSwarmDirectory(id, swarmDir) {
  const swarmJsonPath = path.join(swarmDir, 'swarm.json');
  const membersJsonPath = path.join(swarmDir, 'members.json');
  const planJsonPath = path.join(swarmDir, 'plan.json');
  const boardPath = path.join(swarmDir, 'board.jsonl');

  const mtimes = [
    getMtimeMsSafe(swarmJsonPath),
    getMtimeMsSafe(membersJsonPath),
    getMtimeMsSafe(planJsonPath),
    getMtimeMsSafe(boardPath),
  ].filter((t) => t > 0);

  // Directory must contain at least one recognized swarm file
  if (mtimes.length === 0) return null;

  const swarmMeta = readJsonSafe(swarmJsonPath) || {};
  const membersDoc = readJsonSafe(membersJsonPath) || {};
  const planDoc = readJsonSafe(planJsonPath) || {};
  const allMessages = parseBoardMessages(boardPath);

  const lastPostByAgent = new Map();
  for (const msg of allMessages) {
    lastPostByAgent.set(msg.agent, { seq: msg.seq, time: msg.time || null });
  }

  const tasksMap =
    planDoc.tasks && typeof planDoc.tasks === 'object' && !Array.isArray(planDoc.tasks)
      ? planDoc.tasks
      : {};

  const rawMembers =
    membersDoc.members && typeof membersDoc.members === 'object' && !Array.isArray(membersDoc.members)
      ? membersDoc.members
      : {};

  const members = Object.entries(rawMembers).map(([name, info]) => {
    const record = info && typeof info === 'object' ? info : {};
    const state = mapMemberState(record);
    const killed = state === 'killed';
    const model = String(record.applied_model || record.model || record.desired_model || '').trim();
    const lastPost = lastPostByAgent.get(name) || null;
    const role = String(record.role || (name === 'coordinator' ? 'coordinator' : 'worker'));

    return {
      name,
      role,
      model,
      modelDisplayName: model ? formatModelDisplayName(model) : '',
      state,
      killed,
      taskDescription: typeof tasksMap[name] === 'string' ? tasksMap[name] : '',
      lastPostSeq: lastPost ? lastPost.seq : null,
      lastPostTime: lastPost ? lastPost.time : null,
    };
  });

  members.sort((a, b) => {
    const orderDiff = (STATE_SORT_ORDER[a.state] ?? 9) - (STATE_SORT_ORDER[b.state] ?? 9);
    if (orderDiff !== 0) return orderDiff;
    if (a.role === 'coordinator' && b.role !== 'coordinator') return -1;
    if (b.role === 'coordinator' && a.role !== 'coordinator') return 1;
    return a.name.localeCompare(b.name);
  });

  let workingCount = 0;
  let waitingCount = 0;
  let killedCount = 0;
  for (const m of members) {
    if (m.state === 'working') workingCount += 1;
    else if (m.state === 'killed') killedCount += 1;
    else waitingCount += 1;
  }

  const latestNonMonitorPost = [...allMessages]
    .reverse()
    .find((m) => String(m.agent || '').toLowerCase() !== 'monitor');

  const hasNonKilledWorker = members.some(
    (m) => !m.killed && m.role !== 'coordinator' && m.name.toLowerCase() !== 'monitor'
  );

  const status =
    workingCount > 0 || (hasNonKilledWorker && !(latestNonMonitorPost && latestNonMonitorPost.isDone))
      ? 'active'
      : 'completed';

  const goalObj = planDoc.goal && typeof planDoc.goal === 'object' ? planDoc.goal : {};
  const goalTitle = typeof goalObj.title === 'string' ? goalObj.title : '';
  const goalLine = typeof goalObj.line === 'string' ? goalObj.line : '';

  const title =
    (typeof membersDoc.title === 'string' && membersDoc.title.trim()) ||
    goalTitle ||
    id;

  const threads = Array.isArray(planDoc.threads)
    ? planDoc.threads
        .filter((th) => th && typeof th === 'object')
        .map((th, idx) => ({
          id: typeof th.id === 'string' && th.id.trim() ? th.id.trim() : `thread_${idx + 1}`,
          title: typeof th.title === 'string' ? th.title : '',
          goal: typeof th.goal === 'string' ? th.goal : '',
          tasks: Array.isArray(th.tasks) ? th.tasks.map((t) => String(t)) : [],
        }))
    : [];

  const maxMtimeMs = Math.max(...mtimes);
  const updatedAt = new Date(maxMtimeMs).toISOString();
  const createdAt =
    typeof swarmMeta.created_at === 'string' && swarmMeta.created_at.trim()
      ? swarmMeta.created_at.trim()
      : updatedAt;

  return {
    summary: {
      id,
      title,
      goalTitle,
      goalLine,
      workingCount,
      waitingCount,
      killedCount,
      totalMembers: members.length,
      messageCount: allMessages.length,
      updatedAt,
      status,
    },
    detailBase: {
      id,
      title,
      createdAt,
      updatedAt,
      status,
      goal: {
        title: goalTitle,
        line: goalLine,
      },
      threads,
      members,
    },
    allMessages,
  };
}

/**
 * Read-only monitor for local Antigravity Swarm boards stored under
 * `<brainDir>/<conversation-id>/.system_generated/swarm/`.
 */
export class SwarmMonitor {
  constructor(brainDir) {
    this.brainDir = brainDir;
  }

  _resolveSwarmDir(id) {
    if (!this.brainDir || !isValidSwarmId(id)) return null;
    const candidate = path.join(this.brainDir, id, '.system_generated', 'swarm');
    try {
      const stat = fs.statSync(candidate);
      return stat.isDirectory() ? candidate : null;
    } catch {
      return null;
    }
  }

  listSwarms() {
    if (!this.brainDir || !fs.existsSync(this.brainDir)) return [];

    let entries;
    try {
      entries = fs.readdirSync(this.brainDir, { withFileTypes: true });
    } catch {
      return [];
    }

    const swarms = [];
    for (const dirent of entries) {
      if (!dirent.isDirectory()) continue;
      if (!isValidSwarmId(dirent.name)) continue;

      const swarmDir = path.join(this.brainDir, dirent.name, '.system_generated', 'swarm');
      try {
        if (!fs.statSync(swarmDir).isDirectory()) continue;
      } catch {
        continue;
      }

      const parsed = parseSwarmDirectory(dirent.name, swarmDir);
      if (parsed) {
        swarms.push(parsed.summary);
      }
    }

    swarms.sort((a, b) => String(b.updatedAt).localeCompare(String(a.updatedAt)));
    return swarms;
  }

  getSwarm(id, { limit = DEFAULT_MESSAGE_LIMIT } = {}) {
    if (!isValidSwarmId(id)) return null;
    const swarmDir = this._resolveSwarmDir(id);
    if (!swarmDir) return null;

    const parsed = parseSwarmDirectory(id, swarmDir);
    if (!parsed) return null;

    const numericLimit = Number(limit);
    const clampedLimit = Math.max(
      1,
      Math.min(MAX_MESSAGE_LIMIT, Number.isFinite(numericLimit) && numericLimit > 0 ? Math.floor(numericLimit) : DEFAULT_MESSAGE_LIMIT)
    );

    return {
      ...parsed.detailBase,
      messages: parsed.allMessages.slice(-clampedLimit),
    };
  }
}
