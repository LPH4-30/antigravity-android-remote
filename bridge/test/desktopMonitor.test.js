import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {
  cleanTranscriptMessage,
  deriveTitleFromMessages,
  derivePreviewFromMessages,
  extractUploadedAttachments,
  formatPreviewText,
  isInternalWorkerPrompt,
  parseTranscriptFile,
  resolveDesktopMediaFile,
  DesktopMonitor,
} from '../src/desktopMonitor.js';

function writeTempTranscript(t, convId, entries) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'ag-desktop-clean-'));
  const logsDir = path.join(root, convId, '.system_generated', 'logs');
  fs.mkdirSync(logsDir, { recursive: true });
  const transcriptPath = path.join(logsDir, 'transcript.jsonl');
  const raw = entries.map((e) => (typeof e === 'string' ? e : JSON.stringify(e))).join('\n') + '\n';
  fs.writeFileSync(transcriptPath, raw, 'utf8');
  t.after(() => fs.rmSync(root, { recursive: true, force: true }));
  return { root, transcriptPath };
}

test('cleanTranscriptMessage extracts human text and strips XML wrappers', () => {
  const raw = [
    '<USER_REQUEST>',
    '帮我优化手机端界面设计，去掉多余的标签',
    '保留 <div>示例</div> 这类用户自己写的 HTML',
    '</USER_REQUEST>',
    '<ADDITIONAL_METADATA>',
    'The current local time is: 2026-11-28T19:50:00+08:00.',
    'Active Document: d:\\反重力手机端\\bridge\\src\\desktopMonitor.js',
    '</ADDITIONAL_METADATA>',
    '<USER_SETTINGS_CHANGE>',
    'The user changed setting `Model Selection` from None to Gemini 4 Neon (Medium).',
    '</USER_SETTINGS_CHANGE>',
  ].join('\n');

  const cleaned = cleanTranscriptMessage(raw);
  assert.equal(
    cleaned,
    '帮我优化手机端界面设计，去掉多余的标签\n保留 <div>示例</div> 这类用户自己写的 HTML'
  );
  assert.equal(cleaned.includes('<USER_REQUEST>'), false);
  assert.equal(cleaned.includes('<ADDITIONAL_METADATA>'), false);
  assert.equal(cleaned.includes('<USER_SETTINGS_CHANGE>'), false);
  assert.equal(cleaned.includes('The current local time'), false);
});

test('cleanTranscriptMessage strips Antigravity system preamble and SYSTEM_MESSAGE blocks completely', () => {
  const rawSystem = [
    'The following is a <SYSTEM_MESSAGE> not actually sent by the user. It is provided by the system as important information to pay attention to.',
    '',
    '<SYSTEM_MESSAGE>',
    'Reminder: work efficiently. Never one call per turn.',
    '</SYSTEM_MESSAGE>',
  ].join('\n');

  assert.equal(cleanTranscriptMessage(rawSystem), '');

  const rawMixed = [
    'The following is a <SYSTEM_MESSAGE> not actually sent by the user. It is provided by the system as important information to pay attention to.',
    '',
    '<SYSTEM_MESSAGE>',
    '[swarm] new board message #28',
    '</SYSTEM_MESSAGE>',
    '<USER_REQUEST>',
    '检查构建错误',
    '</USER_REQUEST>',
    '<ADDITIONAL_METADATA>',
    'The current local time is: 2026-11-28T19:55:00+08:00.',
    '</ADDITIONAL_METADATA>',
  ].join('\n');

  assert.equal(cleanTranscriptMessage(rawMixed), '检查构建错误');
});

