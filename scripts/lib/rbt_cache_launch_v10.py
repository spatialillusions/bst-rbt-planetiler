"""Version-ten RBT launcher with bounded parallel mapping validation.

Only the approved RBT profile/SDK classpath can generate admitted offsets.
Requests specify data/options, never Java commands, registries or attestations.
This resource receipt is not RBT family/ABT/output acceptance.
"""
from contextlib import ExitStack
import ctypes
from functools import lru_cache
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import threading
import time
import uuid
import traceback
from lib.receipt_publication_v1 import ReceiptReporter

from lib import mmap_registry_v1 as registry
from lib import jvm_policy_v1 as jvm_policy
from lib import numpy_runtime_v1 as numpy_runtime
from lib import residency_workers_v1 as residency_workers
from lib import hardware_policy
from lib import windows_cache_policy_v1 as policy
from lib import windows_mapped_residency_v1 as residency
from lib.java_toolchain_portable import java_executable
from lib.owned_process import now
from lib.windows_large_job import LargeMemoryJob
from lib.windows_mmap_cache_manager_v8 import BackgroundOperation, CacheManager

ROOT = Path(__file__).resolve().parents[2]
GIB = 1024**3
SDK_SHA = '356fcfb2add293c1f6da579b369006f93eeeac3e361dedd98c4f8660e657436e'
PROFILES = {
    '6f5f6a6472b896c6025455ea910ebd255d4400ab4a61eb490aa706f9d792efc6',
    '7830805b8ab349dabdb1ef8c9dda0a2cb2defc95a3a0c2f1147299b8a43f0f05',
}
# Path-bearing options are separately pinned. No config/URL/download/force/
# storage/output/classpath/Java-option passthrough exists.
OPTIONS = set('layers bounds minzoom maxzoom threads join-threads finish-render-threads '
    'water-union-threads geometry-native-workers geometry-job-memory-mib jts-graph-keys '
    'node-coordinates multipolygon-segments polygon-repair-order polygon-grid point-grid '
    'military-grid military-labels point-placement tiny-polygon-reduction military-cleaner '
    'landcover-simplifier landcover-union point-order line-order max-cluster-vertices name description '
    'tag-compatibility region max-join-records max-dam-dependency-records max-airport-matches'.split())
PATH_OPTIONS = set('dam-context disdi-path disdi-manifest nga-places-path '
    'nga-places-manifest nga-places-index hydrographic-path buildings-path'.split())
ENV_JAVA = {'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS', 'CLASSPATH'}


def sha(path):
    with Path(path).open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


class PinAudit:
    """Four daemon readers; guard loop enforces overall and stall deadlines.

    Progress may extend the 120-second I/O-stall deadline, never the launch's
    absolute deadline. No executor exit hook can wait on blocked read calls.
    """
    def __init__(self, expected, *, clock=time.monotonic):
        self.cancelled = threading.Event(); self.done = threading.Event()
        self.error = None; self.bytes = self.files = 0
        self.clock = clock; self.deadline = clock()+120; self.last_progress = 0
        self.lock = threading.Lock(); self.items = iter(expected.items()); self.active = 4
        def worker():
            try:
                while not self.cancelled.is_set():
                    with self.lock:
                        try:path,digest = next(self.items)
                        except StopIteration:return
                    hashed = hashlib.sha256()
                    with path.open('rb') as stream:
                        while block := stream.read(4*1024**2):
                            if self.cancelled.is_set():return
                            hashed.update(block)
                            with self.lock:self.bytes += len(block)
                    if hashed.hexdigest() != digest:
                        raise ValueError('Approved launch pin differs: '+str(path))
                    with self.lock:self.files += 1
            except BaseException as error:
                with self.lock:
                    if self.error is None:self.error = error
                self.cancelled.set()
            finally:
                with self.lock:
                    self.active -= 1
                    if self.active == 0:self.done.set()
        for i in range(4):
            threading.Thread(target=worker,name='rbt-pin-audit-'+str(i),daemon=True).start()

    def poll(self):
        with self.lock:progress = self.bytes+self.files
        if progress != self.last_progress:
            self.last_progress = progress; self.deadline = self.clock()+120
        if not self.done.is_set() and self.clock() >= self.deadline:
            self.cancelled.set()
            raise TimeoutError('Input/runtime pin audit made no progress for 120 seconds')
        return self.done.is_set()


def integer(value, name, lo, hi):
    if type(value) is not int or not lo <= value <= hi:
        raise ValueError(name + ' must be a bounded integer')
    return value


def _pin(row):
    if type(row) is not dict or set(row) != {'path', 'sha256'}:
        raise ValueError('Use exact path/SHA input records')
    if (type(row['path']) is not str or not row['path'] or type(row['sha256']) is not str or
            not re.fullmatch('[0-9a-f]{64}', row['sha256'])):
        raise ValueError('Invalid input path/digest')
    path = Path(row['path']).resolve()
    if not path.is_file():
        raise ValueError('Pinned input is missing/not a file: ' + str(path))
    return path, row['sha256']


