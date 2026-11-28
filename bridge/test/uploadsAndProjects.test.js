import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import { createBridgeServer } from '../src/server.js';
import {
  decodeFileUriToPath,
  inferProjectRootFromPath,
  parseAppStorageConversationPaths,
} from '../src/desktopMonitor.js';
import {
  MAX_UPLOAD_BYTES,
  UploadManager,
  inferAttachmentKind,
  sanitizeUploadFileName,
} from '../src/uploadManager.js';
import {
  DesktopApiDriver,
  buildPromptWithAttachments,
} from '../src/drivers/desktopApiDriver.js';

function makeTempDir(prefix) {
  return fs.mkdtempSync(path.join(os.tmpdir(), prefix));
}

function toFileUri(absPath) {
  const normalized = absPath.replace(/\\/g, '/');
  const encoded = normalized
    .split('/')
    .map((seg, idx) => (idx === 0 && /^[A-Za-z]:$/.test(seg) ? encodeURIComponent(seg) : encodeURIComponent(seg)))
    .join('/');
  return `file:///${encoded.replace(/^\/+/, '')}`;
}

async function api(baseUrl, method, reqPath, { token, body, headers = {} } = {}) {
  const reqHeaders = { ...headers };
  if (token) reqHeaders.Authorization = `Bearer ${token}`;
  if (body !== undefined) reqHeaders['Content-Type'] = 'application/json';

  const res = await fetch(`${baseUrl}${reqPath}`, {
    method,
    headers: reqHeaders,
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });
  const text = await res.text();
  let json = null;
  try {
    json = JSON.parse(text);
  } catch {
    json = text;
  }
  return { status: res.status, headers: res.headers, json };
}

function startMockLsServer(conversations) {
  return new Promise((resolve, reject) => {
    const server = http.createServer((req, res) => {
      const chunks = [];
      req.on('data', (c) => chunks.push(c));
      req.on('end', () => {
        if (req.url === '/product.v1.ConversationService/ListConversations') {
          res.writeHead(200, { 'Content-Type': 'application/json' });
          res.end(JSON.stringify({ conversations }));
          return;
        }
        res.writeHead(404, { 'Content-Type': 'application/json' });
        res.end(JSON.stringify({ message: 'Not found' }));
      });
    });
    server.once('error', reject);
    server.listen(0, '127.0.0.1', () => {
      const addr = server.address();
      resolve({
        address: `127.0.0.1:${addr.port}`,
        close: () => new Promise((r) => server.close(() => r())),
      });
    });
  });
}

test('Desktop URI decoding, project root inference, and app_storage.json parsing', (t) => {
  assert.equal(
    decodeFileUriToPath('file:///d%3A/%E6%AF%94%E8%B5%9B%E6%8F%90%E4%BA%A4%E6%96%87%E4%BB%B6/%E7%AB%8B%E7%89%8C/poster.html'),
    'D:\\比赛提交文件\\立牌\\poster.html'
  );
  assert.equal(
    decodeFileUriToPath('file:///d%3A/antigravity_workspace/qwen3_8_27b_colab_guide.md'),
    'D:\\antigravity_workspace\\qwen3_8_27b_colab_guide.md'
  );
  assert.equal(decodeFileUriToPath('https://example.com/foo'), null);

  assert.equal(
    inferProjectRootFromPath('D:\\比赛提交文件\\立牌\\poster.html', { requireExists: false }),
    'D:\\比赛提交文件'
  );
  assert.equal(
    inferProjectRootFromPath('D:\\antigravity_workspace\\guide.md', { requireExists: false }),
    'D:\\antigravity_workspace'
  );
  // Internal agent dot-directories must be skipped
  assert.equal(
    inferProjectRootFromPath('C:\\Users\\Administrator\\.codex\\AGENTS.md', { requireExists: false }),
    null
  );
  assert.equal(
    inferProjectRootFromPath('C:\\Users\\Administrator\\.gemini\\antigravity\\brain\\abc\\notes.md', {
      requireExists: false,
    }),
    null
  );

  // Synthetic app_storage.json parsing with real temp directories
  const tmpRoot = makeTempDir('ag-app-storage-');
  t.after(() => fs.rmSync(tmpRoot, { recursive: true, force: true }));
  const projA = path.join(tmpRoot, '比赛项目');
  const projB = path.join(tmpRoot, 'ai-workspace');
  fs.mkdirSync(path.join(projA, 'docs'), { recursive: true });
  fs.mkdirSync(projB, { recursive: true });

  const storagePath = path.join(tmpRoot, 'app_storage.json');
  const auxSession = {
    version: 1,
    conversationPanes: {
      'conv-a': {
        tabs: [
          { content: { fileUri: toFileUri(path.join(projA, 'docs', 'spec.md')) } },
          { content: { directoryUri: toFileUri(projA) } },
        ],
      },
      'conv-b': {
        tabs: [{ content: { fileUri: toFileUri(path.join(projB, 'README.md')) } }],
      },
      'conv-ignored': {
        tabs: [{ content: { fileUri: 'file:///c%3A/Users/Administrator/.codex/AGENTS.md' } }],
      },
    },
  };
  fs.writeFileSync(
    storagePath,
    JSON.stringify({ 'aux-pane-v2-session': JSON.stringify(auxSession) }),
    'utf8'
  );

  const map = parseAppStorageConversationPaths(storagePath, {
    knownRoots: [projA, projB],
    requireExists: true,
  });
  assert.equal(map.get('conv-a'), projA);
  assert.equal(map.get('conv-b'), projB);
  assert.equal(map.has('conv-ignored'), false);
});