test('cleanTranscriptMessage handles truncated/residual wrapper tags and image-only turns', () => {
  const truncated =
    '<USER_REQUEST>\n修一下登录按钮样式\n<ADDITIONAL_METADATA>\nThe current local time is: 2026-11-28';
  assert.equal(cleanTranscriptMessage(truncated), '修一下登录按钮样式');

  const emptyMetadataOnly = [
    '<USER_REQUEST>',
    '',
    '</USER_REQUEST>',
    '<ADDITIONAL_METADATA>',
    'The current local time is: 2026-11-28T19:55:00+08:00.',
    '</ADDITIONAL_METADATA>',
  ].join('\n');
  assert.equal(cleanTranscriptMessage(emptyMetadataOnly), '');

  const imageOnly = [
    '<USER_REQUEST>',
    '',
    '</USER_REQUEST>',
    '<ADDITIONAL_METADATA>',
    'The current local time is: 2026-11-28T19:55:00+08:00.',
    '',
    'The user has uploaded 2 image(s):',
    '- C:/Users/Administrator/.gemini/antigravity/brain/abc/.user_uploaded/img1.png',
    '- C:/Users/Administrator/.gemini/antigravity/brain/abc/.user_uploaded/img2.png',
    '</ADDITIONAL_METADATA>',
  ].join('\n');
  assert.equal(cleanTranscriptMessage(imageOnly), '[上传了 2 张图片]');
});

test('cleanTranscriptMessage preserves inline code references in assistant messages', () => {
  const assistantReply = '已清理 `<USER_REQUEST>` 与 `<ADDITIONAL_METADATA>` 包装标签。';
  assert.equal(cleanTranscriptMessage(assistantReply, { role: 'assistant' }), assistantReply);

  const assistantWithLeakedSystem = [
    '已完成清理。',
    '',
    '<SYSTEM_MESSAGE>',
    'Internal reminder',
    '</SYSTEM_MESSAGE>',
  ].join('\n');
  assert.equal(cleanTranscriptMessage(assistantWithLeakedSystem, { role: 'assistant' }), '已完成清理。');
});