def parse_request(value):
    required = {'schema', 'profile', 'sourceMode', 'input', 'workRoot', 'options', 'sources',
                'additionalPins', 'nodeMap', 'heapMiB', 'memoryMiB', 'seconds',
                'minimumFreeBytes', 'maximumWorkBytes', 'nodeScratch', 'jvmPolicy'}
    if type(value) is not dict or set(value) != required or value['schema'] != 'rbt-cache-launch-v10':
        raise ValueError('RBT cache-launch request schema differs')
    jvm_policy.validate(value['jvmPolicy'])
    profile, digest = _pin(value['profile'])
    if digest not in PROFILES:
        raise ValueError('Profile is not an approved actual SDK-registry artifact')
    if value['sourceMode'] not in ('osm-path', 'fixture') or value['nodeMap'] not in ('array', 'sparsearray', 'sortedtable'):
        raise ValueError('Unsupported source/node-map mode')
    input_path, input_sha = _pin(value['input'])
    work = Path(value['workRoot']).resolve()
    if (work.exists() or work == Path(work.anchor) or work == ROOT or ROOT.is_relative_to(work) or
            not work.is_relative_to((ROOT/'test-output').resolve()) or
            input_path.is_relative_to(work) or profile.is_relative_to(work)):
        raise ValueError('Use a fresh work root outside all consumed inputs')
    options = value['options']
    if type(options) is not dict or not set(options) <= OPTIONS:
        raise ValueError('Unsupported/unsafe converter option')
    if any(type(v) is not str or not v or any(c in v for c in '\r\n\x00') for v in options.values()):
        raise ValueError('Converter options must be nonempty strings without control characters')
    if type(value['sources']) is not dict or not set(value['sources']) <= PATH_OPTIONS:
        raise ValueError('Unsupported path-bearing source option')
    if type(value['additionalPins']) is not list or len(value['additionalPins']) > 4096:
        raise ValueError('Invalid additional input pins')
    pins = {profile: digest, input_path: input_sha}
    sources = {}
    for name, row in value['sources'].items():
        path, expected = _pin(row)
        sources[name] = path
        if path in pins and pins[path] != expected:
            raise ValueError('Contradictory input digests')
        pins[path] = expected
    for row in value['additionalPins']:
        path, expected = _pin(row)
        if path in pins and pins[path] != expected:
            raise ValueError('Contradictory input digests')
        pins[path] = expected
    if any(p.is_relative_to(work) for p in pins):
        raise ValueError('Work directory contains a consumed input')
    heap = integer(value['heapMiB'], 'heap MiB', 64, 32768)
    memory = integer(value['memoryMiB'], 'job MiB', 512, 49152)
    if heap >= memory:
        raise ValueError('Heap must leave space under the aggregate job cap')
    seconds = integer(value['seconds'], 'deadline seconds', 2, 86400)
    minimum = integer(value['minimumFreeBytes'], 'disk floor bytes', 8*GIB, 2**63-1)
    maximum = integer(value['maximumWorkBytes'], 'work budget bytes', 1, 2**63-1)
    node = value['nodeScratch']
    if node is not None:
        if type(node) is not dict or set(node) != {'root','minimumFreeBytes','maximumBytes'}:
            raise ValueError('Node scratch requires exact root/free-floor/byte-budget fields')
        if type(node['root']) is not str or not Path(node['root']).is_absolute():
            raise ValueError('Node scratch root must be an absolute fresh path')
        root = Path(node['root']).resolve()
        if (root.exists() or root == Path(root.anchor) or work.is_relative_to(root) or root.is_relative_to(work)
                or ROOT.is_relative_to(root) or any(p.is_relative_to(root) for p in pins)
                or root.is_relative_to(ROOT) and not root.is_relative_to((ROOT/'test-output').resolve())):
            raise ValueError('Node scratch must be fresh and disjoint from work/repository/inputs')
        node = {'root':root,'minimumFree':integer(node['minimumFreeBytes'],'node free floor',8*GIB,2**63-1),
                'maximum':integer(node['maximumBytes'],'node quota',1,2**63-1)}
    return {'raw': value, 'profile': profile, 'work': work, 'input': input_path,
            'pins': pins, 'sources': sources, 'options': dict(options), 'heap': heap,
            'memory': memory, 'seconds': seconds, 'minimumFree': minimum, 'maximumWork': maximum,
            'nodeMap': value['nodeMap'], 'sourceMode': value['sourceMode'], 'nodeScratch':node, 'jvmPolicy':value['jvmPolicy']}


def environment(directory, token, parent=None):
    parent = os.environ if parent is None else parent
    # Windows environment keys are case insensitive, including inherited maps
    # supplied as an ordinary Python dictionary in tests.
    blocked = [k for k in parent if k.upper() in ENV_JAVA or k.upper().startswith('RBT_MMAP_REGISTRY_V1_')]
    result = {k:v for k,v in parent.items() if k not in blocked}
    result.update(RBT_MMAP_REGISTRY_V1_DIRECTORY=str(directory), RBT_MMAP_REGISTRY_V1_TOKEN=token,
                  RBT_MMAP_REGISTRY_V1_RELEASE_TIMEOUT_MS='120000')
    return result, blocked


