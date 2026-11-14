import fs from 'node:fs';
import path from 'node:path';
import { mergeArchives } from './archive-layer-merge-v2.mjs';

function under(root, target) {
  const relative=path.relative(root,target);
  return relative && !path.isAbsolute(relative) && relative!=='..' && !relative.startsWith('..'+path.sep);
}

export function ownedOutputPath(root, target) {
  if(!path.isAbsolute(root) || !path.isAbsolute(target))throw new Error('Absolute owned root/output required');
  root=path.resolve(root);target=path.resolve(target);
  if(!under(root,target))throw new Error('Output escapes explicit owned root');
  let ancestor=target;
  while(true) {
    if(fs.existsSync(ancestor)) {
      const stat=fs.lstatSync(ancestor);
      if(stat.isSymbolicLink() || path.resolve(fs.realpathSync.native(ancestor)).toLowerCase()!==ancestor.toLowerCase())throw new Error('Owned path traverses a link/reparse alias');
    }
    const parent=path.dirname(ancestor);if(parent===ancestor)break;ancestor=parent;
  }
  if(fs.existsSync(target))throw new Error('Fresh owned output required');
  return target;
}

export function mergeOwnedArchives(plan) {
  if(plan.schema!=='bst.rbt.owned-layer-merge/v1')throw new Error('Explicit owned merge schema required');
  const root=path.resolve(plan.ownedRoot);
  if(!fs.statSync(root).isDirectory() || !fs.existsSync(path.join(root,'source-bindings.json')))throw new Error('Missing owned source binding');
  for(const source of plan.sources??[]) {
    const archive=path.resolve(source.archive);
    if(!under(root,archive) || fs.realpathSync.native(archive).toLowerCase()!==archive.toLowerCase() || fs.lstatSync(archive).isSymbolicLink())throw new Error('Merge source escapes bound owned root');
    for(const suffix of ['-wal','-journal'])if(fs.existsSync(archive+suffix))throw new Error('Source archive has active/recovery journal');
  }
  // Reuse the unchanged complete-layer merge and conservation algorithm.
  const result=mergeArchives(plan,{outputPath:target=>ownedOutputPath(root,target)});
  for(const file of [plan.output,plan.report]) {
    const fd=fs.openSync(file,'r+');try{fs.fsyncSync(fd);}finally{fs.closeSync(fd);}
  }
  return result;
}
