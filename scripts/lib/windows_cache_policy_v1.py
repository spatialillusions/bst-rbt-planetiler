"""Candidate Windows cache policy: global counters and pure decisions only.

Not imported by any build launcher. A decision does not replace job limits,
admission reservations, disk/deadline guards or process ownership checks.
The residency collector and versioned enforcing wrapper are not implemented.
Synthetic cache attestations are useful for tests, never production admission.
"""
import ctypes
from functools import lru_cache
import os
import re
import time

GIB = 1024**3
POLICY_ID = 'windows-readonly-cache-candidate-v1'
NORMAL_AVAILABLE_BYTES = 8 * GIB
ABSOLUTE_AVAILABLE_BYTES = 2 * GIB
COMMIT_HEADROOM_BYTES = 16 * GIB
VERIFIED_CACHE_BYTES = 8 * GIB
MAX_SAMPLE_AGE_NS = 2_000_000_000
MAX_COUNTER = 2**63 - 1


class MemoryStatusEx(ctypes.Structure):
    _fields_ = [('length', ctypes.c_uint32), ('load', ctypes.c_uint32)] + [
        (name, ctypes.c_uint64) for name in (
            'physical', 'available', 'pagefile', 'availablePagefile',
            'virtual', 'availableVirtual', 'extendedVirtual')]


class PerformanceInformation(ctypes.Structure):
    _fields_ = [('cb', ctypes.c_uint32)] + [
        (name, ctypes.c_size_t) for name in (
            'CommitTotal', 'CommitLimit', 'CommitPeak', 'PhysicalTotal',
            'PhysicalAvailable', 'SystemCache', 'KernelTotal', 'KernelPaged',
            'KernelNonpaged', 'PageSize')] + [
        (name, ctypes.c_uint32) for name in ('HandleCount', 'ProcessCount', 'ThreadCount')]


def _integer(value, name, minimum=0):
    if type(value) is not int or not minimum <= value <= MAX_COUNTER:
        raise ValueError(name + ' must be a bounded integer')
    return value


@lru_cache(maxsize=1)
def _apis():
    if os.name != 'nt':
        raise RuntimeError('Windows cache counters require Windows; no Linux fallback is implied')
    kernel = ctypes.WinDLL('kernel32', use_last_error=True)
    psapi = ctypes.WinDLL('psapi', use_last_error=True)
    kernel.GlobalMemoryStatusEx.argtypes = [ctypes.POINTER(MemoryStatusEx)]
    kernel.GlobalMemoryStatusEx.restype = ctypes.c_int
    psapi.GetPerformanceInfo.argtypes = [ctypes.POINTER(PerformanceInformation), ctypes.c_uint32]
    psapi.GetPerformanceInfo.restype = ctypes.c_int
    return kernel, psapi


def _from_structures(status, performance, started_ns, completed_ns):
    """Convert documented page counters, never process-limited pagefile fields."""
    page = _integer(int(performance.PageSize), 'page size', 1)
    if page < 1024 or page & (page - 1):
        raise ValueError('Unsupported page size')
    physical = _integer(int(performance.PhysicalTotal) * page, 'physical total', 1)
    if physical != int(status.physical):
        raise ValueError('Physical totals disagree between Windows APIs')
    available = _integer(int(performance.PhysicalAvailable) * page, 'performance availability')
    global_available = _integer(int(status.available), 'global availability')
    total = _integer(int(performance.CommitTotal) * page, 'system commitment')
    limit = _integer(int(performance.CommitLimit) * page, 'system commit limit', 1)
    if max(available, global_available) > physical or total > limit:
        raise ValueError('Inconsistent Windows memory counters')
    _integer(started_ns, 'sample start')
    _integer(completed_ns, 'sample completion')
    if completed_ns < started_ns:
        raise ValueError('Clock moved backwards')
    return {
        'source': 'win32-global-commit-v1',
        'sampleStartedMonotonicNs': started_ns,
        'sampleCompletedMonotonicNs': completed_ns,
        'physicalBytes': physical,
        # The two APIs are sampled sequentially. Use the lower availability.
        'availablePhysicalBytes': min(available, global_available),
        'globalStatusAvailablePhysicalBytes': global_available,
        'performanceAvailablePhysicalBytes': available,
        'systemCommitTotalBytes': total,
        'systemCommitLimitBytes': limit,
        'physicalMinusSystemCommitBytes': physical - total,
        'systemCommitLimitHeadroomBytes': limit - total,
        'pageSizeBytes': page,
        'rawPerformancePages': {name: int(getattr(performance, name)) for name in (
            'CommitTotal', 'CommitLimit', 'CommitPeak', 'PhysicalTotal',
            'PhysicalAvailable', 'SystemCache', 'KernelTotal', 'KernelPaged', 'KernelNonpaged')},
        'apiStructureBytes': {'MEMORYSTATUSEX': ctypes.sizeof(status),
                              'PERFORMANCE_INFORMATION': ctypes.sizeof(performance)},
        'limitations': [
            'Sequential host snapshots, not an atomic reservation.',
            'SystemCache is not verified owned clean file residency.',
            'MEMORYSTATUSEX pagefile fields are not used for system commitment.',
            'No process working-set or file-residency evidence is collected here.'],
    }


