"""Standard-library Windows/Linux hardware discovery and frozen worker policy.

This plans concurrency, not geometry algorithms or kernel-enforced job limits.
Detection is read-only and never downloads software or data.
"""
import argparse
import ctypes
from datetime import datetime, timezone
import json
import math
import os
from pathlib import Path, PurePosixPath
import platform
import re

VERSION = 'hardware-worker-policy-v1'
FIELDS = ('threads', 'join_threads', 'finish_render_threads', 'water_union_threads', 'geometry_native_workers', 'qa_threads')


def worker_argument(value):
    if isinstance(value,str) and value.lower() == 'auto': return 'auto'
    try:
        if isinstance(value,bool): raise ValueError()
        number = int(value)
        if str(number) != str(value) or not 1 <= number <= 32: raise ValueError()
        return number
    except (TypeError,ValueError): raise argparse.ArgumentTypeError('Use auto or an integer from 1 to 32')


def heap_mib(value):
    if not re.fullmatch(r'[1-9][0-9]*[gm]',value): raise ValueError('Use an explicit positive heap such as 8g or 512m')
    return int(value[:-1])*(1024 if value[-1]=='g' else 1)


def _text(path):
    try:
        if path.stat().st_size > 1024**2: return None
        return path.read_text().strip()
    except (OSError,UnicodeError): return None


def _number(path):
    value = _text(path)
    return int(value) if value and re.fullmatch(r'-?[0-9]+',value) else None


def linux_constraints(proc, filesystem=Path('/')):
    """Resolve mounted v1/v2 controllers and include every visible ancestor."""
    proc=Path(proc);filesystem=Path(filesystem);groups=[];mounts=[]
    for line in (_text(proc/'self/cgroup') or '').splitlines():
        fields=line.split(':',2)
        if len(fields)==3: groups.append((set(fields[1].split(',')) if fields[1] else set(),PurePosixPath(fields[2])))
    for line in (_text(proc/'self/mountinfo') or '').splitlines():
        before,separator,after=line.partition(' - ');a=before.split();b=after.split()
        if separator and len(a)>4 and len(b)>2 and b[0] in ['cgroup','cgroup2']:
            decode=lambda value:re.sub(r'\\([0-7]{3})',lambda m:chr(int(m[1],8)),value)
            mounts.append((b[0],PurePosixPath(decode(a[3])),PurePosixPath(decode(a[4])),set(b[2].split(','))))
    quotas=[];memory=[];available=[];locations=set()
    for controllers,group in groups:
        if '..' in group.parts: continue
        for kind,mount_root,mount_name,mount_controllers in mounts:
            if kind=='cgroup2' and controllers or kind=='cgroup' and not controllers & mount_controllers: continue
            try: relative=group.relative_to(mount_root)
            except ValueError:
                # A cgroup namespace may report / or /child while mountinfo
                # retains its host hierarchy root. Inspect the namespace path
                # and visible ancestors instead of discarding their limits.
                relative=group.relative_to(PurePosixPath('/'))
            base=filesystem.joinpath(*mount_name.parts[1:]).resolve();current=base.joinpath(*relative.parts).resolve()
            if not current.is_relative_to(base): continue
            while True:
                key=(kind,str(current))
                if key not in locations:
                    locations.add(key)
                    if kind=='cgroup2':
                        cpu=(_text(current/'cpu.max') or '').split()
                        if len(cpu)==2 and cpu[0].isdigit() and cpu[1].isdigit() and int(cpu[0])>0 and int(cpu[1])>0:quotas.append(int(cpu[0])/int(cpu[1]))
                        limit=_number(current/'memory.max');used=_number(current/'memory.current')
                    else:
                        quota=_number(current/'cpu.cfs_quota_us');period=_number(current/'cpu.cfs_period_us')
                        if quota is not None and quota>0 and period and period>0:quotas.append(quota/period)
                        limit=_number(current/'memory.limit_in_bytes');used=_number(current/'memory.usage_in_bytes')
                    if limit is not None and 0<limit<2**60:
                        memory.append(limit)
                        if used is not None:available.append(max(0,limit-used))
                if current==base:break
                current=current.parent
    return {'cpuQuota':min(quotas) if quotas else None,'memoryLimitBytes':min(memory) if memory else None,
            'availableMemoryBytes':min(available) if available else None,'controllerPaths':sorted(path for _,path in locations)}


