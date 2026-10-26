"""Bound a capacity controller tree and publish its status without live reads.

This outer driver delegates generation/QA host-memory enforcement to their
qualified controllers. It never mints cache evidence or changes their guards.
"""
from datetime import datetime,timezone
import ctypes
import hashlib
import os
from pathlib import Path
import subprocess
import time
import traceback
from lib.receipt_publication_v1 import ReceiptReporter
from lib.windows_large_job import LargeMemoryJob
from lib import windows_cache_policy_v1 as policy
from lib import windows_mapped_residency_v1 as observer
from lib.owned_process import stop


def run(command,directory,*,maximum_bytes,maximum_seconds,pins,metadata=None,awake=False):
    directory=Path(directory).resolve()
    if os.name!='nt' or not directory.is_dir() or not command or not 2<=maximum_seconds<=86400:
        raise ValueError('Use Windows, an existing owned directory and a finite command deadline')
    reporter=ReceiptReporter(directory/'state.json');job=None;child=None;kernel=None;requested_awake=False
    started=time.monotonic()
    state={'status':'starting','startedUtc':datetime.now(timezone.utc).isoformat(),'driverPid':os.getpid(),
        'command':list(map(str,command)),'pins':dict(pins),'metadata':metadata or {},'temporarySystemAwakeRequest':False,
        'scope':'Outer aggregate capacity cap; generation/QA keep their independent host policy'}
    try:
        for path,digest in pins.items():
            with Path(path).open('rb') as stream:
                if hashlib.file_digest(stream,'sha256').hexdigest()!=digest:raise ValueError('Capacity driver pin changed: '+path)
        host=policy.collect_host_sample();state['hostAtStart']=host
        if maximum_bytes+26*1024**3>host['physicalBytes'] or host['availablePhysicalBytes']<8*1024**3:
            raise ValueError('Capacity cap plus unchanged host/concurrent reservations does not fit')
        job=LargeMemoryJob(maximum_bytes);state['admission']=job.snapshot()
        if awake:
            kernel=ctypes.WinDLL('kernel32',use_last_error=True)
            kernel.SetThreadExecutionState.argtypes=[ctypes.c_uint32];kernel.SetThreadExecutionState.restype=ctypes.c_uint32
            if not kernel.SetThreadExecutionState(0x80000001):raise ctypes.WinError(ctypes.get_last_error())
            requested_awake=True;state['temporarySystemAwakeRequest']=True
        reporter.publish(state)
        with (directory/'stdout.log').open('xb') as out,(directory/'stderr.log').open('xb') as err:
            child=subprocess.Popen(state['command'],stdin=subprocess.DEVNULL,stdout=out,stderr=err,creationflags=subprocess.CREATE_NO_WINDOW)
            birth=observer.creation_time(int(child._handle))
            with observer.OwnedProcess(child.pid,birth,job.handle):pass
            state.update(status='running',childPid=child.pid,childCreationFileTime=birth);reporter.publish(state)
            print('START controller',child.pid,'creation',birth,flush=True)
            try:
                while child.poll() is None:
                    reporter.poll()
                    if time.monotonic()-started>=maximum_seconds:raise TimeoutError('Capacity controller deadline exceeded')
                    time.sleep(.2)
            finally:
                if child.poll() is None:stop(child,err)
            state.update(status='complete' if child.returncode==0 else 'failed',exitCode=child.returncode)
    except BaseException as error:
        state.update(status='failed',exitCode=1,error=repr(error),failureTraceback=traceback.format_exc())
    finally:
        if requested_awake:kernel.SetThreadExecutionState(0x80000000)
        if job is not None:state['kernel']=job.snapshot()
        state.update(completedUtc=datetime.now(timezone.utc).isoformat(),elapsedSeconds=time.monotonic()-started,
            actualChildExitCode=child.poll() if child is not None else None)
        reporter.finish(state)
    return 0 if state['status']=='complete' else 1
