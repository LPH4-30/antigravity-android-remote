import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import {
  DesktopApiDriver,
  buildPromptWithHistory,
  detectDesktopApi,
} from '../src/drivers/desktopApiDriver.js';
import { createDriver } from '../src/drivers/index.js';
import { formatUserFacingError } from '../src/drivers/base.js';
import { SessionManager } from '../src/sessionManager.js';

function makeTempDir(prefix) {
  return fs.mkdtempSync(path.join(os.tmpdir(), prefix));
}

function startMockConversationServer(handler) {
  return new Promise((resolve, reject) => {
    const server = http.createServer((req, res) => {
      const chunks = [];
      req.on('data', (c) => chunks.push(c));
      req.on('end', async () => {
        const raw = Buffer.concat(chunks).toString('utf8');
        let body = {};
        try {
          body = raw ? JSON.parse(raw) : {};
        } catch {
          body = {};
        }
        try {
          await handler(req, res, body);
        } catch (err) {
          res.writeHead(500, { 'Content-Type': 'application/json' });
          res.end(JSON.stringify({ message: err.message }));
        }
      });
    });
    server.once('error', reject);
    server.listen(0, '127.0.0.1', () => {
      const addr = server.address();
      resolve({
        server,
        address: `127.0.0.1:${addr.port}`,
        close: () => new Promise((r) => server.close(() => r())),
      });
    });
  });
}

