import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {createHash} from 'node:crypto';
import {DatabaseSync} from 'node:sqlite';
import {assertCandidateStatus} from './candidate-status.mjs';
import {OrderedWorkerPool} from './ordered-worker-pool.mjs';

const root=fileURLToPath(new URL('../../',import.meta.url));
const sha=bytes=>createHash('sha256').update(bytes).digest('hex');
const validSha=value=>typeof value==='string'&&/^[0-9a-f]{64}$/.test(value);
function read(file) {
  if(fs.statSync(file).size>8*1024*1024)throw new Error('Preview provenance JSON exceeds 8 MiB');
  const bytes=fs.readFileSync(file);
  return {file:path.resolve(file),sha256:sha(bytes),value:JSON.parse(bytes.toString('utf8').replace(/^\uFEFF/,''))};
}
function equalCounts(a,b) {
  const positive=object=>Object.entries(object).filter(([,count])=>count>0).sort(([a],[b])=>a.localeCompare(b));
  return JSON.stringify(positive(a))===JSON.stringify(positive(b));
}
const normalized=file=>path.join(fs.realpathSync(path.dirname(path.resolve(file))),path.basename(file));

/** Read-only preview gate. Assembly validation never fabricates an ordinary build. */
export async function loadCandidateProvenance(archive,{contractFile=path.join(root,'config/layer-contract.json'),creditsFile=path.join(root,'config/source-credits.json')}={}) {
  archive=path.resolve(archive);
  if(!fs.statSync(archive).isFile())throw new Error('Candidate archive is not a file');
  const build=archive+'.build.json',receipt=archive+'.merge.json';
  if(fs.existsSync(build)&&fs.existsSync(receipt))throw new Error('Candidate has ambiguous build/assembly provenance');
  if(fs.existsSync(build)) {
    const document=read(build);
    return {...assertCandidateStatus(document.value),kind:'profile-build',receipt:document.file,receiptSha256:document.sha256};
  }
  if(!fs.existsSync(receipt))throw new Error('Candidate requires successful .build.json or verified .merge.json provenance');
  const document=read(receipt),state=document.value,contract=read(contractFile),credits=read(creditsFile);
  const bytes=fs.statSync(archive).size;
  if(state.status!=='validated-family-assembly-development'||state.parityAccepted!==false||state.outputBytes!==bytes||!validSha(state.outputSha256)||
      normalized(state.output)!==fs.realpathSync(archive)||state.contractSha256!==contract.sha256)throw new Error('Assembly publication identity/status/contract differs');
  if(['-wal','-journal'].some(suffix=>fs.existsSync(archive+suffix)))throw new Error('Assembly has a live/recovery journal');
  const pins=state.pins??{},creditPins=Object.entries(pins).filter(([file])=>file.replaceAll('\\','/').endsWith('/config/source-credits.json'));
  if(creditPins.length!==1||creditPins[0][1]!==credits.sha256)throw new Error('Assembly source credits differ');
  if(!Array.isArray(state.artifacts)||state.artifacts.length!==4||!Array.isArray(state.sources)||state.sources.length<2||state.sources.length>64)throw new Error('Incomplete assembly proof set');
  const artifacts=new Map();
  for(const artifact of state.artifacts) {
    const file=path.resolve(artifact.path),name=path.basename(file);
    if(!validSha(artifact.sha256)||artifacts.has(name))throw new Error('Invalid/duplicate assembly artifact');
    artifacts.set(name,{file,sha256:artifact.sha256});
  }
  const names=['wire.plan.json','wire.validation.json','archive.validation.json','frozen-validator.jar'];
  if(names.some(name=>!artifacts.has(name)))throw new Error('Missing assembly QA/conservation/validator artifact');
  const records=[document,contract,credits],expected=new Map([[archive,state.outputSha256],[document.file,document.sha256]]);
  for(const item of artifacts.values())expected.set(item.file,item.sha256);
  const known=new Set(contract.value.layers.map(row=>row.id)),owners=new Set(),counts={},profiles=[];
  for(const source of state.sources) {
    if(!validSha(source.profileArtifactSha256)||!validSha(source.sha256)||!validSha(source.receiptSha256)||!Array.isArray(source.layers)||!source.layers.length)throw new Error('Incomplete assembly family identity');
    for(const layer of source.layers) {
      if(!known.has(layer)||owners.has(layer)||layer==='contours')throw new Error('Assembly has overlapping/unknown/excluded layers');
      owners.add(layer);
    }
    for(const [layer,count] of Object.entries(source.expectedFeaturesByLayer??{})) {
      if(!source.layers.includes(layer)||!Number.isSafeInteger(count)||count<0)throw new Error('Invalid family QA counts');
      counts[layer]=count;
    }
    const sourceReceipt=read(source.receipt);records.push(sourceReceipt);expected.set(sourceReceipt.file,source.receiptSha256);
    const published=sourceReceipt.value;
    const statuses={'country-core-family':'validated-core-family-development','independent-osm-family':'validated-family-development',
      'owned-building-family':'partial-development','verified-selected-building-owners':'partial-development'};
    if(!statuses[source.kind]||published.status!==statuses[source.kind]||published.outputSha256!==source.sha256||published.outputBytes!==source.bytes)throw new Error('Source family publication differs');
    const sameLayers=layers=>layers.length===source.layers.length&&layers.every(name=>source.layers.includes(name));
    const excluded=['building_polygon','landcover_polygon','landcover_label','cemetery_polygon','cemetery_label'];
    if(source.kind==='country-core-family'&&!sameLayers([...known].filter(name=>!excluded.includes(name)))||
        source.kind==='independent-osm-family'&&!(published.family==='cemeteries'&&sameLayers(['cemetery_polygon','cemetery_label'])||published.family==='landcover'&&sameLayers(['landcover_polygon','landcover_label']))||
        source.kind.includes('building')&&!sameLayers(['building_polygon']))throw new Error('Unsupported source family layer ownership');
    const profilePins=Object.entries(published.signature?.pins??{}).filter(([file])=>file.replaceAll('\\','/').endsWith('/frozen-profile.jar'));
    if(source.kind==='independent-osm-family'||source.kind==='country-core-family') {
      if(profilePins.length!==1||profilePins[0][1]!==source.profileArtifactSha256)throw new Error('Family profile identity differs');
    } else if(published.profileArtifactSha256!==source.profileArtifactSha256)throw new Error('Building profile identity differs');
    const bounds=source.metadata?.bounds?.split(',').map(Number),minzoom=Number(source.metadata?.minzoom),maxzoom=Number(source.metadata?.maxzoom);
    if(!bounds||bounds.length!==4||!bounds.every(Number.isFinite)||bounds[0]<-180||bounds[2]>180||bounds[1]<-90||bounds[3]>90||bounds[0]>bounds[2]||bounds[1]>bounds[3]||
        !Number.isInteger(minzoom)||!Number.isInteger(maxzoom)||minzoom<0||maxzoom>13||minzoom>maxzoom)throw new Error('Family geographic/zoom coverage is missing or invalid');
    profiles.push({kind:source.kind,profileArtifactSha256:source.profileArtifactSha256,layers:source.layers,context:source.context,bounds,minzoom,maxzoom});
  }
  const plan=read(artifacts.get('wire.plan.json').file),wire=read(artifacts.get('wire.validation.json').file),qa=read(artifacts.get('archive.validation.json').file);
  records.push(plan,wire,qa);
  for(const name of ['wire.plan.json','frozen-validator.jar']) {
    const item=artifacts.get(name);
    if(pins[item.file]!==item.sha256)throw new Error('Assembly plan/validator is not pinned');
  }
  if(JSON.stringify(plan.value.sources)!==JSON.stringify(state.sources)||normalized(plan.value.output)!==normalized(archive+'.partial.mbtiles')||
      normalized(qa.value.archive)!==normalized(archive+'.partial.mbtiles'))throw new Error('Assembly plan/QA belongs to another output');
  if(wire.value.status!=='pass'||qa.value.status!=='pass'||qa.value.errors!==0||qa.value.archiveBytes!==bytes||!Number.isSafeInteger(qa.value.tiles)||qa.value.tiles<1||qa.value.tiles!==wire.value.tiles)throw new Error('Assembly QA failed or is incomplete');
  const wireCounts={};
  for(const [layer,row] of Object.entries(wire.value.layerCounts??{})) {
    if(!owners.has(layer)||!Number.isSafeInteger(row.features)||row.features<0||!validSha(wire.value.layerPayloadSha256?.[layer]))throw new Error('Invalid assembly conservation counts/digests');
    wireCounts[layer]=row.features;
  }
  if(!equalCounts(counts,wireCounts)||!equalCounts(counts,qa.value.layers??{})||qa.value.features!==Object.values(counts).reduce((a,b)=>a+b,0))throw new Error('Assembly layer counts differ from family/wire/full QA');
  const parallel=Object.keys(pins).some(file=>file.replaceAll('\\','/').endsWith('/scripts/merge-independent-families-parallel.py'));
  if(parallel&&!state.execution)throw new Error('Assembly parallel coverage is missing');
  if(state.execution) {
    const threads=state.execution.tileWorkers;
    if(state.execution.mode!=='bounded-parallel-v1'||!Number.isInteger(threads)||threads<1||threads>32||plan.value.threads!==threads||
        wire.value.workers?.merge?.threads!==threads||wire.value.workers?.merge?.completed!==qa.value.tiles||
        wire.value.workers?.all?.completed!==2*qa.value.tiles||qa.value.workers?.threads!==threads||qa.value.workers?.completed!==qa.value.tiles)throw new Error('Assembly parallel coverage is incomplete');
  }
  const pool=new OrderedWorkerPool(new URL('./file-digest-task.mjs',import.meta.url),{threads:4,maximumInputBytes:16384,maximumResultBytes:4096,taskSeconds:3600});
  try {
    for(const [file,digest] of expected)await pool.submit({file},Buffer.byteLength(file),result=>{if(result.sha256!==digest)throw new Error('Assembly artifact/archive SHA differs: '+file);});
    await pool.drain();
    for(const record of records)if(sha(fs.readFileSync(record.file))!==record.sha256)throw new Error('Preview metadata changed during verification');
    const db=new DatabaseSync(archive,{readOnly:true});
    try {
      db.exec('PRAGMA query_only=ON');
      const metadata=Object.fromEntries(db.prepare('SELECT name,value FROM metadata').all().map(row=>[row.name,row.value]));
      if(JSON.stringify(Object.entries(metadata).sort())!==JSON.stringify(Object.entries(plan.value.metadata).map(([k,v])=>[k,String(v)]).sort()))throw new Error('Assembly stored metadata differs from verified plan');
    } finally {db.close();}
    return {kind:'family-assembly',status:state.status,parityAccepted:false,receipt:document.file,receiptSha256:document.sha256,
      archiveSha256:state.outputSha256,profileArtifactSha256:null,familyProfiles:profiles,tiles:qa.value.tiles,features:qa.value.features,
      proofWorkers:pool.diagnostics(),scope:'Verified immutable assembly, full archive QA and layer conservation; original/style/coverage acceptance remains separate.'};
  } finally {await pool.close();}
}
