import gzip
import importlib.util
from pathlib import Path
import unittest

import numpy as np


path = Path(__file__).resolve().parents[1] / "scripts" / "simplify-overview-landcover.py"
spec = importlib.util.spec_from_file_location("simplify_overview_landcover", path)
overview = importlib.util.module_from_spec(spec)
spec.loader.exec_module(overview)


def polygon(subclass, *rings):
    return {
        "geometry": {"type": "Polygon", "coordinates": rings},
        "properties": {"subclass": subclass, "z_level": 4},
    }


class OverviewLandcoverTest(unittest.TestCase):
    def test_painter_order_holes_and_polygonization_round_trip(self):
        overview.gdal.UseExceptions()
        overview.ogr.UseExceptions()
        land = polygon("forest", [[0, 0], [96, 0], [96, 96], [0, 96], [0, 0]])
        # A hole wholly within the crop polygon exposes the earlier feature.
        crop = polygon("crop", [[32, 0], [96, 0], [96, 96], [32, 96], [32, 0]],
                       [[64, 32], [64, 64], [88, 64], [88, 32], [64, 32]])
        categories = {}
        cells = overview.burn_tile({"extent": 4096, "features": [land, crop]}, 8, categories)
        self.assertEqual(cells[1, 2], categories["forest", 4])
        self.assertEqual(cells[1, 6], categories["crop", 4])
        self.assertEqual(cells[5, 9], categories["forest", 4])
        self.assertEqual(cells[30, 30], 0)
        properties = {i: {"subclass": name, "z_level": zoom} for (name, zoom), i in categories.items()}
        encoded = overview.encode_tile(cells, 8, 0, properties)
        regenerated = overview.burn_tile(overview.overview_layer(encoded), 8, categories)
        np.testing.assert_array_equal(cells, regenerated)
        self.assertEqual(gzip.decompress(overview.encode_tile(cells * 0, 8, 0, properties)), b"")

    def test_neighbor_and_world_wrap_use_the_same_source_cells(self):
        world = np.arange(64, dtype=np.uint8).reshape((8, 8))
        western = overview.tile_halo(world, 4, 0, 0, 1)
        eastern = overview.tile_halo(world, 4, 1, 0, 1)
        np.testing.assert_array_equal(western[:, -2:], eastern[:, :2])
        np.testing.assert_array_equal(eastern[:, -2:], western[:, :2])
        self.assertFalse(western[0, :].any())


if __name__ == "__main__":
    unittest.main()