def command(recipe, java, sdk):
    profile = recipe['profile']
    # Retain the repository's lexical generated alias: the qualified profile
    # otherwise puts its finish-render spool outside the owned work namespace.
    work = ROOT/'test-output'/recipe['work'].relative_to((ROOT/'test-output').resolve())
    result = [str(java), '-Xmx'+str(recipe['heap'])+'m', '--enable-native-access=ALL-UNNAMED',
              '--sun-misc-unsafe-memory-access=allow', '-XX:-CreateCoredumpOnCrash',
              '-XX:ErrorFile='+str(work/'hs_err_pid%p.log'), '-XX:ReplayDataFile='+str(work/'replay_pid%p.log'),
              '-Drbt.profile.sha256='+recipe['pins'][profile],
              '-Drbt.profile.path='+str(profile), '-cp', os.pathsep.join(map(str, [profile, sdk])),
              'org.releasablebasemaptiles.rbt.RbtMain', '--'+recipe['sourceMode']+'='+str(recipe['input']),
              '--output='+str(work/'output.mbtiles'), '--tmpdir='+str(work/'planetiler'),
              '--nodemap-type='+recipe['nodeMap'], '--nodemap-storage=mmap',
              '--free-osm-after-read=false', '--geometry-repair-directory='+str(work/'native'),
              '--geometry-python='+str(Path(sys.executable).resolve())]
    result[1:1] = jvm_policy.arguments(recipe['jvmPolicy'])
    result += ['--'+k+'='+v for k,v in sorted(recipe['options'].items())]
    result += ['--'+k+'='+str(v) for k,v in sorted(recipe['sources'].items())]
    if recipe['nodeScratch'] is not None:
        result.append('--temp-nodes='+str(recipe['nodeScratch']['root']/'node.db'))
    return result


def node_files(work, kind):
    node = Path(work)/'planetiler/node.db'
    return [node/'values', *[node/('keys-'+str(i)) for i in range(63)]] if kind == 'sortedtable' else [node]


def admitted_node_files(recipe):
    node = recipe['nodeScratch']
    if node is None:
        return node_files(recipe['work'],recipe['nodeMap'])
    base = node['root']/'node.db'
    return [base/'values',*[base/('keys-'+str(i)) for i in range(63)]] if recipe['nodeMap']=='sortedtable' else [base]


@lru_cache(maxsize=1)
def volume_apis():
    if os.name!='nt':raise RuntimeError('Volume-bound launcher requires Windows')
    k=ctypes.WinDLL('kernel32',use_last_error=True);W=ctypes.c_wchar_p;D=ctypes.c_uint32
    specs=[('GetVolumePathNameW',[W,W,D],ctypes.c_int),
           ('GetVolumeNameForVolumeMountPointW',[W,W,D],ctypes.c_int),
           ('GetVolumeInformationW',[W,W,D,ctypes.POINTER(D),ctypes.POINTER(D),ctypes.POINTER(D),W,D],ctypes.c_int),
           ('GetDriveTypeW',[W],D)]
    for name,args,result in specs:
        method=getattr(k,name);method.argtypes=args;method.restype=result
    return k


def volume_identity(path):
    path=Path(path).resolve();k=volume_apis()
    mount=ctypes.create_unicode_buffer(32768);guid=ctypes.create_unicode_buffer(128)
    if not k.GetVolumePathNameW(str(path),mount,len(mount)) or not k.GetVolumeNameForVolumeMountPointW(mount.value,guid,len(guid)):
        raise ctypes.WinError(ctypes.get_last_error())
    prefix='\\\\?\\Volume{'
    if not guid.value.startswith(prefix) or not guid.value.endswith('}\\'):
        raise RuntimeError('Unsupported volume identity')
    canonical=prefix+str(uuid.UUID(guid.value[len(prefix):-2]))+'}\\'
    serial=ctypes.c_uint32();component=ctypes.c_uint32();flags=ctypes.c_uint32();fs=ctypes.create_unicode_buffer(64)
    if not k.GetVolumeInformationW(mount.value,None,0,ctypes.byref(serial),ctypes.byref(component),ctypes.byref(flags),fs,len(fs)):
        raise ctypes.WinError(ctypes.get_last_error())
    if k.GetDriveTypeW(mount.value)!=3 or fs.value!='NTFS':
        raise RuntimeError('Owned output/node roots require local fixed NTFS volumes')
    return {'volume':canonical.lower(),'mount':mount.value,'serial':int(serial.value),'filesystem':fs.value}


