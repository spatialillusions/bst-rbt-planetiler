"""Owned Windows process/file residency observations, not cache admission.

Registrations must come from a pinned owned worker, never arbitrary CLI/JSON.
Public working-set flags do not prove clean pages or mapping file offsets.
Consequently this module deliberately does NOT produce the policy's trusted
`owned-readonly-residency-v1` attestation. Existing build guards are unchanged.
"""
from array import array
import ctypes
from dataclasses import dataclass
from functools import lru_cache
import os
from pathlib import Path
import sys
import time

UINT64_MAX = 2**64 - 1
MEM_COMMIT = 0x1000
MEM_MAPPED = 0x40000
PAGE_READONLY = 2
PUBLIC_ELIGIBILITY_MASK = 1 | (0x7ff << 4) | (1 << 15) | (1 << 22) | (1 << 23) | (1 << 31)
PUBLIC_ELIGIBILITY_VALUE = 1 | (PAGE_READONLY << 4) | (1 << 15)


class FileTime(ctypes.Structure):
    _fields_ = [('low', ctypes.c_uint32), ('high', ctypes.c_uint32)]


class FileInformation(ctypes.Structure):
    _fields_ = [('attributes', ctypes.c_uint32), ('creation', FileTime),
                ('access', FileTime), ('write', FileTime), ('volume', ctypes.c_uint32),
                ('sizeHigh', ctypes.c_uint32), ('sizeLow', ctypes.c_uint32),
                ('links', ctypes.c_uint32), ('indexHigh', ctypes.c_uint32), ('indexLow', ctypes.c_uint32)]


class MemoryBasicInformation(ctypes.Structure):
    _fields_ = [('base', ctypes.c_void_p), ('allocationBase', ctypes.c_void_p),
                ('allocationProtect', ctypes.c_uint32), ('partitionId', ctypes.c_uint16),
                ('regionSize', ctypes.c_size_t), ('state', ctypes.c_uint32),
                ('protect', ctypes.c_uint32), ('kind', ctypes.c_uint32)]


class ProcessMemoryCountersEx2(ctypes.Structure):
    _fields_ = [('cb', ctypes.c_uint32), ('pageFaultCount', ctypes.c_uint32)] + [
        (name, ctypes.c_size_t) for name in (
            'peakWorkingSet', 'workingSet', 'peakPagedPool', 'pagedPool',
            'peakNonpagedPool', 'nonpagedPool', 'pagefileUsage',
            'peakPagefileUsage', 'privateUsage', 'privateWorkingSet')] + [
        ('sharedCommitUsage', ctypes.c_uint64)]


def _uint(value, name, minimum=0):
    if type(value) is not int or not minimum <= value <= UINT64_MAX:
        raise ValueError(name + ' must be an unsigned bounded integer')
    return value


def eligible_public_flags(flags):
    _uint(flags, 'working-set flags')
    # Ignore all reserved bits. Invalid pages never supply valid protection or
    # residency evidence. Locked/large/bad/private/COW pages are not counted.
    return flags & PUBLIC_ELIGIBILITY_MASK == PUBLIC_ELIGIBILITY_VALUE


@dataclass(frozen=True)
class RegisteredView:
    file_key: str
    base: int
    offset: int
    length: int


def _uncovered(start, end, covered):
    cursor = start
    for lo, hi in covered:
        if hi <= cursor:
            continue
        if lo >= end:
            break
        if cursor < lo:
            yield cursor, min(lo, end)
        cursor = max(cursor, hi)
    if cursor < end:
        yield cursor, end


