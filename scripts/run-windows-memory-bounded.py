"""Execute one command in a private aggregate-memory Windows job, retaining proof."""
import argparse
import json
import os
from pathlib import Path
import subprocess
import sys
import time
from lib.windows_job import MemoryJob,physical_memory
from lib.owned_process import now

ROOT=Path(__file__).resolve().parents[1]


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--memory-mib',type=int,required=True);parser.add_argument('--seconds',type=int,required=True)
    parser.add_argument('--receipt',type=Path,required=True);parser.add_argument('command',nargs=argparse.REMAINDER)
    args=parser.parse_args();command=args.command[1:] if args.command[:1]==['--'] else args.command
    output=args.receipt.resolve()
    if not output.is_relative_to((ROOT/'test-output').resolve()) or output.exists() or not command or not 2<=args.seconds<=21600:raise ValueError('Use a fresh generated receipt, explicit command and bounded deadline')
    output.parent.mkdir(parents=True,exist_ok=True);started=time.monotonic();process=None;job=None
    state={'status':'starting','startedUtc':now(),'command':command,'scope':'private worker plus inherited descendants; aggregate committed memory, not resident RAM','hostAtStart':physical_memory()}
    def write():
        temp=output.with_name(output.name+'.tmp');temp.write_text(json.dumps(state,indent=2)+'\n',encoding='utf-8',newline='');os.replace(temp,output)
    try:
        job=MemoryJob(args.memory_mib*1024**2);state.update(status='running',admission=job.snapshot());write()
        process=subprocess.Popen(command,cwd=ROOT,stdin=subprocess.DEVNULL,stdout=sys.stdout,stderr=sys.stderr,creationflags=subprocess.CREATE_NO_WINDOW)
        state['childPid']=process.pid;write()
        while process.poll() is None:
            if time.monotonic()-started>args.seconds:raise TimeoutError('Private memory worker deadline exceeded')
            time.sleep(.5)
        state.update(status='complete' if process.returncode==0 else 'failed',exitCode=process.returncode)
    except BaseException as error:
        state.update(status='failed',error=repr(error))
        if process is not None and process.poll() is None:
            subprocess.run(['taskkill','/PID',str(process.pid),'/T','/F'],capture_output=True,creationflags=subprocess.CREATE_NO_WINDOW,timeout=30);process.wait(timeout=10)
    finally:
        if job is not None:state['kernel']=job.snapshot()
        state.update(completedUtc=now(),elapsedSeconds=time.monotonic()-started,hostAtEnd=physical_memory());write()
    return 0 if state['status']=='complete' else 1


if __name__=='__main__':sys.exit(main())