test('parseTranscriptFile extracts clean messages, skips system-only turns, and produces crisp titles', (t) => {
  const { root, transcriptPath } = writeTempTranscript(t, 'conv-xml-wrapped', [
    {
      step_index: 0,
      source: 'SYSTEM',
      type: 'SYSTEM_MESSAGE',
      status: 'DONE',
      created_at: '2026-11-28T11:00:00Z',
      content:
        'The following is a <SYSTEM_MESSAGE> not actually sent by the user. It is provided by the system as important information to pay attention to.\n\n<SYSTEM_MESSAGE>\n[Message] timestamp=2026-11-28T11:00:00Z content=boot\n</SYSTEM_MESSAGE>',
    },
    {
      step_index: 1,
      source: 'USER_EXPLICIT',
      type: 'USER_INPUT',
      status: 'DONE',
      created_at: '2026-11-28T11:00:02Z',
      content:
        '<USER_REQUEST>\n/swarm \n</USER_REQUEST>\n<ADDITIONAL_METADATA>\nThe current local time is: 2026-11-28T19:00:02+08:00.\n<SKILL>swarm skill info</SKILL>\n</ADDITIONAL_METADATA>',
    },
    {
      step_index: 2,
      source: 'USER_EXPLICIT',
      type: 'USER_INPUT',
      status: 'DONE',
      created_at: '2026-11-28T11:00:05Z',
      content:
        '<USER_REQUEST>\n我想构建一个手机端远程控制反重力系统的应用，支持实时查看终端日志和代码改动。\n</USER_REQUEST>\n<ADDITIONAL_METADATA>\nThe current local time is: 2026-11-28T19:00:05+08:00.\nActive Document: d:\\反重力手机端\\README.md\n</ADDITIONAL_METADATA>\n<USER_SETTINGS_CHANGE>\nThe user changed setting Model Selection.\n</USER_SETTINGS_CHANGE>',
    },
    {
      step_index: 3,
      source: 'USER_EXPLICIT',
      type: 'USER_INPUT',
      status: 'DONE',
      created_at: '2026-11-28T11:00:06Z',
      content:
        '<USER_REQUEST>\n\n</USER_REQUEST>\n<ADDITIONAL_METADATA>\nThe current local time is: 2026-11-28T19:00:06+08:00.\n</ADDITIONAL_METADATA>',
    },
    {
      step_index: 4,
      source: 'USER_EXPLICIT',
      type: 'USER_INPUT',
      status: 'DONE',
      created_at: '2026-11-28T11:00:07Z',
      content:
        'The following is a <SYSTEM_MESSAGE> not actually sent by the user.\n\n<SYSTEM_MESSAGE>\nReminder: work efficiently.\n</SYSTEM_MESSAGE>',
    },
    {
      step_index: 5,
      source: 'MODEL',
      type: 'PLANNER_RESPONSE',
      status: 'DONE',
      created_at: '2026-11-28T11:00:10Z',
      model: 'gemini-4-neon-medium',
      thinking: '分析用户需求并检查现有项目结构。\n\n',
      tool_calls: [{ name: 'read_file', args: { Path: 'd:\\反重力手机端\\README.md' } }],
      content: '好的，我先检查项目结构和协议文档。',
    },
    {
      step_index: 6,
      source: 'MODEL',
      type: 'PLANNER_RESPONSE',
      status: 'DONE',
      created_at: '2026-11-28T11:00:12Z',
      model: 'gemini-4-neon-medium',
      content: '',
      thinking: '',
      tool_calls: [],
    },
  ]);

  const parsed = parseTranscriptFile('conv-xml-wrapped', transcriptPath);
  assert.ok(parsed);

  // Title should skip bare `/swarm`, never contain `<USER_REQUEST>`, and trim cleanly to <= 36 chars
  assert.equal(parsed.summary.title.includes('<USER_REQUEST>'), false);
  assert.equal(Array.from(parsed.summary.title).length <= 36, true);
  assert.equal(
    parsed.summary.title,
    '我想构建一个手机端远程控制反重力系统的应用，支持实时查看终端日志和代码…'
  );

  // Only 2 real user messages (`/swarm` + main prompt) + 1 non-empty assistant message
  assert.equal(parsed.messages.length, 3);
  assert.equal(parsed.messages[0].role, 'user');
  assert.equal(parsed.messages[0].content, '/swarm');
  assert.equal(parsed.messages[1].role, 'user');
  assert.equal(
    parsed.messages[1].content,
    '我想构建一个手机端远程控制反重力系统的应用，支持实时查看终端日志和代码改动。'
  );
  assert.equal(parsed.messages[2].role, 'assistant');
  assert.equal(parsed.messages[2].content, '好的，我先检查项目结构和协议文档。');
  assert.equal(parsed.messages[2].thinking, '分析用户需求并检查现有项目结构。');
  assert.equal(parsed.messages[2].toolCalls[0].name, 'read_file');

  // Preview and protocol summary fields remain intact and clean
  assert.equal(parsed.summary.id, 'desktop_conv-xml-wrapped');
  assert.equal(parsed.summary.source, 'desktop');
  assert.equal(parsed.summary.readOnly, true);
  assert.equal(parsed.summary.messageCount, 3);
  assert.equal(parsed.summary.lastMessagePreview, '好的，我先检查项目结构和协议文档。');
  assert.equal(parsed.summary.model, 'gemini-4-neon-medium');

  const monitor = new DesktopMonitor(root);
  const sessions = monitor.listSessions();
  assert.equal(sessions.length, 1);
  assert.equal(sessions[0].title, parsed.summary.title);
});

