import ctypes
from pathlib import Path
import sys
from types import SimpleNamespace
import unittest
from unittest.mock import patch

sys.path.insert(0,str(Path(__file__).resolve().parents[2]/'scripts'))
from lib import windows_mapped_residency_v1 as residency
from lib import windows_cache_policy_v1 as policy

PAGE = 4096
ALIGN = 65536
GOOD = 1 | (2<<4) | (1<<15)


class ResidencyV1Test(unittest.TestCase):
    def metadata(self, identity='volume:file', size=8*ALIGN):
        return {'a':{'identity':identity,'bytes':size}}

    def view(self,base=ALIGN,offset=0,length=2*ALIGN,key='a'):
        return residency.RegisteredView(key,base,offset,length)

    def test_documented_abi_sizes_and_offsets(self):
        self.assertEqual(8,ctypes.sizeof(residency.FileTime))
        self.assertEqual(52,ctypes.sizeof(residency.FileInformation))
        if ctypes.sizeof(ctypes.c_void_p)==8:
            self.assertEqual(48,ctypes.sizeof(residency.MemoryBasicInformation))
            self.assertEqual(24,residency.MemoryBasicInformation.regionSize.offset)
            self.assertEqual(96,ctypes.sizeof(residency.ProcessMemoryCountersEx2))
            self.assertEqual(88,residency.ProcessMemoryCountersEx2.sharedCommitUsage.offset)

    def test_readonly_shared_valid_page_passes(self):
        self.assertTrue(residency.eligible_public_flags(GOOD))

    def test_nonresident_flags_never_supply_protection_or_sharing_evidence(self):
        for flags in (0,GOOD&~1,0xfffffffffffffffe):
            self.assertFalse(residency.eligible_public_flags(flags))

    def test_private_writable_cow_guard_locked_large_and_bad_pages_do_not_count(self):
        for flags in (GOOD&~(1<<15),1|(4<<4)|(1<<15),1|(8<<4)|(1<<15),
                      GOOD|(0x100<<4),GOOD|(1<<22),GOOD|(1<<23),GOOD|(1<<31)):
            with self.subTest(flags=flags):self.assertFalse(residency.eligible_public_flags(flags))

    def test_reserved_bits_node_and_share_count_do_not_change_eligibility(self):
        flags = GOOD | (7<<1) | (63<<16) | (0x7f<<24) | (0xffffffff<<32)
        self.assertTrue(residency.eligible_public_flags(flags))

    def test_flags_reject_invalid_integer_types_and_overflow(self):
        for value in (True,False,-1,2**64,1.5,'1',None):
            with self.assertRaises(ValueError):residency.eligible_public_flags(value)

    def test_nonoverlapping_file_ranges_keep_address_and_offset_correspondence(self):
        views=[self.view(),self.view(base=4*ALIGN,offset=2*ALIGN)]
        result=residency.plan_unique_ranges(views,self.metadata())
        self.assertEqual([(ALIGN,0,2*ALIGN),(4*ALIGN,2*ALIGN,2*ALIGN)],
                         [(r['address'],r['fileOffset'],r['bytes']) for r in result])

    def test_duplicate_virtual_registration_is_counted_once(self):
        view=self.view()
        result=residency.plan_unique_ranges([view,view],self.metadata())
        self.assertEqual(2*ALIGN,sum(r['bytes'] for r in result))

    def test_duplicate_file_views_at_distinct_addresses_are_not_double_counted(self):
        result=residency.plan_unique_ranges([self.view(),self.view(base=4*ALIGN)],self.metadata())
        self.assertEqual(2*ALIGN,sum(r['bytes'] for r in result))
        self.assertEqual(ALIGN,result[0]['address'])

    def test_partial_file_overlap_only_adds_uncovered_pages(self):
        result=residency.plan_unique_ranges([self.view(length=3*ALIGN),
                                             self.view(base=5*ALIGN,offset=2*ALIGN)],self.metadata())
        self.assertEqual([(0,3*ALIGN),(3*ALIGN,ALIGN)],[(r['fileOffset'],r['bytes']) for r in result])
        self.assertEqual(6*ALIGN,result[1]['address'])

    def test_contained_aliases_and_split_uncovered_ranges(self):
        result=residency.plan_unique_ranges([self.view(offset=ALIGN,length=ALIGN),
                                             self.view(base=4*ALIGN,length=3*ALIGN)],self.metadata())
        self.assertEqual([(ALIGN,ALIGN),(0,ALIGN),(2*ALIGN,ALIGN)],
                         [(r['fileOffset'],r['bytes']) for r in result])

    def test_hardlink_file_identity_deduplicates_across_registration_keys(self):
        metadata=self.metadata()
        metadata['b']=dict(metadata['a'])
        result=residency.plan_unique_ranges([self.view(),self.view(base=4*ALIGN,key='b')],metadata)
        self.assertEqual(2*ALIGN,sum(r['bytes'] for r in result))

    def test_different_files_keep_their_own_offset_ranges(self):
        metadata=self.metadata()
        metadata['b']={'identity':'another-file','bytes':8*ALIGN}
        result=residency.plan_unique_ranges([self.view(),self.view(base=4*ALIGN,key='b')],metadata)
        self.assertEqual(4*ALIGN,sum(r['bytes'] for r in result))

    def test_alias_metadata_disagreement_rejects(self):
        metadata=self.metadata()
        metadata['b']={'identity':metadata['a']['identity'],'bytes':9*ALIGN}
        with self.assertRaisesRegex(ValueError,'sizes disagree'):
            residency.plan_unique_ranges([self.view(),self.view(base=4*ALIGN,key='b')],metadata)

    def test_partial_final_page_is_excluded(self):
        result=residency.plan_unique_ranges([self.view(length=PAGE+1)],self.metadata())
        self.assertEqual(PAGE,result[0]['bytes'])
        self.assertEqual([],residency.plan_unique_ranges([self.view(length=PAGE-1)],self.metadata()))

    def test_contradictory_virtual_aliases_reject(self):
        for other in (self.view(offset=ALIGN),self.view(base=2*ALIGN)):
            with self.assertRaisesRegex(ValueError,'Contradictory'):
                residency.plan_unique_ranges([self.view(),other],self.metadata())

    def test_unknown_keys_alignment_types_and_out_of_bounds_reject(self):
        invalid=[self.view(key='missing'),self.view(base=ALIGN+1),self.view(offset=1),
                 self.view(length=0),self.view(length=True),self.view(base=-1),
                 self.view(base=2**64),self.view(length=9*ALIGN),
                 self.view(base=2**64-ALIGN,length=2*ALIGN)]
        for view in invalid:
            with self.subTest(view=view):
                with self.assertRaises(ValueError):residency.plan_unique_ranges([view],self.metadata())

    def test_bad_page_geometry_and_metadata_reject(self):
        for args in ({'page_size':3000},{'allocation_granularity':3000},
                     {'allocation_granularity':2048},{'page_size':True}):
            with self.assertRaises(ValueError):residency.plan_unique_ranges([self.view()],self.metadata(),**args)
        for changes in ({'identity':''},{'bytes':True},{'bytes':-1},{'bytes':2**64}):
            with self.assertRaises(ValueError):
                residency.plan_unique_ranges([self.view()],{'a':{**self.metadata()['a'],**changes}})

    def test_empty_registration_does_not_invent_resident_bytes(self):
        self.assertEqual([],residency.plan_unique_ranges([],self.metadata()))

    def test_filetime_keeps_all_64_bits(self):
        self.assertEqual(0x123456789abcdef0,residency._filetime(residency.FileTime(0x9abcdef0,0x12345678)))

    def test_observation_cannot_authorize_candidate_cache_exception(self):
        now=10_000_000_000
        host={'source':'win32-global-commit-v1','sampleStartedMonotonicNs':now-100,
              'sampleCompletedMonotonicNs':now-10,'physicalBytes':64*1024**3,
              'availablePhysicalBytes':7*1024**3,'systemCommitTotalBytes':32*1024**3,
              'systemCommitLimitBytes':96*1024**3}
        observed={'source':'owned-readonly-residency-observation-v1','status':'observation-only',
                  'observedReadonlySharedResidentBytesLowerBound':16*1024**3,'policyEligible':False}
        decision=policy.evaluate(host,observed,now_ns=now,expected_job_identity='a'*32)
        self.assertFalse(decision['allowed'])
        self.assertEqual('missing-verified-cache-evidence',decision['reason'])

    def test_unsupported_os_does_not_guess_counters(self):
        residency._apis.cache_clear()
        try:
            with patch.object(residency.os,'name','posix'):
                with self.assertRaisesRegex(RuntimeError,'64-bit Windows'):residency._apis()
        finally:residency._apis.cache_clear()

    def test_exited_or_wrong_job_process_is_rejected_without_pid_actions(self):
        process=object.__new__(residency.OwnedProcess)
        process.handle=123
        process.pid=7
        process.birth=99
        process.job=456
        process.k=SimpleNamespace(WaitForSingleObject=lambda *_:0)
        with self.assertRaisesRegex(RuntimeError,'exited'):process.validate()
        def not_inside(handle,job,pointer):pointer._obj.value=0;return 1
        process.k=SimpleNamespace(WaitForSingleObject=lambda *_:0x102,IsProcessInJob=not_inside)
        with self.assertRaisesRegex(RuntimeError,'identity differs'):process.validate()

    def test_reused_pid_or_changed_birth_is_rejected(self):
        process=object.__new__(residency.OwnedProcess)
        process.handle=123;process.pid=7;process.birth=99;process.job=456
        def inside(handle,job,pointer):pointer._obj.value=1;return 1
        process.k=SimpleNamespace(WaitForSingleObject=lambda *_:0x102,IsProcessInJob=inside,GetProcessId=lambda *_:7)
        with patch.object(residency,'creation_time',return_value=100):
            with self.assertRaisesRegex(RuntimeError,'identity differs'):process.validate()


if __name__=='__main__':unittest.main()