def plan_unique_ranges(views, file_metadata, *, page_size=4096, allocation_granularity=65536):
    """Assign each registered file page to at most one view before sampling.

    If that selected alias is nonresident while another is resident, this
    intentionally undercounts. File offsets are trusted registrations, not an
    OS observation; callers must retain the registration provenance.
    """
    for value in (page_size, allocation_granularity):
        _uint(value, 'page/alignment', 1)
        if value & (value-1):
            raise ValueError('Page/alignment must be powers of two')
    if allocation_granularity < page_size or allocation_granularity % page_size:
        raise ValueError('Invalid allocation granularity')
    checked = []
    identities = {}
    for view in views:
        if not isinstance(view, RegisteredView) or type(view.file_key) is not str or view.file_key not in file_metadata:
            raise ValueError('Unknown file registration')
        for name in ('base', 'offset', 'length'):
            _uint(getattr(view, name), name, 0 if name=='offset' else 1)
        metadata = file_metadata[view.file_key]
        size = _uint(metadata['bytes'], 'file bytes')
        identity = metadata['identity']
        if type(identity) is not str or not identity:
            raise ValueError('Invalid file identity')
        if identity in identities and identities[identity] != size:
            raise ValueError('Aliased file sizes disagree')
        identities[identity] = size
        if view.base % allocation_granularity or view.offset % allocation_granularity:
            raise ValueError('View base/offset must be allocation-aligned')
        if view.base + view.length > UINT64_MAX or view.offset + view.length > size:
            raise ValueError('View range is outside file/address space')
        checked.append(view)
    previous = None
    for view in sorted(checked, key=lambda v:(v.base,v.length,v.offset,v.file_key)):
        if previous is not None and view.base < previous.base + previous.length and view != previous:
            raise ValueError('Contradictory overlapping virtual views')
        previous = view
    covered = {}
    ranges = []
    for view in checked:
        identity = file_metadata[view.file_key]['identity']
        start = view.offset
        end = start + view.length//page_size*page_size
        intervals = covered.setdefault(identity, [])
        for lo, hi in _uncovered(start, end, intervals):
            ranges.append({'view':view, 'address':view.base+lo-view.offset,
                           'fileOffset':lo, 'bytes':hi-lo})
        merged = []
        for lo, hi in sorted([*intervals, (start,end)]):
            if lo == hi:
                continue
            if merged and lo <= merged[-1][1]:
                merged[-1] = (merged[-1][0], max(hi,merged[-1][1]))
            else:
                merged.append((lo,hi))
        covered[identity] = merged
    return ranges


@lru_cache(maxsize=1)
def _apis():
    if os.name != 'nt' or ctypes.sizeof(ctypes.c_void_p) != 8:
        raise RuntimeError('Residency observations require 64-bit Windows')
    if sys.getwindowsversion().build < 26100:
        raise RuntimeError('This EX2 observer is qualified only for Windows build 26100 or newer')
    k = ctypes.WinDLL('kernel32', use_last_error=True)
    p = ctypes.WinDLL('psapi', use_last_error=True)
    handle = ctypes.c_void_p
    dword = ctypes.c_uint32
    boolean = ctypes.c_int
    specs = [
        (k,'OpenProcess',[dword,boolean,dword],handle),
        (k,'GetProcessId',[handle],dword),
        (k,'GetProcessTimes',[handle,*([ctypes.POINTER(FileTime)]*4)],boolean),
        (k,'IsProcessInJob',[handle,handle,ctypes.POINTER(boolean)],boolean),
        (k,'WaitForSingleObject',[handle,dword],dword),
        (k,'CloseHandle',[handle],boolean),
        (k,'CreateFileW',[ctypes.c_wchar_p,dword,dword,handle,dword,dword,handle],handle),
        (k,'GetFileInformationByHandle',[handle,ctypes.POINTER(FileInformation)],boolean),
        (k,'GetFinalPathNameByHandleW',[handle,ctypes.c_wchar_p,dword,dword],dword),
        (k,'VirtualQueryEx',[handle,handle,ctypes.POINTER(MemoryBasicInformation),ctypes.c_size_t],ctypes.c_size_t),
        (p,'GetMappedFileNameW',[handle,handle,ctypes.c_wchar_p,dword],dword),
        (p,'QueryWorkingSetEx',[handle,handle,dword],boolean),
        (p,'GetProcessMemoryInfo',[handle,ctypes.POINTER(ProcessMemoryCountersEx2),dword],boolean),
    ]
    for library,name,args,result in specs:
        method = getattr(library,name)
        method.argtypes,method.restype = args,result
    return k,p


def _filetime(value):
    return value.high << 32 | value.low


def creation_time(handle):
    k,_ = _apis()
    values = [FileTime() for _ in range(4)]
    if not k.GetProcessTimes(handle,*(ctypes.byref(value) for value in values)):
        raise ctypes.WinError(ctypes.get_last_error())
    return _filetime(values[0])


