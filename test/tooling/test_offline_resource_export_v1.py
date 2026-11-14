import hashlib,importlib.util,json,os,tempfile,unittest
from pathlib import Path
ROOT=Path(__file__).resolve().parents[2];spec=importlib.util.spec_from_file_location('exporter',ROOT/'scripts/export-offline-resources-v1.py');exporter=importlib.util.module_from_spec(spec);spec.loader.exec_module(exporter)
class OfflineExportTest(unittest.TestCase):
 def fixture(self,base):
  root=base/'source resources';root.mkdir();(root/'osm').mkdir();original=base/'original.bin';original.write_bytes(b'qualified source');os.link(original,root/'osm/planet.pbf');digest=hashlib.sha256(original.read_bytes()).hexdigest();exporter.write(root/'resources.json',{'files':[{'path':'osm/planet.pbf','role':'osm','bytes':original.stat().st_size,'sha256':digest}]});return root,original
 def test_export_materializes_independent_bytes_and_relative_hashes(self):
  with tempfile.TemporaryDirectory(prefix='rbt-offline-export-') as t:
   base=Path(t).resolve();root,original=self.fixture(base);out=base/'offline target';result=exporter.export(root,out,['osm'],0)
   self.assertTrue(result['allFileHashesVerified']);self.assertFalse(os.path.samefile(original,out/'osm/planet.pbf'));self.assertEqual((out/'osm/planet.pbf').read_bytes(),original.read_bytes());self.assertEqual(exporter.read(out/'resources.json')['files'][0]['path'],'osm/planet.pbf')
 def test_drift_rejects_and_prunes_only_owned_partial_export(self):
  with tempfile.TemporaryDirectory(prefix='rbt-offline-export-') as t:
   base=Path(t).resolve();root,original=self.fixture(base);original.write_bytes(b'changed__source!');out=base/'offline target'
   with self.assertRaises(ValueError):exporter.export(root,out,['osm'],0)
   self.assertFalse(out.exists());self.assertEqual(original.read_bytes(),b'changed__source!');self.assertFalse([p for p in base.glob('*.copying-*') if p.is_dir()])
 def test_existing_output_and_traversing_catalog_reject(self):
  with tempfile.TemporaryDirectory(prefix='rbt-offline-export-') as t:
   base=Path(t).resolve();root,original=self.fixture(base);out=base/'existing';out.mkdir()
   with self.assertRaises(ValueError):exporter.export(root,out,['osm'],0)
   catalog=exporter.read(root/'resources.json');catalog['files'][0]['path']='../original.bin';exporter.write(root/'resources.json',catalog)
   with self.assertRaises(ValueError):exporter.inventory(root,['osm'])
if __name__=='__main__':unittest.main()