def volume_plan(roots,identity=volume_identity,free=lambda p:shutil.disk_usage(p).free):
    groups={}
    for root in roots:
        disk=identity(root['path']);key=disk['volume'].lower()
        row=groups.setdefault(key,{'identity':disk,'maximumBytes':0,'minimumFreeBytes':0,'roots':[],
                                  'availableAtAdmissionBytes':free(root['path'])})
        row['availableAtAdmissionBytes']=min(row['availableAtAdmissionBytes'],free(root['path']))
        row['maximumBytes']+=root['maximum'];row['minimumFreeBytes']=max(row['minimumFreeBytes'],root['minimumFree'])
        row['roots'].append(root['role'])
    for row in groups.values():
        if row['maximumBytes']+row['minimumFreeBytes']>row['availableAtAdmissionBytes']:
            raise RuntimeError('Per-volume declared peak bytes plus free-space floor do not fit')
    return groups


class RootGuard:
    """Bind a newly created directory; allow child writes, deny root deletion."""
    def __init__(self,path,token):
        self.path=Path(path).resolve();self.token=token;self.handle=None
        self.k,_=residency._apis()
        # FILE_LIST_DIRECTORY participates in sharing checks. Attribute-only
        # handles do not prevent a rename even without FILE_SHARE_DELETE.
        self.handle=self.k.CreateFileW(str(self.path),0x81,3,None,3,0x02000000,None)
        if self.handle in (None,ctypes.c_void_p(-1).value):
            self.handle=None;raise ctypes.WinError(ctypes.get_last_error())
        try:
            self.metadata=self._info();self.stat_identity=(self.path.stat().st_dev,self.path.stat().st_ino)
            if not self.metadata['attributes']&0x10 or self.metadata['attributes']&0x400:
                raise RuntimeError('Owned root is not an ordinary directory')
            self.volume=volume_identity(self.path)
            if self.volume['serial']!=self.metadata['serial']:
                raise RuntimeError('Root handle and volume serial differ')
            self.validate()
        except BaseException:self.close();raise
    def _info(self):
        record=residency.FileInformation()
        if not self.k.GetFileInformationByHandle(self.handle,ctypes.byref(record)):
            raise ctypes.WinError(ctypes.get_last_error())
        return {'fileId':(int(record.indexHigh)<<32)|int(record.indexLow),'serial':int(record.volume),
                'creationFileTime':residency._filetime(record.creation),'attributes':int(record.attributes)}
    def validate(self):
        current=self._info()
        if (not self.handle or self.path.resolve()!=self.path or
                (self.path.stat().st_dev,self.path.stat().st_ino)!=self.stat_identity or
                any(current[k]!=self.metadata[k] for k in ('fileId','serial','creationFileTime')) or
                volume_identity(self.path)!=self.volume or
                (self.path/'owner.token').read_bytes()!=(self.token+'\n').encode('ascii')):
            raise RuntimeError('Owned root identity/volume/token changed')
    def close(self):
        if self.handle:self.k.CloseHandle(self.handle);self.handle=None
    def __enter__(self):return self
    def __exit__(self,*unused):self.close()


class FreshEvidence:
    """Mint evidence only from live manager-owned claims/leases and OS checks.

    The enclosing launcher supplies actual approved-command provenance. This
    object accepts no external observations/attestations. A sample's original
    start time never advances while its background refresh is pending.
    """
    def __init__(self, manager):
        self.manager = manager
        self.last = None

    def collect(self, result):
        m = self.manager
        if m.closed or m.failed is not None or m.resources is None or m.snapshot is None:
            self.last = None
            return None
        if result.get('phase') in ('cancelling-generation', 'waiting-for-registry', 'waiting-for-admitted-node-map'):
            self.last = None
            return None
        m.process.validate()
        try:
            current = registry.unchanged(m.snapshot)
        except ValueError:
            current = registry.read(m.directory,token=m.token,pid=m.process.pid,
                creation_filetime=m.process.birth,minimum_revision=m.snapshot.revision)
            if current.sha256 != m.snapshot.sha256:
                self.last = None
                return None
            raise
        if any(row.state != 'active' for row in current.maps if row.group in m.resources.claims.groups):
            self.last = None
            return None
        if self.last is not None and self.last['registrySha256'] != current.sha256:
            self.last = None
        observation = result.get('observation')
        if observation is not None:
            if (observation.get('source') != 'owned-readonly-residency-observation-v6' or
                    observation.get('pid') != m.process.pid or observation.get('creationFileTime') != m.process.birth):
                raise RuntimeError('Cache observation owner/source differs')
            self.last = {
                'source':'owned-readonly-residency-v1', 'status':'complete-lower-bound',
                'sampleStartedMonotonicNs':observation['sampleStartedMonotonicNs'],
                'sampleCompletedMonotonicNs':observation['sampleCompletedMonotonicNs'],
                'ownedIdentityVerified':True, 'filesLockedReadonly':True, 'uniqueFilePagesVerified':True,
                'jobIdentity':m.token,
                'residentReadonlyBytesLowerBound':observation['observedReadonlySharedResidentBytesLowerBound'],
                'registryRevision':current.revision, 'registrySha256':current.sha256,
                'observerSource':observation['source'], 'stopReason':observation['stopReason'],
                'queriedPages':observation['queriedPages'], 'pilotQueriedPages':observation['pilotQueriedPages'],
                'countedQueriedPages':observation['countedQueriedPages'],
            }
        if self.last is None:
            return None
        # Validate handles and claim contents again at decision time. Clearing
        # a generation always clears authority, even during an in-flight scan.
        for lease in m.resources.leases.values():
            if not lease.handle:
                raise RuntimeError('Prepared cache lease was closed')
            lease.validate()
        if not m.resources.leases or not m.resources.claims.groups:
            raise RuntimeError('Cache evidence has no retained lease/claims')
        for group in m.resources.claims.groups:
            if (m.directory/(str(group)+'.lease')).read_bytes() != (m.token+'\n').encode('ascii'):
                raise RuntimeError('Cache claim changed')
        try:
            registry.unchanged(current)
        except ValueError:
            latest = registry.read(m.directory,token=m.token,pid=m.process.pid,
                creation_filetime=m.process.birth,minimum_revision=current.revision)
            if latest.sha256 != current.sha256:
                # The SDK can announce healthy retirement between the first
                # registry check and this final check. Invalidate authority;
                # the next manager poll releases that generation's claims.
                self.last = None
                return None
            raise
        return dict(self.last)