def _windows():
    from ctypes import wintypes as w
    kernel=ctypes.WinDLL('kernel32',use_last_error=True)
    class Memory(ctypes.Structure):
        _fields_=[('length',w.DWORD),('load',w.DWORD)]+[(name,ctypes.c_ulonglong) for name in ['total','available','pagefile','availablePagefile','virtual','availableVirtual','extended']]
    memory=Memory();memory.length=ctypes.sizeof(memory)
    if not kernel.GlobalMemoryStatusEx(ctypes.byref(memory)):raise ctypes.WinError(ctypes.get_last_error())
    kernel.GetCurrentProcess.restype=w.HANDLE
    kernel.GetProcessAffinityMask.argtypes=[w.HANDLE,ctypes.POINTER(ctypes.c_size_t),ctypes.POINTER(ctypes.c_size_t)]
    process_mask=ctypes.c_size_t();system_mask=ctypes.c_size_t()
    affinity=None
    if kernel.GetProcessAffinityMask(kernel.GetCurrentProcess(),ctypes.byref(process_mask),ctypes.byref(system_mask)) and process_mask.value:affinity=process_mask.value.bit_count()
    # Query current job constraints without creating a job or modifying limits.
    class Basic(ctypes.Structure):
        _fields_=[('processTime',ctypes.c_longlong),('jobTime',ctypes.c_longlong),('flags',w.DWORD),('minimum',ctypes.c_size_t),('maximum',ctypes.c_size_t),('active',w.DWORD),('affinity',ctypes.c_size_t),('priority',w.DWORD),('scheduling',w.DWORD)]
    class Io(ctypes.Structure):_fields_=[(str(i),ctypes.c_ulonglong) for i in range(6)]
    class Extended(ctypes.Structure):_fields_=[('basic',Basic),('io',Io),('processLimit',ctypes.c_size_t),('jobLimit',ctypes.c_size_t),('peakProcess',ctypes.c_size_t),('peakJob',ctypes.c_size_t)]
    kernel.QueryInformationJobObject.argtypes=[w.HANDLE,ctypes.c_int,ctypes.c_void_p,w.DWORD,ctypes.c_void_p]
    extended=Extended();limits=[]
    if kernel.QueryInformationJobObject(None,9,ctypes.byref(extended),ctypes.sizeof(extended),None):
        if extended.basic.flags&0x200 and extended.jobLimit:limits.append(extended.jobLimit)
        if extended.basic.flags&0x100 and extended.processLimit:limits.append(extended.processLimit)
    class CpuRate(ctypes.Structure):_fields_=[('flags',w.DWORD),('rate',w.DWORD)]
    rate=CpuRate();quota=None
    if kernel.QueryInformationJobObject(None,15,ctypes.byref(rate),ctypes.sizeof(rate),None) and rate.flags&1 and rate.flags&4 and not rate.flags&2:
        quota=(os.cpu_count() or 1)*rate.rate/10000
    return {'physicalMemoryBytes':memory.total,'availableMemoryBytes':memory.available,'affinityCpuCount':affinity,
            'cpuQuota':quota,'memoryLimitBytes':min(limits) if limits else None,'detector':'windows-native-memory-affinity-job'}


def detect_hardware():
    logical=os.cpu_count() or 1
    if os.name=='nt':detected=_windows()
    elif platform.system()=='Linux':
        values={}
        for line in Path('/proc/meminfo').read_text().splitlines():
            key,_,rest=line.partition(':');parts=rest.split()
            if parts and parts[0].isdigit():values[key]=int(parts[0])*1024
        try:affinity=len(os.sched_getaffinity(0))
        except (AttributeError,OSError):affinity=None
        constraints=linux_constraints(Path('/proc'))
        detected={**constraints,'physicalMemoryBytes':values['MemTotal'],
                  'availableMemoryBytes':values.get('MemAvailable',values.get('MemFree',0)),
                  'cgroupAvailableMemoryBytes':constraints['availableMemoryBytes'],
                  'affinityCpuCount':affinity,'detector':'linux-proc-affinity-cgroups'}
    else:raise ValueError('Hardware detection currently supports Windows and Linux')
    effective=min(float(logical),float(detected.get('affinityCpuCount') or logical),float(detected.get('cpuQuota') or logical))
    memory=min(detected['physicalMemoryBytes'],detected.get('memoryLimitBytes') or detected['physicalMemoryBytes'])
    available=min(detected['availableMemoryBytes'],memory)
    if os.name!='nt' and constraints['availableMemoryBytes'] is not None:available=min(available,constraints['availableMemoryBytes'])
    return {'platform':platform.system().lower(),'architecture':platform.machine().lower(),'logicalCpuCount':logical,
            **detected,'effectiveCpuCount':effective,'effectiveMemoryBytes':memory,'effectiveAvailableMemoryBytes':available}


