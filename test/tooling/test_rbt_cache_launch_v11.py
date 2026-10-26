import copy
import json
from pathlib import Path
import sys
import tempfile
import threading
from types import SimpleNamespace
import unittest
from unittest.mock import Mock,patch

sys.path.insert(0,str(Path(__file__).resolve().parents[2]/'scripts'))
from lib import rbt_cache_launch_v11 as launch
from lib import mmap_registry_v1 as registry
from lib import windows_cache_policy_v1 as policy


class LaunchRecipeTest(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory();self.root=Path(self.tmp.name).resolve()
        (self.root/'test-output').mkdir()
        self.profile=self.root/'profile.jar';self.profile.write_bytes(b'profile')
        self.source=self.root/'source.pbf';self.source.write_bytes(b'input')
        self.work=self.root/'test-output/build'
        self.doc={'schema':'rbt-cache-launch-v11','profile':{'path':str(self.profile),'sha256':sorted(launch.PROFILES)[0]},
            'sourceMode':'osm-path','input':{'path':str(self.source),'sha256':launch.sha(self.source)},
            'workRoot':str(self.work),'options':{'layers':'park_polygon','threads':'4'},'sources':{},
            'additionalPins':[],'nodeMap':'sparsearray','heapMiB':1024,'memoryMiB':4096,'seconds':300,
            'minimumFreeBytes':8*launch.GIB,'maximumWorkBytes':20*launch.GIB,'nodeScratch':None,'jvmPolicy':'off'}
        self.patch=patch.object(launch,'ROOT',self.root);self.patch.start()
    def tearDown(self):self.patch.stop();self.tmp.cleanup()

    def test_command_constructs_approved_classpath_and_owned_output_node_paths(self):
        recipe=launch.parse_request(self.doc)
        command=launch.command(recipe,self.root/'java.exe',self.root/'sdk.jar')
        self.assertEqual(str(self.profile)+launch.os.pathsep+str(self.root/'sdk.jar'),command[command.index('-cp')+1])
        self.assertIn('--output='+str(self.work/'output.mbtiles'),command)
        self.assertIn('--nodemap-storage=mmap',command)
        self.assertIn('--free-osm-after-read=false',command)
        self.assertIn('--geometry-repair-directory='+str(self.work/'native'),command)
        self.assertEqual([self.work/'planetiler/node.db'],launch.node_files(self.work,'sparsearray'))
        sorted_files=launch.node_files(self.work,'sortedtable')
        self.assertEqual(64,len(sorted_files));self.assertIn(self.work/'planetiler/node.db/keys-62',sorted_files)
        self.assertIn(self.work/'planetiler/node.db/values',sorted_files)

    def test_external_command_registry_cache_and_unknown_fields_reject(self):
        for key in ('command','java','classpath','registry','cacheEvidence','minimumHostFreeMiB','reserveHostMiB'):
            doc=copy.deepcopy(self.doc);doc[key]='injected'
            with self.subTest(key=key),self.assertRaises(ValueError):launch.parse_request(doc)

    def test_converter_override_and_ignored_options_reject(self):
        for key in ('output','tmpdir','temp-nodes','config','download','force','nodemap-storage','geometry-python',
                    'natural-earth-10m','JAVA_TOOL_OPTIONS','-cp','geometry-repair-directory'):
            doc=copy.deepcopy(self.doc);doc['options'][key]='injected'
            with self.subTest(key=key),self.assertRaises(ValueError):launch.parse_request(doc)
        for value in ('','a\nb',True,1,None):
            doc=copy.deepcopy(self.doc);doc['options']['threads']=value
            with self.assertRaises(ValueError):launch.parse_request(doc)

    def test_unapproved_profile_bad_digests_types_and_input_records_reject(self):
        for row in ({'path':str(self.profile),'sha256':'0'*64},
                    {'path':str(self.profile),'sha256':True},
                    {'path':str(self.profile),'sha256':'bad'},
                    {'path':str(self.profile),'sha256':sorted(launch.PROFILES)[0],'extra':1}):
            doc=copy.deepcopy(self.doc);doc['profile']=row
            with self.assertRaises(ValueError):launch.parse_request(doc)

    def test_work_is_fresh_generated_and_cannot_contain_inputs(self):
        for path in (self.root,self.root/'outside',self.root/'test-output',self.source.parent):
            doc=copy.deepcopy(self.doc);doc['workRoot']=str(path)
            with self.assertRaises(ValueError):launch.parse_request(doc)

    def test_job_deadline_disk_and_type_boundaries_reject(self):
        for key,value in [('memoryMiB',True),('memoryMiB',49153),('memoryMiB',1024),('heapMiB',False),
                          ('seconds',1),('seconds',86401),('minimumFreeBytes',8*launch.GIB-1),
                          ('maximumWorkBytes',0),('maximumWorkBytes',True),('nodeMap','noop')]:
            doc=copy.deepcopy(self.doc);doc[key]=value
            with self.subTest(key=key,value=value),self.assertRaises(ValueError):launch.parse_request(doc)

    def test_source_path_and_additional_pins_are_recorded_and_conflicts_reject(self):
        doc=copy.deepcopy(self.doc);doc['sources']['dam-context']=dict(doc['input'])
        recipe=launch.parse_request(doc)
        self.assertEqual(self.source,recipe['sources']['dam-context'])
        doc['additionalPins']=[{**doc['input'],'sha256':'a'*64}]
        with self.assertRaises(ValueError):launch.parse_request(doc)
        doc=copy.deepcopy(self.doc);doc['sources']['output']=dict(doc['input'])
        with self.assertRaises(ValueError):launch.parse_request(doc)

    def test_java_environment_injection_is_removed_case_insensitively(self):
        source={'PATH':'tools','java_tool_options':'agent','CLASSPATH':'bad','JDK_JAVA_OPTIONS':'bad',
                '_JAVA_OPTIONS':'bad','rbt_mmap_registry_v1_token':'forged','RBT_MMAP_REGISTRY_V1_MINIMUM_BYTES':'0'}
        env,removed=launch.environment(self.work,'a'*32,source)
        self.assertEqual({'PATH','RBT_MMAP_REGISTRY_V1_DIRECTORY','RBT_MMAP_REGISTRY_V1_TOKEN',
                          'RBT_MMAP_REGISTRY_V1_RELEASE_TIMEOUT_MS'},set(env))
        self.assertEqual(6,len(removed));self.assertEqual('a'*32,env['RBT_MMAP_REGISTRY_V1_TOKEN'])
        self.assertEqual('agent',source['java_tool_options'])

    def test_owned_disk_walk_counts_all_files_and_cancellation_rejects(self):
        self.work.mkdir();(self.work/'a').write_bytes(b'abc');(self.work/'nested').mkdir()
        (self.work/'nested/b').write_bytes(b'12345')
        event=threading.Event()
        self.assertEqual({'bytes':8,'files':2},launch.disk_usage(self.work,event))
        event.set()
        with self.assertRaises(RuntimeError):launch.disk_usage(self.work,event)


class PinAuditTest(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory();self.root=Path(self.tmp.name)
        self.files={}
        for i in range(8):
            p=self.root/str(i);p.write_bytes(bytes([i])*65536);self.files[p]=launch.sha(p)
    def tearDown(self):self.tmp.cleanup()

    def test_parallel_full_audit_verifies_every_file_and_byte(self):
        audit=launch.PinAudit(self.files)
        self.assertTrue(audit.done.wait(2));self.assertTrue(audit.poll())
        self.assertIsNone(audit.error);self.assertEqual(8,audit.files)
        self.assertEqual(8*65536,audit.bytes)

    def test_corrupt_expected_digest_cancels_audit_and_retains_error(self):
        expected=dict(self.files);expected[next(iter(expected))]='0'*64
        audit=launch.PinAudit(expected)
        self.assertTrue(audit.done.wait(2));self.assertTrue(audit.poll())
        self.assertIsInstance(audit.error,ValueError);self.assertTrue(audit.cancelled.is_set())

    def test_stalled_read_deadline_does_not_block_or_interrupt_live_reader(self):
        entered=threading.Event();release=threading.Event();now=[0]
        class Reader:
            def __enter__(self):return self
            def __exit__(self,*unused):pass
            def read(self,size):entered.set();release.wait(2);return b''
        with patch.object(Path,'open',return_value=Reader()):
            audit=launch.PinAudit({self.root/'blocked':'0'*64},clock=lambda:now[0])
            try:
                self.assertTrue(entered.wait(1));self.assertFalse(audit.poll())
                now[0]=120
                with self.assertRaises(TimeoutError):audit.poll()
                self.assertFalse(audit.done.is_set());self.assertTrue(audit.cancelled.is_set())
            finally:release.set();self.assertTrue(audit.done.wait(1))

    def test_completed_audit_does_not_fail_due_to_late_poll(self):
        now=[0];audit=launch.PinAudit(self.files,clock=lambda:now[0])
        self.assertTrue(audit.done.wait(2));now[0]=999
        self.assertTrue(audit.poll());self.assertIsNone(audit.error)


class FreshCacheEvidenceTest(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory();self.root=Path(self.tmp.name).resolve()
        self.token='a'*32;self.birth=registry.EPOCH_FILETIME+1234*10000
        self.value={'schema':'rbt-mmap-registry-v1','token':self.token,'pid':123,
            'processStartEpochMilli':'1234','revision':'2','state':'active','registeredViewCount':'1',
            'retiredViewCount':'0','maps':[{'group':'1','base':'65536','offset':'0','length':'65536',
                'fileBytes':str(9*launch.GIB),'state':'active'}]}
        self.write();(self.root/'1.lease').write_bytes((self.token+'\n').encode())
        self.lease=SimpleNamespace(handle=999,validate=Mock())
        self.manager=SimpleNamespace(closed=False,failed=None,token=self.token,directory=self.root,
            process=SimpleNamespace(pid=123,birth=self.birth,validate=Mock()),
            resources=SimpleNamespace(leases={'node':self.lease},claims=SimpleNamespace(groups=[1])),
            snapshot=registry.read(self.root,token=self.token,pid=123,creation_filetime=self.birth))
        self.evidence=launch.FreshEvidence(self.manager)
        self.observation={'source':'owned-readonly-residency-observation-v6','pid':123,'creationFileTime':self.birth,
            'sampleStartedMonotonicNs':50_000_000_000,'sampleCompletedMonotonicNs':50_500_000_000,
            'observedReadonlySharedResidentBytesLowerBound':9*launch.GIB,
            'stopReason':'target-reached','queriedPages':2400000,'pilotQueriedPages':10000,'countedQueriedPages':2390000}
        self.ready={'phase':'ready','observation':self.observation}
    def tearDown(self):self.tmp.cleanup()
    def write(self):
        (self.root/'registry.json').write_text(json.dumps(self.value))
    def host(self):
        return {'source':'win32-global-commit-v1','physicalBytes':64*launch.GIB,
            'availablePhysicalBytes':7*launch.GIB,'systemCommitTotalBytes':20*launch.GIB,
            'systemCommitLimitBytes':128*launch.GIB,'sampleStartedMonotonicNs':52_000_000_000,
            'sampleCompletedMonotonicNs':52_000_000_000}

    def test_fresh_native_bound_observation_attests_without_retimestamping(self):
        value=self.evidence.collect(self.ready)
        self.assertEqual('owned-readonly-residency-v1',value['source'])
        self.assertEqual(50_000_000_000,value['sampleStartedMonotonicNs'])
        decision=policy.evaluate(self.host(),value,now_ns=52_000_000_000,expected_job_identity=self.token)
        self.assertTrue(decision['allowed']);self.assertEqual('cache-exception',decision['mode'])
        later=policy.evaluate(self.host(),value,now_ns=52_000_000_001,expected_job_identity=self.token)
        self.assertFalse(later['allowed']);self.assertIn('Stale',later['reason'])

    def test_refresh_preserves_same_evidence_age_and_does_not_accept_external_sample(self):
        first=self.evidence.collect(self.ready)
        pending=self.evidence.collect({'phase':'preparing-or-sampling','observation':None})
        self.assertEqual(first,pending)
        pending['sampleStartedMonotonicNs']=999
        self.assertEqual(first,self.evidence.collect({'observation':None}))
        self.observation['source']='forged'
        with self.assertRaises(RuntimeError):self.evidence.collect(self.ready)

    def test_registry_revision_change_or_cancellation_drops_old_evidence(self):
        self.evidence.collect(self.ready);self.value['revision']='3';self.write()
        self.assertIsNone(self.evidence.collect({'phase':'preparing-or-sampling','observation':None}))
        self.assertIsNone(self.evidence.last)
        self.assertIsNone(self.evidence.collect({'phase':'cancelling-generation','observation':None}))

    def test_retiring_groups_cannot_supply_evidence(self):
        self.value['revision']='3';self.value['maps'][0]['state']='retiring';self.write()
        self.manager.snapshot=registry.read(self.root,token=self.token,pid=123,creation_filetime=self.birth)
        self.assertIsNone(self.evidence.collect(self.ready))

    def test_closed_failed_or_released_manager_drops_authority(self):
        self.evidence.collect(self.ready);self.manager.closed=True
        self.assertIsNone(self.evidence.collect(self.ready));self.assertIsNone(self.evidence.last)
        self.manager.closed=False;self.manager.failed='error'
        self.assertIsNone(self.evidence.collect(self.ready))
        self.manager.failed=None;self.manager.resources=None
        self.assertIsNone(self.evidence.collect(self.ready))

    def test_changed_claim_missing_lease_and_wrong_process_reject(self):
        (self.root/'1.lease').write_bytes(b'wrong')
        with self.assertRaises(RuntimeError):self.evidence.collect(self.ready)
        (self.root/'1.lease').write_bytes((self.token+'\n').encode())
        self.lease.handle=None
        with self.assertRaises(RuntimeError):self.evidence.collect(self.ready)
        self.lease.handle=999;self.observation['pid']=124
        with self.assertRaises(RuntimeError):self.evidence.collect(self.ready)

    def test_failed_producer_is_fatal_during_refresh(self):
        self.evidence.collect(self.ready);(self.root/'failed.marker').write_text('bad')
        with self.assertRaises(ValueError):self.evidence.collect({'phase':'preparing-or-sampling','observation':None})

    def test_healthy_retirement_between_final_checks_drops_authority(self):
        original=registry.unchanged;calls=[0]
        def retire(snapshot):
            calls[0]+=1
            if calls[0]==2:
                self.value['revision']='3';self.value['maps'][0]['state']='retiring';self.write()
            return original(snapshot)
        with patch.object(registry,'unchanged',side_effect=retire):
            self.assertIsNone(self.evidence.collect(self.ready))
        self.assertEqual(2,calls[0]);self.assertIsNone(self.evidence.last)

    def test_producer_failure_between_final_checks_remains_fatal(self):
        original=registry.unchanged;calls=[0]
        def fail(snapshot):
            calls[0]+=1
            if calls[0]==2:(self.root/'failed.marker').write_text('bad')
            return original(snapshot)
        with patch.object(registry,'unchanged',side_effect=fail):
            with self.assertRaisesRegex(ValueError,'failure marker'):self.evidence.collect(self.ready)


if __name__=='__main__':unittest.main()