def disk_usage(work, cancelled):
    """Bounded asynchronous metadata walk, never follow nested junctions."""
    total = files = 0
    pending = [Path(work)]
    while pending:
        if cancelled.is_set():
            raise RuntimeError('Disk scan cancelled')
        directory = pending.pop()
        for entry in directory.iterdir():
            try:
                if entry.is_symlink() or entry.is_junction():
                    raise RuntimeError('Unexpected link in owned intermediate tree')
                if entry.is_dir():
                    pending.append(entry)
                elif entry.is_file():
                    total += entry.stat().st_size; files += 1
            except FileNotFoundError:
                continue  # SDK retirement may delete a file during the scan.
            if files > 1_000_000:
                raise RuntimeError('Owned intermediate file-count bound exceeded')
    return {'bytes':total, 'files':files}


class ChildJob:
    """Nested owned Java job for termination; parent retains aggregate limits."""
    def __init__(self, parent_job):
        self.kernel = parent_job.kernel
        self.Extended = parent_job.Extended
        self.handle = self.kernel.CreateJobObjectW(None, None)
        if not self.handle:
            raise ctypes.WinError(ctypes.get_last_error())
        limits = self.Extended(); limits.basic.flags = 0x2000
        if not self.kernel.SetInformationJobObject(self.handle,9,ctypes.byref(limits),ctypes.sizeof(limits)):
            raise ctypes.WinError(ctypes.get_last_error())
        self.kernel.TerminateJobObject.argtypes = [ctypes.c_void_p,ctypes.c_uint32]
        self.kernel.TerminateJobObject.restype = ctypes.c_int

    def assign(self, process):
        if not self.kernel.AssignProcessToJobObject(self.handle, int(process._handle)):
            raise ctypes.WinError(ctypes.get_last_error())

    def terminate(self):
        if not self.kernel.TerminateJobObject(self.handle, 1):
            raise ctypes.WinError(ctypes.get_last_error())

    def active(self):
        return job_active(self.kernel,self.handle)


def job_active(kernel, handle):
    class Accounting(ctypes.Structure):
        _fields_ = [(n,ctypes.c_int64) for n in ('user','kernel','periodUser','periodKernel')] + [
            (n,ctypes.c_uint32) for n in ('faults','totalProcesses','activeProcesses','terminatedProcesses')]
    result = Accounting()
    if not kernel.QueryInformationJobObject(handle,1,ctypes.byref(result),ctypes.sizeof(result),None):
        raise ctypes.WinError(ctypes.get_last_error())
    return result.activeProcesses


