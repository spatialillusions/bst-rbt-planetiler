"""Durable scheduled-task entry for queued regional controls."""
from pathlib import Path
import os,sys,json,ctypes,subprocess,datetime,traceback,hashlib
R=Path(__file__).resolve().parents[1];W=(R/'test-output/source-performance-20261031-v1/regional-v2').resolve();os.chdir(R);sys.path.insert(0,str(W))
from process_identity import birth,alive
def now():return datetime.datetime.now(datetime.timezone.utc).isoformat()
def write(name,value):
 with (W/name).open('x',encoding='utf8') as f:json.dump(value,f,indent=2);f.write('\n')
kernel=ctypes.WinDLL('kernel32',use_last_error=True);kernel.GetCurrentProcess.restype=ctypes.c_void_p
state={'pid':os.getpid(),'creationFileTime':birth(kernel.GetCurrentProcess()),'startedUtc':now(),'status':'running','scriptSha256':hashlib.sha256((R/'scripts/run-source-performance-regional-v2.py').read_bytes()).hexdigest()}
write('regional-detached-launch.json',state)
try:
 with (W/'regional-workflow.stdout.log').open('xb') as out,(W/'regional-workflow.stderr.log').open('xb') as err:
  p=subprocess.Popen([sys.executable,'-X','utf8',str(R/'scripts/run-source-performance-regional-v2.py')],cwd=R,stdin=subprocess.DEVNULL,stdout=out,stderr=err,creationflags=subprocess.CREATE_NO_WINDOW)
  child={'pid':p.pid,'creationFileTime':birth(int(p._handle)),'startedUtc':now()};write('regional-workflow-launch.json',child);code=p.wait()
 assert not alive(p.pid,child['creationFileTime']);write('regional-workflow-terminal.json',{**child,'exitCode':code,'completedUtc':now()})
 if code:raise RuntimeError('Regional qualification exit '+str(code))
 state['status']='complete'
except BaseException as error:state.update(status='failed',error=repr(error),traceback=traceback.format_exc())
state['completedUtc']=now();write('regional-detached-terminal.json',state)
sys.exit(0 if state['status']=='complete' else 1)
