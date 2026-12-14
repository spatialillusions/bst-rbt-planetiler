"""Reference runner pin and plan controls without regional production."""
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
from types import SimpleNamespace

SCRIPT = Path(__file__).resolve().parents[1] / 'scripts/wsl/run-abt220-reference.py'
SPEC = importlib.util.spec_from_file_location('abt220_reference', SCRIPT)
runner = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(runner)


class ReferencePlanTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.root = Path(self.temporary.name)
        runner.VERIFIED.clear()

    def tearDown(self):
        self.temporary.cleanup()

    def test_qualified_unchanged_pin_is_read_once(self):
        source = self.root / 'input'
        source.write_bytes(b'qualified input')
        selected = runner.pin(source)
        with patch.object(runner, 'digest', wraps=runner.digest) as digest:
            self.assertEqual(source.resolve(), runner.checked(selected))
            runner.checked(selected)
            self.assertEqual(1, digest.call_count)

    def test_replaced_input_rejects_cached_proof(self):
        source = self.root / 'input'
        source.write_bytes(b'original')
        selected = runner.pin(source)
        runner.checked(selected)
        replacement = self.root / 'replacement'
        replacement.write_bytes(b'changed!')
        replacement.replace(source)
        with self.assertRaisesRegex(ValueError, 'Pinned file differs'):
            runner.checked(selected)

    def test_changed_expected_digest_cannot_reuse_cache(self):
        source = self.root / 'input'
        source.write_bytes(b'original')
        selected = runner.pin(source)
        runner.checked(selected)
        with self.assertRaisesRegex(ValueError, 'Pinned file differs'):
            runner.checked({**selected, 'sha256': '0' * 64})

    def test_wrong_revision_and_unbounded_regions_reject_before_tools(self):
        plan = self.root / 'plan.json'
        for bounds in [[0, 0, 180, 80], [1, 1, 0, 0], [0, float('nan'), 1, 1]]:
            plan.write_text(json.dumps(dict(schema=runner.SCHEMA, upstream_commit=runner.COMMIT, bounds=bounds)))
            with self.assertRaisesRegex(ValueError, 'Reference bounds'):
                runner.load_plan(plan)
        plan.write_text(json.dumps(dict(schema=runner.SCHEMA, upstream_commit='old')))
        with self.assertRaisesRegex(ValueError, 'pinned ABT'):
            runner.load_plan(plan)

    def test_upstream_base_factory_retains_transport_adapter_and_all_other_arguments(self):
        class BaseLayer:
            model_fields=('layer_id','ogr_export_filename')
            def __init__(self,**values):
                self.__dict__.update(values)
            @classmethod
            def from_dict(cls,values):
                return BaseLayer(**values)
            def tippecanoe_cmd_for(self,output):
                return ['tippecanoe','--coalesce','--output',str(output),str(self.ogr_export_filename)]
        source=self.root/'mixed.fgb';target=self.root/'mixed.geojsonseq'
        cls=runner.reference_tile_layer(BaseLayer,{str(source):dict(path=str(target))})
        layer=cls.from_dict(dict(layer_id='fixture',ogr_export_filename=source))
        self.assertIsInstance(layer,cls)
        self.assertEqual(['tippecanoe','--coalesce','--output','output.mbtiles',str(target)],
                         layer.tippecanoe_cmd_for(Path('output.mbtiles')))

    def test_flatgeobuf_transport_omits_only_null_properties(self):
        geometry={'type':'GeometryCollection','geometries':[
            {'type':'Point','coordinates':[12.123456789012345,54.98765432109876]},
            {'type':'LineString','coordinates':[[0,0],[1,1]]}]}
        feature=dict(type='Feature',id=9007199254740993,geometry=geometry,
            properties=dict(missing_number=None,missing_string=None,zero=0,flag=False,
                            empty='',identifier=9007199254740993,number=1.2345678901234567))
        encoded,omitted=runner.flatgeobuf_json_record(json.dumps(feature).encode())
        actual=json.loads(encoded)
        self.assertEqual(2,omitted)
        self.assertEqual(geometry,actual['geometry'])
        self.assertNotIn('id',actual)
        self.assertEqual({key:value for key,value in feature['properties'].items() if value is not None},actual['properties'])

    def test_flatgeobuf_transport_rejects_nonfeatures(self):
        with self.assertRaisesRegex(ValueError,'GDAL GeoJSON feature'):
            runner.flatgeobuf_json_record(b'{"type":"FeatureCollection","features":[]}')

    def building_reuse_fixture(self,passed=True):
        output=self.root/'building.mbtiles';output.write_bytes(b'accepted original building export')
        selected=runner.pin(output)
        prior=self.root/'accepted.json';prior.write_text(json.dumps(dict(
            status='passed' if passed else 'failed',database_stopped=True,
            layers=[dict(layer=str(i)) for i in range(62)]+[
                dict(layer='building_polygon',status='exported',output=selected)])))
        unit=self.root/'unit.json';unit.write_text('{"status":"passed","cgroup_closed":true}')
        checkpoint=self.root/'reexport.json';checkpoint.write_text(json.dumps(dict(
            reexport_existing_reference=True,completed_reference_result=runner.pin(prior),
            building_export=selected,unit_result=runner.pin(unit))))
        return dict(cartography_resume=runner.pin(checkpoint)),output

    def test_reexport_reuses_exact_completed_building_archive(self):
        plan,output=self.building_reuse_fixture()
        self.assertEqual(output.resolve(strict=True),runner.completed_building_export(plan))

    def test_reexport_rejects_incomplete_reference_and_changed_buildings(self):
        plan,output=self.building_reuse_fixture(passed=False)
        with self.assertRaisesRegex(ValueError,'complete accepted original reference'):
            runner.completed_building_export(plan)

    def test_reexport_rejects_replaced_building_archive(self):
        plan,output=self.building_reuse_fixture()
        output.write_bytes(b'changed building export')
        with self.assertRaisesRegex(ValueError,'Pinned file differs'):
            runner.completed_building_export(plan)

    def recovery_fixture(self):
        database=self.root/'database';database.mkdir()
        (database/'PG_VERSION').write_text('18')
        (database/'data').write_text('closed fixture')
        export=self.root/'layer.json';export.write_text('{"layer_id":"empty_layer"}')
        sql=self.root/'001_fixture.sql'
        schema=SimpleNamespace(carto_sql_layers=[sql],export_layers=[export])
        plan={"workspace":str(self.root)}
        original=self.root/'plan.json';original.write_text(json.dumps(plan))
        result=self.root/'result.json';result.write_text(json.dumps(dict(database_stopped=True,
            cartographic_sql=[dict(script=sql.name,status='SUCCESS')],layers=[dict(layer='empty_layer',
            configuration=runner.pin(export),status='empty',features=0)])))
        unit=self.root/'unit.json';unit.write_text('{"cgroup_closed":true}')
        files=[dict(path=str(p.relative_to(database)),bytes=p.stat().st_size,mtime_ns=p.stat().st_mtime_ns)
               for p in reversed(sorted(database.iterdir()))]
        checkpoint=self.root/'checkpoint.json';checkpoint.write_text(json.dumps(dict(
            schema='bst.abt220.closed-database-cartography/v1',plan=runner.pin(original),
            result=runner.pin(result),unit_result=runner.pin(unit),control=runner.pin(database/'PG_VERSION'),
            database_files=files)))
        return dict(plan,cartography_resume=runner.pin(checkpoint)),schema

    def test_completed_sql_and_empty_export_resume_with_order_independent_metadata(self):
        plan,schema=self.recovery_fixture()
        runs=runner.resume_cartography(plan,self.root,schema)
        self.assertEqual([dict(script='001_fixture.sql',status='SUCCESS')],runs)

    def test_closed_database_file_change_rejects_resume(self):
        plan,schema=self.recovery_fixture()
        (self.root/'database/data').write_text('changed closed database')
        with self.assertRaisesRegex(ValueError,'database file identities changed'):
            runner.resume_cartography(plan,self.root,schema)

    def test_resume_input_selection_change_rejects(self):
        plan,schema=self.recovery_fixture();plan['bounds']=[0,0,1,1]
        with self.assertRaisesRegex(ValueError,'preserve every original input'):
            runner.resume_cartography(plan,self.root,schema)

    def finalization_fixture(self,error=None,closed=True):
        control=self.root/'database/global/pg_control';control.parent.mkdir(parents=True);control.write_bytes(b'owned control')
        output=self.root/'reference.mbtiles';output.write_bytes(b'closed original numerical output')
        plan={"workspace":str(self.root)}
        original=self.root/'original-plan.json';original.write_text(json.dumps(plan))
        expected="ValueError('Pinned source changed during reference execution: "+str(control)+"')"
        result=self.root/'historical-result.json';result.write_text(json.dumps(dict(status='passed',
            error=error or expected,database_stopped=True,layers=[dict(layer=str(i)) for i in range(63)],
            cartographic_sql=[dict(script=str(i),status='SUCCESS') for i in range(36)],
            readiness=dict(upstream_files=[]),output=runner.pin(output),completed_utc='2026-11-14T00:00:00Z')))
        unit=self.root/'unit.json';unit.write_text(json.dumps(dict(status='failed',cgroup_closed=closed)))
        checkpoint=self.root/'finalization.json';checkpoint.write_text(json.dumps(dict(
            schema='bst.abt220.closed-reference-finalization/v1',plan=runner.pin(original),
            result=runner.pin(result),unit_result=runner.pin(unit),mutable_control_path=str(control))))
        return dict(plan,finalize_reference=runner.pin(checkpoint)),dict(upstream_files=[])

    def test_known_control_classification_finalizes_without_numerical_output_changes(self):
        plan,ready=self.finalization_fixture()
        before=(self.root/'reference.mbtiles').read_bytes()
        runner.finalize_reference(plan,self.root,ready)
        result=json.loads((self.root/'result.json').read_text())
        self.assertEqual('passed',result['status'])
        self.assertNotIn('error',result)
        self.assertFalse(result['finalization_numerical_work_executed'])
        self.assertEqual(before,(self.root/'reference.mbtiles').read_bytes())

    def test_other_reference_errors_and_live_units_cannot_be_finalized(self):
        plan,ready=self.finalization_fixture(error='unrelated numerical failure')
        with self.assertRaisesRegex(ValueError,'exact owned-control classification'):
            runner.finalize_reference(plan,self.root,ready)

    def test_workspace_outside_metadata_mount_rejects(self):
        plan = self.root / 'plan.json'
        plan.write_text(json.dumps(dict(schema=runner.SCHEMA, upstream_commit=runner.COMMIT,
                                        bounds=[0, 0, 1, 1], workspace='/home/example/reference')))
        with self.assertRaisesRegex(ValueError, 'D Temp workspace'):
            runner.load_plan(plan)


if __name__ == '__main__':
    unittest.main()
