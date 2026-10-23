"""Kernel-verified aggregate limits for the separate regional original oracle."""
import os
from pathlib import Path
import subprocess

REGIONAL = {'inputBytes':16*1024**2, 'seconds':1740, 'workBytes':8*1024**3,
            'reserveFreeBytes':20*1024**3, 'memoryBytes':12*1024**3,
            'swapBytes':0, 'tasks':512, 'captureRows':200_000,
            'captureBytes':512*1024**2, 'rowBytes':16*1024**2}


def cgroup_snapshot(directory):
    result={}
    for name in ['memory.current','memory.peak','memory.max','memory.high','memory.swap.max',
                 'memory.events','memory.oom.group','cgroup.events','pids.current','pids.max','cpu.max']:
        path=directory/name
        if path.exists():result[name]=path.read_text().strip()
    return result


def require_regional_cgroup(proc=Path('/proc'),root=Path('/sys/fs/cgroup'),limits=REGIONAL,service=None):
    group=(proc/'self/cgroup').read_text().strip()
    if not group.startswith('0::/') or '\n' in group:raise ValueError('Regional oracle requires unified cgroup v2')
    relative=group[3:]
    directory=(root/relative.lstrip('/')).resolve()
    if not directory.is_relative_to(root.resolve()) or not directory.name.startswith('rbt-oracle-') or not directory.name.endswith('.service'):
        raise ValueError('Regional oracle must run in its own bounded oracle user service')
    state=cgroup_snapshot(directory)
    for field,maximum in [('memory.max',limits['memoryBytes']),('pids.max',limits['tasks'])]:
        if not state.get(field,'').isdigit() or not 0<int(state[field])<=maximum:raise ValueError('Regional aggregate limit missing/excessive: '+field)
    if state.get('memory.swap.max')!='0' or state.get('memory.oom.group')!='1':raise ValueError('Regional oracle requires zero cgroup swap and whole-group OOM cleanup')
    if not os.environ.get('INVOCATION_ID'):raise ValueError('Regional oracle requires a systemd invocation identity')
    if service is None:
        raw=subprocess.check_output(['systemctl','--user','show',directory.name,'--property=InvocationID,MainPID,RuntimeMaxUSec,KillMode,OOMPolicy'],text=True,timeout=10)
        service=dict(line.split('=',1) for line in raw.splitlines() if '=' in line)
    if (service.get('InvocationID')!=os.environ['INVOCATION_ID'] or service.get('MainPID')!=str(os.getpid()) or
            service.get('RuntimeMaxUSec') not in ['30min','1800s'] or service.get('KillMode')!='control-group' or service.get('OOMPolicy')!='kill'):
        raise ValueError('Regional service identity, whole-group cleanup or thirty-minute outer deadline differs')
    return {'path':str(directory),'relativePath':relative,'invocationId':os.environ['INVOCATION_ID'],'limits':state,'service':service}
