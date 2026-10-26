import ctypes
from unittest.mock import patch
import unittest

import test_windows_mapped_residency_v5 as prior
from lib import windows_mapped_residency_v6 as sampler
from lib import windows_mapped_residency_v1 as base

P = prior.prior.P
A = prior.prior.A


class SelectedViewResidencyTest(prior.SeparateViewPoolResidencyTest):
    def sample(self, *args, **options):
        with patch.object(prior, 'sampler', sampler):
            return super().sample(*args, **options)

    def test_duplicate_aliases_are_deduplicated_but_all_views_validated(self):
        # Only the alias assigned unique file pages can count. The unused
        # duplicate contributes zero evidence and needs no fresh OS check.
        views = [base.RegisteredView('a', A, 0, 16*P),
                 base.RegisteredView('a', 4*A, 0, 16*P)]
        result = self.sample(lambda _: True, views=views, pages=16, target_bytes=32*P)
        self.assertEqual(16*P, result['observedReadonlySharedResidentBytesLowerBound'])
        self.assertEqual(16, result['countedQueriedPages'])
        self.assertEqual(1, result['validatedViews'])
        self.assertEqual(2, len(self.validations))
        self.assertEqual('all-selected-pages', result['stopReason'])

    def test_full_queries_are_covered_by_before_and_after_selected_view_checks(self):
        views = [base.RegisteredView('a', A+i*16*P, i*16*P, 16*P) for i in range(8)]
        calls = []
        def query(handle, address, size):
            values = (ctypes.c_uint64*(size//8)).from_address(address)
            addresses = list(values[0::2])
            # First two batches are zero-evidence pilots. Every subsequent
            # query must be within an OS-validated view before it executes.
            if len(calls) >= 2:
                for value in addresses:
                    self.assertTrue(any(v.base <= value < v.base+v.length
                                        for v in self.validations))
            calls.append(addresses)
            for i in range(len(addresses)):
                values[i*2+1] = prior.prior.GOOD
            return 1
        result = self.sample(views=views, query=query, workers=1, target_bytes=128*P)
        self.assertEqual(8, result['registeredViews'])
        self.assertEqual(2, result['validatedViews'])
        self.assertEqual(32, result['countedQueriedPages'])
        self.assertEqual(32*P, result['observedReadonlySharedResidentBytesLowerBound'])
        self.assertEqual(set(views[:2]), set(self.validations))
        for view in views[:2]:
            self.assertEqual(2, self.validations.count(view))

    def test_hot_tail_selection_does_not_validate_cold_unqueried_prefix(self):
        views = [base.RegisteredView('a', A+i*16*P, i*16*P, 16*P) for i in range(8)]
        result = self.sample(lambda i: i >= 112, views=views)
        self.assertEqual(16*P, result['observedReadonlySharedResidentBytesLowerBound'])
        self.assertIn(views[-1], self.validations)
        self.assertLess(result['validatedViews'], len(views))
        self.assertEqual(2*result['validatedViews'], len(self.validations))
        self.assertEqual(100, result['sampleStartedMonotonicNs'])
        self.assertEqual('owned-readonly-residency-observation-v6', result['source'])

    def test_selected_view_failure_before_queries_returns_no_observation(self):
        with patch.object(sampler, 'validate_views', side_effect=OSError('bad selected mapping')):
            with self.assertRaisesRegex(OSError, 'bad selected mapping'):
                self.sample(lambda _: True)
        self.assertEqual(2, len(self.calls))  # Zero-evidence pilot batches only.

    def test_selected_view_failure_after_queries_discards_all_counted_results(self):
        original = sampler.validate_views
        checks = []
        def validate(*args, **kwargs):
            checks.append(set(args[2]))
            if len(checks) == 2:
                raise OSError('selected mapping changed after query')
            return original(*args, **kwargs)
        with patch.object(sampler, 'validate_views', side_effect=validate):
            with self.assertRaisesRegex(OSError, 'changed after query'):
                self.sample(lambda _: True)
        self.assertGreater(len(self.calls), 2)
        self.assertEqual(checks[0], checks[1])


if __name__ == '__main__':
    unittest.main()
