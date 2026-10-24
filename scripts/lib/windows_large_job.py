"""Expanded job-object tier, leaving frozen 16-GiB workflows byte-identical."""
import ctypes
from functools import lru_cache
import os
from lib.windows_job import MemoryJob


@lru_cache(maxsize=1)
def _memory_api():
    if os.name != 'nt': raise RuntimeError('Expanded host sampling requires Windows')
    class Status(ctypes.Structure):
        _fields_ = [('length', ctypes.c_ulong), ('load', ctypes.c_ulong)]+[
            (name, ctypes.c_ulonglong) for name in ['physical', 'available', 'pagefile', 'availablePagefile', 'virtual', 'availableVirtual', 'extendedVirtual']]
    kernel = ctypes.WinDLL('kernel32', use_last_error=True)
    kernel.GlobalMemoryStatusEx.argtypes = [ctypes.POINTER(Status)]
    kernel.GlobalMemoryStatusEx.restype = ctypes.c_int
    return kernel, Status


def host_memory():
    # Creating a new ctypes pointer type on every poll retains that type in
    # ctypes' global cache. Cache this API binding for long-running monitors.
    kernel, status_type = _memory_api()
    status = status_type(); status.length = ctypes.sizeof(status)
    if not kernel.GlobalMemoryStatusEx(ctypes.byref(status)):
        raise ctypes.WinError(ctypes.get_last_error())
    return {'physicalBytes': status.physical, 'availablePhysicalBytes': status.available, 'loadPercent': status.load}


class LargeMemoryJob(MemoryJob):
    def __init__(self, maximum_bytes):
        if not 64*1024**2 <= maximum_bytes <= 48*1024**3:
            raise ValueError('Expanded job budget must be 64 MiB to 48 GiB')
        # Join a validated private job before any descendant exists, then raise
        # only its aggregate limit. Existing flags and per-process policy stay
        # exactly as in the independently tested small native tier.
        super().__init__(min(maximum_bytes, 16*1024**3))
        if maximum_bytes > 16*1024**3:
            limits = self.Extended()
            limits.basic.flags = 0x2200; limits.jobLimit = maximum_bytes
            if not self.kernel.SetInformationJobObject(self.handle, 9, ctypes.byref(limits), ctypes.sizeof(limits)):
                raise ctypes.WinError(ctypes.get_last_error())
        state = self.snapshot()
        if state['aggregateCommitLimitBytes'] != maximum_bytes or state['limitFlags'] != 0x2200 or state['processCommitLimitBytes'] != 0:
            raise RuntimeError('Expanded kernel job admission differs from request')
