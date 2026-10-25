import fs from 'node:fs';
import path from 'node:path';
import { createHash } from 'node:crypto';

// Frozen upstream files retain links relative to their original repository.
// Only registered, byte-verified evidence files get that interpretation.
export function checkMarkdownFile(root, filename, upstream) {
  const bytes = fs.readFileSync(path.resolve(root, filename));
  const source = bytes.toString('utf8');
  if ((source.match(/^```/gm)?.length ?? 0) % 2) throw new Error(`Unclosed code fence: ${filename}`);
  if (upstream !== undefined) {
    if (!filename.startsWith('development-docs/evidence/') ||
        !/^https:\/\/raw\.githubusercontent\.com\/[^/]+\/[^/]+\/[0-9a-f]{40}\/.+/.test(upstream?.sourceUrl ?? '') ||
        !/^development-docs\/evidence\/[^/]+\.json$/.test(upstream?.evidenceManifest ?? '')) {
      throw new Error(`Invalid frozen upstream document registration: ${filename}`);
    }
    const digest = createHash('sha256').update(bytes).digest('hex');
    const evidence = JSON.parse(fs.readFileSync(path.resolve(root, upstream.evidenceManifest), 'utf8').replace(/^\uFEFF/, ''));
    if (bytes.length !== upstream.bytes || digest !== upstream.sha256 ||
        !evidence.snapshots?.some(row => row.snapshot === filename && row.sha256 === digest && row.bytes === bytes.length)) {
      throw new Error(`Frozen upstream document bytes/provenance differ: ${filename}`);
    }
    return { frozenUpstream: true, sourceUrl: upstream.sourceUrl };
  }
  for (const match of source.matchAll(/\[[^\]]*\]\(([^)]+)\)/g)) {
    const target = match[1].replace(/^<|>$/g, '').split('#')[0];
    if (!target || /^[a-z]+:/i.test(target)) continue;
    if (!fs.existsSync(path.resolve(root, path.dirname(filename), target))) {
      throw new Error(`Broken documentation link: ${filename} -> ${target}`);
    }
  }
  return { frozenUpstream: false };
}