test('DesktopApiDriver streams CreateConversation + GetConversation polling + incremental transcript.jsonl', async (t) => {
  const tmpRoot = makeTempDir('ag-desktop-api-test-');
  const brainDir = path.join(tmpRoot, 'brain');
  const convId = 'conv-live-001';
  const logsDir = path.join(brainDir, convId, '.system_generated', 'logs');
  const transcriptPath = path.join(logsDir, 'transcript.jsonl');
  fs.mkdirSync(logsDir, { recursive: true });

  const recordedRequests = [];
  let getPollCount = 0;

  const mock = await startMockConversationServer((req, res, body) => {
    recordedRequests.push({
      url: req.url,
      headers: {
        contentType: req.headers['content-type'],
        protocol: req.headers['connect-protocol-version'],
        csrf: req.headers['x-antigravity-csrf-token'],
      },
      body,
    });

    if (req.url === '/product.v1.ConversationService/CreateConversation') {
      // Initial user input line written to transcript
      fs.writeFileSync(
        transcriptPath,
        JSON.stringify({
          step_index: 1,
          source: 'USER_EXPLICIT',
          type: 'USER_INPUT',
          status: 'COMPLETED',
          content: body.prompt?.[0]?.text || '',
        }) + '\n',
        'utf8'
      );
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ conversation: { id: convId, state: { runState: 'RUN_STATE_RUNNING' } } }));
      return;
    }

    if (req.url === '/product.v1.ConversationService/GetConversation') {
      getPollCount += 1;
      if (getPollCount === 1) {
        // Step 2: thinking + tool_call + partial content
        fs.appendFileSync(
          transcriptPath,
          JSON.stringify({
            step_index: 2,
            source: 'MODEL',
            type: 'PLANNER_RESPONSE',
            status: 'RUNNING',
            thinking: '正在检查项目目录结构...',
            tool_calls: [{ id: 'tc_1', name: 'run_command', args: { CommandLine: 'git status' } }],
            content: '我先查看一下仓库状态。',
          }) + '\n',
          'utf8'
        );
        res.writeHead(200, { 'Content-Type': 'application/json' });
        res.end(JSON.stringify({ id: convId, state: { runState: 'RUN_STATE_RUNNING' } }));
        return;
      }

      if (getPollCount === 2) {
        // Step 3: tool result + terminal output
        fs.appendFileSync(
          transcriptPath,
          JSON.stringify({
            step_index: 3,
            source: 'MODEL',
            type: 'GENERIC',
            status: 'COMPLETED',
            command: 'git status',
            stdout: 'On branch main\nnothing to commit\n',
            stderr: '',
            exit_code: 0,
            output: 'On branch main\nnothing to commit',
          }) + '\n',
          'utf8'
        );
        res.writeHead(200, { 'Content-Type': 'application/json' });
        res.end(JSON.stringify({ id: convId, state: { runState: 'RUN_STATE_RUNNING' } }));
        return;
      }

      // Poll 3: final assistant reply written right as runState becomes RUN_STATE_IDLE
      fs.appendFileSync(
        transcriptPath,
        JSON.stringify({
          step_index: 4,
          source: 'MODEL',
          type: 'PLANNER_RESPONSE',
          status: 'COMPLETED',
          content: '仓库当前非常干净，没有未提交修改。',
        }) + '\n',
        'utf8'
      );
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ id: convId, state: { runState: 'RUN_STATE_IDLE' } }));
      return;
    }

    res.writeHead(404, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ message: 'Not found' }));
  });

  t.after(async () => {
    await mock.close();
    fs.rmSync(tmpRoot, { recursive: true, force: true });
  });

  const driver = new DesktopApiDriver({
    address: mock.address,
    csrfToken: 'test-csrf-token-123',
    projectId: 'proj-xyz',
    brainDir,
    pollIntervalMs: 25,
  });

  assert.deepEqual(driver.getStatus(), {
    driver: 'desktop-api',
    ready: true,
    supportsExecutionPolicy: false,
    message: '已直连本机 Antigravity 桌面端账号',
  });

  const thinkings = [];
  const toolCalls = [];
  const toolResults = [];
  const deltas = [];
  const termLogs = [];

  const result = await driver.sendPrompt({
    sessionId: 'sess_1',
    title: '仓库检查',
    prompt: '帮我检查一下 git 状态',
    model: 'gemini-4-neon-medium',
    history: [
      { role: 'user', content: '我们在哪个分支？' },
      { role: 'assistant', content: '当前在 main 分支。' },
    ],
    onThinking: (d) => thinkings.push(d),
    onToolCall: (tc) => toolCalls.push(tc),
    onToolResult: (tr) => toolResults.push(tr),
    onDelta: (d) => deltas.push(d),
    onTerminalLog: (log) => termLogs.push(log),
  });

  assert.equal(result.cancelled, false);
  assert.equal(result.conversationId, convId);

  // Verify CreateConversation headers and payload
  const createReq = recordedRequests[0];
  assert.equal(createReq.url, '/product.v1.ConversationService/CreateConversation');
  assert.equal(createReq.headers.contentType, 'application/json');
  assert.equal(createReq.headers.protocol, '1');
  assert.equal(createReq.headers.csrf, 'test-csrf-token-123');
  assert.equal(createReq.body.title, '仓库检查');
  assert.equal(createReq.body.model, 'gemini-4-neon-medium');
  assert.equal(createReq.body.projectId, 'proj-xyz');
  assert.ok(createReq.body.prompt[0].text.includes('[此前对话上下文]'));
  assert.ok(createReq.body.prompt[0].text.includes('我们在哪个分支？'));
  assert.ok(createReq.body.prompt[0].text.includes('帮我检查一下 git 状态'));

  // Verify streamed callbacks
  assert.equal(thinkings.join(''), '正在检查项目目录结构...');
  assert.equal(toolCalls.length, 1);
  assert.equal(toolCalls[0].toolCallId, 'tc_1');
  assert.equal(toolCalls[0].name, 'run_command');
  assert.equal(toolResults.length, 1);
  assert.equal(toolResults[0].toolCallId, 'tc_1');
  assert.equal(toolResults[0].status, 'completed');
  assert.ok(toolResults[0].output.includes('nothing to commit'));
  assert.equal(termLogs.length, 1);
  assert.equal(termLogs[0].command, 'git status');
  assert.equal(deltas.join(''), '我先查看一下仓库状态。\n\n仓库当前非常干净，没有未提交修改。');
});