def run(recipe, receipt, request_path):
    """Own one exact approved Java invocation; always preserve a terminal receipt."""
    started = time.monotonic(); work = recipe['work']; token = uuid.uuid4().hex
    state = {'status':'starting', 'startedUtc':now(), 'jobIdentity':token,
        'tier':'rbt-cache-aware-launch-v10', 'request':recipe['raw'], 'policy':policy.POLICY_ID,
        'scope':'Resource supervision only; no RBT output acceptance', 'hostSamples':0,
        'normalDecisions':0, 'cacheExceptionDecisions':0, 'policyRejections':0,
        'maximumGuardSeconds':0, 'maximumSampledWorkBytes':0,
        'reservedHostBytes':16*GIB, 'reservedOtherBytes':10*GIB,
        'minimumHostAvailableBytes':8*GIB, 'absoluteHostAvailableBytes':2*GIB}
    stack = ExitStack(); job = nested = child = owned = manager = evidence = audit = None
    input_leases = []; cleanup_errors = []
    reporter=ReceiptReporter(receipt)
    roots=[{'role':'work','path':work,'maximum':recipe['maximumWork'],'minimumFree':recipe['minimumFree']}]
    if recipe['nodeScratch'] is not None:
        n=recipe['nodeScratch'];roots.append({'role':'nodes','path':n['root'],'maximum':n['maximum'],'minimumFree':n['minimumFree']})
    root_guards=[];volumes={};scans={};next_scan={r['role']:0 for r in roots}
    state['maximumSampledRootBytes']={r['role']:0 for r in roots}

    def check_roots():
        for guard in root_guards:guard.validate()
        for volume in volumes.values():
            if shutil.disk_usage(volume['identity']['mount']).free<volume['minimumFreeBytes']:
                raise RuntimeError('Owned volume free-space floor reached: '+volume['identity']['volume'])

    def inspect_scan(root,operation):
        if operation.error is not None:
            raise RuntimeError('Owned '+root['role']+' disk scan failed') from operation.error
        used=operation.result['bytes'];role=root['role']
        state['maximumSampledRootBytes'][role]=max(state['maximumSampledRootBytes'][role],used)
        if role=='work':state['maximumSampledWorkBytes']=state['maximumSampledRootBytes'][role]
        if used>root['maximum']:
            raise RuntimeError('Owned '+role+' disk quota exceeded')
        return used

    def write():
        reporter.publish(state)

    def host():
        result = policy.collect_host_sample(); state['hostSamples'] += 1
        state['minimumActualAvailableBytes'] = min(state.get('minimumActualAvailableBytes',2**63),result['availablePhysicalBytes'])
        return result

    def checks():
        reporter.poll()
        if time.monotonic()-started > recipe['seconds']:
            raise TimeoutError('RBT resource deadline exceeded')
        if any((p.stat().st_size,p.stat().st_mtime_ns) != original for p,original in identities.items()):
            raise RuntimeError('Pinned launch source/runtime/input changed')
        check_roots()
        for root in roots:
            role=root['role'];scan=scans.get(role)
            if scan is not None and scan.poll():
                inspect_scan(root,scan);scans.pop(role);next_scan[role]=time.monotonic()+1
            if role not in scans and time.monotonic()>=next_scan[role]:
                scans[role]=BackgroundOperation(lambda cancel,path=root['path']:disk_usage(path,cancel),seconds=15)

    def audit_pins(stage):
        nonlocal audit
        begin = time.monotonic(); audit = PinAudit(expected)
        while not audit.poll():
            checks()
            decision = policy.evaluate(host(),now_ns=time.monotonic_ns())
            if not decision['allowed']:
                raise RuntimeError('RBT host policy rejected during '+stage+' pin audit: '+decision['reason'])
            time.sleep(.05)
        if audit.error is not None:
            raise RuntimeError('RBT '+stage+' pin audit failed') from audit.error
        state[stage+'PinAudit'] = {'files':audit.files,'bytes':audit.bytes,
                                  'seconds':time.monotonic()-begin,'workers':4,'stallDeadlineSeconds':120}
        audit = None

    try:
        initial = host()
        envelope = recipe['memory']*1024**2+state['reservedHostBytes']+state['reservedOtherBytes']
        state['admittedEnvelopeBytes'] = envelope
        if envelope > initial['physicalBytes'] or initial['availablePhysicalBytes'] < 8*GIB:
            raise ValueError('RBT job/reservations do not fit physical capacity/availability')
        for root in roots:
            root['path'].mkdir(parents=True,exist_ok=False)
            with (root['path']/'owner.token').open('xb') as marker:marker.write((token+'\n').encode('ascii'))
            guard=stack.enter_context(RootGuard(root['path'],token));root_guards.append(guard)
        state['rootBindings']=[{'role':root['role'],'path':str(root['path']),'maximumBytes':root['maximum'],
                               'minimumFreeBytes':root['minimumFree'],'directory':guard.metadata,'volume':guard.volume}
                              for root,guard in zip(roots,root_guards)]
        volumes=volume_plan(roots)
        state['volumeAdmission']=volumes
        directory = work/'registry'; directory.mkdir()
        if recipe['memory'] > 16384:
            import importlib.util
            spec = importlib.util.spec_from_file_location('rbt_unchanged_resource_guard',ROOT/'scripts/run-windows-large-job.py')
            module = importlib.util.module_from_spec(spec); spec.loader.exec_module(module)
            stack.enter_context(module.heavy_slot())
        job = LargeMemoryJob(recipe['memory']*1024**2)
        java = java_executable(ROOT)
        if java is None:
            raise ValueError('Pinned Temurin JDK is missing')
        sdk = ROOT/'.tools/planetiler/planetiler-d88cf89.jar'
        pin_paths = [ROOT/'scripts/run-rbt-cache-launch-v10.py', Path(__file__).resolve(),
            ROOT/'scripts/lib/windows_mmap_cache_manager_v8.py', ROOT/'scripts/lib/windows_mapped_residency_v1.py', ROOT/'scripts/lib/windows_mapped_residency_v2.py', ROOT/'scripts/lib/windows_mapped_residency_v5.py', ROOT/'scripts/lib/windows_mapped_residency_v6.py',
            ROOT/'scripts/lib/windows_clean_file_lease_v1.py', ROOT/'scripts/lib/windows_cache_policy_v1.py',
            ROOT/'scripts/lib/mmap_registry_v1.py', ROOT/'scripts/lib/windows_large_job.py',
            ROOT/'scripts/lib/windows_job.py', ROOT/'scripts/lib/java_toolchain_portable.py',
            ROOT/'scripts/run-windows-large-job.py', Path(sys.executable).resolve(), java,
            java.parent.parent/'release', request_path, ROOT/'config/layer-contract.json',
            ROOT/'config/source-credits.json', ROOT/'config/source-geometry-exceptions.json']
        numpy_paths,numpy_metadata = numpy_runtime.paths()
        pin_paths += numpy_paths
        state['numpyRuntime'] = numpy_metadata
        # Pin every repository mapping/native helper consumed by this profile.
        pin_paths += list((ROOT/'vendor/rbt-schema/import').rglob('*.yml'))
        pin_paths += list((ROOT/'scripts').glob('*geometry*.py'))
        pin_paths += list((ROOT/'scripts/lib').glob('*.py'))
        pin_paths += list((ROOT/'config').glob('*.json'))
        source_state = Path(str(recipe['input'])+'.source.json')
        if source_state.is_file():
            pin_paths.append(source_state)
        expected = {**recipe['pins'], sdk:SDK_SHA}
        for path in pin_paths:
            expected.setdefault(path, sha(path))
        state['launchPins'] = {str(p):h for p,h in expected.items()}
        identities = {p:(p.stat().st_size,p.stat().st_mtime_ns) for p in expected}
        # No source writes/deletes can race the initial/final digest audits.
        for path in expected:
            input_leases.append(stack.enter_context(residency.ReadonlyFileLease(path)))
        audit_pins('initial')
        nested = ChildJob(job)
        state['kernelAtAdmission'] = job.snapshot()
        arguments = command(recipe,java,sdk)
        env, removed = environment(directory,token)
        state.update(command=arguments,removedInheritedJavaOptionKeys=removed,
            registryEnvironment={k:v for k,v in env.items() if k.startswith('RBT_MMAP_REGISTRY_V1_')},
            admittedNodeFiles=list(map(str,admitted_node_files(recipe))))
        checks();write()
        with (work/'java.stdout.log').open('xb') as stdout,(work/'java.stderr.log').open('xb') as stderr:
            child = subprocess.Popen(arguments,cwd=ROOT,env=env,stdin=subprocess.DEVNULL,stdout=stdout,stderr=stderr,
                                     creationflags=subprocess.CREATE_NO_WINDOW)
            # The parent job already owns all descendants from creation. The
            # nested job additionally allows Java-tree termination without
            # terminating this monitor before its terminal receipt is written.
            nested.assign(child)
            birth = residency.creation_time(int(child._handle))
            owned = residency.OwnedProcess(child.pid,birth,job.handle)
            cache_root=work if recipe['nodeScratch'] is None else recipe['nodeScratch']['root']
            worker_plan=residency_workers.select(hardware_policy.detect_hardware())
            state['residencyWorkerPlan']=worker_plan
            manager = CacheManager(owned,directory=directory,token=token,owned_work_root=cache_root,
                admitted_files=admitted_node_files(recipe),refresh_seconds=.05,operation_seconds=15,
                query_workers=worker_plan['queryWorkers'],validation_workers=worker_plan['validationWorkers'])
            state['cacheRefreshPolicy'] = {'kind':'start-to-start-v1','managerVersion':8,'refreshSeconds':manager.refresh_seconds,'selectedViewValidation':True}
            evidence = FreshEvidence(manager)
            state.update(status='running',childPid=child.pid,childCreationFileTime=birth);write()
            next_write = 0
            while child.poll() is None:
                before = time.monotonic()
                checks()
                try:
                    observed = manager.poll()
                    cache = evidence.collect(observed)
                except (OSError,RuntimeError):
                    # Exit can race any observer API. Only a verified actual
                    # child termination permits the terminal audit instead.
                    if child.poll() is not None:
                        break
                    raise
                current = host()
                decision = policy.evaluate(current,cache,now_ns=time.monotonic_ns(),expected_job_identity=token)
                state['lastHostSample'] = current; state['lastDecision'] = decision
                state['lastManagerPhase'] = observed['phase']
                if observed.get('observation') is not None:
                    observation = observed['observation']
                    state['lastCacheObservationMetrics'] = {key:observation[key] for key in (
                        'sampleStartedMonotonicNs','sampleCompletedMonotonicNs','registeredViews','validatedViews',
                        'validationBeforeNanoseconds','pilotPhaseNanoseconds','scanPhaseNanoseconds',
                        'validationAfterNanoseconds','queriedPages','countedQueriedPages','stopReason')}
                if cache is not None:
                    state['lastCacheEvidence'] = cache
                    state['preparedNodeBindings']=[{'path':str(lease.path),'metadata':dict(lease.metadata),
                                                    'preparation':dict(lease.preparation)}
                                                   for lease in manager.resources.leases.values()]
                if not decision['allowed']:
                    state['policyRejections'] += 1
                    raise RuntimeError('RBT memory policy rejected: '+decision['reason'])
                key = 'normalDecisions' if decision['mode']=='normal' else 'cacheExceptionDecisions'
                state[key] += 1
                state['maximumGuardSeconds'] = max(state['maximumGuardSeconds'],time.monotonic()-before)
                if time.monotonic() >= next_write:
                    write();next_write=time.monotonic()+1
                time.sleep(.05)
        if child.returncode != 0:
            raise RuntimeError('Approved Java launch failed: '+str(child.returncode))
        state['jvmPolicy'] = jvm_policy.verify_startup(recipe['jvmPolicy'],work/'java.stdout.log')
        build_path = work/'output.mbtiles.build.json'
        build = json.loads(build_path.read_text(encoding='utf-8'))
        for consumed in build.get('auxiliaryInputs', []):
            for name in ('path', 'provenanceFile'):
                if name in consumed and Path(consumed[name]).resolve() not in expected:
                    raise RuntimeError('Converter consumed an unpinned auxiliary '+name)
        # Even an exit-zero JVM cannot hide a failed registry or leaked claim.
        final = registry.read(directory,token=token,pid=child.pid,creation_filetime=birth)
        if final.state != 'idle' or final.maps or final.registered_views != final.retired_views:
            raise RuntimeError('SDK registry did not finish healthy/fully retired')
        if manager is not None and not manager.close():
            raise RuntimeError('Cache operation still live after Java exit')
        if list(directory.glob('*.lease')):
            raise RuntimeError('SDK registry claims remain after Java exit')
        for lease in input_leases:
            lease.validate()
        audit_pins('final')
        # A fresh post-exit walk closes the gap left by a periodic scan that
        # started before the last archive bytes were committed.
        for operation in scans.values():operation.cancelled.set()
        scans={root['role']:BackgroundOperation(lambda cancel,path=root['path']:disk_usage(path,cancel),seconds=15) for root in roots}
        state['finalRootBytes']={}
        while scans:
            reporter.poll()
            if time.monotonic()-started > recipe['seconds']:
                raise TimeoutError('RBT deadline during final disk audit')
            check_roots()
            decision = policy.evaluate(host(),now_ns=time.monotonic_ns())
            if not decision['allowed']:
                raise RuntimeError('RBT host policy rejected during final disk audit')
            for root in roots:
                operation=scans.get(root['role'])
                if operation is not None and operation.poll():
                    state['finalRootBytes'][root['role']]=inspect_scan(root,operation);scans.pop(root['role'])
            time.sleep(.05)
        state['finalWorkBytes']=state['finalRootBytes']['work']
        state.update(status='complete',exitCode=0,finalRegistryRevision=final.revision,
                     finalRegistryRetiredViews=final.retired_views,launchPinsVerifiedAtEnd=True)
    except BaseException as error:
        state.update(status='failed',exitCode=1,error=repr(error),failureTraceback=traceback.format_exc())
        if nested is not None:
            try:nested.terminate()
            except BaseException as cleanup:cleanup_errors.append(repr(cleanup))
        if child is not None and child.poll() is None:
            try:child.kill();child.wait(timeout=10)
            except BaseException as cleanup:cleanup_errors.append(repr(cleanup))
    finally:
        if audit is not None:
            audit.cancelled.set()
        if nested is not None:
            try:
                nested.terminate()
                end = time.monotonic()+5
                while nested.active() and time.monotonic()<end:
                    time.sleep(.01)
                state['remainingNestedJobProcesses'] = nested.active()
                state['remainingParentJobProcesses'] = job_active(job.kernel,job.handle)
                if state['remainingNestedJobProcesses'] or state['remainingParentJobProcesses'] != 1:
                    raise RuntimeError('Owned descendant remains before monitor exit')
            except BaseException as cleanup:
                cleanup_errors.append(repr(cleanup))
        for operation in scans.values():operation.cancelled.set()
        if manager is not None:
            try:
                state['cacheManagerClosed'] = manager.close()
                state['cacheManagerMetrics']=dict(manager.metrics)
            except BaseException as cleanup:cleanup_errors.append(repr(cleanup))
        if owned is not None:
            owned.close()
        if child is not None:
            state['actualChildExitCode'] = child.poll()
        if job is not None:
            state['kernel'] = job.snapshot()
        state.update(completedUtc=now(),elapsedSeconds=time.monotonic()-started,cleanupErrors=cleanup_errors)
        if cleanup_errors:
            state['status'] = 'failed'
        try:
            reporter.finish(state)
        finally:
            stack.close()
        # Keep both kill-on-close job handles until interpreter exit, including
        # a daemon still inside a cancelled native flush. No blocking join.
    return 0 if state['status']=='complete' else 1
