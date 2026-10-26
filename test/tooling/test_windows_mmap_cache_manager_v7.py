import unittest
from unittest.mock import patch

import test_windows_mmap_cache_manager_v6 as prior
from lib import windows_mmap_cache_manager_v7 as manager


class ShortCadenceCacheManagerTest(prior.ContinuousCacheManagerTest):
    def setUp(self):
        self.version_patch = patch.object(prior, 'manager', manager)
        self.version_patch.start()
        super().setUp()

    def tearDown(self):
        try:
            super().tearDown()
        finally:
            self.version_patch.stop()

    def create(self, **kwargs):
        # Inherited controls explicitly exercise the configurable 1s schedule.
        # The separate default test and native fixture exercise production .25s.
        kwargs.setdefault('refresh_seconds', 1)
        return super().create(**kwargs)

    def test_production_default_uses_quarter_second_start_interval(self):
        cache = manager.CacheManager(self.process, directory=self.directory,
            token=self.token, owned_work_root=self.root, admitted_files=[self.node])
        self.cache = cache
        self.assertEqual(.25, cache.refresh_seconds)
        self.assertIs(manager.adaptive, prior.manager.adaptive)


if __name__ == '__main__':
    unittest.main()
