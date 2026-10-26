"""Exercise the actual registry/claim lifecycle and the production refresh cadence."""
from unittest.mock import patch
import unittest

import test_windows_mmap_cache_manager_v4 as prior
from lib import windows_mmap_cache_manager_v5 as manager


class ContinuousCacheManagerTest(prior.CacheManagerTest):
    def setUp(self):
        self.manager_patch = patch.object(prior, 'manager', manager)
        self.manager_patch.start()
        super().setUp()

    def tearDown(self):
        try:
            super().tearDown()
        finally:
            self.manager_patch.stop()

    def test_refresh_is_due_from_start_and_completed_sample_survives_pending_refresh(self):
        now = [0.0]
        self.create(clock=lambda: now[0])
        self.cache.poll()
        self.assertTrue(self.cache.operation.done.wait(1))
        first = self.cache.operation.result
        # Real Europe scans took 1.094s. V4 delayed the next start another
        # full second, allowing the preceding evidence to expire at 2s.
        now[0] = 1.094
        entered = self.entered
        def blocked(*args, **kwargs):
            entered.set()
            self.release.wait(2)
            return self.sample(*args, **kwargs)
        with patch.object(manager.adaptive, 'sample_registered_views', side_effect=blocked):
            result = self.cache.poll()
            self.assertTrue(entered.wait(1))
            self.assertEqual(2, self.cache.metrics['backgroundOperations'])
            self.assertEqual(first, result['observation'])
            self.assertAlmostEqual(2.094, self.cache.next_refresh)
            now[0] = 1.3
            pending = self.cache.poll()
            self.assertEqual('preparing-or-sampling', pending['phase'])
            self.assertEqual(first, pending['observation'])
            self.assertEqual(first['sampleStartedMonotonicNs'],
                             pending['observation']['sampleStartedMonotonicNs'])
            self.release.set()
            self.assertTrue(self.cache.operation.done.wait(1))

    def test_fast_sample_waits_only_until_start_based_deadline(self):
        now = [0.0]
        self.create(clock=lambda: now[0])
        self.cache.poll()
        self.assertTrue(self.cache.operation.done.wait(1))
        now[0] = .2
        self.cache.poll()
        self.assertEqual(1.0, self.cache.next_refresh)
        self.assertEqual(1, self.cache.metrics['backgroundOperations'])
        now[0] = .999
        self.cache.poll()
        self.assertEqual(1, self.cache.metrics['backgroundOperations'])
        now[0] = 1.0
        self.cache.poll()
        self.assertEqual(2, self.cache.metrics['backgroundOperations'])

    def test_retirement_clears_completed_evidence_even_when_refresh_is_pending(self):
        now = [0.0]
        self.create(clock=lambda: now[0])
        self.cache.poll()
        self.assertTrue(self.cache.operation.done.wait(1))
        now[0] = .2
        self.assertIsNotNone(self.cache.poll()['observation'])
        def blocked(*args, **kwargs):
            self.entered.set()
            self.release.wait(2)
            return self.sample(*args, **kwargs)
        with patch.object(manager.adaptive, 'sample_registered_views', side_effect=blocked):
            now[0] = 1.0
            self.assertIsNotNone(self.cache.poll()['observation'])
            self.assertTrue(self.entered.wait(1))
            self.write(3, 'retiring')
            value = self.cache.poll()
            self.assertEqual('cancelling-generation', value['phase'])
            self.assertIsNone(value['observation'])
            self.assertIsNone(self.cache.observation)
            self.assertTrue((self.directory/'1.lease').exists())
            self.release.set()
            self.assertTrue(self.cache.operation.done.wait(1))


if __name__ == '__main__':
    unittest.main()
