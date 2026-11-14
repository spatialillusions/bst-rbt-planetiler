"""Full production-core Sweden controls, serialized after the active planet workflow."""
from pathlib import Path
import os,sys,json,hashlib,subprocess,time,stat,traceback,shutil,ctypes,msvcrt
R=Path(__file__).resolve().parents[1];W=(R/'test-output/source-performance-20261031-v1/regional-v2').resolve()
sys.path[:0]=[str(R/'scripts'),str(W)]
from lib import direct_execution_v1 as direct
from lib.jvm_policy_v1 import arguments as jvm_arguments
from lib.java_toolchain_portable import java_executable
from lib.owned_process import now
from process_identity import alive

SOURCE_SHA='312615902ee60032241d3aef146ea7e72eb294f7720b91948fa4392479c9517e'
source=(R/'test-data/extracts/sweden-processing-v2.osm.pbf').resolve()
sdk=R/'.tools/planetiler/planetiler-d88cf89.jar';java=Path(java_executable(R))
state={'status':'waiting-for-active-planet','startedUtc':now(),'scope':'All 54 production core layers, complete same regional OSM and global auxiliary inputs; no planet launch','runs':[],'stages':[]}
def read(p):return json.loads(Path(p).read_text(encoding='utf-8-sig'))
def write(p,v):Path(p).write_text(json.dumps(v,indent=2)+'\n',encoding='utf8')
def sha(p):
 with Path(p).open('rb') as f:return hashlib.file_digest(f,'sha256').hexdigest()
def emit(event,**v):
 with (W/'regional-progress.jsonl').open('a') as f:f.write(json.dumps({'utc':now(),'event':event,**v})+'\n')
def save():write(W/'regional-state.json',state)
def execute(name,command,work=W):
 command=list(map(str,command));write(work/(name+'.command.json'),command);label=name if work==W else work.name+'-'+name
 emit('stage-start',stage=label);state['currentStage']=label;save()
 result=direct.run(command,work,name)
 assert not alive(result['childPid'],result['childCreationFileTime'])
 state['stages'].append({'name':label,'seconds':result['elapsedSeconds'],'exitCode':result['exitCode']});emit('stage-terminal',**state['stages'][-1]);save();return result
def terminal(work,name):
 receipt=work/(name+'.memory.json')
 if not receipt.exists():return False
 row=read(receipt)
 return row['status'] in ('complete','failed') and row['exitCode'] is not None and not alive(row['childPid'],row['childCreationFileTime'])
def prune_work(work,node,name):
 if not terminal(work,name):return
 for p,allowed in [(node,node.parent),(work/'sdk',work)]:
  if p.exists():direct.cleanup(p,allowed,W)
def prune_join(work):
 for p in work.glob('sdk.rbt-joins-*'):
  s=p.lstat();assert p.resolve()==p and not s.st_file_attributes & stat.FILE_ATTRIBUTE_REPARSE_POINT and p.is_file()
  with (W/'cleanup.jsonl').open('a') as f:f.write(json.dumps({'path':str(p),'inode':s.st_ino,'bytes':s.st_size,'action':'unlink-terminal-validated-regional-join'})+'\n');f.flush()
  n=p.lstat();assert (n.st_ino,n.st_size,n.st_mtime_ns)==(s.st_ino,s.st_size,s.st_mtime_ns);p.unlink()
def source_digest(work):
 import sqlite3,itertools
 joins=list(work.glob('sdk.rbt-joins-*.sqlite'));assert len(joins)==1,joins
 digest=hashlib.sha256();counts={};records=0
 with sqlite3.connect(joins[0].as_uri()+'?mode=ro',uri=True) as db:
  rows=db.execute('SELECT family,source_id,attrs,geom,xmin,xmax,ymin,ymax FROM features ORDER BY family,source_id,fid')
  for key,group in itertools.groupby(rows,lambda row:(row[0],row[1])):
   values=[]
   for row in group:
    h=hashlib.sha256();h.update(json.dumps([row[0],row[1],json.loads(row[2])],sort_keys=True,separators=(',',':'),ensure_ascii=False).encode());h.update(row[3])
    for number in row[4:]:h.update(float(number).hex().encode())
    values.append(h.digest());records+=1;counts[row[0]]=counts.get(row[0],0)+1
   for value in sorted(values):digest.update(value)
 return {'records':records,'families':counts,'sha256':digest.hexdigest(),'method':'Exact per-source/family multiset of WKB, parsed typed numeric/string attributes and binary64 bounds; internal fid excluded; complete archive feature order checked separately'}