test('parseTranscriptFile falls back to 桌面会话 for pure system-only transcripts', (t) => {
  const { transcriptPath } = writeTempTranscript(t, 'conv-system-only', [
    {
      step_index: 0,
      source: 'SYSTEM',
      type: 'SYSTEM_MESSAGE',
      status: 'DONE',
      created_at: '2026-11-28T11:58:34Z',
      content:
        'The following is a <SYSTEM_MESSAGE> not actually sent by the user.\n\n<SYSTEM_MESSAGE>\n[swarm] new board message #28\n</SYSTEM_MESSAGE>',
    },
    {
      step_index: 1,
      source: 'USER_EXPLICIT',
      type: 'USER_INPUT',
      status: 'DONE',
      created_at: '2026-11-28T11:58:35Z',
      content:
        '<ADDITIONAL_METADATA>\nThe current local time is: 2026-11-28T19:58:35+08:00.\n</ADDITIONAL_METADATA>',
    },
    {
      step_index: 2,
      source: 'MODEL',
      type: 'PLANNER_RESPONSE',
      status: 'DONE',
      created_at: '2026-11-28T11:58:40Z',
      model: 'gemini-4-neon-medium',
      content: '已完成后台任务。',
    },
  ]);

  const parsed = parseTranscriptFile('conv-system-only', transcriptPath);
  assert.ok(parsed);
  assert.equal(parsed.summary.title, '桌面会话');
  assert.equal(parsed.messages.length, 1);
  assert.equal(parsed.messages[0].role, 'assistant');
  assert.equal(parsed.messages[0].content, '已完成后台任务。');
});

test('deriveTitleFromMessages skips leading attachment lines and strips markdown headings', () => {
  const titleWithAttachment = deriveTitleFromMessages([
    {
      role: 'user',
      content:
        '<USER_REQUEST>\n@[d:\\docs\\poster.html]\n### 美化比赛展示立牌页面\n</USER_REQUEST>\n<ADDITIONAL_METADATA>\nTime\n</ADDITIONAL_METADATA>',
    },
  ]);
  assert.equal(titleWithAttachment, '美化比赛展示立牌页面');

  const emptyTitle = deriveTitleFromMessages([
    {
      role: 'user',
      content: '<USER_REQUEST>\n\n</USER_REQUEST><ADDITIONAL_METADATA>meta</ADDITIONAL_METADATA>',
    },
  ]);
  assert.equal(emptyTitle, '桌面会话');
});

