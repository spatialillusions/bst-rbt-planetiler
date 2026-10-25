import fs from 'node:fs';
import path from 'node:path';
import {createHash} from 'node:crypto';
import {generatedPath} from './lib/output-path.mjs';
import {OrderedWorkerPool} from './lib/ordered-worker-pool.mjs';

const args=process.argv.slice(2),option=name=>args[args.indexOf(name)+1];
if(!args.includes('--verification')||!args.includes('--output'))throw new Error('Provide --verification FILE --output FILE.html');
const output=generatedPath(option('--output'));
if(!output.endsWith('.html')||fs.existsSync(output)||fs.existsSync(output+'.json'))throw new Error('Use fresh generated HTML/receipt paths');
const digest=bytes=>createHash('sha256').update(bytes).digest('hex');
function displayOption(name,fallback) {
  const value=args.includes(name)?option(name):fallback;
  if(typeof value!=='string'||!value.length||value.length>6000)throw new Error('Invalid gallery display text');
  return value.replaceAll('&','&amp;').replaceAll('<','&lt;').replaceAll('>','&gt;').replaceAll('"','&quot;').replaceAll("'",'&#39;');
}
const displayTitle=displayOption('--title','RBT comparison');
const displayScope=displayOption('--scope','Verified comparison images. Consult the accompanying verification receipt for source archives and coverage.');
const referenceLabel=displayOption('--reference-label','Reference');
function read(file) {
  file=fs.realpathSync(file);if(fs.statSync(file).size>8*1024*1024)throw new Error('Gallery metadata exceeds 8 MiB');
  const bytes=fs.readFileSync(file);return {file,sha256:digest(bytes),value:JSON.parse(bytes.toString('utf8').replace(/^\uFEFF/,''))};
}
const verification=read(option('--verification'));
if(!verification.value.status?.startsWith('complete-')||!Array.isArray(verification.value.results)||!verification.value.results.length||verification.value.results.length>1024)throw new Error('Require completed bounded render comparison verification');
fs.mkdirSync(path.dirname(output),{recursive:true});
const base=fs.realpathSync(path.dirname(output)),relative=file=>path.relative(base,fs.realpathSync(file)).split(path.sep).map(encodeURIComponent).join('/');
const rows=[],pins=new Map([[verification.file,verification.sha256]]);
for(const item of verification.value.results) {
  const report=read(item.report);
  if(report.sha256!==item.reportSha256||report.value.coverageComplete!==true||!report.value.results?.length||report.value.results.length>32)throw new Error('Changed/incomplete render report');
  pins.set(report.file,report.sha256);
  for(const result of report.value.results) {
    if(!/^[\w-]+$/.test(result.style))throw new Error('Invalid style identifier');
    const directory=path.join(path.dirname(report.file),result.style),reference=path.join(directory,'reference.png'),candidate=path.join(directory,'candidate.png');
    pins.set(reference,result.referenceSha256);pins.set(candidate,result.candidateSha256);
    rows.push({case:report.value.case,zoom:report.value.zoom,style:result.style,changedPixels:result.changedPixels,pixels:result.pixels,
      changedFraction:result.changedFraction,reference:relative(reference),candidate:relative(candidate),difference:relative(path.join(directory,'difference.png')),overlay:relative(path.join(directory,'overlay.png'))});
  }
}
if(verification.value.stylePairs!==rows.length)throw new Error('Gallery does not cover all verified style pairs');
const pool=new OrderedWorkerPool(new URL('./lib/file-digest-task.mjs',import.meta.url),{threads:4,maximumInputBytes:16384,maximumResultBytes:4096});
try {
  for(const [file,sha256] of pins)await pool.submit({file},Buffer.byteLength(file),result=>{if(result.sha256!==sha256)throw new Error('Render artifact changed: '+file);});
  await pool.drain();
  const model=JSON.stringify(rows).replaceAll('<','\\u003c');
  const html=`<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${displayTitle}</title><style>
body{font:15px system-ui,sans-serif;margin:20px;color:#17242c;background:#f4f5f2}h1{font-size:24px;margin:0 0 8px}p{max-width:1050px;line-height:1.5}
.controls{display:flex;gap:12px;align-items:center;flex-wrap:wrap;margin:16px 0}select,button{font:inherit;padding:7px;border:1px solid #8c999c;border-radius:5px;background:white}button{cursor:pointer}
.maps{display:grid;grid-template-columns:1fr 1fr;gap:10px;max-width:1550px}.map{position:relative;min-width:0}.map img{display:block;width:100%}.caption{padding:6px 0;font-weight:600}
.overlay{display:none;position:relative;max-width:768px}.overlay img{display:block;width:100%}.overlay .candidate{position:absolute;inset:0}.overlay .line{position:absolute;top:0;bottom:0;left:50%;border-left:2px solid white;box-shadow:0 0 2px black}
.slider{display:none;max-width:768px;width:100%;margin:12px 0}#metric{font-variant-numeric:tabular-nums}a{color:#175b78;margin-right:15px}table{border-collapse:collapse;margin-top:24px}th,td{padding:7px 12px;border-bottom:1px solid #ccd3d4;text-align:right}th:first-child,td:first-child{text-align:left}@media(max-width:850px){.maps{grid-template-columns:1fr}}
</style><h1>${displayTitle}</h1><p>${displayScope} The percentage counts perceptually changed pixels (pixelmatch threshold 0.1, antialiasing excluded); it is a diagnostic, not a release acceptance score.</p>
<div class="controls"><label>Location / zoom <select id="place"></select></label><label>Style <select id="style"></select></label><button id="mode">Compare with slider</button><span id="metric"></span></div>
<div class="maps" id="maps"><div class="map"><div class="caption">${referenceLabel}</div><img id="reference" alt="${referenceLabel} render"></div><div class="map"><div class="caption">Planetiler candidate</div><img id="candidate" alt="Planetiler render"></div></div>
<div class="overlay" id="overlay"><img id="under" alt="${referenceLabel}"><img class="candidate" id="over" alt="Candidate"><div class="line" id="line"></div></div><input class="slider" id="slider" type="range" min="0" max="100" value="50" aria-label="Comparison split position">
<p><a id="refLink">Original PNG</a><a id="candidateLink">Candidate PNG</a><a id="diffLink">Difference PNG</a><a id="overlayLink">Blended PNG</a></p><div id="table"></div>
<script type="application/json" id="data">${model}</script><script>
const rows=JSON.parse(document.getElementById('data').textContent),$=id=>document.getElementById(id),places=[...new Set(rows.map(r=>r.case+'|'+r.zoom))],styles=[...new Set(rows.map(r=>r.style))];
for(const place of places){const [name,zoom]=place.split('|');$('place').add(new Option(name.replaceAll('-',' ')+' · z'+zoom,place));}for(const style of styles)$('style').add(new Option(style,style));
$('place').value=places.includes('stockholm|13')?'stockholm|13':places[0];
function update(){const r=rows.find(r=>r.case+'|'+r.zoom===$('place').value&&r.style===$('style').value);if(!r)return;for(const id of ['reference','under'])$(id).src=r.reference;for(const id of ['candidate','over'])$(id).src=r.candidate;
$('metric').textContent=(r.changedFraction*100).toFixed(3)+'% changed · '+r.changedPixels.toLocaleString()+' / '+r.pixels.toLocaleString()+' pixels';for(const [id,key] of [['refLink','reference'],['candidateLink','candidate'],['diffLink','difference'],['overlayLink','overlay']]){$(id).href=r[key];$(id).target='_blank';$(id).rel='noopener';}}
function split(){$('over').style.clipPath='inset(0 '+(100-$('slider').value)+'% 0 0)';$('line').style.left=$('slider').value+'%';}let sliding=false;
$('mode').onclick=()=>{sliding=!sliding;$('maps').style.display=sliding?'none':'grid';$('overlay').style.display=sliding?'block':'none';$('slider').style.display=sliding?'block':'none';$('mode').textContent=sliding?'Compare side by side':'Compare with slider';};$('slider').oninput=split;$('place').onchange=update;$('style').onchange=update;
const table=document.createElement('table'),head=table.insertRow();for(const title of ['Location / zoom',...styles]){const cell=document.createElement('th');cell.textContent=title;head.append(cell);}for(const place of places){const line=table.insertRow();line.insertCell().textContent=place.replace('|',' · z').replaceAll('-',' ');for(const style of styles){const r=rows.find(r=>r.case+'|'+r.zoom===place&&r.style===style);line.insertCell().textContent=r?(r.changedFraction*100).toFixed(3)+'%':'—';}}$('table').append(table);split();update();
</script></html>`;
  fs.writeFileSync(output,html,{flag:'wx'});
  fs.writeFileSync(output+'.json',JSON.stringify({status:'complete-verified-render-gallery',parityAccepted:false,stylePairs:rows.length,verification:verification.file,
    verificationSha256:verification.sha256,htmlSha256:digest(Buffer.from(html)),workers:pool.diagnostics(),artifacts:Object.fromEntries(pins),
    scope:'Offline gallery of actual verified PNGs, no map/image changes or external services. Keep sibling render directories.'},null,2)+'\n',{flag:'wx'});
  console.log(JSON.stringify({output,stylePairs:rows.length,verifiedArtifacts:pins.size}));
} finally {await pool.close();}
