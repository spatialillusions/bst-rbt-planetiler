"""Build a small, auditable overlay onto the current frozen production profile."""
from pathlib import Path
import sys,os,json,hashlib,subprocess,zipfile
R=Path(__file__).resolve().parents[1];W=R/'test-output/source-performance-20261031-v1'
sys.path.insert(0,str(R/'scripts'))
from lib.java_toolchain_portable import java_executable
name=sys.argv[1];work=W/name;work.mkdir();classes=work/'classes';classes.mkdir()
base=W/'control-profile.jar';sdk=R/'.tools/planetiler/planetiler-d88cf89.jar'
def sha(p):return hashlib.sha256(Path(p).read_bytes()).hexdigest()
assert sha(base)=='90e2bf7713439712dadd163b57bfac38f9b60d4abd8aab1bedd34bb3d430a327'
sources=[R/'src/main/java'/p for p in ['com/onthegomap/planetiler/RbtNodeCoordinates.java','org/releasablebasemaptiles/rbt/RbtMain.java','org/releasablebasemaptiles/rbt/geometry/SpatialStore.java','org/releasablebasemaptiles/rbt/geometry/DamDependencyIndex.java']]
for p in sources:
 target=work/'sources'/p.relative_to(R/'src/main/java');target.parent.mkdir(parents=True,exist_ok=True);target.write_bytes(p.read_bytes())
java=java_executable(R);cmd=[str(java.with_name('javac.exe')),'-J-Xmx512m','--source-path',str(work/'empty-source'),'-implicit:none','-cp',os.pathsep.join(map(str,[base,sdk])),'-d',str(classes),*map(str,sources)]
with (work/'compile.log').open('xb') as log:result=subprocess.run(cmd,cwd=R,stdout=log,stderr=subprocess.STDOUT,creationflags=subprocess.CREATE_NO_WINDOW)
if result.returncode:raise RuntimeError('Compile failed; see '+str(work/'compile.log'))
with zipfile.ZipFile(base) as z:before={n:z.read(n) for n in z.namelist()}
after=dict(before);after.update({p.relative_to(classes).as_posix():p.read_bytes() for p in classes.rglob('*.class')})
artifact=work/'profile.jar'
with zipfile.ZipFile(artifact,'w',compression=zipfile.ZIP_DEFLATED) as z:
 for n,b in sorted(after.items()):i=zipfile.ZipInfo(n,(2026,10,31,0,0,0));i.compress_type=zipfile.ZIP_DEFLATED;z.writestr(i,b)
report={'status':'experimental-not-planet-qualified','controlSha256':sha(base),'profileSha256':sha(artifact),'command':cmd,'changedEntries':sorted(n for n in before.keys()|after.keys() if before.get(n)!=after.get(n)),'pins':{str(p):sha(p) for p in [base,sdk,*sources]},'scope':'Run-bound coordinate mode, bulk source indexes, per-thread prepared dam queries; geometry algorithms unchanged'}
(work/'build.json').write_text(json.dumps(report,indent=2));print(json.dumps(report,indent=2))
