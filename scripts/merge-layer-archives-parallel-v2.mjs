import fs from 'node:fs';
import { mergeArchivesParallel } from './lib/archive-layer-merge-parallel-v2.mjs';
if(process.argv.length!==3)throw new Error('Internal usage: node scripts/merge-layer-archives-parallel.mjs PLAN.json; provenance, aggregate job guard and full QA are required separately');
console.log(JSON.stringify(await mergeArchivesParallel(JSON.parse(fs.readFileSync(process.argv[2],'utf8').replace(/^\uFEFF/,'')))));
