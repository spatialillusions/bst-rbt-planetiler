"""Direct child execution with passive measurements; no memory-based termination."""
import ctypes, hashlib, json, os, stat, subprocess, time
from pathlib import Path
from lib.owned_process import now
from lib.windows_paging_telemetry_v1 import Telemetry,FileTime

def write(path,value):
    path=Path(path)
    with path.open('x',encoding='utf-8') as f:json.dump(value,f,indent=2);f.write('\n')

def sanitized_environment(parent=None):
    parent=dict(os.environ if parent is None else parent)
    blocked=[k for k in parent if k.upper() in {'JAVA_TOOL_OPTIONS','JDK_JAVA_OPTIONS','_JAVA_OPTIONS','CLASSPATH'} or k.upper().startswith('RBT_MMAP_REGISTRY_V1_')]
    return {**{k:v for k,v in parent.items() if k not in blocked},'PYTHONUTF8':'1'},blocked

def run(command,work,name,environment=None):
    work=Path(work);command=list(map(str,command));started=time.monotonic();telemetry=None;errors=0
    env,removed=sanitized_environment(environment)
    def emit(value):
        with (work/(name+'.telemetry.jsonl')).open('a',encoding='utf-8') as f:f.write(json.dumps({'utc':now(),**value})+'\n')
    with (work/(name+'.stdout.log')).open('xb') as out,(work/(name+'.stderr.log')).open('xb') as err:
        child=subprocess.Popen(command,cwd=Path(__file__).resolve().parents[2],env=env,stdin=subprocess.DEVNULL,stdout=out,stderr=err,creationflags=subprocess.CREATE_NO_WINDOW)
        kernel=ctypes.WinDLL('kernel32',use_last_error=True)
        kernel.GetProcessTimes.argtypes=[ctypes.c_void_p,*([ctypes.POINTER(FileTime)]*4)];kernel.GetProcessTimes.restype=ctypes.c_int
        b=FileTime();e=FileTime();k=FileTime();u=FileTime()
        if not kernel.GetProcessTimes(int(child._handle),ctypes.byref(b),ctypes.byref(e),ctypes.byref(k),ctypes.byref(u)):raise ctypes.WinError(ctypes.get_last_error())
        state={'kind':'direct-native-execution-v1','status':'running','startedUtc':now(),'command':command,'childPid':child.pid,'childCreationFileTime':b.number(),'customMemoryCap':False,'memoryBasedTermination':False,'removedInheritedOptionKeys':removed}
        write(work/(name+'.launch.json'),state)
        try:telemetry=Telemetry()
        except Exception as error:emit({'event':'telemetry-setup-error','error':repr(error)});errors+=1
        last=-10
        while child.poll() is None:
            if time.monotonic()-started-last>=10:
                if telemetry:
                    try:emit({'event':'paging','seconds':time.monotonic()-started,**telemetry.sample(child)})
                    except Exception as error:emit({'event':'telemetry-error','error':repr(error)});errors+=1
                last=time.monotonic()-started
            time.sleep(.5)
        if telemetry:telemetry.close()
    state.update(status='complete' if child.returncode==0 else 'failed',exitCode=child.returncode,completedUtc=now(),elapsedSeconds=time.monotonic()-started,telemetryErrors=errors)
    if name=='generate' and child.returncode==0:
        from lib.jvm_policy_v1 import verify_startup
        state['jvmPolicy']=verify_startup('g1-return-v1',work/(name+'.stdout.log'))
    write(work/(name+'.memory.json'),state)
    if child.returncode:raise RuntimeError(name+' exited '+str(child.returncode))
    return state

def cleanup(root,allowed,work):
    root=Path(root);allowed=Path(allowed).resolve();work=Path(work)
    if not root.exists():return
    if root.resolve()!=root or root.is_symlink() or root.is_junction() or not root.is_relative_to(allowed) or root==allowed:raise ValueError('Cleanup outside owned root or through reparse point')
    rows=[]
    for base,dirs,files in os.walk(root,followlinks=False):
        for name in dirs+files:
            p=Path(base)/name;s=p.lstat()
            if s.st_file_attributes & stat.FILE_ATTRIBUTE_REPARSE_POINT:raise ValueError('Cleanup traversal through reparse point')
            if name in files:rows.append((p,s))
    with (work/'cleanup.jsonl').open('a',encoding='utf-8') as journal:
        for p,s in rows:
            n=p.lstat()
            if (n.st_ino,n.st_dev,n.st_size,n.st_mtime_ns)!=(s.st_ino,s.st_dev,s.st_size,s.st_mtime_ns):raise ValueError('Cleanup identity changed')
            journal.write(json.dumps({'path':str(p),'inode':s.st_ino,'bytes':s.st_size,'action':'unlink'})+'\n');journal.flush();p.unlink()
    for base,dirs,files in os.walk(root,topdown=False,followlinks=False):Path(base).rmdir()