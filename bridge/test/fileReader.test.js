import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { readReadableDocument, resolveSafeReadablePath } from '../src/fileReader.js';

test('fileReader reads workspace Markdown, brain Artifact, binary PDF metadata, and blocks outside paths & .env', () => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'agy-filereader-'));
  const wsDir = path.join(root, 'workspace');
  const brainDir = path.join(root, 'brain');
  const outsideDir = path.join(root, 'secret');
  fs.mkdirSync(wsDir, { recursive: true });
  fs.mkdirSync(path.join(brainDir, 'conv-1'), { recursive: true });
  fs.mkdirSync(outsideDir, { recursive: true });

  const mdFile = path.join(wsDir, 'README.md');
  const envFile = path.join(wsDir, '.env');
  const pdfFile = path.join(wsDir, 'report.pdf');
  const artifactFile = path.join(brainDir, 'conv-1', 'plan.md');
  const outsideFile = path.join(outsideDir, 'private.txt');

  fs.writeFileSync(mdFile, '# Title\n\nHello portable reader!', 'utf8');
  fs.writeFileSync(envFile, 'SECRET=123', 'utf8');
  fs.writeFileSync(pdfFile, Buffer.from('%PDF-1.4 fake pdf'));
  fs.writeFileSync(artifactFile, '## Plan\n- Step 1', 'utf8');
  fs.writeFileSync(outsideFile, 'do not leak', 'utf8');

  try {
    // 1. Workspace Markdown via file:// URI with #L1-L2 anchor
    const fileUri = `file:///${mdFile.replace(/\\/g, '/')}#L1-L2`;
    const mdRes = readReadableDocument(fileUri, { workspaceRoots: [wsDir], brainDir });
    assert.equal(mdRes.ok, true);
    assert.equal(mdRes.document.kind, 'markdown');
    assert.equal(mdRes.document.lineAnchor, 'L1-L2');
    assert.match(mdRes.document.content, /Hello portable reader!/);

    // 2. Brain artifact Markdown
    const artRes = readReadableDocument(artifactFile, { workspaceRoots: [wsDir], brainDir });
    assert.equal(artRes.ok, true);
    assert.equal(artRes.document.kind, 'markdown');
    assert.match(artRes.document.content, /Step 1/);

    // 3. Binary PDF returns downloadUrl without reading raw bytes into JSON
    const pdfRes = readReadableDocument(pdfFile, { workspaceRoots: [wsDir], brainDir });
    assert.equal(pdfRes.ok, true);
    assert.equal(pdfRes.document.kind, 'binary');
    assert.equal(pdfRes.document.mimeType, 'application/pdf');
    assert.ok(pdfRes.document.downloadUrl.startsWith('/api/files/raw?path='));

    // 4. Blocks .env even inside workspace
    const envRes = resolveSafeReadablePath(envFile, { workspaceRoots: [wsDir], brainDir });
    assert.equal(envRes.ok, false);
    assert.equal(envRes.status, 403);

    // 5. Blocks outside path
    const outRes = resolveSafeReadablePath(outsideFile, { workspaceRoots: [wsDir], brainDir });
    assert.equal(outRes.ok, false);
    assert.equal(outRes.status, 403);
  } finally {
    fs.rmSync(root, { recursive: true, force: true });
  }
});