test('UploadManager helpers sanitize filenames, infer kinds, and enforce 25 MB limit', (t) => {
  assert.equal(inferAttachmentKind('image/png', 'x.png'), 'image');
  assert.equal(inferAttachmentKind('video/mp4', 'clip.mp4'), 'video');
  assert.equal(inferAttachmentKind('application/pdf', 'doc.pdf'), 'file');

  const ascii = sanitizeUploadFileName('../secret/photo_1.png', 'image/png');
  assert.equal(ascii.safeFileName, 'photo_1.png');
  assert.equal(ascii.displayName, 'photo_1.png');

  const chinese = sanitizeUploadFileName('我的截图 2026.png', 'image/png');
  assert.equal(chinese.displayName, '我的截图 2026.png');
  assert.match(chinese.safeFileName, /^[A-Za-z0-9._-]+\.png$/);

  const tmpDir = makeTempDir('ag-upload-unit-');
  t.after(() => fs.rmSync(tmpDir, { recursive: true, force: true }));
  const mgr = new UploadManager(tmpDir);

  // Oversized base64 rejected with 413 PAYLOAD_TOO_LARGE
  const oversizedB64 = Buffer.alloc(MAX_UPLOAD_BYTES + 16, 0x41).toString('base64');
  const tooBig = mgr.saveUpload({
    fileName: 'huge.bin',
    mimeType: 'application/octet-stream',
    dataBase64: oversizedB64,
  });
  assert.equal(tooBig.ok, false);
  assert.equal(tooBig.status, 413);
  assert.equal(tooBig.code, 'PAYLOAD_TOO_LARGE');

  // Empty base64 rejected with 400
  const emptyRes = mgr.saveUpload({ fileName: 'empty.txt', mimeType: 'text/plain', dataBase64: '   ' });
  assert.equal(emptyRes.ok, false);
  assert.equal(emptyRes.status, 400);
});