test('DesktopMonitor.listSessions excludes internal subagent and swarm-worker transcripts while keeping real user sessions', (t) => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'ag-desktop-filter-'));
  t.after(() => fs.rmSync(root, { recursive: true, force: true }));

  const writeConv = (convId, entries, mtimeOffsetSec) => {
    const logsDir = path.join(root, convId, '.system_generated', 'logs');
    fs.mkdirSync(logsDir, { recursive: true });
    const filePath = path.join(logsDir, 'transcript.jsonl');
    fs.writeFileSync(filePath, entries.map((e) => JSON.stringify(e)).join('\n') + '\n', 'utf8');
    const ts = new Date(Date.now() - mtimeOffsetSec * 1000);
    fs.utimesSync(filePath, ts, ts);
  };

  // Newer internal swarm worker (only SYSTEM_MESSAGE + assistant thinking/reply)
  writeConv(
    'worker-system-only',
    [
      {
        step_index: 0,
        source: 'SYSTEM',
        type: 'SYSTEM_MESSAGE',
        status: 'DONE',
        created_at: '2026-11-28T12:00:00Z',
        content:
          'The following is a <SYSTEM_MESSAGE> not actually sent by the user.\n\n<SYSTEM_MESSAGE>\n[Message] timestamp=2026-11-28T12:00:00Z sender=coord content=You have just started. Your assignment (recorded on the board as #28 for @bridge-clean):\n</SYSTEM_MESSAGE>',
      },
      {
        step_index: 1,
        source: 'MODEL',
        type: 'PLANNER_RESPONSE',
        status: 'DONE',
        created_at: '2026-11-28T12:00:05Z',
        thinking: 'Coordinator finalized the task; all check suites pass.',
        content: 'All check suites pass.',
      },
    ],
    1
  );

  // Newer internal subagent with <swarm_worker> brief inside USER_INPUT
  writeConv(
    'worker-swarm-tag',
    [
      {
        step_index: 0,
        source: 'USER_EXPLICIT',
        type: 'USER_INPUT',
        status: 'DONE',
        created_at: '2026-11-28T12:00:10Z',
        content: '<swarm_worker>\nYou are ui-verifier, one agent in a swarm working together on one task.\n</swarm_worker>',
      },
      {
        step_index: 1,
        source: 'MODEL',
        type: 'PLANNER_RESPONSE',
        status: 'DONE',
        created_at: '2026-11-28T12:00:15Z',
        thinking: 'Auditing build output...',
        content: 'Verified APK.',
      },
    ],
    2
  );

  // Newer internal worker with board assignment brief inside USER_INPUT
  writeConv(
    'worker-board-brief',
    [
      {
        step_index: 0,
        source: 'USER_EXPLICIT',
        type: 'USER_INPUT',
        status: 'DONE',
        created_at: '2026-11-28T12:00:20Z',
        content:
          'You have just started. Your assignment (recorded on the board as #30 for @ui-verifier): verify build.',
      },
    ],
    3
  );

  // Genuine human user conversation (older than all 3 workers, must still be returned when limit=2!)
  writeConv(
    'human-session-1',
    [
      {
        step_index: 0,
        source: 'USER_EXPLICIT',
        type: 'USER_INPUT',
        status: 'DONE',
        created_at: '2026-11-28T11:30:00Z',
        content:
          '<USER_REQUEST>\n帮我把重构后的网站部署到云端\n</USER_REQUEST>\n<ADDITIONAL_METADATA>\nThe current local time is: 2026-11-28T19:30:00+08:00.\n</ADDITIONAL_METADATA>',
      },
      {
        step_index: 1,
        source: 'MODEL',
        type: 'PLANNER_RESPONSE',
        status: 'DONE',
        created_at: '2026-11-28T11:30:05Z',
        thinking: 'Initial impression favored checking deploy configs first.',
        content: '目前 [自习研习台-云端版](file:///d:/project/study) 已完成 **构建**，可执行 `npm run deploy`。',
      },
    ],
    10
  );

  // Plain-text human conversation (like existing bridge E2E fixture)
  writeConv(
    'human-session-2',
    [
      {
        step_index: 0,
        source: 'USER_EXPLICIT',
        type: 'USER_INPUT',
        status: 'DONE',
        created_at: '2026-11-28T11:00:00Z',
        content: 'Check git status on the project',
      },
    ],
    20
  );

  assert.equal(isInternalWorkerPrompt('<swarm_worker>brief</swarm_worker>'), true);
  assert.equal(isInternalWorkerPrompt('帮我修复主页布局'), false);

  const monitor = new DesktopMonitor(root);
  const listed = monitor.listSessions(2);

  assert.equal(listed.length, 2);
  assert.deepEqual(
    listed.map((s) => s.id),
    ['desktop_human-session-1', 'desktop_human-session-2']
  );
  assert.equal(listed[0].title, '帮我把重构后的网站部署到云端');
  assert.equal(
    listed[0].lastMessagePreview,
    '目前 自习研习台-云端版 已完成 构建，可执行 npm run deploy。'
  );
  assert.equal(listed[1].title, 'Check git status on the project');
  assert.equal(listed[1].lastMessagePreview, 'Check git status on the project');
});

