import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { createHash } from 'node:crypto';
import { checkMarkdownFile } from '../../scripts/lib/documentation-check.mjs';

function fixture(run, text = '# Original\n\n[log](planet-logs/example.txt)\n') {
  const parent = fs.realpathSync(os.tmpdir());
  const root = fs.mkdtempSync(path.join(parent, 'rbt-frozen-doc-'));
  try {
    const filename = 'development-docs/evidence/original.md';
    const evidenceManifest = 'development-docs/evidence/original.json';
    fs.mkdirSync(path.join(root, 'development-docs/evidence'), { recursive: true });
    fs.writeFileSync(path.join(root, filename), text);
    const bytes = Buffer.from(text);
    const sha256 = createHash('sha256').update(bytes).digest('hex');
    const entry = { sourceUrl: `https://raw.githubusercontent.com/owner/repo/${'a'.repeat(40)}/PLANET.md`,
      evidenceManifest, bytes: bytes.length, sha256 };
    fs.writeFileSync(path.join(root, evidenceManifest), JSON.stringify({ snapshots: [{ snapshot: filename, bytes: bytes.length, sha256 }] }));
    run({ root, filename, entry, evidenceManifest });
  } finally {
    const resolved = fs.realpathSync(root);
    assert.equal(path.dirname(resolved), parent);
    assert.ok(path.basename(resolved).startsWith('rbt-frozen-doc-'));
    fs.rmSync(resolved, { recursive: true, force: true });
  }
}

test('registered immutable upstream Markdown retains its original relative links', () => fixture(({ root, filename, entry }) => {
  assert.equal(checkMarkdownFile(root, filename, entry).frozenUpstream, true);
}));

test('ordinary and unregistered evidence Markdown still reject broken local links', () => fixture(({ root, filename }) => {
  assert.throws(() => checkMarkdownFile(root, filename), /Broken documentation link/);
  const ordinary = 'development-docs/guide.md';
  fs.copyFileSync(path.join(root, filename), path.join(root, ordinary));
  assert.throws(() => checkMarkdownFile(root, ordinary), /Broken documentation link/);
  fs.writeFileSync(path.join(root, ordinary), '[original](evidence/original.md)');
  assert.equal(checkMarkdownFile(root, ordinary).frozenUpstream, false);
}));

test('altered frozen bytes or evidence provenance reject', () => fixture(({ root, filename, entry, evidenceManifest }) => {
  assert.throws(() => checkMarkdownFile(root, filename, { ...entry, sha256: '0'.repeat(64) }), /bytes\/provenance/);
  fs.writeFileSync(path.join(root, evidenceManifest), JSON.stringify({ snapshots: [] }));
  assert.throws(() => checkMarkdownFile(root, filename, entry), /bytes\/provenance/);
  fs.appendFileSync(path.join(root, filename), 'changed');
  assert.throws(() => checkMarkdownFile(root, filename, entry), /bytes\/provenance/);
}));

test('unversioned origins and exemptions outside the evidence directory reject', () => fixture(({ root, filename, entry }) => {
  assert.throws(() => checkMarkdownFile(root, filename, { ...entry, sourceUrl: entry.sourceUrl.replace('a'.repeat(40), 'main') }), /Invalid frozen/);
  fs.copyFileSync(path.join(root, filename), path.join(root, 'development-docs/guide.md'));
  assert.throws(() => checkMarkdownFile(root, 'development-docs/guide.md', entry), /Invalid frozen/);
}));

test('frozen upstream Markdown must still have closed code fences', () => fixture(({ root, filename, entry }) => {
  assert.throws(() => checkMarkdownFile(root, filename, entry), /Unclosed code fence/);
}, '# Original\n```text\nunfinished\n'));