class OwnedProcess:
    """Read-only observer handle bound to launch creation time and private job."""
    def __init__(self, pid, expected_creation_time, job_handle):
        _uint(pid,'pid',1)
        _uint(expected_creation_time,'process birth',1)
        if pid > 0xffffffff or not job_handle:
            raise ValueError('Use a valid PID and an explicit owned job handle')
        self.pid,self.birth,self.job = pid,expected_creation_time,job_handle
        self.k,self.p = _apis()
        self.handle = self.k.OpenProcess(0x100000|0x400|0x10,False,pid)
        if not self.handle:
            raise ctypes.WinError(ctypes.get_last_error())
        try:
            self.validate()
        except BaseException:
            self.close()
            raise

    def validate(self):
        if not self.handle or self.k.WaitForSingleObject(self.handle,0) != 0x102:
            raise RuntimeError('Owned process exited or its wait state is unknown')
        inside = ctypes.c_int()
        if not self.k.IsProcessInJob(self.handle,self.job,ctypes.byref(inside)):
            raise ctypes.WinError(ctypes.get_last_error())
        if not inside.value or self.k.GetProcessId(self.handle)!=self.pid or creation_time(self.handle)!=self.birth:
            raise RuntimeError('Process job/PID/creation identity differs')

    def memory(self):
        self.validate()
        state = ProcessMemoryCountersEx2()
        state.cb = ctypes.sizeof(state)
        if not self.p.GetProcessMemoryInfo(self.handle,ctypes.byref(state),ctypes.sizeof(state)):
            raise ctypes.WinError(ctypes.get_last_error())
        if state.cb != ctypes.sizeof(state) or state.privateWorkingSet > state.workingSet:
            raise RuntimeError('Invalid process memory counters')
        self.validate()
        return {'pid':self.pid,'creationFileTime':self.birth,
                'workingSetBytes':int(state.workingSet),'privateWorkingSetBytes':int(state.privateWorkingSet),
                'privateCommitBytes':int(state.privateUsage),'sharedCommitBytes':int(state.sharedCommitUsage),
                'pageFaultCount':int(state.pageFaultCount),'api':'GetProcessMemoryInfo/EX2',
                'structureBytes':ctypes.sizeof(state)}

    def close(self):
        if self.handle:
            self.k.CloseHandle(self.handle)
            self.handle = None

    def __enter__(self):return self
    def __exit__(self,*unused):self.close()


class ReadonlyFileLease:
    """Deny new write/delete handles; do not claim absence of old writable views."""
    def __init__(self,path):
        self.path = Path(path).resolve()
        self.k,_ = _apis()
        # No buffered guard handle: preserve the disk-comparison follow-up mode.
        self.handle = self.k.CreateFileW(str(self.path),0x80000000,1,None,3,0x20000080,None)
        if self.handle in (None,ctypes.c_void_p(-1).value):
            self.handle = None
            raise ctypes.WinError(ctypes.get_last_error())
        try:
            self.metadata = self._metadata()
            buffer = ctypes.create_unicode_buffer(32768)
            size = self.k.GetFinalPathNameByHandleW(self.handle,buffer,len(buffer),2)
            if not 0 < size < len(buffer):
                raise RuntimeError('Unable to resolve complete NT file name')
            self.nt_path = buffer.value
        except BaseException:
            self.close()
            raise

    def _metadata(self):
        value = FileInformation()
        if not self.handle or not self.k.GetFileInformationByHandle(self.handle,ctypes.byref(value)):
            raise ctypes.WinError(ctypes.get_last_error())
        # This version supports ordinary local NTFS files. A future ReFS port
        # needs FILE_ID_INFO's 128-bit IDs, rather than assuming these IDs suffice.
        return {'identity':f'{value.volume:08x}:{value.indexHigh:08x}{value.indexLow:08x}',
                'bytes':value.sizeHigh<<32|value.sizeLow,'writeFileTime':_filetime(value.write),
                'creationFileTime':_filetime(value.creation),'attributes':int(value.attributes)}

    def validate(self):
        if self._metadata()!=self.metadata:
            raise RuntimeError('Locked file identity/size/timestamp changed')

    def close(self):
        if self.handle:
            self.k.CloseHandle(self.handle)
            self.handle = None

    def __enter__(self):return self
    def __exit__(self,*unused):self.close()


