"""Explicit, run-owned controls for current-code adjacency replay."""
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / 'scripts'))
from lib.regional_rbt_recipe_v1 import landcover_qualification


class LandcoverQualificationTests(unittest.TestCase):
    def test_ordinary_recipe_is_unchanged(self):
        self.assertEqual([], landcover_qualification({}, 'owned/landcover'))

    def test_capture_is_derived_from_family_workspace(self):
        actual = landcover_qualification({'landcover_adjacency_qualification':
            {'source_mode': 'eager', 'capture_zoom': 13}}, 'owned/landcover')
        self.assertIn('-Drbt.landcover_adjacency_snapshot_path=owned/landcover/adjacency-snapshot.sqlite', actual)
        self.assertIn('-Drbt.landcover_adjacency_snapshot_zoom=13', actual)
        self.assertEqual(['-Drbt.landcover_adjacency_source_mode=lazy', '-Drbt.landcover_adjacency_qualification=true'],
            landcover_qualification({'landcover_adjacency_qualification': {'source_mode': 'lazy'}}, 'owned'))
        self.assertIn('-Drbt.landcover_join_qualification=true', landcover_qualification(
            {'landcover_adjacency_qualification': {'join_timing': True}}, 'owned'))

    def test_rejects_unknown_modes_paths_and_invalid_levels(self):
        for option in ({'source_mode': 'lzy'}, {'snapshot_path': 'foreign'}, {'capture_zoom': True},
                       {'capture_zoom': 3}, {'capture_zoom': 14}, {'join_timing': 'true'}, []):
            with self.subTest(option=option), self.assertRaises(ValueError):
                landcover_qualification({'landcover_adjacency_qualification': option}, 'owned')


if __name__ == '__main__':
    unittest.main()
