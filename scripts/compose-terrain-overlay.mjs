import { composeTerrainWindow } from './lib/terrain-overlay.mjs';
const args=process.argv.slice(2),opt=(name,fallback)=>{const i=args.indexOf(name);return i<0?fallback:args[i+1];};
const result=composeTerrainWindow({base:opt('--base'),overlay:opt('--overlay'),sourceFingerprint:opt('--source-fingerprint'),
  output:opt('--output'),mode:opt('--mode','candidate'),bounds:opt('--bounds','').split(',').map(Number),
  minzoom:Number(opt('--minzoom',0)),maxzoom:Number(opt('--maxzoom',13)),maximumCoordinates:Number(opt('--maximum-coordinates',20000)),
  maximumOutputBytes:Number(opt('--maximum-output-bytes',1024**3)),minimumFreeBytes:Number(opt('--minimum-free-bytes',64*1024**3)),maximumSeconds:Number(opt('--maximum-seconds',1200))});
console.log(JSON.stringify(result));
