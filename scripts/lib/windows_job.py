"""Private Windows job for a supervised worker and its future descendants.

Limits aggregate committed memory, not resident RAM. The kernel peak is retained
separately from host physical-memory sampling. No global OS settings are changed.
"""
import ctypes
import os


def physical_memory():
    if os.name != 'nt':raise RuntimeError('This resource tier requires Windows')
    class Memory(ctypes.Structure):
        _fields_=[('length',ctypes.c_ulong),('load',ctypes.c_ulong)]+[(name,ctypes.c_ulonglong) for name in ['totalPhysical','availablePhysical','totalPageFile','availablePageFile','totalVirtual','availableVirtual','availableExtendedVirtual']]
    kernel=ctypes.WinDLL('kernel32',use_last_error=True)
    kernel.GlobalMemoryStatusEx.argtypes=[ctypes.POINTER(Memory)];kernel.GlobalMemoryStatusEx.restype=ctypes.c_int
    state=Memory();state.length=ctypes.sizeof(state)
    if not kernel.GlobalMemoryStatusEx(ctypes.byref(state)):raise ctypes.WinError(ctypes.get_last_error())
    return {'physicalBytes':state.totalPhysical,'availablePhysicalBytes':state.availablePhysical,'loadPercent':state.load}


class MemoryJob:
    def __init__(self,maximum_bytes):
        if os.name!='nt' or not 64*1024**2<=maximum_bytes<=16*1024**3:raise ValueError('Windows aggregate job budget must be 64 MiB to 16 GiB')
        from ctypes import wintypes as w
        class Basic(ctypes.Structure):
            _fields_=[('processTime',ctypes.c_longlong),('jobTime',ctypes.c_longlong),('flags',w.DWORD),('minimumWorkingSet',ctypes.c_size_t),('maximumWorkingSet',ctypes.c_size_t),('activeProcesses',w.DWORD),('affinity',ctypes.c_size_t),('priority',w.DWORD),('scheduling',w.DWORD)]
        class Io(ctypes.Structure):
            _fields_=[(name,ctypes.c_ulonglong) for name in ['readOperations','writeOperations','otherOperations','readBytes','writeBytes','otherBytes']]
        class Extended(ctypes.Structure):
            _fields_=[('basic',Basic),('io',Io),('processLimit',ctypes.c_size_t),('jobLimit',ctypes.c_size_t),('peakProcessMemory',ctypes.c_size_t),('peakJobMemory',ctypes.c_size_t)]
        self.Extended=Extended;self.kernel=ctypes.WinDLL('kernel32',use_last_error=True);k=self.kernel
        k.CreateJobObjectW.argtypes=[ctypes.c_void_p,w.LPCWSTR];k.CreateJobObjectW.restype=w.HANDLE
        k.GetCurrentProcess.argtypes=[];k.GetCurrentProcess.restype=w.HANDLE
        k.SetInformationJobObject.argtypes=[w.HANDLE,ctypes.c_int,ctypes.c_void_p,w.DWORD];k.SetInformationJobObject.restype=w.BOOL
        k.QueryInformationJobObject.argtypes=[w.HANDLE,ctypes.c_int,ctypes.c_void_p,w.DWORD,ctypes.c_void_p];k.QueryInformationJobObject.restype=w.BOOL
        k.AssignProcessToJobObject.argtypes=[w.HANDLE,w.HANDLE];k.AssignProcessToJobObject.restype=w.BOOL
        self.handle=k.CreateJobObjectW(None,None)
        if not self.handle:raise ctypes.WinError(ctypes.get_last_error())
        limits=Extended();limits.basic.flags=0x200|0x2000;limits.jobLimit=maximum_bytes
        if not k.SetInformationJobObject(self.handle,9,ctypes.byref(limits),ctypes.sizeof(limits)):raise ctypes.WinError(ctypes.get_last_error())
        if not k.AssignProcessToJobObject(self.handle,k.GetCurrentProcess()):raise ctypes.WinError(ctypes.get_last_error())
        state=self.snapshot()
        if state['limitFlags']!=limits.basic.flags or state['aggregateCommitLimitBytes']!=maximum_bytes:raise RuntimeError('Kernel aggregate job limit differs from request')
        # Retain this handle until process exit. Closing it manually would kill
        # this worker too; OS teardown closes it and any remaining descendants.

    def snapshot(self):
        result=self.Extended()
        if not self.kernel.QueryInformationJobObject(self.handle,9,ctypes.byref(result),ctypes.sizeof(result),None):raise ctypes.WinError(ctypes.get_last_error())
        return {'limitFlags':result.basic.flags,'aggregateCommitLimitBytes':result.jobLimit,'processCommitLimitBytes':result.processLimit,'peakJobMemoryUsedBytes':result.peakJobMemory,'peakProcessMemoryUsedBytes':result.peakProcessMemory}