def _validate_view(process,lease,view):
    buffer = ctypes.create_unicode_buffer(32768)
    count = process.p.GetMappedFileNameW(process.handle,view.base,buffer,len(buffer))
    if not 0 < count < len(buffer) or buffer.value != lease.nt_path:
        raise RuntimeError('Mapped file name differs from locked admitted file')
    cursor,end = view.base,view.base+view.length
    while cursor < end:
        info = MemoryBasicInformation()
        count = process.k.VirtualQueryEx(process.handle,cursor,ctypes.byref(info),ctypes.sizeof(info))
        if count != ctypes.sizeof(info):
            raise RuntimeError('VirtualQueryEx failed or returned an unsupported layout')
        base = info.base or 0
        if (info.allocationBase != view.base or base > cursor or base+info.regionSize <= cursor or
                info.kind != MEM_MAPPED or info.state != MEM_COMMIT or
                info.protect != PAGE_READONLY or info.allocationProtect != PAGE_READONLY):
            raise RuntimeError('View is private, writable, guarded, COW or does not match its allocation')
        cursor = min(end,base+info.regionSize)


def sample_registered_views(process,leases,views,*,page_size=4096,batch_pages=8192,
                            maximum_query_pages=2_097_152,clock=time.monotonic_ns):
    """Observe a bounded, duplicate-free subset without reading target data.

    Registration offset completeness and file cleanliness are NOT certified.
    The source/status names deliberately fail the cache policy's attestation
    checks. Unsupported/failed API calls or process/file races raise, not pass.
    """
    if page_size != 4096 or type(batch_pages) is not int or not 1<=batch_pages<=65536:
        raise ValueError('This observer is qualified for 4-KiB pages and bounded batches')
    _uint(maximum_query_pages,'query page budget',1)
    if maximum_query_pages > 16_777_216:
        raise ValueError('Query page budget exceeds 64-GiB coverage')
    started = clock()
    process.validate()
    for lease in leases.values():lease.validate()
    plan = plan_unique_ranges(views,{key:value.metadata for key,value in leases.items()},page_size=page_size)
    # Validate even duplicate/unqueried views, so malformed registrations do not
    # become invisible merely because their file offsets were seen earlier.
    for view in set(views):_validate_view(process,leases[view.file_key],view)
    before = process.memory()
    queried = eligible = batches = 0
    for span in plan:
        count = span['bytes']//page_size
        position = 0
        while position < count and queried < maximum_query_pages:
            process.validate()
            amount = min(batch_pages,count-position,maximum_query_pages-queried)
            addresses = span['address']+position*page_size
            values = array('Q',[0])*(amount*2)
            values[0::2] = array('Q',range(addresses,addresses+amount*page_size,page_size))
            storage = (ctypes.c_uint64*len(values)).from_buffer(values)
            if not process.p.QueryWorkingSetEx(process.handle,ctypes.addressof(storage),len(values)*8):
                raise ctypes.WinError(ctypes.get_last_error())
            eligible += sum((flags & PUBLIC_ELIGIBILITY_MASK)==PUBLIC_ELIGIBILITY_VALUE for flags in values[1::2])
            queried += amount
            batches += 1
            position += amount
        if queried >= maximum_query_pages:break
    for view in set(views):_validate_view(process,leases[view.file_key],view)
    after = process.memory()
    for lease in leases.values():lease.validate()
    process.validate()
    completed = clock()
    if type(started) is not int or type(completed) is not int or not 0<=started<=completed:
        raise RuntimeError('Invalid sampler clock')
    return {'source':'owned-readonly-residency-observation-v1','status':'observation-only',
            'sampleStartedMonotonicNs':started,'sampleCompletedMonotonicNs':completed,
            'pid':process.pid,'creationFileTime':process.birth,
            'registeredViews':len(views),'selectedUniqueFileBytes':sum(row['bytes'] for row in plan),
            'queriedPages':queried,'eligibleReadonlySharedResidentPages':eligible,
            'observedReadonlySharedResidentBytesLowerBound':eligible*page_size,
            'batchCount':batches,'batchPages':batch_pages,'pageSizeBytes':page_size,
            'coverageBudgetReached':queried>=maximum_query_pages,
            'processBefore':before,'processAfter':after,
            'policyEligible':False,
            'limitations':['No public dirty/clean page bit is interpreted.',
                           'File offsets come from the trusted worker registration, not Windows APIs.',
                           'Only selected aliases are queried; another alias may have additional resident pages.',
                           'Readonly sharing does not prove absence of pre-existing writable mapped sections.',
                           'Observations span time and are not an atomic resident-memory reservation.',
                           'No target mapped data is read, locked, prefetched or faulted by this sampler.']}