test('DesktopApiDriver aborts cleanly when signal is triggered during polling', async (t) => {
  const tmpRoot = makeTempDir('ag-desktop-abort-test-');
  const brainDir = path.join(tmpRoot, 'brain');
  const convId = 'conv-abort-001';

  const mock = await startMockConversationServer((req, res) => {
    if (req.url === '/product.v1.ConversationService/CreateConversation') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ conversation: { id: convId } }));
      return;
    }
    if (req.url === '/product.v1.ConversationService/GetConversation') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ id: convId, state: { runState: 'RUN_STATE_RUNNING' } }));
      return;
    }
    res.writeHead(404);
    res.end();
  });

  t.after(async () => {
    await mock.close();
    fs.rmSync(tmpRoot, { recursive: true, force: true });
  });

  const driver = new DesktopApiDriver({
    address: mock.address,
    csrfToken: 'tok',
    brainDir,
    pollIntervalMs: 30,
  });

  const controller = new AbortController();
  setTimeout(() => controller.abort(), 70);

  const result = await driver.sendPrompt({
    sessionId: 'sess_abort',
    prompt: 'Long running task',
    signal: controller.signal,
  });

  assert.equal(result.cancelled, true);
  assert.equal(result.conversationId, convId);
});

test('DesktopApiDriver returns clean Chinese errors without raw stack traces on HTTP/network failure', async (t) => {
  const mock = await startMockConversationServer((_req, res) => {
    res.writeHead(401, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ message: 'invalid csrf token' }));
  });
  t.after(() => mock.close());

  const driver401 = new DesktopApiDriver({
    address: mock.address,
    csrfToken: 'bad-token',
    pollIntervalMs: 20,
  });

  await assert.rejects(
    () => driver401.sendPrompt({ sessionId: 's1', prompt: 'hello' }),
    (err) => {
      assert.ok(err.message.includes('鉴权失败'));
      assert.equal(err.message.includes('\n'), false);
      return true;
    }
  );

  // Unreachable port
  const driverDown = new DesktopApiDriver({
    address: '127.0.0.1:1',
    csrfToken: 'tok',
    httpTimeoutMs: 1000,
  });

  await assert.rejects(
    () => driverDown.sendPrompt({ sessionId: 's2', prompt: 'hello' }),
    (err) => {
      assert.ok(err.message.includes('Antigravity 桌面端'));
      assert.equal(err.message.includes('\n'), false);
      return true;
    }
  );
});

test('createDriver("auto") follows exact priority: GEMINI_API_KEY+python-sdk -> desktop-api -> agy-cli -> local-fallback', () => {
  // 1. GEMINI_API_KEY + python-sdk available -> python-sdk
  const d1 = createDriver('auto', {
    env: {
      GEMINI_API_KEY: 'AIza-test-key',
      ANTIGRAVITY_LS_ADDRESS: '127.0.0.1:9999',
      ANTIGRAVITY_CSRF_TOKEN: 'csrf-123',
    },
    detectPythonSdkFn: () => '/usr/bin/python3',
    detectAgyCliFn: () => '/usr/bin/agy',
  });
  assert.equal(d1.id, 'python-sdk');

  // 2. No GEMINI_API_KEY (even if python-sdk is installed!) + desktop env -> desktop-api
  const d2 = createDriver('auto', {
    env: {
      ANTIGRAVITY_LS_ADDRESS: '127.0.0.1:9999',
      ANTIGRAVITY_CSRF_TOKEN: 'csrf-123',
    },
    detectPythonSdkFn: () => '/usr/bin/python3',
    detectAgyCliFn: () => '/usr/bin/agy',
  });
  assert.equal(d2.id, 'desktop-api');
  assert.deepEqual(d2.getStatus(), {
    driver: 'desktop-api',
    ready: true,
    supportsExecutionPolicy: false,
    message: '已直连本机 Antigravity 桌面端账号',
  });

  // 3. No GEMINI_API_KEY, no desktop env, agy CLI available -> agy-cli
  const d3 = createDriver('auto', {
    env: {},
    detectPythonSdkFn: () => '/usr/bin/python3',
    detectDesktopApiFn: () => null,
    detectAgyCliFn: () => '/usr/bin/agy',
  });
  assert.equal(d3.id, 'agy-cli');

  // 4. Nothing available -> local-fallback with friendly Chinese guidance
  const d4 = createDriver('auto', {
    env: {},
    detectPythonSdkFn: () => null,
    detectDesktopApiFn: () => null,
    detectAgyCliFn: () => null,
  });
  assert.equal(d4.id, 'local-fallback');
  assert.equal(
    d4.getStatus().message,
    '未检测到反重力桌面端连接或 Gemini API 密钥，请在桌面端启动桥接服务或配置密钥'
  );

  // Helper sanity checks
  assert.equal(detectDesktopApi({ ANTIGRAVITY_LS_ADDRESS: '127.0.0.1:1234' }), null);
  assert.deepEqual(
    detectDesktopApi({
      ANTIGRAVITY_LS_ADDRESS: '127.0.0.1:1234',
      ANTIGRAVITY_CSRF_TOKEN: 'abc',
      ANTIGRAVITY_PROJECT_ID: 'p1',
    }),
    { address: '127.0.0.1:1234', csrfToken: 'abc', projectId: 'p1' }
  );
  assert.equal(buildPromptWithHistory('你好', []), '你好');
});