test('DesktopApiDriver appends attachment paths block and forwards session projectId to CreateConversation', async (t) => {
  const block = buildPromptWithAttachments('帮我分析这张图和视频', [
    { name: 'ui.png', mimeType: 'image/png', kind: 'image', localPath: 'D:\\bridge\\.data\\uploads\\upl_1_ui.png' },
    { name: 'demo.mp4', mimeType: 'video/mp4', kind: 'video', localPath: 'D:\\bridge\\.data\\uploads\\upl_2_demo.mp4' },
  ]);
  assert.ok(block.includes('[用户从手机端上传了附件，已保存在本机路径，可直接读取分析：'));
  assert.ok(block.includes('- ui.png (image/png): D:\\bridge\\.data\\uploads\\upl_1_ui.png'));
  assert.ok(block.includes('- demo.mp4 (video/mp4): D:\\bridge\\.data\\uploads\\upl_2_demo.mp4'));

  const attachmentOnly = buildPromptWithAttachments('', [
    { name: 'report.pdf', mimeType: 'application/pdf', kind: 'file', localPath: 'D:\\uploads\\report.pdf' },
  ]);
  assert.ok(attachmentOnly.startsWith('请查看并分析我上传的附件。'));
  assert.ok(attachmentOnly.includes('report.pdf (application/pdf): D:\\uploads\\report.pdf'));

  // Verify CreateConversation receives session.projectId and attachment block
  let capturedCreateBody = null;
  const mockServer = await new Promise((resolve, reject) => {
    const server = http.createServer((req, res) => {
      const chunks = [];
      req.on('data', (c) => chunks.push(c));
      req.on('end', () => {
        const body = JSON.parse(Buffer.concat(chunks).toString('utf8') || '{}');
        if (req.url === '/product.v1.ConversationService/CreateConversation') {
          capturedCreateBody = body;
          res.writeHead(200, { 'Content-Type': 'application/json' });
          res.end(JSON.stringify({ conversation: { id: 'conv-att-1' } }));
          return;
        }
        if (req.url === '/product.v1.ConversationService/GetConversation') {
          res.writeHead(200, { 'Content-Type': 'application/json' });
          res.end(JSON.stringify({ id: 'conv-att-1', state: { runState: 'RUN_STATE_IDLE' } }));
          return;
        }
        res.writeHead(404);
        res.end();
      });
    });
    server.once('error', reject);
    server.listen(0, '127.0.0.1', () => {
      const addr = server.address();
      resolve({ address: `127.0.0.1:${addr.port}`, close: () => new Promise((r) => server.close(() => r())) });
    });
  });
  t.after(() => mockServer.close());

  const driver = new DesktopApiDriver({
    address: mockServer.address,
    csrfToken: 'csrf-tok',
    projectId: 'default-proj-id',
    pollIntervalMs: 20,
  });

  await driver.runTurn({
    session: {
      id: 'sess_takeover_1',
      title: '续聊 · 比赛项目',
      projectId: 'inherited-proj-id',
      workspacePath: 'D:\\比赛提交文件',
      messages: [
        { role: 'user', content: 'old' },
        { role: 'assistant', content: 'reply' },
      ],
    },
    prompt: '请看这个视频',
    model: 'gemini-4-neon-medium',
    attachments: [
      { name: 'clip.mp4', mimeType: 'video/mp4', kind: 'video', localPath: 'D:\\uploads\\upl_9_clip.mp4' },
    ],
    callbacks: {},
  });

  assert.equal(capturedCreateBody.projectId, 'inherited-proj-id');
  assert.ok(capturedCreateBody.prompt[0].text.includes('请看这个视频'));
  assert.ok(capturedCreateBody.prompt[0].text.includes('- clip.mp4 (video/mp4): D:\\uploads\\upl_9_clip.mp4'));
});