test('derivePreviewFromMessages never leaks thinking and strips markdown syntax cleanly', (t) => {
  // Strips markdown links, images, bold, italic, backticks, headings while preserving snake_case filenames
  const formatted = formatPreviewText(
    '### 结果\n已生成 [自习研习台-云端版](file:///d:/比赛提交文件/自习研习台-云端版) 与 `qwen3_8_27b_colab_guide.md`，状态为 **已完成** 和 *可用*！'
  );
  assert.equal(
    formatted,
    '结果 已生成 自习研习台-云端版 与 qwen3_8_27b_colab_guide.md，状态为 已完成 和 可用！'
  );
  assert.equal(formatted.includes('file:///'), false);
  assert.equal(formatted.includes('**'), false);
  assert.equal(formatted.includes('`'), false);

  // Never falls back to thinking when latest assistant step has only thinking + toolCalls
  const { transcriptPath } = writeTempTranscript(t, 'conv-thinking-tail', [
    {
      step_index: 0,
      source: 'USER_EXPLICIT',
      type: 'USER_INPUT',
      status: 'DONE',
      created_at: '2026-11-28T11:00:00Z',
      content: '<USER_REQUEST>\n检查手机端页面\n</USER_REQUEST>',
    },
    {
      step_index: 1,
      source: 'MODEL',
      type: 'PLANNER_RESPONSE',
      status: 'DONE',
      created_at: '2026-11-28T11:00:05Z',
      thinking: 'Initial impression favored checking layout metrics.',
      content: '已检查 **[ChatScreen.kt](file:///d:/app/ChatScreen.kt)**，正在复核细节。',
    },
    {
      step_index: 2,
      source: 'MODEL',
      type: 'PLANNER_RESPONSE',
      status: 'DONE',
      created_at: '2026-11-28T11:00:08Z',
      thinking: 'Coordinate mismatch caused top header spacing to drift.',
      tool_calls: [{ name: 'read_file', args: { Path: 'ChatScreen.kt' } }],
      content: '',
    },
  ]);

  const parsed = parseTranscriptFile('conv-thinking-tail', transcriptPath);
  assert.ok(parsed);
  assert.equal(parsed.summary.lastMessagePreview, '已检查 ChatScreen.kt，正在复核细节。');
  assert.equal(parsed.summary.lastMessagePreview.includes('Coordinate mismatch'), false);

  // When assistant only has thinking (no visible content), fall back to latest cleaned user message
  assert.equal(
    derivePreviewFromMessages([
      { role: 'user', content: '<USER_REQUEST>\n看看这个 **报错** 怎么修\n</USER_REQUEST>' },
      { role: 'assistant', content: '', thinking: 'Internal English reasoning should never leak.' },
    ]),
    '看看这个 报错 怎么修'
  );

  // When neither assistant content nor user content is available, fall back to 点击查看对话详情
  assert.equal(
    derivePreviewFromMessages([
      { role: 'assistant', content: '', thinking: 'Only internal reasoning exists here.' },
    ]),
    '点击查看对话详情'
  );
  assert.equal(derivePreviewFromMessages([]), '点击查看对话详情');
});

