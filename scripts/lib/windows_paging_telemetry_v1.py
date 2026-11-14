"""Read-only native Windows paging, disk, CPU and process measurements."""
import ctypes as c
import time
from lib.windows_cache_policy_v1 import collect_host_sample
from lib.windows_mapped_residency_v1 import ProcessMemoryCountersEx2

class Value(c.Structure):
    _fields_=[('status',c.c_uint32),('value',c.c_double)]
class IO(c.Structure):
    _fields_=[(n,c.c_uint64) for n in ('readOperations','writeOperations','otherOperations','readBytes','writeBytes','otherBytes')]
class FileTime(c.Structure):
    _fields_=[('low',c.c_uint32),('high',c.c_uint32)]
    def number(self):return self.low+(self.high<<32)

PATHS={
'cpuPercent':r'\Processor(_Total)\% Processor Time',
'availableBytes':r'\Memory\Available Bytes',
'committedBytes':r'\Memory\Committed Bytes',
'commitLimitBytes':r'\Memory\Commit Limit',
'cacheBytes':r'\Memory\Cache Bytes',
'modifiedListBytes':r'\Memory\Modified Page List Bytes',
'standbyCoreBytes':r'\Memory\Standby Cache Core Bytes',
'standbyNormalBytes':r'\Memory\Standby Cache Normal Priority Bytes',
'standbyReserveBytes':r'\Memory\Standby Cache Reserve Bytes',
'freeZeroBytes':r'\Memory\Free & Zero Page List Bytes',
'pagesInputPerSecond':r'\Memory\Pages Input/sec',
'pagesOutputPerSecond':r'\Memory\Pages Output/sec',
'pageReadOperationsPerSecond':r'\Memory\Page Reads/sec',
'pageWriteOperationsPerSecond':r'\Memory\Page Writes/sec',
'pageFaultsPerSecond':r'\Memory\Page Faults/sec',
'pagefileUsagePercent':r'\Paging File(_Total)\% Usage',
'pagefilePeakUsagePercent':r'\Paging File(_Total)\% Usage Peak',
}
for drive in ('C:','D:'):
    for key,counter in [('readBytesPerSecond','Disk Read Bytes/sec'),('writeBytesPerSecond','Disk Write Bytes/sec'),('readLatencySeconds','Avg. Disk sec/Read'),('writeLatencySeconds','Avg. Disk sec/Write'),('queueLength','Current Disk Queue Length')]:
        PATHS[drive[0]+key]=r'\LogicalDisk('+drive+')\\'+counter
# Replace just the inserted path separator, retaining documented English names.
PATHS={k:v.replace('\\\\','\\') for k,v in PATHS.items()}

class Telemetry:
    def __init__(self):
        self.pdh=c.WinDLL('pdh',use_last_error=True);self.query=c.c_void_p();self.handles={};self.errors={}
        p=self.pdh
        p.PdhOpenQueryW.argtypes=[c.c_wchar_p,c.c_size_t,c.POINTER(c.c_void_p)];p.PdhOpenQueryW.restype=c.c_uint32
        p.PdhAddEnglishCounterW.argtypes=[c.c_void_p,c.c_wchar_p,c.c_size_t,c.POINTER(c.c_void_p)];p.PdhAddEnglishCounterW.restype=c.c_uint32
        p.PdhCollectQueryData.argtypes=[c.c_void_p];p.PdhCollectQueryData.restype=c.c_uint32
        p.PdhGetFormattedCounterValue.argtypes=[c.c_void_p,c.c_uint32,c.POINTER(c.c_uint32),c.POINTER(Value)];p.PdhGetFormattedCounterValue.restype=c.c_uint32
        p.PdhCloseQuery.argtypes=[c.c_void_p];p.PdhCloseQuery.restype=c.c_uint32
        code=p.PdhOpenQueryW(None,0,c.byref(self.query))
        if code:raise RuntimeError('PdhOpenQuery '+hex(code))
        for name,path in PATHS.items():
            h=c.c_void_p();code=p.PdhAddEnglishCounterW(self.query,path,0,c.byref(h))
            if code:self.errors[name]={'path':path,'addStatus':hex(code)}
            else:self.handles[name]=h
        self.ps=c.WinDLL('psapi',use_last_error=True);self.k=c.WinDLL('kernel32',use_last_error=True)
        self.ps.GetProcessMemoryInfo.argtypes=[c.c_void_p,c.POINTER(ProcessMemoryCountersEx2),c.c_uint32];self.ps.GetProcessMemoryInfo.restype=c.c_int
        self.k.GetProcessIoCounters.argtypes=[c.c_void_p,c.POINTER(IO)];self.k.GetProcessIoCounters.restype=c.c_int
        self.k.GetProcessTimes.argtypes=[c.c_void_p,*([c.POINTER(FileTime)]*4)];self.k.GetProcessTimes.restype=c.c_int
        self.pdh.PdhCollectQueryData(self.query)
    def sample(self,child=None):
        started=time.monotonic();host=collect_host_sample();values={};errors=dict(self.errors)
        code=self.pdh.PdhCollectQueryData(self.query)
        if code:errors['collect']=hex(code)
        for name,h in self.handles.items():
            v=Value();code=self.pdh.PdhGetFormattedCounterValue(h,0x200,None,c.byref(v))
            if code or v.status not in (0,1):errors[name]={'formatStatus':hex(code),'dataStatus':hex(v.status)}
            else:values[name]=v.value
        process=None
        if child is not None and child.poll() is None:
            h=c.c_void_p(int(child._handle));m=ProcessMemoryCountersEx2();m.cb=c.sizeof(m)
            if not self.ps.GetProcessMemoryInfo(h,c.byref(m),c.sizeof(m)):raise c.WinError(c.get_last_error())
            io=IO()
            if not self.k.GetProcessIoCounters(h,c.byref(io)):raise c.WinError(c.get_last_error())
            birth=FileTime();end=FileTime();kernel=FileTime();user=FileTime()
            if not self.k.GetProcessTimes(h,c.byref(birth),c.byref(end),c.byref(kernel),c.byref(user)):raise c.WinError(c.get_last_error())
            process={'pid':child.pid,'creationFileTime':birth.number(),'workingSetBytes':m.workingSet,'privateWorkingSetBytes':m.privateWorkingSet,'privateCommitBytes':m.privateUsage,'sharedCommitBytes':m.sharedCommitUsage,'pageFaultCount':m.pageFaultCount,'cpuSeconds':(kernel.number()+user.number())/1e7,'io':{n:getattr(io,n) for n,_ in IO._fields_}}
        return {'host':host,'counters':values,'counterErrors':errors,'process':process,'collectionSeconds':time.monotonic()-started}
    def close(self):
        if self.query:self.pdh.PdhCloseQuery(self.query);self.query=None

def pressure_decision(host,now,commit_since=None,physical_since=None):
    # Low availability alone at the previous 512MiB threshold is not a stop.
    commit_low=host['systemCommitLimitHeadroomBytes']<1024**3
    physical_low=host['availablePhysicalBytes']<64*1024**2
    commit_since=(now if commit_since is None else commit_since) if commit_low else None
    physical_since=(now if physical_since is None else physical_since) if physical_low else None
    reason='sustained-system-commit-exhaustion' if commit_since is not None and now-commit_since>=60 else 'sustained-emergency-physical-headroom' if physical_since is not None and now-physical_since>=120 else None
    return reason,commit_since,physical_since