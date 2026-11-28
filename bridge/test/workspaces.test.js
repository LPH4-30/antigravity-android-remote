import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { WorkspaceManager } from '../src/workspaces.js';

function writeTimedFile(filePath, content, mtimeMs) {
  fs.mkdirSync(path.dirname(filePath), { recursive: true });
  fs.writeFileSync(filePath, content);
  const dt = new Date(mtimeMs);
  fs.utimesSync(filePath, dt, dt);
}

test('WorkspaceManager non-Git workspace returns recent modified files and preview diff while skipping ignored dirs and blocking traversal', async (t) => {
  const tmpRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'ag-ws-nongit-'));
  const wsDir = path.join(tmpRoot, 'project');
  const outsideSecret = path.join(tmpRoot, 'secret.txt');
  fs.mkdirSync(wsDir, { recursive: true });
  fs.writeFileSync(outsideSecret, 'TOP_SECRET', 'utf8');

  t.after(() => {
    fs.rmSync(tmpRoot, { recursive: true, force: true });
  });

  const now = Date.now();
  writeTimedFile(path.join(wsDir, 'src', 'app.js'), 'const a = 1;\nconst b = 2;\nconsole.log(a + b);', now - 1000);
  writeTimedFile(path.join(wsDir, 'README.md'), '# Non-Git Project\nHello world', now - 5000);

  // Ignored directories and binary extensions must be skipped
  writeTimedFile(path.join(wsDir, 'node_modules', 'pkg', 'index.js'), 'module.exports = {};', now);
  writeTimedFile(path.join(wsDir, 'build', 'output.js'), 'compiled', now);
  writeTimedFile(path.join(wsDir, '.gradle', 'cache.txt'), 'gradle', now);
  writeTimedFile(path.join(wsDir, 'assets', 'logo.png'), Buffer.from([0x89, 0x50, 0x4e, 0x47]), now);
  writeTimedFile(path.join(wsDir, 'app-debug.apk'), Buffer.from([0x50, 0x4b, 0x03, 0x04]), now);

  // Depth > 6 must be skipped
  writeTimedFile(
    path.join(wsDir, 'd1', 'd2', 'd3', 'd4', 'd5', 'd6', 'd7', 'too-deep.txt'),
    'too deep',
    now
  );

  const manager = new WorkspaceManager([wsDir], { watch: false });
  t.after(() => manager.close());

  const changes = await manager.getChanges(wsDir);
  assert.equal(changes.ok, true);
  assert.equal(changes.data.isGitRepo, false);
  assert.equal(changes.data.branch, '最近修改');
  assert.deepEqual(
    changes.data.files.map((f) => f.path),
    ['src/app.js', 'README.md']
  );
  assert.equal(changes.data.files[0].status, 'M');
  assert.equal(changes.data.files[0].staged, false);
  assert.equal(changes.data.files[0].additions, 3);
  assert.equal(changes.data.files[0].deletions, 0);
  assert.equal(changes.data.files[1].additions, 2);

  // Clean unified-diff preview for non-Git file via both getDiff and getFileDiff
  const diffRes = await manager.getFileDiff(wsDir, 'src/app.js');
  assert.equal(diffRes.ok, true);
  assert.equal(diffRes.data.file, 'src/app.js');
  assert.equal(diffRes.data.isBinary, false);
  assert.equal(diffRes.data.additions, 3);
  assert.equal(diffRes.data.deletions, 0);
  assert.equal(
    diffRes.data.diff,
    [
      '--- /dev/null',
      '+++ b/src/app.js',
      '@@ -0,0 +1,3 @@',
      '+const a = 1;',
      '+const b = 2;',
      '+console.log(a + b);',
    ].join('\n')
  );

  // Path traversal must remain strictly blocked
  const traversal = await manager.getFileDiff(wsDir, '../secret.txt');
  assert.equal(traversal.ok, false);
  assert.equal(traversal.status, 403);
  assert.equal(traversal.code, 'FORBIDDEN');

  const absBlocked = await manager.getFileDiff(wsDir, outsideSecret);
  assert.equal(absBlocked.ok, false);
  assert.equal(absBlocked.status, 403);
});