test('parseTranscriptFile extracts verified uploaded image attachments and clears image-only placeholder text', (t) => {
  const convId = 'conv-media-01';
  const { root, transcriptPath } = writeTempTranscript(t, convId, [
    {
      step_index: 0,
      source: 'USER_EXPLICIT',
      type: 'USER_INPUT',
      status: 'DONE',
      created_at: '2026-11-28T13:00:00Z',
      content: [
        '<USER_REQUEST>',
        '',
        '</USER_REQUEST>',
        '<ADDITIONAL_METADATA>',
        'The current local time is: 2026-11-28T21:00:00+08:00.',
        '',
        'The user has uploaded 2 image(s):',
        `- C:/Users/Administrator/.gemini/antigravity/brain/${convId}/.user_uploaded/photo_1.png`,
        `- C:/Users/Administrator/.gemini/antigravity/brain/${convId}/.user_uploaded/../../escape.png`,
        `- C:/Users/Administrator/.gemini/antigravity/brain/${convId}/.user_uploaded/missing.jpg`,
        '</ADDITIONAL_METADATA>',
      ].join('\n'),
    },
    {
      step_index: 1,
      source: 'USER_EXPLICIT',
      type: 'USER_INPUT',
      status: 'DONE',
      created_at: '2026-11-28T13:00:05Z',
      content: [
        '<USER_REQUEST>',
        '帮我看看这张截图里的布局问题',
        '</USER_REQUEST>',
        '<ADDITIONAL_METADATA>',
        'The user has uploaded 1 image(s):',
        `- C:\\Users\\Administrator\\.gemini\\antigravity\\brain\\${convId}\\.user_uploaded\\shot_2.jpg`,
        '</ADDITIONAL_METADATA>',
      ].join('\n'),
    },
  ]);

  const uploadDir = path.join(root, convId, '.user_uploaded');
  fs.mkdirSync(uploadDir, { recursive: true });
  fs.writeFileSync(path.join(uploadDir, 'photo_1.png'), Buffer.from([0x89, 0x50, 0x4e, 0x47]));
  fs.writeFileSync(path.join(uploadDir, 'shot_2.jpg'), Buffer.from([0xff, 0xd8, 0xff, 0xe0]));
  fs.writeFileSync(path.join(root, 'escape.png'), Buffer.from([0x89, 0x50, 0x4e, 0x47]));

  const parsed = parseTranscriptFile(convId, transcriptPath, { brainDir: root });
  assert.ok(parsed);
  assert.equal(parsed.messages.length, 2);

  // Turn 0: image-only turn keeps content: "" when verified attachments exist, ignores traversal & missing files
  assert.equal(parsed.messages[0].content, '');
  assert.deepEqual(parsed.messages[0].attachments, [
    {
      id: `att_${convId}_1`,
      name: 'photo_1.png',
      url: `/api/desktop/media/${convId}/photo_1.png`,
      mimeType: 'image/png',
    },
  ]);

  // Turn 1: text + image keeps clean text and verified attachment
  assert.equal(parsed.messages[1].content, '帮我看看这张截图里的布局问题');
  assert.deepEqual(parsed.messages[1].attachments, [
    {
      id: `att_${convId}_1`,
      name: 'shot_2.jpg',
      url: `/api/desktop/media/${convId}/shot_2.jpg`,
      mimeType: 'image/jpeg',
    },
  ]);

  // Strict validation on resolveDesktopMediaFile
  assert.equal(resolveDesktopMediaFile(root, '../other', 'photo_1.png').status, 400);
  assert.equal(resolveDesktopMediaFile(root, convId, '../escape.png').status, 400);
  assert.equal(resolveDesktopMediaFile(root, convId, 'secret.txt').status, 400);
  assert.equal(resolveDesktopMediaFile(root, convId, 'missing.png').status, 404);
  const okMedia = resolveDesktopMediaFile(root, convId, 'photo_1.png');
  assert.equal(okMedia.ok, true);
  assert.equal(okMedia.mimeType, 'image/png');
  assert.equal(extractUploadedAttachments('', { brainDir: root, convId }).length, 0);
});

