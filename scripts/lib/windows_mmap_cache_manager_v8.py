"""Version-eight SDK-map lifecycle with start-anchored continuous refresh.

The enforcing launcher must approve/pin the actual Java command, classpath,
environment and intermediate recipe before constructing this manager. No CLI
registry or attestation is accepted here. Existing resource launchers do not
import this version. File flushes and residency scans run off the guard loop.
"""
import ctypes
from dataclasses import dataclass
from pathlib import Path
import threading
import time

from lib import mmap_registry_v1 as registry
from lib import windows_mapped_residency_v1 as residency
from lib import windows_mapped_residency_v6 as adaptive
from lib.windows_clean_file_lease_v1 import CleanReadonlyFileLease


class _Cancelled(Exception):
    pass


class BackgroundOperation:
    """One daemon operation with nonblocking cancellation and explicit deadline.

    Windows FlushFileBuffers cannot safely be interrupted by closing its handle
    from another thread. Cancellation is cooperative *after* that call returns.
    A deadline is fatal to the owning launch; never release claims prematurely.
    The enclosing wrapper must terminate its owned producer and exit on timeout.
    """
    def __init__(self, work, *, seconds, clock=time.monotonic):
        if type(seconds) not in (int, float) or not 0 < seconds <= 120:
            raise ValueError('Background deadline must be in (0, 120] seconds')
        self.cancelled = threading.Event()
        self.done = threading.Event()
        self.clock = clock
        self.deadline = clock() + seconds
        self.result = self.error = None

        def run():
            try:
                self.result = work(self.cancelled)
            except BaseException as error:
                self.error = error
            finally:
                self.done.set()

        self.thread = threading.Thread(target=run, name='rbt-mmap-cache-v8', daemon=True)
        self.thread.start()

    def poll(self):
        if not self.done.is_set():
            if self.clock() >= self.deadline:
                self.cancelled.set()
                raise TimeoutError('Owned cache preparation/sampling deadline exceeded')
            return False
        if self.clock() >= self.deadline:
            self.cancelled.set()
            raise TimeoutError('Owned cache operation completed after its deadline')
        return True


@dataclass
class _Resources:
    claims: object
    leases: dict
    views: tuple

    def close(self):
        # This order permits the SDK's original array close/delete to proceed.
        # If any close fails, leave claims present and fail the owning launch.
        for lease in self.leases.values():
            lease.close()
        self.claims.close()


