"""Bounded unit qualification; no Maven cache or active planet mutation."""
from pathlib import Path
import sys,os,json,subprocess
R=Path(__file__).resolve().parents[1];sys.path.insert(0,str(R/'scripts'))
from lib.java_toolchain_portable import java_executable
work=Path(sys.argv[1]).resolve();profile=Path(sys.argv[2]).resolve();work.mkdir();classes=work/'classes';classes.mkdir()
repository=R/'.tools/maven-repository';junit=sorted(p for p in repository.rglob('*.jar') if ('junit' in str(p) and '6.0.0' in str(p)) or 'opentest4j' in str(p) or 'apiguardian' in str(p))
sdk=R/'.tools/planetiler/planetiler-d88cf89.jar';cp=os.pathsep.join(map(str,[profile,sdk,*junit]));java=java_executable(R)
names=sys.argv[3:]
tests=[R/'src/test/java'/name for name in names] if names else [R/name for name in json.loads((R/'config/source-performance-core-test-scope.json').read_text())['tests']]
tests+=[R/'test/tooling/java/ParallelStageSuite.java']
commands=[[str(java.with_name('javac.exe')),'-J-Xmx512m','--source-path',str(work/'empty-source'),'-implicit:none','-cp',cp,'-d',str(classes),*map(str,tests)],[str(java),'-Xmx2g','-XX:ActiveProcessorCount=2','--enable-native-access=ALL-UNNAMED','-cp',os.pathsep.join([str(classes),cp,str(R/'src/main/resources'),str(R/'src/test/resources')]),'ParallelStageSuite',str(classes),'1' if names else '316']]
report={'profile':str(profile),'commands':commands,'exitCodes':[],'scope':'Bounded two-CPU, 2-GiB unit qualification while current planet remains live'}
for name,cmd in zip(['compile','junit'],commands):
 with (work/(name+'.log')).open('xb') as log:result=subprocess.run(cmd,cwd=R,stdout=log,stderr=subprocess.STDOUT,creationflags=subprocess.CREATE_NO_WINDOW,env={**os.environ,'PATH':str(R/'.tools/geo/Library/bin')+os.pathsep+os.environ['PATH']})
 report['exitCodes'].append(result.returncode)
 if result.returncode:break
(work/'result.json').write_text(json.dumps(report,indent=2))
print(json.dumps({'exitCodes':report['exitCodes'],'work':str(work)}));sys.exit(max(report['exitCodes']))
