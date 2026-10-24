"""Raw oracle subsets must retain original CSV/TSV records and reject source drift."""
import hashlib
import importlib.util
from pathlib import Path
import tempfile
import unittest
import json
import os
import sys
import types
from unittest.mock import patch

ROOT=Path(__file__).resolve().parents[2]
spec=importlib.util.spec_from_file_location('hydro_case',ROOT/'scripts/prepare-hydrographic-oracle-case.py')
case=importlib.util.module_from_spec(spec);spec.loader.exec_module(case)

class HydrographicCaseTest(unittest.TestCase):
    def test_versioned_outputs_allow_fresh_data_paths_but_cannot_escape_the_workspace_data_roots(self):
        spec=importlib.util.spec_from_file_location('production_hydro_paths',ROOT/'scripts/prepare-hydrographic.py');production=importlib.util.module_from_spec(spec);spec.loader.exec_module(production)
        self.assertEqual((ROOT/'test-data/prepared/adapters/hydrographic-label').resolve(),production.adapter_folder())
        self.assertEqual((ROOT/'test-output/hydro-v2').resolve(),production.adapter_folder(override=ROOT/'test-output/hydro-v2'))
        with self.assertRaisesRegex(ValueError,'must remain'):production.adapter_folder(override=ROOT/'outside-output')
        with self.assertRaisesRegex(ValueError,'must remain'):production.adapter_folder(region='../../../../outside-output')

    def test_production_usgs_projection_matches_frozen_original_mvt_longitudes(self):
        spec=importlib.util.spec_from_file_location('production_hydro_test',ROOT/'scripts/prepare-hydrographic.py');production=importlib.util.module_from_spec(spec);spec.loader.exec_module(production)
        import duckdb
        p=ROOT/'src/test/resources/fixtures/hydrographic-wrapped-native.json';meta=json.loads(p.with_suffix('.metadata.json').read_text());self.assertEqual(meta['fixtureSha256'],case.sha(p));fixture=json.loads(p.read_text())
        self.assertEqual(json.loads((ROOT/'config/abt-export-tools.json').read_text())['tippecanoeCommit'],fixture['tippecanoeCommit'])
        con=duckdb.connect()
        try:
            expression=production.source_longitude_sql('longitude','usgs_domestic_names')
            positives=0
            for row in fixture['cases']:
                source=row['source'];longitude=float(source['prim_long_dec']);actual=con.execute('SELECT '+expression+' FROM (SELECT ? AS longitude)',[longitude]).fetchone()[0]
                if not row['nativeInstances']:continue
                positives+=1
                for instance in row['nativeInstances']:
                    x=instance['geometry'][0][0][0];z=instance['z'];extent=instance['extent'];expected=(instance['x']+x/extent)/2**z*360-180
                    self.assertLessEqual(abs(actual-expected),360/(2**z*extent)/2+360/2**32,source['feature_name'])
            self.assertEqual(5,positives)
            for value in [None,float('nan'),float('inf'),-float('inf')]:
                actual=con.execute('SELECT '+expression+' FROM (SELECT ? AS longitude)',[value]).fetchone()[0]
                self.assertTrue(actual is None if value is None else not __import__('math').isfinite(actual),'Invalid coordinates must remain invalid for the final source audit')
        finally:con.close()

    def test_native_case_checks_manifest_member_hashes_budget_and_path_before_database_creation(self):
        native_spec=importlib.util.spec_from_file_location('native_hydro',ROOT/'scripts/wsl/run-hydrographic-oracle.py')
        native=importlib.util.module_from_spec(native_spec)
        with patch.dict(sys.modules,{'pwd':types.ModuleType('pwd')} if os.name=='nt' else {}):native_spec.loader.exec_module(native)
        with tempfile.TemporaryDirectory() as directory:
            p=Path(directory);files=[]
            for name in ['usgs','nga','natural_earth']:
                f=p/(name+'.data');f.write_bytes(name.encode());files.append({'id':name,'filename':f.name,'bytes':f.stat().st_size,'sha256':case.sha(f)})
            record={'kind':'original-abt-hydrographic-case-v1','status':'complete','targetAbtCommit':'frozen','files':files}
            manifest={'targetAbtCommit':'frozen','resourceLimits':{'inputBytes':100}}
            def publish():
                (p/'case.json').write_text(json.dumps(record));return case.sha(p/'case.json')
            expected=publish();native.validate_case(p,manifest,expected)
            with self.assertRaisesRegex(ValueError,'manifest differs'):native.validate_case(p,manifest,'0'*64)
            (p/files[0]['filename']).write_bytes(b'changed')
            with self.assertRaisesRegex(ValueError,'bytes differ'):native.validate_case(p,manifest,expected)
            (p/files[0]['filename']).write_bytes(b'usgs');manifest['resourceLimits']['inputBytes']=1
            with self.assertRaisesRegex(ValueError,'admission differs'):native.validate_case(p,manifest,expected)
            manifest['resourceLimits']['inputBytes']=100;record['files'][0]['filename']='../outside.data';expected=publish()
            with self.assertRaisesRegex(ValueError,'escapes input'):native.validate_case(p,manifest,expected)

    def test_unicode_quoted_delimiters_newlines_and_crlf_survive_exactly(self):
        content='id|name|longitude\r\n1|"Å|Lake\r\nsecond line"|-179.5\r\n2|ordinary|12\r\n'.encode('utf-8')
        with tempfile.TemporaryDirectory() as directory:
            p=Path(directory)/'source.txt';p.write_bytes(content);rows=list(case.raw_records(p,'|'))
            self.assertEqual(content,b''.join(raw for _,raw in rows))
            self.assertEqual('Å|Lake\r\nsecond line',rows[1][0]['name'])
            expected=hashlib.sha256(content).hexdigest();case.verify(p,expected)
            p.write_bytes(content+b'changed')
            with self.assertRaisesRegex(ValueError,'source differs'):case.verify(p,expected)

    def test_geographic_selection_keeps_all_rows_in_coordinate_groups_before_eligibility(self):
        areas=[{'id':'test','comparisonBounds':[-180,-1,-179,1]}]
        for name,nt in [('Conventional','C'),('Native','N'),('Variant','V'),('','D')]:
            self.assertEqual(['test'],case.inside({'long_dd':'180.5','lat_dd':'0','name':name,'nt':nt},'long_dd','lat_dd',areas))
        self.assertEqual([],case.inside({'long_dd':'170','lat_dd':'0'},'long_dd','lat_dd',areas))

if __name__=='__main__':unittest.main()
