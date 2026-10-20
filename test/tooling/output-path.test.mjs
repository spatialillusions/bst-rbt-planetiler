import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { generatedPath, repositoryRoot } from '../../scripts/lib/output-path.mjs';

test('refuses writing generated assets into reference and source locations', () => {
  for (const target of ['test-data/tileserver-gl/data/RBT.mbtiles', 'test-data/tileserver-gl', 'vendor/changed.json', 'config/layer-contract.json', 'test-output']) {
    assert.throws(() => generatedPath(target), /must be inside test-output/);
  }
  assert.match(generatedPath('test-output/tests/safe.json'), /safe\.json$/);
});

test('resolves a Windows junction before authorizing a generated path', { skip: process.platform !== 'win32' }, () => {
  const parent = path.join(repositoryRoot, 'test-output/tests'); fs.mkdirSync(parent, { recursive: true });
  const temporary = fs.mkdtempSync(path.join(parent, 'path-check-'));
  const junction = path.join(temporary, 'reference-alias');
  try {
    fs.symlinkSync(path.join(repositoryRoot, 'test-data'), junction, 'junction');
    assert.throws(() => generatedPath(path.join(junction, 'RBT.mbtiles')), /must be inside test-output/);
  } finally {
    if (fs.existsSync(junction)) fs.unlinkSync(junction);
    fs.rmdirSync(temporary);
  }
});
