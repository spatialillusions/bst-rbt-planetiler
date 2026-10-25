import fs from 'node:fs';
import {createHash} from 'node:crypto';

// Independent files hash on bounded CPU workers; a single SHA chain stays ordered.
export async function run({file}) {
  const before=fs.statSync(file,{bigint:true});
  if(!before.isFile())throw new Error('Provenance input must be a regular file');
  const digest=createHash('sha256');
  for await(const chunk of fs.createReadStream(file,{highWaterMark:1024*1024}))digest.update(chunk);
  const after=fs.statSync(file,{bigint:true});
  if(['dev','ino','size','mtimeNs'].some(key=>before[key]!==after[key]))throw new Error('Provenance input changed during hashing');
  const value={file,sha256:digest.digest('hex'),bytes:Number(after.size)};
  return {value,outputBytes:Buffer.byteLength(JSON.stringify(value))};
}
