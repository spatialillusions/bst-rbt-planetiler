import json
from pathlib import Path
import sys
import tempfile
import threading
import time
from types import SimpleNamespace
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / 'scripts'))
from lib import mmap_registry_v1 as registry
from lib import windows_mmap_cache_manager_v1 as manager


class BackgroundOperationTest(unittest.TestCase):
    def test_pending_cancel_does_not_interrupt_or_join_blocking_native_call(self):
        entered = threading.Event(); release = threading.Event()
        def work(cancel):
            entered.set(); release.wait(2)
            return cancel.is_set()
        op = manager.BackgroundOperation(work, seconds=1)
        self.assertTrue(entered.wait(1))
        self.assertFalse(op.poll())
        op.cancelled.set()
        self.assertFalse(op.done.is_set())
        release.set(); self.assertTrue(op.done.wait(1))
        self.assertTrue(op.poll()); self.assertTrue(op.result)

    def test_deadline_is_fatal_and_preserves_live_operation(self):
        release = threading.Event(); now = [0]
        op = manager.BackgroundOperation(lambda _: release.wait(2), seconds=1, clock=lambda:now[0])
        try:
            now[0] = 1
            with self.assertRaises(TimeoutError):op.poll()
            self.assertTrue(op.cancelled.is_set())
            self.assertFalse(op.done.is_set())
        finally:
            release.set(); self.assertTrue(op.done.wait(1))

    def test_background_error_is_retained_and_invalid_deadlines_reject(self):
        def fail(_):raise OSError('flush failed')
        op = manager.BackgroundOperation(fail, seconds=1)
        self.assertTrue(op.done.wait(1)); self.assertTrue(op.poll())
        self.assertIsInstance(op.error, OSError)
        for value in (True, 0, -1, 121, '1'):
            with self.assertRaises(ValueError):manager.BackgroundOperation(fail, seconds=value)


class CacheManagerTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name).resolve()
        self.directory = self.root / 'registry'; self.directory.mkdir()
        self.node = self.root / 'node.db'; self.node.write_bytes(b'node')
        self.token = 'a' * 32
        self.events = []; self.release = threading.Event(); self.entered = threading.Event()
        self.birth = registry.EPOCH_FILETIME + 1234 * 10000
        self.process = SimpleNamespace(pid=123, birth=self.birth, job=44, handle=55,
            validate=lambda:None, p=SimpleNamespace(GetMappedFileNameW=self.mapped_name))
        self.write()
        self.patchers = [
            patch.object(manager.residency, 'ReadonlyFileLease', side_effect=self.preliminary),
            patch.object(manager, 'CleanReadonlyFileLease', side_effect=self.clean),
            patch.object(manager.residency, 'sample_registered_views', side_effect=self.sample)]
        for p in self.patchers:p.start()
        self.cache = None

    def tearDown(self):
        self.release.set()
        if self.cache is not None:
            deadline = time.monotonic() + 2
            while not self.cache.close() and time.monotonic() < deadline:time.sleep(.001)
            self.assertTrue(self.cache.close())
        for p in reversed(self.patchers):p.stop()
        self.tmp.cleanup()

    def write(self, revision=2, state='active', failed=False):
        doc = {'schema':'rbt-mmap-registry-v1', 'token':self.token, 'pid':123,
            'processStartEpochMilli':'1234', 'revision':str(revision), 'state':'failed' if failed else 'active',
            'registeredViewCount':'1', 'retiredViewCount':'0', 'maps':[
                {'group':'1', 'base':'65536', 'offset':'0', 'length':'65536',
                 'fileBytes':'65536', 'state':state}]}
        if state == 'idle':doc.update(state='idle', maps=[], retiredViewCount='1')
        target = self.directory / 'next.tmp'
        target.write_text(json.dumps(doc)); target.replace(self.directory / 'registry.json')

    def mapped_name(self, handle, base, buffer, length):
        buffer.value = '\\Device\\Fixture\\node.db'
        return len(buffer.value)

    class Lease:
        def __init__(self, owner, kind):
            self.owner = owner; self.kind = kind; self.closed = False
            self.nt_path = '\\Device\\Fixture\\node.db'
            self.metadata = {'bytes':65536, 'identity':'fixture:node'}
        def close(self):
            if not self.closed:
                self.owner.events.append(self.kind + '-closed')
                self.closed = True
        def __enter__(self):return self
        def __exit__(self,*unused):self.close()

    def preliminary(self, path):return self.Lease(self, 'preliminary')
    def clean(self, path, **kwargs):
        self.events.append('clean-opened')
        self.assertTrue((self.directory / '1.lease').exists())
        return self.Lease(self, 'clean')
    def sample(self, process, leases, views, **kwargs):
        self.assertEqual(1,len(leases)); self.assertEqual(1,len(views))
        return {'source':'owned-readonly-residency-observation-v1', 'policyEligible':False,
                'sampleStartedMonotonicNs':time.monotonic_ns(),
                'observedReadonlySharedResidentBytesLowerBound':65536}

    def create(self, **kwargs):
        self.cache = manager.CacheManager(self.process, directory=self.directory, token=self.token,
            owned_work_root=self.root, admitted_files=[self.node], **kwargs)
        return self.cache

    def ready(self):
        deadline = time.monotonic() + 2
        while time.monotonic() < deadline:
            value = self.cache.poll()
            if value['phase'] == 'ready':return value
            time.sleep(.001)
        self.fail('manager did not become ready')

    def test_actual_protocol_claim_precedes_clean_lease_and_release_order(self):
        self.create(); result = self.ready()
        self.assertFalse(result['policyEligible'])
        self.assertFalse(result['observation']['policyEligible'])
        self.assertTrue((self.directory/'1.lease').exists())
        original = self.cache.resources.claims.close
        def release():
            self.assertIn('clean-closed',self.events);original()
        self.cache.resources.claims.close = release
        self.assertTrue(self.cache.close())
        self.assertFalse((self.directory/'1.lease').exists())

    def test_unadmitted_mapping_is_never_claimed_or_sampled(self):
        def foreign(handle, base, buffer, length):buffer.value='foreign';return 7
        self.process.p.GetMappedFileNameW = foreign
        self.create()
        self.assertEqual('waiting-for-admitted-node-map',self.cache.poll()['phase'])
        self.assertFalse((self.directory/'1.lease').exists())
        self.assertNotIn('clean-opened',self.events)

    def test_idle_registry_never_opens_a_pass1_node_writer(self):
        self.write(3,'idle');self.create()
        with patch.object(manager.residency,'ReadonlyFileLease',side_effect=AssertionError('must not open')):
            self.assertEqual('waiting-for-admitted-node-map',self.cache.poll()['phase'])

    def test_pass1_sharing_violation_waits_but_other_open_errors_fail(self):
        error=OSError('writer still open');error.winerror=32
        self.create()
        with patch.object(manager.residency,'ReadonlyFileLease',side_effect=error):
            self.assertEqual('waiting-for-admitted-node-map',self.cache.poll()['phase'])
        with patch.object(manager.residency,'ReadonlyFileLease',side_effect=OSError('broken filesystem')):
            with self.assertRaises(OSError):self.cache.poll()

    def test_retirement_during_blocked_scan_keeps_lease_until_scan_returns(self):
        def blocked(*args,**kwargs):
            self.entered.set();self.release.wait(2)
            return self.sample(*args,**kwargs)
        with patch.object(manager.residency,'sample_registered_views',side_effect=blocked):
            self.create();self.cache.poll();self.assertTrue(self.entered.wait(1))
            self.write(3,'retiring')
            self.assertEqual('cancelling-generation',self.cache.poll()['phase'])
            self.assertTrue((self.directory/'1.lease').exists())
            self.assertNotIn('clean-closed',self.events)
            self.release.set();self.assertTrue(self.cache.operation.done.wait(1))
            result=self.cache.poll()
            self.assertEqual('waiting-for-admitted-node-map',result['phase'])
            self.assertIn('clean-closed',self.events)
            self.assertFalse((self.directory/'1.lease').exists())

    def test_close_is_nonblocking_during_preparation_then_cleans(self):
        def blocked(*args,**kwargs):
            self.entered.set();self.release.wait(2);return self.clean(*args,**kwargs)
        with patch.object(manager,'CleanReadonlyFileLease',side_effect=blocked):
            self.create();self.cache.poll();self.assertTrue(self.entered.wait(1))
            self.assertFalse(self.cache.close())
            self.assertTrue((self.directory/'1.lease').exists())
            self.release.set();self.assertTrue(self.cache.operation.done.wait(1))
            self.assertTrue(self.cache.close())
            self.assertFalse((self.directory/'1.lease').exists())
            with self.assertRaises(RuntimeError):self.cache.poll()

    def test_preparation_failure_removes_claim_and_poison_manager(self):
        with patch.object(manager,'CleanReadonlyFileLease',side_effect=OSError('flush failed')):
            self.create();self.cache.poll();self.assertTrue(self.cache.operation.done.wait(1))
            with self.assertRaises(RuntimeError):self.cache.poll()
            self.assertFalse((self.directory/'1.lease').exists())
            self.assertIsNotNone(self.cache.failed)
            with self.assertRaises(RuntimeError):self.cache.poll()

    def test_deadline_leaves_claim_held_and_requires_owned_launch_stop(self):
        def blocked(*args,**kwargs):
            self.entered.set();self.release.wait(2);return self.clean(*args,**kwargs)
        now=[0]
        with patch.object(manager,'CleanReadonlyFileLease',side_effect=blocked):
            self.create(operation_seconds=1,clock=lambda:now[0]);self.cache.poll()
            self.assertTrue(self.entered.wait(1));now[0]=1
            with self.assertRaises(TimeoutError):self.cache.poll()
            self.assertFalse(self.cache.close())
            self.assertTrue((self.directory/'1.lease').exists())
            self.release.set();self.assertTrue(self.cache.operation.done.wait(1))
            self.assertTrue(self.cache.close())

    def test_failed_producer_and_disappeared_registry_reject(self):
        self.create();self.ready();self.write(3,failed=True)
        with self.assertRaises(ValueError):self.cache.poll()
        self.assertTrue(self.cache.close())
        self.write();self.create();self.ready();(self.directory/'registry.json').unlink()
        with self.assertRaises(RuntimeError):self.cache.poll()

    def test_initial_wait_requires_absent_failure_marker(self):
        (self.directory/'registry.json').unlink();self.create()
        self.assertEqual('waiting-for-registry',self.cache.poll()['phase'])
        (self.directory/'failed.marker').write_text('publication failed')
        with self.assertRaises(RuntimeError):self.cache.poll()
        self.assertIsNotNone(self.cache.failed)

    def test_revision_change_discards_old_observation_before_new_sampling(self):
        self.create();first=self.ready();self.write(3)
        value=self.cache.poll()
        self.assertIsNone(value['observation'])
        new=self.ready();self.assertEqual(3,new['registryRevision'])
        self.assertNotEqual(first['registrySha256'],new['registrySha256'])

    def test_exact_paths_parameters_and_foreign_pid_reject(self):
        for paths in ([],[self.root],[self.node,self.node],[self.root.parent/'foreign.db']):
            with self.assertRaises(ValueError):
                manager.CacheManager(self.process,directory=self.directory,token=self.token,
                    owned_work_root=self.root,admitted_files=paths)
        for options in ({'operation_seconds':True},{'maximum_query_pages':True},
                        {'maximum_query_pages':0},{'refresh_seconds':3}):
            with self.assertRaises(ValueError):self.create(**options)
        self.create();self.process.pid=124
        with self.assertRaises(ValueError):self.cache.poll()


if __name__ == '__main__':unittest.main()
