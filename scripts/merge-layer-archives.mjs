import fs from 'node:fs';
import { mergeArchives } from './lib/archive-layer-merge.mjs';
if(process.argv.length!==3)throw new Error('Internal usage: node scripts/merge-layer-archives.mjs PLAN.json; use merge-independent-families.py for provenance and full QA');
console.log(JSON.stringify(mergeArchives(JSON.parse(fs.readFileSync(process.argv[2],'utf8').replace(/^\uFEFF/,'')))));
