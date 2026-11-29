/**
 * Infers the model vendor/provider string from a raw Antigravity model ID.
 */
export function inferModelProvider(modelId) {
  const id = String(modelId || '').trim().toLowerCase();
  if (id.startsWith('gemini')) return 'google';
  if (id.startsWith('claude')) return 'anthropic';
  if (id.startsWith('gpt')) return 'openai';
  return 'antigravity';
}

function makeModelEntry(id, label, description, provider = inferModelProvider(id)) {
  return {
    id,
    name: label,
    label,
    provider,
    description,
    capabilities: ['streaming', 'thinking', 'tools'],
  };
}

/**
 * Default Antigravity model catalog exposed by the bridge.
 * Ordered with most-used / flagship models first.
 */
export const DEFAULT_MODELS = [
  makeModelEntry('gemini-4-neon-xhigh', 'Gemini 4 Neon (XHigh)', '旗舰深度推理与复杂任务'),
  makeModelEntry('gemini-4-neon-high', 'Gemini 4 Neon (High)', '高阶编码与推理'),
  makeModelEntry('gemini-4-neon-medium', 'Gemini 4 Neon (Medium)', '日常主力 · 速度与质量均衡'),
  makeModelEntry('gemini-4-neon-low', 'Gemini 4 Neon (Low)', '轻量快速响应'),
  makeModelEntry('gemini-4-hydrogen-xhigh', 'Gemini 4 Hydrogen (XHigh)', '超深度推理'),
  makeModelEntry('gemini-4-hydrogen-high', 'Gemini 4 Hydrogen (High)', '高阶推理主力'),
  makeModelEntry('gemini-4-hydrogen-medium', 'Gemini 4 Hydrogen (Medium)', '均衡高性价比'),
  makeModelEntry('gemini-4-argon-high', 'Gemini 4 Argon (High)', '高阶通用模型'),
  makeModelEntry('gemini-4-carbon-high', 'Gemini 4 Carbon (High)', '通用高阶模型'),
  makeModelEntry('gemini-3.8-flash-high', 'Gemini 3.8 Flash (High)', '极速高阶响应'),
  makeModelEntry('gemini-3.8-flash-medium', 'Gemini 3.8 Flash (Medium)', '极速轻量响应'),
  makeModelEntry('claude-opus-5-5-high', 'Claude Opus 5.5 (High)', '复杂架构与长程任务'),
  makeModelEntry('claude-opus-5-5-medium', 'Claude Opus 5.5 (Medium)', '均衡 Opus 模型'),
  makeModelEntry('claude-sonnet-5-5-high', 'Claude Sonnet 5.5 (High)', '高阶代码主力'),
  makeModelEntry('claude-sonnet-5-5-medium', 'Claude Sonnet 5.5 (Medium)', '日常代码均衡'),
  makeModelEntry('gpt-oss-120b-medium', 'GPT-OSS 120B (Medium)', '开源大模型'),
];

export const DEFAULT_MODEL_ID = 'gemini-4-neon-medium';

export const EXECUTION_POLICY_REQUEST_REVIEW = 'request_review';
export const EXECUTION_POLICY_TURBO = 'turbo';
export const DEFAULT_EXECUTION_POLICY = EXECUTION_POLICY_REQUEST_REVIEW;

/**
 * Normalizes per-conversation command execution policy to a supported value.
 * Defaults to `request_review` (every command requires approval).
 */
export function normalizeExecutionPolicy(value, fallback = DEFAULT_EXECUTION_POLICY) {
  const raw = String(value || '').trim().toLowerCase();
  if (raw === 'turbo' || raw === 'always_proceed' || raw === 'always-proceed' || raw === 'auto') {
    return EXECUTION_POLICY_TURBO;
  }
  if (raw === 'request_review' || raw === 'request-review' || raw === 'review' || raw === 'ask') {
    return EXECUTION_POLICY_REQUEST_REVIEW;
  }
  return fallback;
}

/**
 * Formats driver/runtime errors into a concise, single-line Chinese message
 * safe for user-facing banners and chat bubbles (never leaks multi-line
 * Python/Node tracebacks).
 */
