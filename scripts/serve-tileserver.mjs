/** Start the locally installed TileServer GL; no provisioning or network downloads. */
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {spawn} from 'node:child_process';

const root=fileURLToPath(new URL('../',import.meta.url)),args=process.argv.slice(2);
const opt=(key,fallback)=>{const i=args.indexOf(key);return i<0?fallback:args[i+1];};
if(!opt('--folder'))throw new Error('Required: --folder TILESERVER-DIRECTORY [--port 8080]');
const folder=path.resolve(opt('--folder')),port=Number(opt('--port','8080'));
if(!Number.isInteger(port)||port<1024||port>65535)throw new Error('Port must be 1024..65535');
const config=path.join(folder,'config',fs.existsSync(path.join(folder,'config/preview.json'))?'preview.json':'config.json');
const runtime=path.join(root,'node_modules/tileserver-gl/src/main.js');
if(!fs.existsSync(runtime))throw new Error('Local TileServer GL runtime is missing; transfer the matching platform runtime first');
const document=JSON.parse(fs.readFileSync(config,'utf8')),paths=document.options.paths;
const base=path.resolve(path.dirname(config),paths.root??'');
for(const item of Object.values(document.data))if(item.mbtiles&&!fs.existsSync(path.resolve(base,paths.mbtiles??'',item.mbtiles)))throw new Error('Missing local archive: '+item.mbtiles);
for(const item of Object.values(document.styles))if(!fs.existsSync(path.resolve(base,paths.styles??'',item.style)))throw new Error('Missing local style: '+item.style);
console.log(`TileServer GL: http://127.0.0.1:${port} (Ctrl+C to stop)\nConfiguration: ${config}`);
const child=spawn(process.execPath,['--max-old-space-size=1536',runtime,'--config',config,'--bind','127.0.0.1','--port',String(port)],
  {stdio:'inherit',windowsHide:true,env:{...process.env,UV_THREADPOOL_SIZE:'8'}});
for(const signal of ['SIGINT','SIGTERM'])process.on(signal,()=>child.kill(signal));
child.on('error',error=>{console.error(error.message);process.exitCode=1;});
child.on('exit',code=>{process.exitCode=code??0;});
