"""Parity and operation counts for bounded spatial-query optimizations."""
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / 'scripts'))
from lib import abt220_geometry as geometry
from shapely.geometry import Polygon, box


def reference_smallcover(rows, urban, builtup, maximum=2_000_000):
    """The previous implementation supplies the regression oracle."""
    for row in rows:
        if row.get('max_zoom') is None or row['max_zoom'] > 7 or row.get('subtype') == 'urban':
            continue
        subclass = 'ice' if row['subtype'] == 'snow' else row['subtype']
        for band in geometry.polygons(geometry.make_valid(geometry.checked(row['geometry'], maximum))):
            shapes = (geometry.from_wkb(raw) for _, raw in builtup.overlaps(band)
                      if geometry.from_wkb(raw).intersects(band))
            cut = geometry.bounded_union(shapes, maximum)
            for part in geometry.polygons(band if cut.is_empty else band.difference(cut)):
                area = geometry.screen_area(part)
                for zoom in range(4, 8):
                    minimum = (3 * geometry.CIRCUMFERENCE / (256 * 2**zoom))**2
                    if area < minimum:
                        continue
                    holes = [ring for ring in part.interiors
                             if urban.intersects_point(Polygon(ring))
                             or builtup.intersects_point(Polygon(ring))
                             or geometry.screen_area(Polygon(ring)) >= minimum]
                    yield dict(geometry=Polygon(part.exterior, holes), subclass=subclass, z_level=zoom)


class SpatialOptimizationTests(unittest.TestCase):
    def test_point_query_uses_exact_point_envelope_and_keeps_boundary_hits(self):
        with tempfile.TemporaryDirectory() as directory:
            index = geometry.DiskIndex(Path(directory) / 'index.sqlite')
            try:
                for number in range(1000):
                    index.add(box(number, 0, number + .75, 1))
                hole = box(0, 0, 1000, 1)
                self.assertEqual(1000, len(list(index.overlaps(hole))))
                self.assertEqual(1, len(list(index.overlaps(hole.representative_point()))))
                with patch.object(index, 'overlaps', wraps=index.overlaps) as queries:
                    self.assertTrue(index.intersects_point(hole))
                self.assertEqual('Point', queries.call_args.args[0].geom_type)
                self.assertFalse(index.intersects_point(box(1500, 0, 1501, 1)))
            finally:
                index.close()

    def test_intersection_candidates_are_decoded_once(self):
        with tempfile.TemporaryDirectory() as directory:
            index = geometry.DiskIndex(Path(directory) / 'index.sqlite')
            try:
                index.add(box(0, 0, 1, 1))
                index.add(box(1, 0, 2, 1))
                with patch.object(geometry, 'from_wkb', wraps=geometry.from_wkb) as decode:
                    self.assertEqual(2, len(list(index.intersecting(box(0, 0, 2, 1)))))
                self.assertEqual(2, decode.call_count)
            finally:
                index.close()

    def test_cached_holes_keep_every_zoom_geometry_and_class(self):
        with tempfile.TemporaryDirectory() as directory:
            urban = geometry.DiskIndex(Path(directory) / 'urban.sqlite')
            builtup = geometry.DiskIndex(Path(directory) / 'builtup.sqlite')
            try:
                holes = [box(0, 0, .001, .001), box(1, 1, 1.05, 1.05), box(2, 2, 3, 3)]
                forest = Polygon(box(-10, -10, 10, 10).exterior, [hole.exterior for hole in holes])
                urban.add(holes[0])
                rows = [dict(geometry=forest, subtype='forest', max_zoom=7),
                        dict(geometry=box(-5, 80, 5, 89), subtype='snow', max_zoom=7),
                        dict(geometry=box(-2, -2, 2, 2), subtype='future-class', max_zoom=7)]
                expected = list(reference_smallcover(rows, urban, builtup))
                with patch.object(urban, 'intersects_point', wraps=urban.intersects_point) as membership:
                    actual = list(geometry.smallcover(rows, urban, builtup))
                def encoded(result):
                    return [(geometry.to_wkb(row['geometry']), row['subclass'], row['z_level']) for row in result]
                self.assertEqual(encoded(expected), encoded(actual))
                self.assertEqual(3, membership.call_count)
                self.assertGreater(len({len(row['geometry'].interiors) for row in actual if row['subclass']=='forest'}), 1)
            finally:
                urban.close()
                builtup.close()

    def test_batched_components_preserve_order_with_fewer_commits(self):
        with tempfile.TemporaryDirectory() as directory:
            results = []
            counts = []
            for interval in (1, 128):
                store = geometry.DiskIndex(Path(directory) / (str(interval) + '.sqlite'))
                try:
                    for number in range(257):
                        store.add(box(number, 0, number + .1, .1))
                    store.db.commit()
                    statements = []
                    store.db.set_trace_callback(statements.append)
                    results.append(list(geometry._components(store, 1000, lambda *a, **k: None, interval)))
                    counts.append(statements.count('COMMIT'))
                    self.assertEqual(257, store.db.execute('SELECT count(*) FROM features WHERE seen=1').fetchone()[0])
                finally:
                    store.close()
            self.assertEqual(results[0], results[1])
            self.assertEqual([257, 3], counts)

    def test_invalid_commit_interval_does_not_create_store(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'invalid.sqlite'
            for interval in (0, 4097, True, 1.5):
                with self.assertRaisesRegex(ValueError, 'commit interval'):
                    list(geometry.builtup([], path, component_commit_interval=interval))
            self.assertFalse(path.exists())


if __name__ == '__main__':
    unittest.main()
