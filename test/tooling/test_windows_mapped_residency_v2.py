import ctypes
from pathlib import Path
import sys
from types import SimpleNamespace
import unittest
from unittest.mock import patch

sys.path.insert(0,str(Path(__file__).resolve().parents[2]/'scripts'))
from lib import windows_mapped_residency_v2 as sampler
from lib import windows_mapped_residency_v1 as base
from lib import windows_cache_policy_v1 as policy

P=4096;A=65536;GOOD=base.PUBLIC_ELIGIBILITY_VALUE


class AdaptiveResidencyTest(unittest.TestCase):
    def sample(self, hot=lambda _:False, *, views=None, pages=128, query=None, **options):
        self.calls=[];self.validations=[]
        def call(handle,address,size):
            values=(ctypes.c_uint64*(size//8)).from_address(address)
            addresses=list(values[0::2]);self.calls.append(addresses)
            for i,a in enumerate(addresses):values[i*2+1]=GOOD if hot((a-A)//P) else 0
            return 1
        self.process=SimpleNamespace(pid=1,birth=2,handle=3,validate=lambda:None,
            memory=lambda:{'pageFaultCount':5},p=SimpleNamespace(QueryWorkingSetEx=query or call))
        self.lease=SimpleNamespace(metadata={'identity':'a','bytes':pages*P},validate=lambda:None)
        if views is None:views=[base.RegisteredView('a',A,0,pages*P)]
        config={'chunk_pages':16,'pilot_pages_per_chunk':2,'batch_pages':8,
                'maximum_query_pages':48,'target_bytes':16*P,'clock':lambda:100}
        config.update(options)
        with patch.object(base,'_validate_view',side_effect=lambda *args:self.validations.append(args[-1])):
            return sampler.sample_registered_views(self.process,{'a':self.lease},views,**config)

    def test_hot_tail_is_found_without_counting_or_extrapolating_pilots(self):
        r=self.sample(lambda i:i>=112)
        self.assertEqual(16*P,r['observedReadonlySharedResidentBytesLowerBound'])
        self.assertEqual(16,r['pilotQueriedPages']);self.assertEqual(16,r['countedQueriedPages'])
        self.assertEqual(32,r['queriedPages']);self.assertEqual('target-reached',r['stopReason'])
        self.assertEqual(A+112*P,self.calls[2][0]);self.assertFalse(r['policyEligible'])
        self.assertEqual(r['processBefore'],r['processAfter'])

    def test_hot_prefix_and_all_cold_both_remain_bounded(self):
        r=self.sample(lambda i:i<16)
        self.assertEqual(16*P,r['observedReadonlySharedResidentBytesLowerBound'])
        r=self.sample()
        self.assertEqual(0,r['observedReadonlySharedResidentBytesLowerBound'])
        self.assertEqual(48,r['queriedPages']);self.assertEqual('query-budget',r['stopReason'])

    def test_resident_pilots_with_cold_other_pages_do_not_invent_coverage(self):
        r=self.sample(lambda i:i%16 in (4,12))
        self.assertEqual(4*P,r['observedReadonlySharedResidentBytesLowerBound'])
        self.assertEqual(16,r['pilotQueriedPages']);self.assertEqual(32,r['countedQueriedPages'])
        self.assertEqual('query-budget',r['stopReason'])

    def test_duplicate_aliases_are_deduplicated_but_all_views_validated(self):
        views=[base.RegisteredView('a',A,0,16*P),base.RegisteredView('a',4*A,0,16*P)]
        r=self.sample(lambda _:True,views=views,pages=16,target_bytes=32*P)
        self.assertEqual(16*P,r['observedReadonlySharedResidentBytesLowerBound'])
        self.assertEqual(16,r['countedQueriedPages']);self.assertEqual(2,len(set(self.validations)))
        self.assertEqual(4,len(self.validations));self.assertEqual('all-selected-pages',r['stopReason'])

    def test_cancellation_and_api_failure_raise_without_an_observation(self):
        def cancel():raise RuntimeError('cancelled generation')
        with self.assertRaisesRegex(RuntimeError,'cancelled generation'):self.sample(cancelled=cancel)
        with self.assertRaises(OSError),patch.object(ctypes,'WinError',side_effect=OSError('API failed'),create=True),patch.object(ctypes,'get_last_error',return_value=5,create=True):
            self.sample(query=lambda *_:0)

    def test_time_budget_returns_only_completed_queries_with_original_start(self):
        times=iter([100,100,100,2_000_000_100,2_000_000_100,2_000_000_100,2_000_000_100])
        r=self.sample(lambda _:True,clock=lambda:next(times))
        self.assertEqual(100,r['sampleStartedMonotonicNs']);self.assertEqual('time-budget',r['stopReason'])
        self.assertEqual(0,r['observedReadonlySharedResidentBytesLowerBound'])

    def test_empty_partial_pages_and_small_batch_do_not_count_unqueried_bytes(self):
        r=self.sample(views=[])
        self.assertEqual(0,r['queriedPages'])
        r=self.sample(lambda _:True,pages=16,batch_pages=1,maximum_query_pages=3)
        self.assertEqual(3*P,r['observedReadonlySharedResidentBytesLowerBound'])
        self.assertTrue(all(len(c)<=1 for c in self.calls))

    def test_invalid_budget_types_bounds_and_clock_reject(self):
        for values in ({'batch_pages':True},{'maximum_query_pages':0},{'chunk_pages':15},
            {'pilot_pages_per_chunk':65},{'target_bytes':P+1},{'maximum_seconds':float('nan')},
            {'maximum_seconds':True},{'maximum_seconds':2},{'page_size':8192}):
            with self.subTest(values=values),self.assertRaises(ValueError):self.sample(**values)
        with self.assertRaises(RuntimeError):self.sample(clock=lambda:-1)

    def test_chunk_inventory_and_pilot_geometry_are_bounded(self):
        with self.assertRaisesRegex(ValueError,'inventory'):
            sampler.chunks_for_plan([{'bytes':65537*16*P}],16)
        for pages in range(1,100):
            offsets=sampler.pilot_offsets(pages,16)
            self.assertEqual(len(offsets),len(set(offsets)));self.assertTrue(all(0<=p<pages for p in offsets))

    def test_raw_observation_cannot_authorize_low_available_memory(self):
        r=self.sample(lambda _:True)
        now=1000;g=1024**3
        host={'source':'win32-global-commit-v1','sampleStartedMonotonicNs':now,'sampleCompletedMonotonicNs':now,
              'physicalBytes':64*g,'availablePhysicalBytes':7*g,'systemCommitTotalBytes':32*g,'systemCommitLimitBytes':96*g}
        self.assertFalse(policy.evaluate(host,r,now_ns=now,expected_job_identity='a'*32)['allowed'])


if __name__=='__main__':unittest.main()
