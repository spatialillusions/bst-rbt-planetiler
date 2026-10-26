from pathlib import Path
import sys
import unittest
from unittest.mock import patch
sys.path.insert(0,str(Path(__file__).resolve().parents[2]/'scripts'))
from lib import numpy_runtime_v1 as runtime


class VectorRuntimeInventoryTest(unittest.TestCase):
    def test_actual_local_package_includes_native_code_and_version_metadata(self):
        paths,metadata=runtime.paths()
        self.assertEqual(len(paths),metadata['files']);self.assertEqual(len(paths),len(set(paths)))
        self.assertTrue(all(p.is_absolute() and p.is_file() for p in paths))
        self.assertTrue(any(p.suffix in ('.pyd','.so') for p in paths))
        self.assertTrue(any(p.name=='METADATA' for p in paths))
        self.assertIn(metadata['version'],('2.3.5','2.5.4'))

    def test_unqualified_runtime_does_not_supply_launch_pins(self):
        with patch.object(runtime.np,'__version__','unqualified'):
            with self.assertRaisesRegex(ValueError,'Unqualified'):runtime.paths()
