import copy
import ctypes
from pathlib import Path
import sys
from types import SimpleNamespace
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / 'scripts'))
from lib import windows_cache_policy_v1 as policy

GIB = 1024**3
NOW = 30_000_000_000
IDENTITY = 'a' * 32


class CachePolicyV1Test(unittest.TestCase):
    def host(self, available=7*GIB, committed=40*GIB, limit=96*GIB):
        return {'source': 'win32-global-commit-v1', 'sampleStartedMonotonicNs': NOW-100,
                'sampleCompletedMonotonicNs': NOW-10, 'physicalBytes': 64*GIB,
                'availablePhysicalBytes': available, 'systemCommitTotalBytes': committed,
                'systemCommitLimitBytes': limit}

    def cache(self, resident=8*GIB):
        return {'source': 'owned-readonly-residency-v1', 'status': 'complete-lower-bound',
                'sampleStartedMonotonicNs': NOW-100, 'sampleCompletedMonotonicNs': NOW-10,
                'ownedIdentityVerified': True, 'filesLockedReadonly': True,
                'uniqueFilePagesVerified': True, 'jobIdentity': IDENTITY,
                'residentReadonlyBytesLowerBound': resident}

    def decision(self, host=None, cache=None, **kwargs):
        return policy.evaluate(self.host() if host is None else host,
                               self.cache() if cache is None else cache,
                               now_ns=NOW, expected_job_identity=kwargs.get('identity', IDENTITY))

    def test_normal_threshold_needs_no_cache_and_does_not_mutate_inputs(self):
        host = self.host(available=8*GIB)
        before = copy.deepcopy(host)
        for cache in (None, {}, {'source': 'unsupported'}):
            value = policy.evaluate(host, cache, now_ns=NOW)
            self.assertTrue(value['allowed'])
            self.assertEqual('normal', value['mode'])
        self.assertEqual(before, host)

    def test_normal_path_retains_legacy_behavior_near_commit_limit(self):
        result = self.decision(self.host(available=8*GIB, committed=95*GIB))
        self.assertTrue(result['allowed'])
        self.assertEqual('normal', result['mode'])

    def test_low_availability_needs_cache_even_with_low_commitment(self):
        for cache in (None, {}, {'source': 'system-cache-total'}):
            with self.subTest(cache=cache):
                self.assertFalse(policy.evaluate(self.host(), cache, now_ns=NOW)['allowed'])

    def test_exact_candidate_thresholds_and_one_byte_failures(self):
        host = self.host(available=2*GIB, committed=48*GIB, limit=64*GIB)
        self.assertEqual('cache-exception', self.decision(host)['mode'])
        for field, value, reason in (
                ('availablePhysicalBytes', 2*GIB-1, 'absolute-availability-floor'),
                ('systemCommitTotalBytes', 48*GIB+1, 'insufficient-physical-commit-headroom'),
                ('systemCommitLimitBytes', 64*GIB-1, 'insufficient-system-commit-limit-headroom')):
            with self.subTest(field=field):
                changed = {**host, field:value}
                self.assertEqual(reason, self.decision(changed)['reason'])
        self.assertEqual('insufficient-verified-cache', self.decision(cache=self.cache(8*GIB-1))['reason'])

    def test_strict_normal_boundary_selects_exception_below_eight(self):
        self.assertEqual('cache-exception', self.decision(self.host(available=8*GIB-1))['mode'])
        self.assertEqual('normal', self.decision(self.host(available=8*GIB))['mode'])

    def test_cache_evidence_requires_exact_verification_flags(self):
        for name in ('ownedIdentityVerified', 'filesLockedReadonly', 'uniqueFilePagesVerified'):
            for value in (False, None, 0, 1, 'true'):
                with self.subTest(name=name, value=value):
                    self.assertFalse(self.decision(cache={**self.cache(), name:value})['allowed'])

    def test_cache_evidence_status_and_scope_are_required(self):
        for changes in ({'source':'system-cache-total'}, {'status':'partial'}, {'status':None}):
            self.assertFalse(self.decision(cache={**self.cache(), **changes})['allowed'])

    def test_job_identity_is_required_and_must_match(self):
        for identity in (None, '', 'b'*32, True, 'A'*32, 'a'*31):
            self.assertEqual('cache-job-identity-mismatch', self.decision(identity=identity)['reason'])
        self.assertFalse(self.decision(cache={**self.cache(), 'jobIdentity':'b'*32})['allowed'])

    def test_exact_age_limit_and_expiration_apply_to_both_samples(self):
        for kind in ('host', 'cache'):
            boundary = {'sampleStartedMonotonicNs':NOW-policy.MAX_SAMPLE_AGE_NS}
            args = {kind:{**getattr(self,kind)(), **boundary}}
            self.assertTrue(self.decision(**args)['allowed'])
            args[kind]['sampleStartedMonotonicNs'] -= 1
            self.assertFalse(self.decision(**args)['allowed'])

    def test_future_reverse_and_overlong_collection_reject(self):
        for kind in ('host', 'cache'):
            for changes in ({'sampleCompletedMonotonicNs':NOW+1},
                            {'sampleStartedMonotonicNs':NOW, 'sampleCompletedMonotonicNs':NOW-1},
                            {'sampleStartedMonotonicNs':NOW-policy.MAX_SAMPLE_AGE_NS-1}):
                with self.subTest(kind=kind,changes=changes):
                    self.assertFalse(self.decision(**{kind:{**getattr(self,kind)(), **changes}})['allowed'])

    def test_host_counter_types_range_and_missing_keys_fail_closed(self):
        fields = ('physicalBytes', 'availablePhysicalBytes', 'systemCommitTotalBytes',
                  'systemCommitLimitBytes', 'sampleStartedMonotonicNs', 'sampleCompletedMonotonicNs')
        for field in fields:
            for value in (True, False, -1, 1.5, '100', None, 2**63):
                with self.subTest(field=field, value=value):
                    self.assertFalse(self.decision({**self.host(), field:value})['allowed'])
            host = self.host()
            del host[field]
            self.assertFalse(self.decision(host)['allowed'])

    def test_zero_total_and_inconsistent_counters_reject(self):
        for changes in ({'physicalBytes':0}, {'systemCommitLimitBytes':0},
                        {'availablePhysicalBytes':65*GIB}, {'systemCommitTotalBytes':97*GIB}):
            self.assertFalse(self.decision({**self.host(), **changes})['allowed'])

    def test_host_scope_and_decision_clock_are_validated(self):
        for host in ({}, [], None, {'source':'linux-meminfo'}):
            self.assertFalse(policy.evaluate(host, now_ns=NOW)['allowed'])
        for now in (True, -1, 2**63, '30'):
            self.assertFalse(policy.evaluate(self.host(), now_ns=now)['allowed'])

    def test_impossible_or_malformed_cache_count_rejects(self):
        for value in (True, -1, 1.5, '8589934592', None, 2**63, 65*GIB):
            self.assertFalse(self.decision(cache=self.cache(value))['allowed'])

    def structures(self):
        status = policy.MemoryStatusEx()
        status.physical = 64*GIB
        status.available = 10*GIB
        performance = policy.PerformanceInformation()
        performance.PageSize = 4096
        performance.PhysicalTotal = 64*GIB//4096
        performance.PhysicalAvailable = 11*GIB//4096
        performance.CommitTotal = 24*GIB//4096
        performance.CommitLimit = 96*GIB//4096
        return status, performance

    def test_documented_abi_layouts(self):
        self.assertEqual(64, ctypes.sizeof(policy.MemoryStatusEx))
        self.assertEqual(104 if ctypes.sizeof(ctypes.c_void_p)==8 else 56,
                         ctypes.sizeof(policy.PerformanceInformation))
        self.assertEqual(8 if ctypes.sizeof(ctypes.c_void_p)==8 else 4,
                         policy.PerformanceInformation.CommitTotal.offset)

    def test_page_conversion_and_process_limited_pagefile_fields(self):
        status, perf = self.structures()
        status.pagefile = GIB
        status.availablePagefile = 512*1024**2
        result = policy._from_structures(status, perf, NOW-100, NOW)
        self.assertEqual((24*GIB,96*GIB,10*GIB), tuple(result[k] for k in (
            'systemCommitTotalBytes','systemCommitLimitBytes','availablePhysicalBytes')))
        self.assertEqual(40*GIB, result['physicalMinusSystemCommitBytes'])
        self.assertEqual(72*GIB, result['systemCommitLimitHeadroomBytes'])
        status.pagefile = 2**64-1
        self.assertEqual(result, policy._from_structures(status, perf, NOW-100, NOW))

    def test_invalid_native_page_counters_fail_closed(self):
        for field, value in (('PageSize',0),('PageSize',3000),('PhysicalTotal',0),
                             ('PhysicalAvailable',65*GIB//4096),('CommitLimit',1)):
            status, perf = self.structures()
            setattr(perf,field,value)
            with self.assertRaises(ValueError):
                policy._from_structures(status,perf,NOW-100,NOW)
        status, perf = self.structures()
        with self.assertRaises(ValueError):policy._from_structures(status,perf,NOW,NOW-1)

    def test_collect_uses_documented_apis_and_cached_binding(self):
        status, perf = self.structures()
        def global_call(pointer):
            self.assertEqual(ctypes.sizeof(status),pointer._obj.length)
            ctypes.memmove(pointer,ctypes.byref(status),ctypes.sizeof(status))
            return 1
        def performance_call(pointer,size):
            self.assertEqual(ctypes.sizeof(perf),size)
            self.assertEqual(size,pointer._obj.cb)
            ctypes.memmove(pointer,ctypes.byref(perf),size)
            return 1
        apis = (SimpleNamespace(GlobalMemoryStatusEx=global_call),
                SimpleNamespace(GetPerformanceInfo=performance_call))
        with patch.object(policy,'_apis',return_value=apis) as calls:
            result = policy.collect_host_sample(clock=iter((NOW-100,NOW)).__next__)
        self.assertEqual(24*GIB,result['systemCommitTotalBytes'])
        self.assertEqual(1,calls.call_count)

    def test_unsupported_platform_never_falls_back_to_process_pagefile(self):
        policy._apis.cache_clear()
        try:
            with patch.object(policy.os,'name','posix'):
                with self.assertRaisesRegex(RuntimeError,'require Windows'):
                    policy.collect_host_sample()
        finally:
            policy._apis.cache_clear()

    def test_native_api_failures_propagate_without_partial_sample_or_fallback(self):
        for failed in ('global', 'performance'):
            calls = []
            def global_call(pointer):
                calls.append('global')
                return int(failed != 'global')
            def performance_call(pointer, size):
                calls.append('performance')
                return 0
            apis = (SimpleNamespace(GlobalMemoryStatusEx=global_call),
                    SimpleNamespace(GetPerformanceInfo=performance_call))
            with patch.object(policy, '_apis', return_value=apis), \
                    patch.object(policy.ctypes, 'WinError', return_value=OSError('API failed'), create=True), \
                    patch.object(policy.ctypes, 'get_last_error', return_value=5, create=True):
                with self.assertRaisesRegex(OSError, 'API failed'):
                    policy.collect_host_sample()
            self.assertEqual(['global'] if failed == 'global' else ['global','performance'], calls)


if __name__ == '__main__':
    unittest.main()