def select_workers(hardware,heap,job_memory_mib,requested=None,preset='core'):
    if preset not in ['core','landcover']:raise ValueError('Unknown worker preset')
    requested={key:worker_argument((requested or {}).get(key,'auto')) for key in FIELDS}
    cpu=float(hardware['effectiveCpuCount']);heap_mb=heap_mib(heap)
    if not math.isfinite(cpu) or cpu<=0 or type(job_memory_mib) is not int or job_memory_mib<=0:raise ValueError('Invalid CPU/job budget')
    cpu_threads=max(1,math.ceil(cpu));source=max(1,math.ceil(cpu*.8)) if cpu>2 else cpu_threads
    source=min(32,source,max(1,heap_mb//256))
    geometry=min(8,cpu_threads,max(1,math.ceil(cpu/2)),max(1,heap_mb//512))
    # One-worker legacy native paths may retain two separate 2-GiB processes.
    # Reserve host headroom against physical availability, not the already
    # clamped job limit. Subtracting again from that limit makes the same
    # admitted 8-GiB job select differently inside/outside its supervisor.
    host_available=hardware.get('availableMemoryBytes',hardware['effectiveAvailableMemoryBytes'])
    effective_memory=min(job_memory_mib,int(hardware['effectiveMemoryBytes'])//1024**2,
                         int(hardware['effectiveAvailableMemoryBytes'])//1024**2,
                         max(0,int(host_available)//1024**2-2048))
    allowed=[n for n in range(1,9) if heap_mb+max(4096,n*2048)+2048<=effective_memory]
    if not allowed:raise ValueError('Heap/native/overhead budget does not fit available memory; select a smaller heap/job or wait for resources')
    native_target=min(6,max(1,cpu_threads//3)) if preset=='landcover' else min(2,max(1,cpu_threads//4))
    automatic={'threads':source,'join_threads':geometry,'finish_render_threads':geometry,'water_union_threads':geometry,
               'geometry_native_workers':min(native_target,max(allowed)),'qa_threads':min(8,cpu_threads)}
    selected={key:automatic[key] if requested[key]=='auto' else requested[key] for key in FIELDS}
    if not 1<=selected['geometry_native_workers']<=8 or selected['geometry_native_workers'] not in allowed:
        raise ValueError('Explicit native workers exceed the admitted process/memory budget')
    return {**selected,'io_threads':min(16,cpu_threads),'hash_threads':min(4,cpu_threads)}


def freeze_plan(path,heap,job_memory_mib,requested,preset='core'):
    """Choose once: cache/resume reuses recorded choices, not volatile free RAM."""
    path=Path(path);request={'heap':heap,'jobMemoryMiB':job_memory_mib,'preset':preset,
                           'workers':{key:worker_argument(requested.get(key,'auto')) for key in FIELDS}}
    if path.exists():
        if path.stat().st_size>1024**2:raise ValueError('Hardware plan exceeds size budget')
        plan=json.loads(path.read_text(encoding='utf-8'))
        if plan.get('kind')!=VERSION or plan.get('request')!=request:raise ValueError('Frozen hardware request differs; use fresh work/output')
        expected=select_workers(plan['hardware'],heap,job_memory_mib,request['workers'],preset)
        if plan.get('selected')!=expected:raise ValueError('Frozen hardware selections differ')
        return plan
    hardware=detect_hardware();selected=select_workers(hardware,heap,job_memory_mib,request['workers'],preset)
    plan={'kind':VERSION,'detectedUtc':datetime.now(timezone.utc).isoformat(),'request':request,'hardware':hardware,'selected':selected}
    path.parent.mkdir(parents=True,exist_ok=True)
    with path.open('x',encoding='utf-8') as stream:stream.write(json.dumps(plan,indent=2,sort_keys=True)+'\n')
    return plan


def resolve_arguments(args,path,job_memory_mib,preset='core'):
    requested={key:getattr(args,key,'auto') for key in FIELDS}
    plan=freeze_plan(path,args.heap,job_memory_mib,requested,preset)
    for key in FIELDS:
        if hasattr(args,key):setattr(args,key,plan['selected'][key])
    return plan
