"""Exact multipart source selection and closed output identity regressions."""
import importlib.util
from contextlib import redirect_stdout
import io
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/'scripts'))
spec=importlib.util.spec_from_file_location('matched_inputs',ROOT/'scripts/prepare-matched-inputs.py')
flow=importlib.util.module_from_spec(spec)
spec.loader.exec_module(flow)


class ExactGeometryTests(unittest.TestCase):
    def setUp(self):
        self.temporary=tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root=Path(self.temporary.name).resolve()
        self.geometry=dict(type='Polygon',coordinates=[[[0,0],[4,0],[4,3],[0,3],[0,0]],
                                                       [[1,1],[1,2],[2,2],[2,1],[1,1]]])
        self.path=self.root/'region.geojson'
        self.path.write_text(json.dumps(dict(type='Feature',properties={},geometry=self.geometry)))
        self.region=dict(id='fixture',bounds=[0,0,4,3],geometry=self.geometry,geometry_source=flow.pin(self.path))

    def test_legacy_rectangle_remains_supported(self):
        self.assertIsNone(flow.selected_geometry(dict(bounds=[0,0,4,3])))
        sql=flow.regional_predicate('geometry',[0,0,4,3])
        self.assertIn('ST_MakeEnvelope',sql)

    def test_exact_polygon_requires_same_pinned_geometry_and_bounds(self):
        self.assertEqual(11,flow.selected_geometry(self.region).area)
        reordered=dict(self.geometry,coordinates=[list(reversed(ring)) for ring in self.geometry['coordinates']])
        self.assertEqual(11,flow.selected_geometry(dict(self.region,geometry=reordered)).area)
        for field,value in [('bounds',[0,0,5,3]),('geometry',dict(type='Point',coordinates=[0,0]))]:
            with self.subTest(field=field),self.assertRaises(ValueError):
                flow.selected_geometry(dict(self.region,**{field:value}))
        self.path.write_text('{}')
        with self.assertRaisesRegex(ValueError,'changed'):
            flow.selected_geometry(self.region)

    def test_closed_output_digest_is_reused_and_mutation_rejected(self):
        path=self.root/'selected.parquet';path.write_bytes(b'closed selected payload')
        row=flow.output_pin(path)
        self.assertEqual(path.stat().st_size,row['source_stamp']['size'])
        with patch.object(flow,'sha',side_effect=AssertionError('No repeated payload digest')):
            self.assertEqual(row,flow.checkpoint_pin(row))
        path.write_bytes(b'changed')
        with self.assertRaisesRegex(ValueError,'identity changed'):
            flow.checkpoint_pin(row)

    def test_explicit_duckdb_thread_budget_is_bounded_and_legacy_default_remains_valid(self):
        plan=dict(schema='bst.abt220.neutral-input-plan/v1',output=str(self.root/'stage'),regions=[self.region],
                  limits=dict(maximum_bytes=1024,maximum_seconds=60,duckdb_memory_bytes=1024**3,reserve_free_gib=700))
        flow.validate(plan)
        for threads in [1,16,64]:
            flow.validate(dict(plan,limits=dict(plan['limits'],duckdb_threads=threads)))
        for threads in [0,-1,65,True,1.5]:
            with self.subTest(threads=threads),self.assertRaisesRegex(ValueError,'DuckDB threads'):
                flow.validate(dict(plan,limits=dict(plan['limits'],duckdb_threads=threads)))

    def test_actual_spatial_predicate_preserves_holes_and_whole_intersecting_footprints(self):
        try:
            import duckdb
        except ImportError:
            self.skipTest('DuckDB integration runtime unavailable')
        extension=Path.home()/'.duckdb/extensions'/('v'+duckdb.__version__)/'windows_amd64/spatial.duckdb_extension'
        if not extension.exists():self.skipTest('Installed pinned spatial extension unavailable')
        with duckdb.connect(config=dict(autoinstall_known_extensions=False,autoload_known_extensions=False)) as con:
            con.load_extension(str(extension))
            con.execute("CREATE TABLE footprints(id INTEGER, geometry GEOMETRY)")
            con.execute("INSERT INTO footprints VALUES (1,ST_GeomFromText('POINT (0.5 0.5)'))," 
                        "(2,ST_GeomFromText('POINT (1.5 1.5)')),(3,ST_GeomFromText('POINT (5 1)'))," 
                        "(4,ST_GeomFromText('POLYGON ((3.5 0.5,4.5 0.5,4.5 1,3.5 1,3.5 0.5))'))")
            predicate=flow.regional_predicate('geometry',self.region['bounds'],self.geometry)
            rows=con.execute('SELECT id,ST_AsText(geometry) FROM footprints WHERE '+predicate+' ORDER BY id').fetchall()
            self.assertEqual([1,4],[row[0] for row in rows])
            self.assertIn('4.5',rows[1][1])

    def test_actual_stage_selects_polygon_buildings_landcover_and_graph_once(self):
        import duckdb
        tool=Path(os.environ.get('OSMIUM_BIN','missing-osmium'))
        extension=Path.home()/'.duckdb/extensions'/('v'+duckdb.__version__)/'windows_amd64/spatial.duckdb_extension'
        if not tool.exists() or not extension.exists():self.skipTest('Installed regional integration dependencies unavailable')
        xml=self.root/'source.osm';planet=self.root/'source.osm.pbf'
        xml.write_text('<osm version="0.6"><node id="1" lat="0.5" lon="0.5"/>'
                       '<node id="2" lat="1.5" lon="1.5"/><node id="3" lat="1" lon="5"/></osm>')
        subprocess.run([str(tool),'cat',str(xml),'-o',str(planet)],check=True,capture_output=True,timeout=10)
        receipt=self.root/'planet.json'
        receipt.write_text(json.dumps(dict(status='verified-planet-source',path=str(planet),size=planet.stat().st_size,
            sha256=flow.sha(planet),source_stamp=flow.identity(planet),validation=dict(full_parse=True))))
        buildings=self.root/'buildings.parquet';landcover=self.root/'landcover.parquet'
        with duckdb.connect(config=dict(autoinstall_known_extensions=False,autoload_known_extensions=False)) as con:
            con.load_extension(str(extension))
            con.execute("CREATE TABLE raw(id INTEGER, geometry BLOB)")
            con.execute("INSERT INTO raw VALUES "
                        "(1,ST_AsWKB(ST_GeomFromText('POLYGON ((0.2 0.2,0.4 0.2,0.4 0.4,0.2 0.4,0.2 0.2))'))),"
                        "(2,ST_AsWKB(ST_GeomFromText('POLYGON ((1.2 1.2,1.4 1.2,1.4 1.4,1.2 1.4,1.2 1.2))'))),"
                        "(3,ST_AsWKB(ST_GeomFromText('POLYGON ((3.8 0.2,4.3 0.2,4.3 0.4,3.8 0.4,3.8 0.2))')))")
            con.execute('COPY raw TO '+flow.literal(buildings)+' (FORMAT PARQUET)')
            con.execute("COPY (SELECT 'grass' subtype,struct_pack(min_zoom := 8,max_zoom := 7) cartography,geometry FROM raw) TO "+flow.literal(landcover)+' (FORMAT PARQUET)')
        plan=dict(schema='bst.abt220.neutral-input-plan/v1',run_id='exact-fixture',output=str(self.root/'stage'),
            regions=[self.region],parent_planet_receipt=flow.pin(receipt),osmium=flow.pin(tool),
            buildings=[flow.pin(buildings)],landcover=[flow.pin(landcover)],overture_release='fixture',
            spatial_extension=str(extension),limits=dict(maximum_bytes=16*1024**2,maximum_seconds=60,
                duckdb_memory_bytes=2*1024**3,duckdb_threads=16,reserve_free_gib=700))
        flow.validate(plan)
        with redirect_stdout(io.StringIO()):
            result=flow.stage(plan)
        self.assertEqual('complete',result['status'])
        manifest=flow.read(result['regions'][0]['path'])
        self.assertEqual(self.geometry,manifest['geometry'])
        self.assertIn('source_stamp',manifest['graph_osm'])
        with duckdb.connect(config=dict(autoinstall_known_extensions=False,autoload_known_extensions=False)) as con:
            self.assertEqual([(1,),(3,)],con.execute('SELECT id FROM read_parquet('+flow.literal(manifest['buildings']['path'])+') ORDER BY id').fetchall())
        for key in ['osm','graph_osm']:
            text=subprocess.run([str(tool),'cat',manifest[key]['path'],'-f','osm'],check=True,capture_output=True,text=True,timeout=10).stdout
            self.assertIn('<node id="1"',text)
            self.assertNotIn('<node id="2"',text)
            self.assertNotIn('<node id="3"',text)
        with redirect_stdout(io.StringIO()):
            repeated=flow.stage(plan,resume=True)
        self.assertEqual('complete',repeated['status'])
        self.assertTrue(all(row['reused'] for row in repeated['commands']))


if __name__=='__main__':unittest.main()