def phase_times(log):
 import re
 result={}
 for line in Path(log).read_text(errors='replace').splitlines():
  for phase in ['osm_pass1','osm_pass2']:
   if '['+phase+'] - Finished in ' in line:
    match=re.search(r'Finished in ((?:\d+h)?(?:\d+m)?(?:[\d,.]+s)?)',line)
    if match:
     pieces=re.findall(r'([\d,.]+)([hms])',match[1]);result[phase]=sum(float(x.replace(',','.'))*{'h':3600,'m':60,'s':1}[unit] for x,unit in pieces)
 return result
def run_region(name,profile,dam,command):
 work=W/name;work.mkdir();node=(Path(os.environ['LOCALAPPDATA'])/'bst-rbt-planetiler'/('isolated-source-perf-20261031-v2-'+name)).resolve();assert not node.exists();node.mkdir()
 digest=sha(profile);output=work/'output.mbtiles';args=[]
 overrides={'osm-path':str(source),'output':str(output),'tmpdir':str(work/'sdk'),'temp-nodes':str(node/'node.db'),'geometry-repair-directory':str(work/'native'),'geometry-python':str((R/'.tools/geo/python.exe').resolve()),'bounds':'10.5,55,24.25,69.1','region':'full-production-sweden','dam-context':str(dam)}
 for arg in command:
  if arg.startswith('--') and '=' in arg:
   key,value=arg[2:].split('=',1);args.append('--'+key+'='+overrides.pop(key,value))
 for key,value in overrides.items():args.append('--'+key+'='+value)
 assert len(next(x for x in args if x.startswith('--layers=')).split('=',1)[1].split(','))==54
 cmd=[java,*jvm_arguments('g1-return-v1'),'-Xmx32g','-Drbt.finish_render_memory_mib=64','-Drbt.performance_trace='+str(work/'stages.jsonl'),'-Drbt.profile.sha256='+digest,'-Drbt.profile.path='+str(profile),'--enable-native-access=ALL-UNNAMED','--sun-misc-unsafe-memory-access=allow','-cp',str(profile)+os.pathsep+str(sdk),'org.releasablebasemaptiles.rbt.RbtMain',*args]
 try:
  result=execute('regional-generate',cmd,work)
  build=read(str(output)+'.build.json');assert build['processingFailures']==0 and build['sdkGeometryFailureCount']==0 and len(build['enabledLayers'])==54
  assert build['profileArtifactSha256']==digest and build['osmSourceSha256']==SOURCE_SHA
  assert all(row.get('reviewed') is True for row in build.get('partialSourceGeometryAudit',[]))
  assert build['deferredGeometry']['finishRendering']['reservedMemoryBytes']==0
  execute(name+'-qa',[java,'-Xmx2g','--enable-native-access=ALL-UNNAMED','-cp',str(profile)+os.pathsep+str(sdk),'org.releasablebasemaptiles.rbt.ValidateArchive',output,work/'archive-qa.json','--threads','8'])
  qa=read(work/'archive-qa.json');assert qa['status']=='pass' and qa['errors']==0
  data=source_digest(work);write(work/'source-digest.json',data)
  row={'name':name,'profileSha256':digest,'generationSeconds':result['elapsedSeconds'],'phases':phase_times(work/'regional-generate.stdout.log'),'archive':str(output),'archiveBytes':output.stat().st_size,'archiveSha256':sha(output),'qaTiles':qa['tiles'],'qaErrors':qa['errors'],'sourceDigest':data,'damDependencyIndex':build['deferredGeometry'].get('damDependencyIndex',build.get('damDependencyIndex'))}
  state['runs'].append(row);save();emit('regional-full-profile-qa-pass',**{k:v for k,v in row.items() if k not in ('sourceDigest','damDependencyIndex')});return output
 finally:prune_work(work,node,'regional-generate')

