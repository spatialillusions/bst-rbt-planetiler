/** Bounded real-render qualification through the normal comparison CLI. */
import fs from 'node:fs';
import path from 'node:path';
import assert from 'node:assert/strict';
import {spawnSync} from 'node:child_process';
import {gzipSync} from 'node:zlib';
import {DatabaseSync} from 'node:sqlite';
import {PNG} from 'pngjs';

const args=process.argv.slice(2);
function option(name){const index=args.indexOf(name);if(index<0||!args[index+1])throw new Error('Required '+name);return args[index+1];}
const root=path.resolve(option('--output')),fonts=path.resolve(option('--fonts'));
if(fs.existsSync(root))throw new Error('Fresh qualification output required');
fs.mkdirSync(root,{recursive:true});
function variable(value){const bytes=[];while(value>127){bytes.push((value&127)|128);value>>>=7;}bytes.push(value);return Buffer.from(bytes);}
function field(number,bytes){return Buffer.concat([variable(number*8+2),variable(bytes.length),bytes]);}
function archive(name,x){
 const feature=Buffer.concat([Buffer.from([8,1,24,1]),field(4,Buffer.concat([variable(9),variable(x*2),variable(4096)]))]);
 const layer=Buffer.concat([field(1,Buffer.from('place_label')),field(2,feature),Buffer.from([40]),variable(4096),Buffer.from([120,2])]);
 const tile=gzipSync(field(3,layer)),filename=path.join(root,name+'.mbtiles'),db=new DatabaseSync(filename);
 db.exec('CREATE TABLE metadata(name TEXT,value TEXT);CREATE TABLE tiles(zoom_level INTEGER,tile_column INTEGER,tile_row INTEGER,tile_data BLOB,PRIMARY KEY(zoom_level,tile_column,tile_row))');
 const metadata=db.prepare('INSERT INTO metadata VALUES (?,?)');
 for(const entry of [['format','pbf'],['minzoom','0'],['maxzoom','0'],['bounds','-180,-85,180,85']])metadata.run(...entry);
 db.prepare('INSERT INTO tiles VALUES (0,0,0,?)').run(tile);db.close();return {path:filename,bytes:fs.statSync(filename).size};
}
const reference=archive('reference',2048),identical=archive('identical',2048),changed=archive('changed',2112);
const styles=path.join(root,'styles'),theme=path.join(styles,'RBT-TEST');fs.mkdirSync(theme,{recursive:true});
const style={version:8,sources:{RBT:{type:'vector',url:'mbtiles://RBT'}},glyphs:'{fontstack}/{range}.pbf',sprite:'{styleJsonFolder}/sprite',layers:[
 {id:'background',type:'background',paint:{'background-color':'#234567'}},
 {id:'point',type:'circle',source:'RBT','source-layer':'place_label',paint:{'circle-radius':9,'circle-color':'#ff8833'}},
 {id:'label',type:'symbol',source:'RBT','source-layer':'place_label',layout:{'text-field':'Node 24','text-font':['NotoSansRegular'],'text-size':12,'text-offset':[0,1.6],'text-allow-overlap':true,'icon-image':'probe','icon-allow-overlap':true},paint:{'text-color':'#ffffff'}}]};
fs.writeFileSync(path.join(theme,'style.json'),JSON.stringify(style));
const sprite=new PNG({width:4,height:4});sprite.data.fill(255);
fs.writeFileSync(path.join(theme,'sprite.png'),PNG.sync.write(sprite));
fs.writeFileSync(path.join(theme,'sprite.json'),JSON.stringify({probe:{width:4,height:4,x:0,y:0,pixelRatio:1}}));
const base={reference,candidate:identical,styles,fonts,themes:['TEST'],views:[{id:'point-label',center:[0,0],zoom:0,width:128,height:128}],maximum_requests:128,maximum_tile_bytes:2**20};
const results=[];
function run(id,overrides,success){
 const spec={...base,...overrides,output:path.join(root,id)},file=path.join(root,id+'.json');fs.writeFileSync(file,JSON.stringify(spec));
 const result=spawnSync(process.execPath,['--max-old-space-size=512',path.join(import.meta.dirname,'render-abt-comparison.mjs'),'--spec',file],{encoding:'utf8',timeout:30000,windowsHide:true,env:{...process.env,UV_THREADPOOL_SIZE:'2'}});
 if(result.error)throw result.error;
 assert.equal(result.status===0,success,result.stderr);
 const receipt=JSON.parse(fs.readFileSync(path.join(spec.output,success?'comparison.json':'comparison.failed.json')));
 results.push({id,exit_code:result.status,...receipt});return receipt;
}
const equal=run('identical-inputs',{},true);
assert.equal(equal.results[0].changed_pixels,0);assert.equal(equal.missing_tiles,0);assert.ok(equal.tile_bytes>0);assert.ok(equal.assets.some(row=>row.path.endsWith('.pbf')));assert.ok(equal.assets.some(row=>row.path.endsWith('sprite.png')));
const changedResult=run('changed-input',{candidate:changed},true);assert.ok(changedResult.results[0].changed_pixels>0);
const budget=run('read-budget',{maximum_tile_bytes:1},false);assert.match(budget.error,/budget/i);
const missing=run('missing-glyphs',{fonts:path.join(root,'missing-fonts')},false);assert.ok(missing.error);
const report={status:'passed',controls:results.length,node:process.version,node_abi:process.versions.modules,results};
fs.writeFileSync(path.join(root,'qualification.json'),JSON.stringify(report,null,2)+'\n');
console.log(JSON.stringify({status:report.status,controls:report.controls,output:root}));