test('formatUserFacingError and SessionManager never expose raw multi-line Python tracebacks', async (t) => {
  const pyKeyTraceback = [
    'Traceback (most recent call last):',
    '  File "<string>", line 114, in <module>',
    '  File "C:\\Python312\\Lib\\site-packages\\google\\antigravity\\agent.py", line 88, in __aenter__',
    'ValueError: GEMINI_API_KEY environment variable is required when using GeminiAPIEndpoint',
  ].join('\n');

  const keyMsg = formatUserFacingError(pyKeyTraceback);
  assert.equal(keyMsg.includes('Traceback'), false);
  assert.equal(keyMsg.includes('\n'), false);
  assert.ok(keyMsg.includes('Gemini API 密钥'));

  const genericPyTraceback = [
    'Traceback (most recent call last):',
    '  File "<string>", line 100, in main',
    '  File "agent.py", line 42, in run',
    'RuntimeError: unexpected protocol framing mismatch',
  ].join('\n');

  const genericMsg = formatUserFacingError(genericPyTraceback);
  assert.equal(genericMsg.includes('Traceback'), false);
  assert.equal(genericMsg.includes('File "'), false);
  assert.equal(genericMsg.includes('\n'), false);
  assert.ok(genericMsg.startsWith('执行失败：'));

  // Verify SessionManager sanitizes driver errors before broadcasting session.state
  const tmpRoot = makeTempDir('ag-sm-err-test-');
  t.after(() => fs.rmSync(tmpRoot, { recursive: true, force: true }));

  const broadcasts = [];
  const sm = new SessionManager({
    dataDir: tmpRoot,
    driver: {
      id: 'python-sdk',
      async runTurn() {
        throw new Error(pyKeyTraceback);
      },
    },
    workspaceManager: {
      getDefaultWorkspace: () => tmpRoot,
      resolveAllowedWorkspace: () => tmpRoot,
    },
    desktopMonitor: {
      listSessions: () => [],
      getSession: () => null,
      getTerminalEntries: () => [],
    },
    wsHub: {
      broadcast: (type, sessionId, payload) => broadcasts.push({ type, sessionId, payload }),
    },
  });

  const created = sm.createSession({ title: 'Error Test' });
  assert.equal(created.ok, true);
  const sendRes = sm.sendMessage(created.session.id, { content: 'hi' });
  assert.equal(sendRes.ok, true);

  // Wait briefly for async _executeRun to finish
  for (let i = 0; i < 40; i += 1) {
    if (broadcasts.some((b) => b.type === 'session.state' && b.payload.runState === 'error')) {
      break;
    }
    await new Promise((r) => setTimeout(r, 15));
  }

  const errEvent = broadcasts.find((b) => b.type === 'session.state' && b.payload.runState === 'error');
  assert.ok(errEvent, 'Expected session.state error broadcast');
  assert.equal(errEvent.payload.error.includes('Traceback'), false);
  assert.equal(errEvent.payload.error.includes('\n'), false);
  assert.ok(errEvent.payload.error.includes('Gemini API 密钥'));

  const detail = sm.getSession(created.session.id);
  const assistantMsg = detail.messages[detail.messages.length - 1];
  assert.equal(assistantMsg.content, errEvent.payload.error);
});