lock=None;awake=False
try:
 assert not (W/'regional-result.json').exists()
 freeze=read(W/'regional-frozen-inputs.json')
 for path,digest in freeze['pins'].items():assert sha(path)==digest,path
 # Use the original checkout's OS file lock, not a worktree-local admission file.
 lockpath=Path('D:/GitHub/bst-rbt-planetiler/test-output/resource-admission/heavy-job.lock')
 lock=lockpath.open('r+b');save();emit('waiting-for-original-heavy-slot',lock=str(lockpath))
 while True:
  lock.seek(0)
  try:msvcrt.locking(lock.fileno(),msvcrt.LK_NBLCK,1);break
  except OSError:time.sleep(20)
 state.update(status='running',admittedUtc=now());save();emit('original-heavy-slot-acquired')
 ctypes.windll.kernel32.SetThreadExecutionState(0x80000001);awake=True
 for path,digest in freeze['pins'].items():assert sha(path)==digest,path
 assert sha(source)==SOURCE_SHA
 assert shutil.disk_usage('C:/').free>224*1024**3 and shutil.disk_usage(W).free>384*1024**3
 profiles={k:Path(v) for k,v in freeze['profiles'].items()};dams={}
 for key,profile in profiles.items():
  dam=W/(key+'-dam.sqlite');work=W/(key+'-dam-work');name=key+'-dam-prepare'
  try:
   execute(name,[java,'-Xmx4g','-Drbt.profile.sha256='+sha(profile),'-Drbt.profile.path='+str(profile),'-Drbt.multipolygon_segments=imposm-recovery','--enable-native-access=ALL-UNNAMED','--sun-misc-unsafe-memory-access=allow','-cp',str(profile)+os.pathsep+str(sdk),'org.releasablebasemaptiles.rbt.PrepareDamContext','--osm-path='+str(source),'--output='+str(dam),'--work-directory='+str(work),'--threads=20','--bounds=world','--nodemap-type=sparsearray','--nodemap-storage=mmap','--jts-graph-keys=uniform','--maximum-target-input-bytes=4294967296'])
   assert read(str(dam)+'.source.json')['status']=='complete';dams[key]=dam
  finally:
   if terminal(W,name) and (work/'sdk-temp').exists():direct.cleanup(work/'sdk-temp',work,W)
 command=freeze['productionCommand'];archives=[]
 node=next((R/'.tools/node').glob('**/node.exe'))
 for name,key in [('control-1','control'),('candidate-1','candidate'),('candidate-2','candidate'),('control-2','control')]:
  archives.append(run_region(name,profiles[key],dams[key],command))
  if len(archives)>1:
   i=len(archives)-1;report=W/('comparison-'+str(i)+'.json')
   execute('comparison-'+str(i),[node,R/'scripts/compare-generated-archives-parallel.mjs','--reference',archives[0],'--candidate',archives[i],'--output',report,'--threads','8','--require-sequence'])
   comparison=read(report);assert comparison['canonicalEquivalent'] and comparison['featureSequenceEquivalent']
   assert state['runs'][0]['sourceDigest']==state['runs'][i]['sourceDigest']
   prune_join(archives[i].parent)
 prune_join(archives[0].parent)
 import statistics
 medians={k:statistics.median(row['generationSeconds'] for row in state['runs'] if row['name'].startswith(k)) for k in profiles}
 state['performance']={'generationMedianSeconds':medians,'lowerGenerationSecondsPercent':100*(1-medians['candidate']/medians['control']),'sourcePass2Seconds':{k:[row['phases'].get('osm_pass2') for row in state['runs'] if row['name'].startswith(k)] for k in profiles},'recommendation':'candidate-improved-needs-review' if medians['candidate']<medians['control']*.97 else 'correctness-passed-needs-further-performance-work','scope':'Full production core on Sweden; ordinary-cache ABBA repeats, not a planet forecast'}
 canonical={};removed=[]
 for row in state['runs']:
  archive=Path(row['archive']);digest=row['archiveSha256']
  if digest not in canonical:canonical[digest]=str(archive);continue
  assert sha(archive)==digest and terminal(archive.parent,'regional-generate')
  info=archive.lstat();assert archive.resolve()==archive and not info.st_file_attributes & stat.FILE_ATTRIBUTE_REPARSE_POINT
  with (W/'cleanup.jsonl').open('a') as f:f.write(json.dumps({'path':str(archive),'inode':info.st_ino,'bytes':info.st_size,'sha256':digest,'canonical':canonical[digest],'action':'unlink-exact-duplicate-regional-archive'})+'\n');f.flush()
  assert (archive.stat().st_ino,archive.stat().st_size,archive.stat().st_mtime_ns)==(info.st_ino,info.st_size,info.st_mtime_ns);archive.unlink();removed.append({'path':str(archive),'bytes':info.st_size,'canonical':canonical[digest]})
 state['canonicalArchives']=canonical;state['prunedDuplicates']=removed
 for path,digest in freeze['pins'].items():assert sha(path)==digest,path
 state.update(status='complete-full-production-regional-validation',completedUtc=now(),planetPromotionAuthorized=False)
except BaseException as error:
 retained=[{'path':str(p),'owner':'Codex isolated recovery','reason':'Canonical join needed for exact same-input regional geometry/source comparison failure','deleteWhen':'Compact affected source/WKB and complete failure evidence retained and comparison resolved'} for p in W.glob('*/sdk.rbt-joins-*.sqlite')]
 write(W/'failed-stage-retention.json',{'retained':retained})
 state.update(status='failed-regional-investigation-required',error=repr(error),traceback=traceback.format_exc(),completedUtc=now());emit('regional-failure',error=repr(error))
finally:
 if awake:ctypes.windll.kernel32.SetThreadExecutionState(0x80000000)
 if lock:
  if awake:lock.seek(0);msvcrt.locking(lock.fileno(),msvcrt.LK_UNLCK,1)
  lock.close()
 write(W/'regional-result.json',state);save();emit('regional-terminal',status=state['status'])
sys.exit(0 if state['status'].startswith('complete') else 1)
