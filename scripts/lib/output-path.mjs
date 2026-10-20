import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

export const repositoryRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');

function canonical(target) {
  let current = path.resolve(target);
  const tail = [];
  while (!fs.existsSync(current)) {
    const parent = path.dirname(current);
    if (parent === current) throw new Error('No existing output ancestor');
    tail.unshift(path.basename(current)); current = parent;
  }
  return path.join(fs.realpathSync.native(current), ...tail);
}

export function generatedPath(target) {
  const allowed = canonical(path.join(repositoryRoot, 'test-output'));
  const resolved = canonical(target);
  const relative = path.relative(allowed, resolved);
  if (!relative || relative.startsWith('..' + path.sep) || relative === '..' || path.isAbsolute(relative)) {
    throw new Error('Generated inspection/comparison artifacts must be inside test-output, excluding its root');
  }
  return resolved;
}