test('HTTP E2E: Desktop project discovery, session projectId/projectName, uploads, and attachment forwarding', async (t) => {
  const tmpRoot = makeTempDir('ag-proj-upload-e2e-');
  const dataDir = path.join(tmpRoot, 'data');
  const brainDir = path.join(tmpRoot, 'brain');
  const defaultProjDir = path.join(tmpRoot, '反重力手机端');
  const secondProjDir = path.join(tmpRoot, '比赛提交文件');
  fs.mkdirSync(defaultProjDir, { recursive: true });
  fs.mkdirSync(path.join(secondProjDir, 'docs'), { recursive: true });

  // Seed two Desktop conversations belonging to different projects
  const seedConv = (convId, userPrompt) => {
    const logsDir = path.join(brainDir, convId, '.system_generated', 'logs');
    fs.mkdirSync(logsDir, { recursive: true });
    fs.writeFileSync(
      path.join(logsDir, 'transcript.jsonl'),
      JSON.stringify({
        step_index: 1,
        source: 'USER_EXPLICIT',
        type: 'USER_INPUT',
        status: 'COMPLETED',
        created_at: '2026-11-28T14:00:00.000Z',
        content: `<USER_REQUEST>\n${userPrompt}\n</USER_REQUEST>`,
      }) + '\n',
      'utf8'
    );
  };
  seedConv('conv-proj-1', '优化手机端项目分组');
  seedConv('conv-proj-2', '准备比赛答辩材料');
  seedConv('conv-proj-2b', '部署比赛云端页面');

  // app_storage.json maps conv-proj-2 to secondProjDir; conv-proj-2b is NOT in app_storage
  // and must inherit secondProjDir via shared projectId from ListConversations!
  const appStoragePath = path.join(tmpRoot, 'app_storage.json');
  fs.writeFileSync(
    appStoragePath,
    JSON.stringify({
      'aux-pane-v2-session': JSON.stringify({
        version: 1,
        conversationPanes: {
          'conv-proj-2': {
            tabs: [{ content: { fileUri: toFileUri(path.join(secondProjDir, 'docs', 'pitch.md')) } }],
          },
        },
      }),
    }),
    'utf8'
  );

  const mockLs = await startMockLsServer([
    {
      id: 'conv-proj-1',
      metadata: { projectId: 'proj-uuid-main' },
      annotations: { title: 'Mobile Remote' },
      state: { runState: 'RUN_STATE_IDLE' },
    },
    {
      id: 'conv-proj-2',
      metadata: { projectId: 'proj-uuid-comp' },
      annotations: { title: 'Competition Pitch' },
      state: { runState: 'RUN_STATE_IDLE' },
    },
    {
      id: 'conv-proj-2b',
      metadata: { projectId: 'proj-uuid-comp' },
      annotations: { title: 'Competition Deploy' },
      state: { runState: 'RUN_STATE_RUNNING' },
    },
  ]);

  // Spy driver to assert exact projectId and resolved attachments passed into driver.runTurn
  const capturedTurns = [];
  const spyDriver = {
    id: 'spy-driver',
    getStatus: () => ({ driver: 'spy-driver', ready: true, message: 'ok' }),
    getModels: () => ({ driver: 'spy-driver', defaultModel: 'gemini-4-neon-medium', models: [] }),
    async runTurn({ session, prompt, model, attachments, callbacks }) {
      capturedTurns.push({
        sessionId: session.id,
        workspacePath: session.workspacePath,
        projectId: session.projectId,
        projectName: session.projectName,
        prompt,
        model,
        attachments,
      });
      callbacks.onDelta?.(`received:${prompt}|att=${(attachments || []).length}`);
      return { cancelled: false };
    },
  };

  const bridge = createBridgeServer({
    host: '127.0.0.1',
    port: 0,
    dataDir,
    brainDir,
    workspaces: [defaultProjDir],
    appStoragePath,
    defaultProjectId: 'proj-uuid-main',
    desktopApiAddress: mockLs.address,
    desktopApiCsrfToken: 'test-csrf',
    discoverDesktopProjects: true,
    driverInstance: spyDriver,
    watchWorkspaces: false,
    initialCode: '112233',
  });

  const { port } = await bridge.start();
  const baseUrl = `http://127.0.0.1:${port}`;

  t.after(async () => {
    await bridge.stop();
    await mockLs.close();
    fs.rmSync(tmpRoot, { recursive: true, force: true });
  });

  const pairRes = await api(baseUrl, 'POST', '/api/pair', {
    body: { code: '112233', deviceName: 'Upload Test Phone' },
  });
  assert.equal(pairRes.status, 200);
  const token = pairRes.json.token;

  // 1. GET /api/workspaces discovers both defaultProjDir and secondProjDir
  const wsRes = await api(baseUrl, 'GET', '/api/workspaces', { token });
  assert.equal(wsRes.status, 200);
  const wsNames = wsRes.json.workspaces.map((w) => w.name);
  assert.ok(wsNames.includes('反重力手机端'), `Expected 反重力手机端 in ${JSON.stringify(wsNames)}`);
  assert.ok(wsNames.includes('比赛提交文件'), `Expected 比赛提交文件 in ${JSON.stringify(wsNames)}`);
  const compWs = wsRes.json.workspaces.find((w) => w.name === '比赛提交文件');
  assert.equal(compWs.projectId, 'proj-uuid-comp');

  // GET /api/workspaces/changes works on dynamically discovered project!
  const changesRes = await api(
    baseUrl,
    'GET',
    `/api/workspaces/changes?path=${encodeURIComponent(secondProjDir)}`,
    { token }
  );
  assert.equal(changesRes.status, 200);
  assert.equal(changesRes.json.workspacePath, secondProjDir);

  // 2. GET /api/sessions attaches projectId, projectName, workspacePath on all Desktop sessions
  const sessRes = await api(baseUrl, 'GET', '/api/sessions?source=desktop', { token });
  assert.equal(sessRes.status, 200);
  const s1 = sessRes.json.sessions.find((s) => s.id === 'desktop_conv-proj-1');
  const s2 = sessRes.json.sessions.find((s) => s.id === 'desktop_conv-proj-2');
  const s2b = sessRes.json.sessions.find((s) => s.id === 'desktop_conv-proj-2b');
  assert.equal(s1.projectId, 'proj-uuid-main');
  assert.equal(s1.projectName, '反重力手机端');
  assert.equal(s1.workspacePath, defaultProjDir);
  assert.equal(s2.projectId, 'proj-uuid-comp');
  assert.equal(s2.projectName, '比赛提交文件');
  assert.equal(s2.workspacePath, secondProjDir);
  assert.equal(s2b.projectId, 'proj-uuid-comp');
  assert.equal(s2b.projectName, '比赛提交文件');
  assert.equal(s2b.workspacePath, secondProjDir);
  assert.equal(s2b.runState, 'running');

  // 3. POST /api/uploads auth, image/video/file upload, size check, and GET /api/uploads/:id/:filename
  const unauthUpload = await api(baseUrl, 'POST', '/api/uploads', {
    body: { fileName: 'a.png', mimeType: 'image/png', dataBase64: Buffer.from('abc').toString('base64') },
  });
  assert.equal(unauthUpload.status, 401);

  const imgBytes = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
  const vidBytes = Buffer.from('fake-mp4-video-payload-bytes');
  const pdfBytes = Buffer.from('%PDF-1.4\n%test\n');

  const upImg = await api(baseUrl, 'POST', '/api/uploads', {
    token,
    body: { fileName: '截图.png', mimeType: 'image/png', dataBase64: imgBytes.toString('base64') },
  });
  assert.equal(upImg.status, 201);
  assert.equal(upImg.json.attachment.kind, 'image');
  assert.equal(upImg.json.attachment.mimeType, 'image/png');
  assert.equal(upImg.json.attachment.size, imgBytes.length);
  assert.equal(upImg.json.attachment.localPath, undefined); // Never leak host path!
  assert.ok(upImg.json.attachment.url.startsWith(`/api/uploads/${upImg.json.attachment.id}/`));

  const upVid = await api(baseUrl, 'POST', '/api/uploads', {
    token,
    body: { fileName: 'demo.mp4', mimeType: 'video/mp4', dataBase64: vidBytes.toString('base64') },
  });
  assert.equal(upVid.status, 201);
  assert.equal(upVid.json.attachment.kind, 'video');
  assert.equal(upVid.json.attachment.url, `/api/uploads/${upVid.json.attachment.id}/demo.mp4`);

  const upPdf = await api(baseUrl, 'POST', '/api/uploads', {
    token,
    body: { fileName: 'spec.pdf', mimeType: 'application/pdf', dataBase64: pdfBytes.toString('base64') },
  });
  assert.equal(upPdf.status, 201);
  assert.equal(upPdf.json.attachment.kind, 'file');

  // GET /api/uploads/:id/:filename auth + headers + traversal protection
  const getUnauth = await fetch(`${baseUrl}${upVid.json.attachment.url}`);
  assert.equal(getUnauth.status, 401);

  const getWithHeader = await fetch(`${baseUrl}${upVid.json.attachment.url}`, {
    headers: { Authorization: `Bearer ${token}` },
  });
  assert.equal(getWithHeader.status, 200);
  assert.equal(getWithHeader.headers.get('content-type'), 'video/mp4');
  assert.equal(getWithHeader.headers.get('x-content-type-options'), 'nosniff');
  assert.deepEqual(Buffer.from(await getWithHeader.arrayBuffer()), vidBytes);

  const getWithQuery = await fetch(
    `${baseUrl}${upImg.json.attachment.url}?token=${encodeURIComponent(token)}`
  );
  assert.equal(getWithQuery.status, 200);
  assert.deepEqual(Buffer.from(await getWithQuery.arrayBuffer()), imgBytes);

  for (const badPath of [
    `/api/uploads/${upVid.json.attachment.id}/..%2F..%2Ftokens.json`,
    `/api/uploads/..%2Fdata/demo.mp4`,
    `/api/uploads/${upVid.json.attachment.id}/.hidden`,
  ]) {
    const badRes = await fetch(`${baseUrl}${badPath}`, {
      headers: { Authorization: `Bearer ${token}` },
    });
    assert.ok(badRes.status === 400 || badRes.status === 403, `Expected 400/403 for ${badPath}, got ${badRes.status}`);
  }

  // 4. POST /api/sessions/:id/messages with attachments ONLY (empty content) + anti-spoofing check
  const createdSess = await api(baseUrl, 'POST', '/api/sessions', {
    token,
    body: { workspacePath: secondProjDir, title: 'Upload Chat' },
  });
  assert.equal(createdSess.status, 201);
  assert.equal(createdSess.json.session.projectId, 'proj-uuid-comp');
  assert.equal(createdSess.json.session.projectName, '比赛提交文件');

  // Unknown attachment id rejected with 400
  const unknownAtt = await api(baseUrl, 'POST', `/api/sessions/${createdSess.json.session.id}/messages`, {
    token,
    body: { content: '', attachments: [{ id: 'upl_doesnotexist', localPath: 'C:\\Windows\\win.ini' }] },
  });
  assert.equal(unknownAtt.status, 400);

  // Valid attachment with spoofed localPath -> server ignores spoofed path and resolves real upload path
  const sendAtt = await api(baseUrl, 'POST', `/api/sessions/${createdSess.json.session.id}/messages`, {
    token,
    body: {
      content: '',
      attachments: [
        { id: upImg.json.attachment.id, localPath: 'C:\\Windows\\System32\\drivers\\etc\\hosts' },
        { id: upPdf.json.attachment.id },
      ],
    },
  });
  assert.equal(sendAtt.status, 202);

  // Wait briefly for spyDriver to complete
  await new Promise((r) => setTimeout(r, 40));
  assert.equal(capturedTurns.length, 1);
  assert.equal(capturedTurns[0].projectId, 'proj-uuid-comp');
  assert.equal(capturedTurns[0].attachments.length, 2);
  assert.ok(capturedTurns[0].attachments[0].localPath.includes(path.join('data', 'uploads')));
  assert.equal(capturedTurns[0].attachments[0].localPath.includes('System32'), false);

  const detailAfterSend = await api(baseUrl, 'GET', `/api/sessions/${createdSess.json.session.id}`, { token });
  assert.equal(detailAfterSend.json.session.messages[0].attachments.length, 2);
  assert.equal(detailAfterSend.json.session.messages[0].attachments[0].id, upImg.json.attachment.id);
  assert.equal(detailAfterSend.json.session.messages[0].attachments[0].localPath, undefined);

  // 5. POST /api/sessions/:id/takeover inherits projectId/projectName/workspacePath & forwards attachments
  const takeoverRes = await api(baseUrl, 'POST', '/api/sessions/desktop_conv-proj-2/takeover', {
    token,
    body: {
      content: '',
      attachments: [{ id: upVid.json.attachment.id }],
    },
  });
  assert.equal(takeoverRes.status, 201);
  assert.equal(takeoverRes.json.session.workspacePath, secondProjDir);
  assert.equal(takeoverRes.json.session.projectId, 'proj-uuid-comp');
  assert.equal(takeoverRes.json.session.projectName, '比赛提交文件');

  await new Promise((r) => setTimeout(r, 40));
  assert.equal(capturedTurns.length, 2);
  assert.equal(capturedTurns[1].projectId, 'proj-uuid-comp');
  assert.equal(capturedTurns[1].workspacePath, secondProjDir);
  assert.equal(capturedTurns[1].attachments.length, 1);
  assert.equal(capturedTurns[1].attachments[0].kind, 'video');
  assert.ok(capturedTurns[1].attachments[0].localPath.endsWith(`${upVid.json.attachment.id}_demo.mp4`));
});
