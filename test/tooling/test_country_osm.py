"""Country extraction must preserve required members and reject stale provenance."""
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[2];sys.path.insert(0,str(ROOT/'scripts'))
from lib.country_osm import input_identity,load_spec,verify_members


class CountryIdentityTest(unittest.TestCase):
    def test_cached_parent_requires_the_same_resolved_file_size_and_timestamp(self):
        with tempfile.TemporaryDirectory(dir=ROOT/'test-output',prefix='country-identity-') as tmp:
            source=Path(tmp)/'source.osm';source.write_bytes(b'frozen original source');digest=hashlib.sha256(source.read_bytes()).hexdigest();before=source.stat()
            cache=Path(str(source)+'.sha256.json');record={'status':'complete','path':str(source),'bytes':before.st_size,'mtimeNs':before.st_mtime_ns,'sha256':digest};cache.write_text(json.dumps(record),encoding='utf-8')
            self.assertEqual('matching-verified-checksum-cache',input_identity(source,digest,before.st_size)['verification'])
            record['path']=str(source.with_name('different.osm'));cache.write_text(json.dumps(record),encoding='utf-8')
            self.assertEqual('full-sha256',input_identity(source,digest,before.st_size)['verification'])
            with self.assertRaises(ValueError):input_identity(source,'0'*64,before.st_size)
            self.assertEqual(b'frozen original source',source.read_bytes())

    def test_member_reports_cannot_waive_missing_or_differently_hashed_required_graphs(self):
        good={'status':'complete','inputSha256':'data','missingRequiredWayMembers':0}
        verify_members(good,good,'data')
        for key,value in [('status','incomplete'),('inputSha256','other'),('missingRequiredWayMembers',1)]:
            bad=dict(good);bad[key]=value
            with self.assertRaises(ValueError):verify_members(bad,good,'data')


@unittest.skipUnless(os.name=='nt','Windows native extraction/resource tier')
class CountryNativeTest(unittest.TestCase):
    def test_actual_smart_extraction_completes_area_and_waterway_and_rejects_bad_cache(self):
        import osmium
        with tempfile.TemporaryDirectory(dir=ROOT/'test-output',prefix='country-native-') as tmp:
            directory=Path(tmp);source=directory/'original.osm';outline=directory/'outline.geojson'
            source.write_text('''<osm version="0.6" generator="country-proof">
<node id="1" lon="0" lat="0"/><node id="2" lon="0.2" lat="0"/><node id="3" lon="0.2" lat="0.2"/><node id="4" lon="0" lat="0.2"/><node id="5" lon="2" lat="2"/><node id="6" lon="0.01" lat="0.01"/><node id="7" lon="1" lat="0.01"/><node id="8" lon="1" lat="1"/>
<way id="10"><nd ref="1"/><nd ref="2"/></way><way id="11"><nd ref="2"/><nd ref="3"/></way><way id="12"><nd ref="3"/><nd ref="4"/></way><way id="13"><nd ref="4"/><nd ref="1"/></way>
<way id="40"><nd ref="6"/><nd ref="7"/><tag k="waterway" v="stream"/></way><way id="41"><nd ref="7"/><nd ref="8"/><tag k="waterway" v="stream"/></way>
<relation id="20"><member type="way" ref="10" role="outer"/><member type="way" ref="11" role="outer"/><member type="way" ref="12" role="outer"/><member type="way" ref="13" role="outer"/><tag k="type" v="multipolygon"/><tag k="landuse" v="forest"/></relation>
<relation id="31"><member type="way" ref="40" role="main_stream"/><member type="way" ref="41" role="main_stream"/><tag k="type" v="waterway"/><tag k="waterway" v="river"/></relation></osm>''',encoding='utf-8',newline='')
            outline.write_text('{"type":"Polygon","coordinates":[[[-0.02,-0.02],[0.02,-0.02],[0.02,0.02],[-0.02,0.02],[-0.02,-0.02]]]}',encoding='utf-8')
            digest=hashlib.sha256(source.read_bytes()).hexdigest();spec={'formatVersion':1,'kind':'country-validation-osm-v1','id':'country-smoke','input':source.relative_to(ROOT).as_posix(),'inputSha256':digest,'inputBytes':source.stat().st_size,'strategy':'smart','strategyOptions':['types=multipolygon,boundary,waterway'],'processingBounds':[-.1,-.1,.1,.1],'comparisonBounds':[-.05,-.05,.05,.05],'outline':{'path':outline.relative_to(ROOT).as_posix(),'sha256':hashlib.sha256(outline.read_bytes()).hexdigest(),'bounds':[-.02,-.02,.02,.02]},'spatialContext':'processing-bounds-not-global-closure'}
            config=directory/'recipe.json';config.write_text(json.dumps(spec),encoding='utf-8');self.assertEqual('country-smoke',load_spec(config,ROOT)['id'])
            bad=dict(spec,processingBounds=[-.01,-.01,.01,.01]);config.write_text(json.dumps(bad),encoding='utf-8')
            with self.assertRaises(ValueError):load_spec(config,ROOT)
            config.write_text(json.dumps(spec),encoding='utf-8')
            output=directory/'country.osm.pbf';work=directory/'work';args=[sys.executable,str(ROOT/'scripts/prepare-country-osm.py'),'--config',str(config),'--output',str(output),'--work-directory',str(work),'--memory-mib','512','--minimum-host-free-gib','0','--reserve-free-gib','0','--additional-reserved-gib','0','--maximum-output-gib','.1','--maximum-work-gib','.2','--maximum-context-gib','.1','--maximum-seconds','120']
            result=subprocess.run(args,cwd=ROOT,capture_output=True,timeout=140,creationflags=subprocess.CREATE_NO_WINDOW)
            self.assertEqual(0,result.returncode,result.stderr.decode(errors='replace')[-2500:])
            state=json.loads(Path(str(output)+'.source.json').read_text(encoding='utf-8'));self.assertEqual('complete',state['status']);self.assertEqual(digest,state['parentSourceSha256']);self.assertFalse(state['spatialContext']['globalClosureProven'])
            objects={(item.type_str(),item.id) for item in osmium.FileProcessor(str(output))}
            self.assertIn(('w',11),objects);self.assertIn(('w',12),objects);self.assertIn(('w',41),objects);self.assertIn(('n',8),objects);self.assertNotIn(('n',5),objects)
            self.assertEqual(0,state['mappedAreaRelationReferences']['missingRequiredWayMembers']);self.assertEqual(0,state['waterwayRelationReferences']['missingRequiredWayMembers'])
            again=subprocess.run(args,cwd=ROOT,capture_output=True,timeout=30,creationflags=subprocess.CREATE_NO_WINDOW)
            self.assertEqual(0,again.returncode,again.stderr.decode(errors='replace'));self.assertIn(b'CACHED country',again.stdout)
            manifest=Path(str(output)+'.source.json');state['sha256']='0'*64;manifest.write_text(json.dumps(state),encoding='utf-8')
            rejected=subprocess.run(args,cwd=ROOT,capture_output=True,timeout=30,creationflags=subprocess.CREATE_NO_WINDOW)
            self.assertNotEqual(0,rejected.returncode);self.assertIn(b'different/unverified provenance',rejected.stderr)


if __name__=='__main__':unittest.main()
