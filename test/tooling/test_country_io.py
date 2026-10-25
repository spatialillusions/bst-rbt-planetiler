"""Native extraction thread settings must be explicit and fail before source reads."""
import importlib.util
import os
from pathlib import Path
import sys
import unittest
from unittest.mock import patch

ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/'scripts'))
spec=importlib.util.spec_from_file_location('country_io_controller',ROOT/'scripts/prepare-country-osm.py')
module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module)


class CountryIoTest(unittest.TestCase):
    def test_omitting_new_setting_preserves_existing_environment(self):
        with patch.dict(os.environ,{'OSMIUM_POOL_THREADS':'3','OSMIUM_USE_POOL_THREADS_FOR_PBF_PARSING':'false'}):
            self.assertEqual(dict(os.environ),module.io_environment(None))

    def test_explicit_pool_overrides_inherited_settings_without_changing_parent(self):
        with patch.dict(os.environ,{'OSMIUM_POOL_THREADS':'3','OSMIUM_USE_POOL_THREADS_FOR_PBF_PARSING':'false'}):
            result=module.io_environment(8)
            self.assertEqual('8',result['OSMIUM_POOL_THREADS']);self.assertEqual('true',result['OSMIUM_USE_POOL_THREADS_FOR_PBF_PARSING'])
            self.assertEqual('3',os.environ['OSMIUM_POOL_THREADS'])
        for bad in [0,33,-1,True,'8']:
            with self.assertRaises(ValueError):module.io_environment(bad)


if __name__=='__main__':unittest.main()
