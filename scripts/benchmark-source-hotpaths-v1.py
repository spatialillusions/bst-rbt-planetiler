"""Small bounded controls; these do not qualify full regional or planet performance."""
from pathlib import Path
import os,sys,json,subprocess,statistics,hashlib
R=Path(__file__).resolve().parents[1];W=R/'test-output/source-performance-20261031-v1';sys.path.insert(0,str(R/'scripts'))
from lib.java_toolchain_portable import java_executable
java=java_executable(R);sdk=R/'.tools/planetiler/planetiler-d88cf89.jar';B=W/sys.argv[1];B.mkdir();classes=B/'classes';classes.mkdir()
profiles={'control':W/'control-profile.jar','candidate':W/'candidate-v1/profile.jar'};commands=[]
cmd=[str(java.with_name('javac.exe')),'-J-Xmx256m','--source-path',str(B/'empty-source'),'-implicit:none','-cp',os.pathsep.join(map(str,[profiles['control'],sdk])),'-d',str(classes),str(R/'test/tooling/java/SourceHotPathBench.java')]
commands.append(cmd)
with (B/'compile.log').open('xb') as log:subprocess.run(cmd,cwd=R,stdout=log,stderr=subprocess.STDOUT,check=True,creationflags=subprocess.CREATE_NO_WINDOW)
results={}
for operation,count in [('coordinates',2000000),('store',20000),('dam',10000)]:
 for name in ['control','candidate','candidate','control']:
  trial=sum(1 for k in results if k.startswith(operation+'-'+name));key=f'{operation}-{name}-{trial}';work=B/key;work.mkdir();report=work/'result.json'
  cmd=[str(java),'-Xmx512m','-XX:ActiveProcessorCount=2','--enable-native-access=ALL-UNNAMED','-cp',os.pathsep.join(map(str,[classes,profiles[name],sdk])),'SourceHotPathBench',str(report),operation,str(count)];
  if operation=='dam':cmd.append('D:/GitHub/bst-rbt-planetiler/test-output/abt-planet-trial-20261031-v2/dam-context.sqlite')
  commands.append(cmd)
  with (work/'run.log').open('xb') as log:subprocess.run(cmd,cwd=R,stdout=log,stderr=subprocess.STDOUT,check=True,creationflags=subprocess.CREATE_NO_WINDOW)
  results[key]=json.loads(report.read_text());print(key,flush=True)
for operation in ['coordinates','store','dam']:
 hashes={row['trials'][-1]['digest'] if operation in ['coordinates','dam'] else row['digest'] for key,row in results.items() if key.startswith(operation+'-')};assert len(hashes)==1,(operation,hashes)
summary={}
for operation in ['coordinates','store','dam']:
 summary[operation]={}
 for name in profiles:
  matching=[v for k,v in results.items() if k.startswith(operation+'-'+name)]
  values=[x['seconds'] for v in matching for x in v['trials'][1:]] if operation in ['coordinates','dam'] else [v['totalIncludingIndexReadAndCloseSeconds'] for v in matching]
  summary[operation][name]=statistics.median(values)
 summary[operation]['lowerSecondsPercent']=100*(1-summary[operation]['candidate']/summary[operation]['control'])
(B/'result.json').write_text(json.dumps({'status':'pass-bounded-micro-controls','scope':'Small two-CPU/512-MiB concurrent-host controls; not a planet forecast or full-profile acceptance','profiles':{k:hashlib.sha256(v.read_bytes()).hexdigest() for k,v in profiles.items()},'summary':summary,'commands':commands,'results':results},indent=2));print(json.dumps(summary))