test('parseTranscriptFile pairs PLANNER_RESPONSE run_command with MODEL:GENERIC command outputs', (t) => {
  const convId = 'conv-real-terminal';
  const { root, transcriptPath } = writeTempTranscript(t, convId, [
    {
      step_index: 0,
      source: 'USER_EXPLICIT',
      type: 'USER_INPUT',
      status: 'DONE',
      created_at: '2026-11-28T10:00:00Z',
      content: '<USER_REQUEST>\n帮我跑一下测试\n</USER_REQUEST>',
    },
    {
      step_index: 1,
      source: 'MODEL',
      type: 'PLANNER_RESPONSE',
      status: 'DONE',
      created_at: '2026-11-28T10:00:02Z',
      model: 'gemini-4-neon-medium',
      tool_calls: [
        { name: 'read_file', args: { Path: 'd:\\project\\package.json' } },
        {
          name: 'default_api:run_command',
          args: {
            CommandLine: '"npm test"',
            toolSummary: '"Run unit tests"',
          },
        },
        {
          name: 'run_command',
          args: {
            CommandLine: '"adb install -r \\"app-debug.apk\\""',
            toolSummary: '"Install APK"',
          },
        },
        {
          name: 'run_command',
          args: {
            CommandLine: '"echo silent > nul"',
            toolSummary: '"Silent command"',
          },
        },
        {
          name: 'run_command',
          args: {
            CommandLine: '"node src/index.js"',
            toolSummary: '"Start bridge"',
          },
        },
      ],
      content: '正在执行测试与安装。',
    },
    {
      step_index: 2,
      source: 'MODEL',
      type: 'GENERIC',
      status: 'DONE',
      created_at: '2026-11-28T10:00:03Z',
      content: 'Created At: 2026-11-28T18:00:02+08:00\nShowing lines 1-10 of 10\n1: {"name":"bridge"}',
    },
    {
      step_index: 3,
      source: 'MODEL',
      type: 'GENERIC',
      status: 'DONE',
      created_at: '2026-11-28T10:00:05Z',
      content: [
        'Created At: 2026-11-28T18:00:02+08:00',
        'Completed At: 2026-11-28T18:00:05+08:00',
        'Created At: 2026-11-28T18:00:02+08:00',
        'Completed At: 2026-11-28T18:00:05+08:00',
        'Command exited with code 0.',
        '',
        'Command output:',
        '# tests 12',
        '# pass 12',
      ].join('\n'),
    },
    {
      step_index: 4,
      source: 'MODEL',
      type: 'GENERIC',
      status: 'DONE',
      created_at: '2026-11-28T10:00:08Z',
      content: [
        'Created At: 2026-11-28T18:00:06+08:00',
        'Completed At: 2026-11-28T18:00:08+08:00',
        'Command exited with code 1.',
        '',
        'Command output:',
        'adb: no devices/emulators found',
      ].join('\n'),
    },
    {
      step_index: 5,
      source: 'MODEL',
      type: 'GENERIC',
      status: 'DONE',
      created_at: '2026-11-28T10:00:09Z',
      content: [
        'Created At: 2026-11-28T18:00:09+08:00',
        'Completed At: 2026-11-28T18:00:09+08:00',
        'Command exited with code 0.',
        '',
        'No output from the command.',
      ].join('\n'),
    },
    {
      step_index: 6,
      source: 'MODEL',
      type: 'GENERIC',
      status: 'DONE',
      created_at: '2026-11-28T10:00:10Z',
      content: [
        'Created At: 2026-11-28T18:00:10+08:00',
        'Tool is running as a background task with task id: conv-real-terminal/task-1',
        'Task Description: node src/index.js',
        'Log output:',
        'Bridge listening on :38472',
      ].join('\n'),
    },
  ]);

  const parsed = parseTranscriptFile(convId, transcriptPath, { brainDir: root });
  assert.ok(parsed);
  assert.equal(parsed.terminalEntries.length, 4);

  const [e1, e2, e3, e4] = parsed.terminalEntries;
  assert.equal(e1.command, 'npm test');
  assert.equal(e1.exitCode, 0);
  assert.equal(e1.status, 'completed');
  assert.equal(e1.stdout, '# tests 12\n# pass 12');
  assert.equal(e1.stderr, '');
  assert.equal(e1.stdout.includes('Created At:'), false);
  assert.equal(e1.durationMs, 3000);

  assert.equal(e2.command, 'adb install -r "app-debug.apk"');
  assert.equal(e2.exitCode, 1);
  assert.equal(e2.status, 'failed');
  assert.equal(e2.stdout, '');
  assert.equal(e2.stderr, 'adb: no devices/emulators found');

  assert.equal(e3.command, 'echo silent > nul');
  assert.equal(e3.exitCode, 0);
  assert.equal(e3.status, 'completed');
  assert.equal(e3.stdout, '');
  assert.equal(e3.stderr, '');

  assert.equal(e4.command, 'node src/index.js');
  assert.equal(e4.exitCode, 0);
  assert.equal(e4.status, 'running');
  assert.ok(e4.stdout.includes('Bridge listening on :38472'));
  assert.equal(e4.stdout.includes('Created At:'), false);

  const monitor = new DesktopMonitor(root);
  const fetched = monitor.getTerminalEntries(`desktop_${convId}`, 10);
  assert.equal(fetched.length, 4);
  assert.equal(fetched[0].command, 'npm test');
});
