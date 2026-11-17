import importlib.util
import json
import sys
import tempfile
import unittest
from unittest.mock import patch
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[2]/'scripts'))
path=Path(__file__).resolve().parents[2]/'scripts/prepare-abt220-auxiliary.py'
spec=importlib.util.spec_from_file_location('abt_aux',path);aux=importlib.util.module_from_spec(spec);spec.loader.exec_module(aux)
from osgeo import ogr
from shapely.geometry import box


class PreparationTest(unittest.TestCase):
    def test_real_complete_adapter_and_drift_rejection(self):
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory);cover=root/'cover.gpkg';bathy=root/'depths.gpkg'
            aux.write_layer(cover,'cover',iter([
                dict(geometry=box(-.03,-.03,.03,.03),subtype='urban',min_zoom=8,max_zoom=14),
                dict(geometry=box(-2,-2,2,2),subtype='forest',min_zoom=0,max_zoom=7),
                dict(geometry=box(-.01,-.01,.01,.01),subtype='urban',min_zoom=0,max_zoom=7)]),
                [('subtype',ogr.OFTString),('min_zoom',ogr.OFTInteger),('max_zoom',ogr.OFTInteger)])
            # One file per source band mirrors the required eleven-dataset inventory.
            pins=[];bands=[]
            def bind(role,path):
                pins.append(dict(role=role,path=str(path),bytes=path.stat().st_size,sha256=aux.sha(path)))
            for i,depth in enumerate(aux.geometry.DEPTHS):
                path=root/f'bathy-{depth}.gpkg'
                aux.write_layer(path,'band',iter([dict(geometry=box(-10+i/2,-10+i/2,10-i/2,10-i/2),depth=depth)]),[('depth',ogr.OFTInteger)])
                bind(f'band-{depth}',path);bands.append(dict(role=f'band-{depth}',depth=depth))
            receipt=root/'extract.json';receipt.write_text(json.dumps(dict(status='complete',schema='abt.overture-landcover-extract/v1',source='fresh-raw-parquet',product='base/land_cover',upstreamCommit=aux.geometry.UPSTREAM,sha256=aux.sha(cover),bytes=cover.stat().st_size)))
            bathy_receipt=root/'bathy.json';bathy_receipt.write_text(json.dumps(dict(status='complete')))
            bind('overture_extract',cover);bind('overture_extract_receipt',receipt);bind('bathymetry_receipt',bathy_receipt)
            request=dict(schema='bst.abt220.auxiliary-request/v1',output=str(root/'out'),inputs=pins,bathymetry=bands,
                         max_component_vertices=100000,workers=2,max_in_flight_bytes=51200000)
            result=aux.prepare(request)
            self.assertEqual('complete',result['status'])
            self.assertEqual(2,result['parameters']['workers'])
            self.assertEqual(51200000,result['parameters']['max_in_flight_bytes'])
            self.assertEqual({'builtup_polygon','landcover_small_polygon','bathymetry_polygon'},{r['layer'] for r in result['outputs']})
            self.assertTrue(all(r['rows']>0 for r in result['outputs']))
            self.assertTrue((root/'out/prepared.json').is_file())
            request['output']=str(root/'recovered')
            request['ingest_receipt']=aux.ingest_pin(root/'out/urban-ingest.json')
            with patch.object(aux.geometry,'urban_open',side_effect=AssertionError('completed ingest repeated')):
                recovered=aux.prepare(request)
            self.assertEqual([r['rows'] for r in result['outputs']],[r['rows'] for r in recovered['outputs']])
            original=list(aux.read_rows(root/'out/builtup_polygon.gpkg'))
            resumed=list(aux.read_rows(root/'recovered/builtup_polygon.gpkg'))
            self.assertEqual([aux.to_wkb(r.pop('geometry')) for r in original],
                             [aux.to_wkb(r.pop('geometry')) for r in resumed])
            self.assertEqual(original,resumed)
            receipt.write_text('{}');request['output']=str(root/'bad')
            with self.assertRaisesRegex(ValueError,'identity'):aux.prepare(request)
            self.assertFalse((root/'bad/prepared.json').exists())


if __name__=='__main__':unittest.main()