class CacheManager:
    """Nonblocking lifecycle manager for an already-owned, trusted SDK launch.

    Explicit admitted paths must be exact files from a fresh node-store recipe,
    not a directory glob. OS mapping names and view permissions are verified.
    The clean preparer also checks fresh-file birth, root and NTFS identity.
    This class returns the observer's observation-only records; it cannot mint
    the cache policy's trusted attestation or relax an existing memory guard.
    """
    def __init__(self, process, *, directory, token, owned_work_root, admitted_files,
                 operation_seconds=15, refresh_seconds=.25, maximum_query_pages=3_145_728,
                 query_workers=8, validation_workers=32, clock=time.monotonic):
        if type(validation_workers) is not int or not 1 <= validation_workers <= 32:
            raise ValueError('Use one through 32 bounded validation workers')
        self.validation_workers = validation_workers
        if type(query_workers) is not int or not 1 <= query_workers <= 8:
            raise ValueError('Use one through eight bounded residency workers')
        self.query_workers = query_workers
        self.process = process
        self.directory = Path(directory).resolve()
        self.token = token
        self.root = Path(owned_work_root).resolve()
        files = tuple(Path(p).resolve() for p in admitted_files)
        if (not files or len(files) > 64 or len(set(files)) != len(files) or
                self.root == Path(self.root.anchor) or
                any(p == self.root or not p.is_relative_to(self.root) for p in files)):
            raise ValueError('Use distinct exact node files inside an explicit owned root')
        if type(refresh_seconds) not in (int, float) or not 0 < refresh_seconds <= 2:
            raise ValueError('Refresh must be in (0, 2] seconds')
        if type(operation_seconds) not in (int, float) or not 0 < operation_seconds <= 120:
            raise ValueError('Invalid cache operation deadline')
        if type(maximum_query_pages) is not int or not 1 <= maximum_query_pages <= 16_777_216:
            raise ValueError('Invalid bounded page budget')
        self.files = files
        self.operation_seconds = operation_seconds
        self.refresh_seconds = refresh_seconds
        self.maximum_query_pages = maximum_query_pages
        self.clock = clock
        self.snapshot = self.resources = self.operation = self.observation = None
        self.revision = 1
        self.next_refresh = 0
        self.closed = False
        self.failed = None
        self.metrics = {'backgroundOperations': 0, 'discardedOperations': 0,
                        'preparedFiles': 0, 'releasedGenerations': 0, 'queryWorkers':query_workers,'validationWorkers':validation_workers}
        self.metrics.update(refreshSeconds=refresh_seconds, refreshScheduling='start-to-start-v1',
                            observerSource=adaptive.SOURCE, selectedViewValidation=True, queryBatchPages=65536)

    def _read(self):
        result = registry.read(self.directory, token=self.token, pid=self.process.pid,
                               creation_filetime=self.process.birth, minimum_revision=self.revision)
        self.revision = result.revision
        return result

    def _select(self, snapshot):
        # Match actual NT mapped names before requesting any writable flush
        # handle. Unadmitted sort/PBF mappings are ignored, never counted.
        names = {}
        for path in self.files:
            try:
                with residency.ReadonlyFileLease(path) as lease:
                    names[lease.nt_path] = (path, dict(lease.metadata))
            except FileNotFoundError:
                continue
            except OSError as error:
                # During pass1 an admitted node file can still have its SDK
                # writer open. It supplies no reclaimable evidence yet.
                if getattr(error, 'winerror', None) in (32, 33):
                    continue
                raise
        groups = {}
        for row in snapshot.maps:
            if row.state != 'active':
                continue
            buffer = ctypes.create_unicode_buffer(32768)
            size = self.process.p.GetMappedFileNameW(self.process.handle, row.base, buffer, len(buffer))
            if not 0 < size < len(buffer):
                raise RuntimeError('Unable to resolve SDK mapping name')
            match = names.get(buffer.value)
            if match is None:
                continue
            path, metadata = match
            if row.file_bytes != metadata['bytes']:
                raise RuntimeError('SDK node mapping/file length differs')
            previous = groups.setdefault(row.group, path)
            if previous != path:
                raise RuntimeError('SDK batch names different admitted files')
        # Never claim only part of a producer group or admit retiring views.
        for row in snapshot.maps:
            if row.group in groups and row.state != 'active':
                raise RuntimeError('Partially retiring SDK batch')
        return groups

    def _start(self, snapshot, groups=None):
        resources = self.resources
        if resources is None:
            claims = registry.Claims(snapshot, set(groups))
            resources = _Resources(claims, {}, ())
            self.resources = resources
        self.snapshot = snapshot
        # Only a generation change clears the completed observation. A refresh
        # must not erase it or advance its original sample timestamps.
        if groups is not None:
            self.observation = None
        self.next_refresh = self.clock() + self.refresh_seconds

        def work(cancelled):
            try:
                if groups is not None:
                    for path in dict.fromkeys(groups.values()):
                        if cancelled.is_set():
                            raise _Cancelled()
                        resources.leases[str(path)] = CleanReadonlyFileLease(
                            path, owned_work_root=self.root, job_handle=self.process.job)
                    resources.views = tuple(residency.RegisteredView(str(groups[row.group]),
                        row.base, row.offset, row.length) for row in snapshot.maps if row.group in groups)
                if cancelled.is_set():
                    raise _Cancelled()
                def check_cancelled():
                    if cancelled.is_set():raise _Cancelled()
                result = adaptive.sample_registered_views(self.process, resources.leases, resources.views,
                    batch_pages=65536, maximum_query_pages=self.maximum_query_pages, workers=self.query_workers, validation_workers=self.validation_workers, cancelled=check_cancelled)
                try:
                    registry.unchanged(snapshot)
                except ValueError:
                    # A healthy new generation invalidates this observation;
                    # failed/malformed producer metadata remains a fatal error.
                    latest = registry.read(snapshot.directory, token=snapshot.token,
                        pid=snapshot.pid, creation_filetime=snapshot.creation_filetime,
                        minimum_revision=snapshot.revision)
                    if latest.sha256 != snapshot.sha256:
                        raise _Cancelled()
                    raise
                if cancelled.is_set():
                    raise _Cancelled()
                return result
            except BaseException:
                resources.close()
                raise

        self.operation = BackgroundOperation(work, seconds=self.operation_seconds, clock=self.clock)
        self.metrics['backgroundOperations'] += 1

    def _release(self):
        if self.operation is not None and not self.operation.done.is_set():
            raise RuntimeError('Cannot release a cache generation while its operation is live')
        if self.resources is not None:
            self.resources.close()
            self.metrics['releasedGenerations'] += 1
        self.resources = self.snapshot = self.operation = self.observation = None

    def _poll(self):
        self.process.validate()
        if (self.directory / 'failed.marker').exists():
            raise RuntimeError('SDK registry failure marker')
        if not (self.directory / 'registry.json').exists():
            if self.snapshot is not None:
                raise RuntimeError('Previously published SDK registry disappeared')
            return {'phase': 'waiting-for-registry', 'observation': None}
        current = self._read()
        changed = self.snapshot is not None and current.sha256 != self.snapshot.sha256
        if changed:
            self.observation = None
            if self.operation is not None:
                self.operation.cancelled.set()
            if self.operation is not None and not self.operation.poll():
                return {'phase': 'cancelling-generation', 'observation': None}
            if (self.operation is not None and self.operation.error is not None and
                    not isinstance(self.operation.error, _Cancelled)):
                raise RuntimeError('Owned cache operation failed during generation change') from self.operation.error
            self._release()
        if self.operation is not None:
            if not self.operation.poll():
                return {'phase': 'preparing-or-sampling', 'observation': self.observation}
            operation = self.operation
            if operation.error is not None:
                raise RuntimeError('Owned cache operation failed') from operation.error
            self.observation = operation.result
            self.operation = None
            self.metrics['preparedFiles'] = len(self.resources.leases)
        if self.resources is None:
            if not current.maps:
                return {'phase': 'waiting-for-admitted-node-map', 'observation': None}
            groups = self._select(current)
            if not groups:
                return {'phase': 'waiting-for-admitted-node-map', 'observation': None}
            self._start(current, groups)
        elif self.clock() >= self.next_refresh:
            self._start(current)
        return {'phase': 'ready' if self.observation is not None else 'preparing-or-sampling',
                'registryRevision': current.revision, 'registrySha256': current.sha256,
                'observation': self.observation, 'policyEligible': False}

    def poll(self):
        if self.closed or self.failed is not None:
            raise RuntimeError('Cache manager is closed or failed')
        try:
            return self._poll()
        except BaseException as error:
            self.failed = repr(error)
            self.observation = None
            if self.operation is not None:
                self.operation.cancelled.set()
            raise

    def close(self):
        """Return False while a cancelled operation still owns resources.

        Caller must keep polling guards/deadline, or stop the producer and exit.
        No join, flush or scan blocks this method. Repeated close is safe.
        """
        self.observation = None
        self.closed = True
        if self.operation is not None:
            self.operation.cancelled.set()
            if not self.operation.done.is_set():
                return False
        self._release()
        return True
