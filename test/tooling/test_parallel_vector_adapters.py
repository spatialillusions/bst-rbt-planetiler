import importlib.util
from pathlib import Path
import sys
import tempfile
import unittest
from osgeo import ogr, osr

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT/'scripts'))
spec = importlib.util.spec_from_file_location('parallel_vector_adapters', ROOT/'scripts/prepare-vector-adapters-parallel.py')
module = importlib.util.module_from_spec(spec); spec.loader.exec_module(module)


class ParallelVectorAdaptersTest(unittest.TestCase):
    def fixture(self, path, fid=7, value=9007199254740993, geometry='POINT(1 2)', integer_type=ogr.OFTInteger64):
        driver = ogr.GetDriverByName('GPKG'); dataset = driver.CreateDataSource(str(path))
        crs = osr.SpatialReference(); crs.ImportFromEPSG(4326)
        layer = dataset.CreateLayer('control', crs, ogr.wkbUnknown)
        layer.CreateField(ogr.FieldDefn('value', integer_type)); layer.CreateField(ogr.FieldDefn('optional', ogr.OFTString))
        feature = ogr.Feature(layer.GetLayerDefn()); feature.SetFID(fid); feature.SetField('value', value)
        feature.SetFieldNull('optional')
        if geometry is not None: feature.SetGeometry(ogr.CreateGeometryFromWkt(geometry))
        layer.CreateFeature(feature); feature = None; layer = None; dataset = None

    def test_all_fids_fields_carriers_and_geometry_changes_are_detected(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp); self.fixture(root/'reference.gpkg')
            reference = module.fingerprint(root/'reference.gpkg', 'control')
            normalized = module.fingerprint(root/'reference.gpkg', 'control', normalize_geometry=True)
            self.fixture(root/'same.gpkg'); self.assertEqual(reference, module.fingerprint(root/'same.gpkg', 'control'))
            for i, values in enumerate([dict(fid=8), dict(value=9007199254740992), dict(geometry='POINT(2 2)'),
                                        dict(integer_type=ogr.OFTReal), dict(geometry=None), dict(geometry='POINT EMPTY')]):
                path = root/f'changed-{i}.gpkg'; self.fixture(path, **values)
                self.assertNotEqual(reference, module.fingerprint(path, 'control'))
                self.assertNotEqual(normalized, module.fingerprint(path, 'control', normalize_geometry=True))
            self.assertNotEqual(module.fingerprint(root/'changed-4.gpkg', 'control'), module.fingerprint(root/'changed-5.gpkg', 'control'))

    def test_canonical_geometry_accepts_representation_order_and_preserves_output(self):
        pairs = [
            ('POLYGON((0 0,2 0,2 2,0 2,0 0))', 'POLYGON((2 2,2 0,0 0,0 2,2 2))'),
            ('MULTIPOINT((1 2),(3 4))', 'MULTIPOINT((3 4),(1 2))'),
            ('LINESTRING(0 0,1 1,2 1)', 'LINESTRING(2 1,1 1,0 0)'),
            ('GEOMETRYCOLLECTION(POINT(1 2),LINESTRING(0 0,1 1))',
             'GEOMETRYCOLLECTION(LINESTRING(1 1,0 0),POINT(1 2))'),
        ]
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for index, (left, right) in enumerate(pairs):
                reference = root/f'reference-{index}.gpkg'; changed = root/f'changed-{index}.gpkg'
                self.fixture(reference, geometry=left); self.fixture(changed, geometry=right)
                before = changed.read_bytes()
                self.assertNotEqual(module.fingerprint(reference, 'control'), module.fingerprint(changed, 'control'))
                self.assertEqual(module.fingerprint(reference, 'control', normalize_geometry=True),
                                 module.fingerprint(changed, 'control', normalize_geometry=True))
                self.assertEqual(before, changed.read_bytes())

    def test_failed_process_cancels_remaining_workers_and_returns_diagnostics(self):
        with tempfile.TemporaryDirectory() as tmp:
            work = Path(tmp); jobs = [dict(id='invalid-'+str(i), mode='invalid', result=str(work/(str(i)+'.json'))) for i in range(4)]
            with self.assertRaisesRegex(RuntimeError, 'Adapter task failed'):
                module.run_tasks(jobs, work, 2, lambda: None, task_seconds=10)
            self.assertTrue((work/'invalid-0.log').exists())
