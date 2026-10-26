import ctypes
import threading
import time
import unittest
from unittest.mock import patch

import test_windows_mapped_residency_v2 as prior
from lib import windows_mapped_residency_v3 as sampler
from lib import windows_mapped_residency_v1 as base


class ParallelResidencyTest(prior.AdaptiveResidencyTest):
    def sample(self,*args,**options):
        options.setdefault('workers',1)
        with patch.object(prior,'sampler',sampler):return super().sample(*args,**options)

    def test_chunk_inventory_and_pilot_geometry_are_bounded(self):
        # The geometry implementation remains the already-qualified V2 helper.
        super().test_chunk_inventory_and_pilot_geometry_are_bounded()

    def test_time_budget_returns_only_completed_queries_with_original_start(self):
        def clock():return 100 if not self.calls else 2_000_000_100
        r=self.sample(lambda _:True,clock=clock)
        self.assertEqual(100,r['sampleStartedMonotonicNs'])
        self.assertEqual('time-budget',r['stopReason'])
        self.assertEqual(0,r['observedReadonlySharedResidentBytesLowerBound'])

    def test_workers_share_one_budget_and_never_duplicate_counted_pages(self):
        for workers in (2,4,8):
            with self.subTest(workers=workers):
                r=self.sample(lambda _:True,workers=workers,target_bytes=128*prior.P)
                self.assertEqual(48,r['queriedPages'])
                counted=[a for call in self.calls[2:] for a in call]
                self.assertEqual(r['countedQueriedPages'],len(counted))
                self.assertEqual(len(counted),len(set(counted)))
                self.assertEqual(len(counted)*prior.P,r['observedReadonlySharedResidentBytesLowerBound'])

    def test_every_public_eligibility_bit_matches_scalar_contract(self):
        values=[prior.GOOD,0,prior.GOOD|(1<<63),prior.GOOD|(1<<22),
                prior.GOOD|(1<<23),prior.GOOD|(1<<31),prior.GOOD&~1,
                prior.GOOD&~(1<<15),1|(4<<4)|(1<<15),prior.GOOD|14]
        def call(handle,address,size):
            buffer=(ctypes.c_uint64*(size//8)).from_address(address)
            for i,a in enumerate(buffer[0::2]):buffer[i*2+1]=values[((a-prior.A)//prior.P)%len(values)]
            return 1
        r=self.sample(query=call,pages=16,maximum_query_pages=64,target_bytes=64*prior.P)
        expected=sum(base.eligible_public_flags(values[i%len(values)]) for i in range(16))
        self.assertEqual(expected*prior.P,r['observedReadonlySharedResidentBytesLowerBound'])

    def test_simultaneous_native_queries_finish_before_return(self):
        running=maximum=0;lock=threading.Lock()
        def call(handle,address,size):
            nonlocal running,maximum
            with lock:running+=1;maximum=max(maximum,running)
            time.sleep(.01)
            buffer=(ctypes.c_uint64*(size//8)).from_address(address)
            for i in range(size//16):buffer[i*2+1]=prior.GOOD
            with lock:running-=1
            return 1
        r=self.sample(query=call,workers=4,target_bytes=128*prior.P)
        self.assertEqual(0,running);self.assertGreater(maximum,1)
        self.assertEqual(r['queriedPages'],r['pilotQueriedPages']+r['countedQueriedPages'])

    def test_worker_failure_waits_for_other_native_queries(self):
        calls=running=0;lock=threading.Lock()
        def call(handle,address,size):
            nonlocal calls,running
            with lock:calls+=1;number=calls;running+=1
            try:
                if number==4:raise OSError('injected native failure')
                if number>2:time.sleep(.02)
                return 1
            finally:
                with lock:running-=1
        with self.assertRaisesRegex(OSError,'injected native failure'):
            self.sample(query=call,workers=4,target_bytes=128*prior.P)
        self.assertEqual(0,running)

    def test_bad_worker_counts_reject(self):
        for value in (0,9,True,1.5):
            with self.subTest(value=value),self.assertRaises(ValueError):self.sample(workers=value)

    def test_partial_thread_start_failure_keeps_started_calls_owned(self):
        original=threading.Thread.start;started=[];finished=threading.Event()
        def launch(thread):
            if started:raise RuntimeError('injected worker start failure')
            started.append(thread);return original(thread)
        def query(handle,address,size):
            time.sleep(.01);finished.set();return 1
        with patch.object(threading.Thread,'start',side_effect=launch,autospec=True):
            with self.assertRaisesRegex(RuntimeError,'injected worker start failure'):
                self.sample(query=query,workers=2,target_bytes=128*prior.P)
        self.assertTrue(finished.is_set());self.assertFalse(started[0].is_alive())


if __name__=='__main__':unittest.main()
