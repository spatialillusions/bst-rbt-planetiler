import fs from 'node:fs';
import { mergeOwnedArchives } from './lib/owned-archive-merge-v2.mjs';
if(process.argv.length!==3)throw new Error('Usage: node merge-owned-layer-archives-v2.mjs EXPLICIT_OWNED_PLAN.json');
console.log(JSON.stringify(mergeOwnedArchives(JSON.parse(fs.readFileSync(process.argv[2],'utf8').replace(/^\uFEFF/,'')))));
