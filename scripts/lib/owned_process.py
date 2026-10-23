"""Lifecycle for a newly launched process tree, with caller-owned budget checks.

Recorded PIDs are observations, never authorization to kill an unrelated process.
"""
import json
import os
from pathlib import Path
import signal
import subprocess
import time
import uuid
from datetime import datetime,timezone

def now():return datetime.now(timezone.utc).isoformat()

def _write(path,state):
    temporary=path.with_name(path.name+'.'+uuid.uuid4().hex+'.tmp')
    temporary.write_text(json.dumps(state,indent=2)+'\n',encoding='utf-8');os.replace(temporary,path)

def stop(process,log):
    if process.poll() is not None:return
    if os.name=='nt':
        result=subprocess.run(['taskkill','/PID',str(process.pid),'/T','/F'],capture_output=True,creationflags=subprocess.CREATE_NO_WINDOW,timeout=30)
        log.write(result.stdout+result.stderr)
    else:os.killpg(process.pid,signal.SIGTERM)
    try:process.wait(timeout=10)
    except subprocess.TimeoutExpired:
        if os.name=='nt':process.kill()
        else:os.killpg(process.pid,signal.SIGKILL)
        process.wait(timeout=10)

def run(arguments,work,stage,environment,guard,cwd):
    work=Path(work);record=work/'native-run.json';guard()
    with (work/(stage+'.stdout.log')).open('ab') as stdout,(work/(stage+'.stderr.log')).open('ab') as stderr:
        process=subprocess.Popen(list(map(str,arguments)),cwd=cwd,env=environment,stdout=stdout,stderr=stderr,creationflags=subprocess.CREATE_NO_WINDOW if os.name=='nt' else 0,start_new_session=os.name!='nt')
        state={'status':'running','stage':stage,'pid':process.pid,'arguments':list(map(str,arguments)),'startedUtc':now()}
        failure=None
        try:
            _write(record,state)
            while process.poll() is None:guard();time.sleep(1)
            if process.returncode:raise RuntimeError(f'{stage} failed ({process.returncode}); inspect its logs')
            guard()
        except BaseException as error:failure=str(error);raise
        finally:
            stop(process,stderr)
            state.update(status='failed' if failure or process.returncode else 'complete',exitCode=process.returncode,error=failure,completedUtc=now())
            _write(record,state)