export function formatUserFacingError(errOrText, fallback = '任务执行失败，请稍后重试') {
  const raw =
    typeof errOrText === 'string'
      ? errOrText
      : errOrText && typeof errOrText.message === 'string'
        ? errOrText.message
        : String(errOrText ?? '');

  const normalized = raw.replace(/\r\n?/g, '\n').trim();
  if (!normalized) return fallback;

  const lower = normalized.toLowerCase();

  // Check well-known failure categories first (works even inside Python tracebacks)
  if (
    lower.includes('gemini_api_key') ||
    lower.includes('api_key_invalid') ||
    lower.includes('api key not valid') ||
    lower.includes('missing api key') ||
    lower.includes('defaultcredentialserror') ||
    lower.includes('unauthenticated') ||
    /\b401\b/.test(lower)
  ) {
    return '未配置有效的 Gemini API 密钥或鉴权失败，请配置密钥或改用桌面端直连';
  }

  if (
    lower.includes('resource_exhausted') ||
    lower.includes('quota') ||
    lower.includes('rate limit') ||
    /\b429\b/.test(lower)
  ) {
    return '模型调用配额已用尽或触发限流，请稍后重试';
  }

  if (
    lower.includes('econnrefused') ||
    lower.includes('connecterror') ||
    lower.includes('connection refused') ||
    lower.includes('enotfound') ||
    lower.includes('fetch failed')
  ) {
    if (lower.includes('antigravity') || lower.includes('conversationservice')) {
      return '无法连接本机 Antigravity 桌面端服务，请确认桌面端正在运行';
    }
    return '网络连接失败，无法连接到模型服务，请检查网络或代理设置';
  }

  if (
    lower.includes('etimedout') ||
    lower.includes('timeout') ||
    lower.includes('timed out') ||
    lower.includes('deadline_exceeded')
  ) {
    return '请求响应超时，请稍后重试';
  }

  if (
    lower.includes('model not found') ||
    lower.includes('invalid_argument') ||
    lower.includes('invalid model')
  ) {
    return '当前所选模型不可用或参数无效，请切换其他模型后重试';
  }

  if (lower.includes('modulenotfounderror') || lower.includes('importerror')) {
    return '本地 Python 运行环境缺少所需依赖，请检查环境或改用桌面端直连';
  }

  if (lower.includes('permissionerror') || lower.includes('eacces')) {
    return '文件或目录访问权限不足，请检查工作区权限';
  }

  // If this looks like a Python or Node stack trace, extract only the concise root message
  const lines = normalized
    .split('\n')
    .map((line) => line.trim())
    .filter(Boolean);

  const hasTraceback =
    lower.includes('traceback (most recent call last)') ||
    lines.some((line) => /^file\s+"[^"]+",\s+line\s+\d+/i.test(line)) ||
    lines.some((line) => /^at\s+.+\(.+:\d+:\d+\)$/.test(line));

  if (hasTraceback) {
    // Pick the last meaningful non-frame line (usually `ExceptionType: message`)
    const meaningful = [...lines]
      .reverse()
      .find(
        (line) =>
          !/^file\s+"[^"]+",\s+line\s+\d+/i.test(line) &&
          !/^at\s+/.test(line) &&
          !/^traceback\b/i.test(line) &&
          !/^\^+$/.test(line)
      );
    if (!meaningful) return fallback;
    const stripped = meaningful
      .replace(/^[A-Za-z_][A-Za-z0-9_.]*(?:Error|Exception):\s*/, '')
      .replace(/\s+/g, ' ')
      .trim();
    if (!stripped) return fallback;
    const clipped = stripped.length > 120 ? `${stripped.slice(0, 119)}…` : stripped;
    return `执行失败：${clipped}`;
  }

  // Otherwise keep first clean line, capped to 160 chars
  const firstLine = lines[0].replace(/\s+/g, ' ').trim();
  if (!firstLine) return fallback;
  return firstLine.length > 160 ? `${firstLine.slice(0, 159)}…` : firstLine;
}