def collect_host_sample(*, clock=time.monotonic_ns):
    started = clock()
    kernel, psapi = _apis()
    status = MemoryStatusEx()
    status.length = ctypes.sizeof(status)
    performance = PerformanceInformation()
    performance.cb = ctypes.sizeof(performance)
    if not kernel.GlobalMemoryStatusEx(ctypes.byref(status)):
        raise ctypes.WinError(ctypes.get_last_error())
    if not psapi.GetPerformanceInfo(ctypes.byref(performance), ctypes.sizeof(performance)):
        raise ctypes.WinError(ctypes.get_last_error())
    return _from_structures(status, performance, started, clock())


def _fresh(sample, now_ns):
    start = _integer(sample['sampleStartedMonotonicNs'], 'sample start')
    end = _integer(sample['sampleCompletedMonotonicNs'], 'sample completion')
    if not start <= end <= now_ns or now_ns - start > MAX_SAMPLE_AGE_NS:
        raise ValueError('Stale or future sample')


def evaluate(host, cache=None, *, now_ns, expected_job_identity=None):
    """Evaluate candidate thresholds; only a future trusted collector may attest.

    Cache dictionaries must never come from CLI/JSON input to an enforcing job.
    No enforcing wrapper exists in v1 yet. Missing or unverified evidence denies
    the low-availability exception. Ordinary >=8-GiB availability retains the
    legacy behavior; other independent guards still apply.
    """
    result = {'policy': POLICY_ID, 'allowed': False, 'mode': 'reject'}

    def reject(reason):
        return {**result, 'reason': reason}

    try:
        _integer(now_ns, 'decision time')
        if not isinstance(host, dict) or host.get('source') != 'win32-global-commit-v1':
            return reject('unsupported-host-sample')
        _fresh(host, now_ns)
        physical = _integer(host['physicalBytes'], 'physical bytes', 1)
        available = _integer(host['availablePhysicalBytes'], 'available bytes')
        committed = _integer(host['systemCommitTotalBytes'], 'commit total')
        limit = _integer(host['systemCommitLimitBytes'], 'commit limit', 1)
        if available > physical or committed > limit:
            return reject('inconsistent-host-counters')
        result.update(availablePhysicalBytes=available,
                      physicalMinusSystemCommitBytes=physical - committed,
                      systemCommitLimitHeadroomBytes=limit - committed)
        if available < ABSOLUTE_AVAILABLE_BYTES:
            return reject('absolute-availability-floor')
        if available >= NORMAL_AVAILABLE_BYTES:
            return {**result, 'allowed': True, 'mode': 'normal', 'reason': 'normal-availability'}
        if physical - committed < COMMIT_HEADROOM_BYTES:
            return reject('insufficient-physical-commit-headroom')
        if limit - committed < COMMIT_HEADROOM_BYTES:
            return reject('insufficient-system-commit-limit-headroom')
        if not isinstance(cache, dict) or cache.get('source') != 'owned-readonly-residency-v1':
            return reject('missing-verified-cache-evidence')
        _fresh(cache, now_ns)
        if cache.get('status') != 'complete-lower-bound' or any(cache.get(name) is not True for name in (
                'ownedIdentityVerified', 'filesLockedReadonly', 'uniqueFilePagesVerified')):
            return reject('unverified-cache-evidence')
        if (type(expected_job_identity) is not str or
                re.fullmatch('[0-9a-f]{32}', expected_job_identity) is None or
                cache.get('jobIdentity') != expected_job_identity):
            return reject('cache-job-identity-mismatch')
        resident = _integer(cache['residentReadonlyBytesLowerBound'], 'verified residency')
        if resident > physical:
            return reject('inconsistent-cache-counter')
        if resident < VERIFIED_CACHE_BYTES:
            return reject('insufficient-verified-cache')
        return {**result, 'allowed': True, 'mode': 'cache-exception',
                'reason': 'candidate-verified-cache-headroom',
                'verifiedReadonlyResidentBytesLowerBound': resident}
    except (KeyError, TypeError, ValueError, OverflowError) as error:
        return reject('invalid-or-stale-evidence: ' + str(error))
