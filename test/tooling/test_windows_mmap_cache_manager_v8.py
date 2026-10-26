import unittest
from unittest.mock import patch

import test_windows_mmap_cache_manager_v7 as prior
from lib import windows_mmap_cache_manager_v8 as manager


class BatchedCacheManagerTest(prior.ShortCadenceCacheManagerTest):
    def setUp(self):
        self.version_eight_patch = patch.object(prior, 'manager', manager)
        self.version_eight_patch.start()
        super().setUp()

    def tearDown(self):
        try:
            super().tearDown()
        finally:
            self.version_eight_patch.stop()

    def test_manager_supplies_large_bounded_batches_and_records_actual_execution(self):
        with patch.object(manager.adaptive, 'sample_registered_views', side_effect=self.sample) as sample:
            self.create()
            self.ready()
            self.assertEqual(65536, sample.call_args.kwargs['batch_pages'])
            self.assertEqual(65536, self.cache.metrics['queryBatchPages'])
            self.assertEqual('start-to-start-v1', self.cache.metrics['refreshScheduling'])
            self.assertTrue(self.cache.metrics['selectedViewValidation'])


if __name__ == '__main__':
    unittest.main()
