import fs from 'node:fs';
import path from 'node:path';
import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { checkMarkdownFile } from './lib/documentation-check.mjs';

const git = fs.existsSync('C:/Program Files/Git/cmd/git.exe') ? 'C:/Program Files/Git/cmd/git.exe' : 'git';
const files = [...new Set(execFileSync(git, ['ls-files', '-z', '--cached', '--others', '--exclude-standard'], { encoding: 'utf8' }).split('\0').filter(Boolean))];
const frozenDocuments = JSON.parse(fs.readFileSync('config/frozen-upstream-documents.json', 'utf8'));
for (const filename of Object.keys(frozenDocuments)) {
  if (!files.includes(filename) || !filename.endsWith('.md')) throw new Error(`Untracked/non-Markdown frozen document: ${filename}`);
}
let vendoredFiles = 0;
for (const manifestPath of ['vendor/rbt-schema-provenance.json', 'vendor/planetiler-provenance.json', 'vendor/wagyu-provenance.json']) {
  const manifest = JSON.parse(fs.readFileSync(manifestPath, 'utf8').replace(/^\uFEFF/, ''));
  const base = manifestPath.replace('-provenance.json', '');
  for (const file of manifest.files) {
    const actual = createHash('sha256').update(fs.readFileSync(path.join(base, file.path))).digest('hex');
    if (actual !== file.sha256) throw new Error(`Vendored bytes differ: ${base}/${file.path}`);
    vendoredFiles++;
  }
}
const windowsRuntimeLock = JSON.parse(fs.readFileSync('config/windows-runtime-lock.json', 'utf8'));
if (!fs.readFileSync('LICENSE').equals(fs.readFileSync('vendor/planetiler/LICENSE'))) {
  throw new Error('Project LICENSE differs from the exact vendored Planetiler license');
}
const runtimeNotices = [...windowsRuntimeLock.notices];
if (windowsRuntimeLock.sourcePreparationGeos) runtimeNotices.push(windowsRuntimeLock.sourcePreparationGeos.notice);
const linuxNotices = JSON.parse(fs.readFileSync('config/linux-gis-lock.json', 'utf8')).spatial.embeddedNotices;
for (const [filename, sha256] of Object.entries(linuxNotices.files)) {
  runtimeNotices.push({ path: `duckdb-spatial-${linuxNotices.revision}/linux-embedded/${filename}`, sha256 });
}
for (const notice of runtimeNotices) {
  const noticePath = `vendor/windows-runtime/${notice.path}`;
  const actual = createHash('sha256').update(fs.readFileSync(noticePath)).digest('hex');
  if (actual !== notice.sha256) throw new Error(`Vendored bytes differ: ${noticePath}`);
  vendoredFiles++;
}
let jsonCount = 0, markdownCount = 0, frozenMarkdownCount = 0;
for (const filename of files) {
  if (!fs.existsSync(filename) || !fs.statSync(filename).isFile()) continue;
  if (fs.statSync(filename).size > 10_000_000) throw new Error(`Unexpected large repository file: ${filename}`);
  if (filename.endsWith('.json')) { JSON.parse(fs.readFileSync(filename, 'utf8').replace(/^\uFEFF/, '')); jsonCount++; }
  if (filename.endsWith('.md') && (filename.startsWith('development-docs/') || filename === 'README.md')) {
    markdownCount++;
    if (checkMarkdownFile(process.cwd(), filename, frozenDocuments[filename]).frozenUpstream) frozenMarkdownCount++;
  }
}
const contract = JSON.parse(fs.readFileSync('config/layer-contract.json', 'utf8'));
const register = fs.readFileSync('development-docs/layer-porting-register.md', 'utf8');
const registered = [...register.matchAll(/^\| `([^`]+)` \|/gm)].map(m => m[1]);
if (registered.length !== contract.layers.length || new Set(registered).size !== contract.layers.length || contract.layers.some(l => !registered.includes(l.id))) throw new Error('Layer register does not cover the current release contract');
console.log(JSON.stringify({ jsonFiles: jsonCount, markdownFiles: markdownCount, frozenMarkdownFiles: frozenMarkdownCount, vendoredFiles, layers: registered.length }));
