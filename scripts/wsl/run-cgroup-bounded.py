"""Own a fresh transient user service; retain aggregate resource/cleanup evidence.

No root privileges, persistent service, WSL configuration or system DB changes.
The command and all forked/daemonized descendants share the kernel memory cap.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import time
import uuid

ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/'scripts'))
from lib.oracle_resources import cgroup_snapshot
from lib.owned_process import now

PROPERTIES=['Id','InvocationID','ControlGroup','ActiveState','SubState','MainPID','Result',
            'ExecMainStatus','MemoryCurrent','MemoryPeak','MemorySwapPeak','TasksCurrent',
            'MemoryMax','MemoryHigh','MemorySwapMax','TasksMax','RuntimeMaxUSec','KillMode','OOMPolicy']

def show(unit):
    output=subprocess.check_output(['systemctl','--user','show',unit,'--property='+','.join(PROPERTIES)],text=True,timeout=10)
    return dict(line.split('=',1) for line in output.splitlines() if '=' in line)

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--work-directory',type=Path,required=True)
    parser.add_argument('--memory-mib',type=int,default=12*1024)
    parser.add_argument('--memory-high-percent',type=int,default=75)
    parser.add_argument('--seconds',type=int,default=1800)
    parser.add_argument('--watched-directory',type=Path)
    parser.add_argument('--maximum-work-gib',type=float,default=8)
    parser.add_argument('command',nargs=argparse.REMAINDER)
    args=parser.parse_args()
    command=args.command[1:] if args.command[:1]==['--'] else args.command
    work=args.work_directory.resolve();allowed=(Path.home()/'rbt-oracle/supervision').resolve()
    if sys.platform!='linux' or os.getuid()==0 or not command:raise ValueError('Run an explicit command as the ordinary Linux oracle user')
    if work.exists() or not work.is_relative_to(allowed) or work==allowed or not re.fullmatch(r'/[A-Za-z0-9_./-]+',str(work)):raise ValueError('Use a fresh private supervision directory')
    if not 64<=args.memory_mib<=12*1024 or not 50<=args.memory_high_percent<=100 or not 2<=args.seconds<=1800 or not 0<args.maximum_work_gib<=8:raise ValueError('Aggregate oracle budget exceeds the reviewed tier')
    watched=args.watched_directory.resolve() if args.watched_directory else None
    if watched and (watched.exists() or not watched.is_relative_to((Path.home()/'rbt-oracle/runs').resolve())):raise ValueError('Watch only a fresh private oracle run')
    work.mkdir(parents=True,mode=0o700)
    if subprocess.check_output(['stat','-f','-c','%T',str(work)],text=True).strip()!='ext2/ext3':raise ValueError('Supervision requires the Linux ext4 filesystem')
    unit='rbt-oracle-'+uuid.uuid4().hex+'.service';maximum=args.memory_mib*1024**2;high=maximum*args.memory_high_percent//100
    report={'formatVersion':1,'status':'starting','startedUtc':now(),'unit':unit,'command':command,
            'supervisorSha256':hashlib.sha256(Path(__file__).read_bytes()).hexdigest(),
            'entrySha256':hashlib.sha256((ROOT/'scripts/wsl/cgroup-entry.py').read_bytes()).hexdigest(),
            'limits':{'memoryBytes':maximum,'memoryHighBytes':high,'swapBytes':0,'tasks':512,'seconds':args.seconds,'workBytes':int(args.maximum_work_gib*1024**3),'reserveFreeBytes':20*1024**3},
            'watchedDirectory':str(watched) if watched else None,'parityAccepted':False,'unitStopped':False,'cgroupEmpty':False}
    receipt=work/'supervision.json'
    def write():receipt.write_text(json.dumps(report,indent=2)+'\n',encoding='utf-8')
    write();identity=None;group=None;last=None;failure=None;started=time.monotonic()
    try:
        launch=['systemd-run','--user','--unit='+unit,'--service-type=exec','--expand-environment=no',
                '--working-directory='+str(ROOT),'--setenv=PATH='+os.environ['PATH'],
                '--property=MemoryMax='+str(maximum),'--property=MemoryHigh='+str(high),
                '--property=MemorySwapMax=0','--property=TasksMax=512','--property=CPUQuota=400%',
                '--property=RuntimeMaxSec='+str(args.seconds),'--property=TimeoutStopSec=15',
                '--property=KillMode=control-group','--property=OOMPolicy=kill','--property=RemainAfterExit=yes',
                '--property=StandardOutput=append:'+str(work/'stdout.log'),
                '--property=StandardError=append:'+str(work/'stderr.log'),'--',sys.executable,
                str(ROOT/'scripts/wsl/cgroup-entry.py'),str(work/'admit.json'),*command]
        with (work/'launch.log').open('xb') as log:subprocess.run(launch,stdout=log,stderr=subprocess.STDOUT,check=True,timeout=30)
        last=show(unit);identity=last['InvocationID'];report['invocationId']=identity
        relative=last['ControlGroup'];group=(Path('/sys/fs/cgroup')/relative.lstrip('/')).resolve()
        if not identity or group.name!=unit or not group.is_relative_to(Path('/sys/fs/cgroup')):raise RuntimeError('Owned service/cgroup identity missing')
        report['cgroup']=str(group)
        kernel=cgroup_snapshot(group)
        if kernel.get('memory.max')!=str(maximum) or kernel.get('memory.high')!=str(high) or kernel.get('memory.swap.max')!='0' or kernel.get('memory.oom.group')!='1' or kernel.get('pids.max')!='512':raise RuntimeError('Kernel did not apply the aggregate limits')
        report['admissionService']=last;report['admissionKernel']=kernel;write()
        (work/'admit.json').write_text(json.dumps({'invocationId':identity})+'\n')
        while True:
            last=show(unit)
            if last.get('InvocationID')!=identity:raise RuntimeError('Owned service invocation changed; do not stop a replacement')
            kernel=cgroup_snapshot(group) if group.exists() else {}
            if kernel:report['lastLiveKernel']=kernel
            report.update(status='running',service=last,kernel=kernel,observedUtc=now())
            write()
            if last['ActiveState']=='failed' or last['SubState']=='exited' or last['ActiveState']=='inactive':break
            if time.monotonic()-started>args.seconds+30:raise RuntimeError('Outer supervision deadline exceeded')
            if shutil.disk_usage(work).free<20*1024**3:raise RuntimeError('Oracle free-space reserve exceeded')
            total=0
            for directory in [work]+([watched] if watched and watched.exists() else []):
                for path in directory.rglob('*'):
                    try:
                        if path.is_file():total+=path.stat().st_size
                    except FileNotFoundError:pass
            if total>report['limits']['workBytes']:raise RuntimeError('Oracle combined work/log budget exceeded')
            time.sleep(1)
        report['terminalService']=last;report['terminalKernel']=kernel
        if last['Result']!='success' or last['ExecMainStatus']!='0':raise RuntimeError('Bounded command failed: '+last['Result']+'/'+last['ExecMainStatus'])
        if kernel.get('cgroup.events') and 'populated 1' in kernel['cgroup.events']:raise RuntimeError('Command exited with live descendants; rejecting and cleaning its group')
        report['status']='complete'
    except BaseException as error:
        failure=str(error);report.update(status='failed',error=failure)
    finally:
        if identity:
            try:
                current=show(unit)
                if current.get('InvocationID')!=identity:raise RuntimeError('Cleanup identity mismatch; no unit stop attempted')
                subprocess.run(['systemctl','--user','stop',unit],check=True,capture_output=True,timeout=30)
                report['unitStopped']=True
                report['cgroupEmpty']=not group.exists() or 'populated 0' in (group/'cgroup.events').read_text()
                report['cleanupService']=show(unit)
                if not report['cgroupEmpty']:raise RuntimeError('Owned cgroup remains populated')
            except BaseException as error:
                report.update(status='failed-cleanup',cleanupError=str(error));failure=failure or str(error)
        report['elapsedSeconds']=time.monotonic()-started;report['completedUtc']=now();write()
    if failure:raise RuntimeError(failure+'; inspect '+str(receipt))
    print(json.dumps({'status':report['status'],'receipt':str(receipt),'unitStopped':report['unitStopped'],'cgroupEmpty':report['cgroupEmpty']}))

if __name__=='__main__':main()
