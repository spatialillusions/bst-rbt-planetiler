"""Negative completeness cases for the native dam-only preparation boundary."""
import importlib.util
import contextlib
import io
import json
import os
import shutil
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

ROOT=Path(__file__).resolve().parents[2]
spec=importlib.util.spec_from_file_location('rbt_dam_targets',ROOT/'scripts/prepare-dam-targets.py')
dam=importlib.util.module_from_spec(spec);spec.loader.exec_module(dam)

class DamTargetCompletenessTest(unittest.TestCase):
    def test_verified_planet_receipt_reuses_digest_for_exact_identity(self):
        with tempfile.TemporaryDirectory() as directory:
            source=(Path(directory)/'planet.osm.pbf').resolve()
            source.write_bytes(b'fixture')
            info=source.stat()
            receipt=dict(status='verified-planet-source',path=str(source),size=info.st_size,sha256='a'*64,
                validation=dict(full_parse=True),source_stamp=dict(device=info.st_dev,inode=info.st_ino,size=info.st_size,mtime_ns=info.st_mtime_ns))
            manifest=Path(str(source)+'.source.json')
            manifest.write_text(json.dumps(receipt))
            with patch.object(dam,'sha',side_effect=AssertionError('Verified planet must not be rehashed')):
                self.assertEqual('a'*64,dam.parent_source_digest(source)[1])
                source.write_bytes(b'changed fixture')
                with self.assertRaisesRegex(ValueError,'provenance'):
                    dam.parent_source_digest(source)

    def test_complete_parent_receipt_still_checks_payload_hash(self):
        with tempfile.TemporaryDirectory() as directory:
            source=(Path(directory)/'extract.osm.pbf').resolve()
            source.write_bytes(b'fixture')
            manifest=Path(str(source)+'.source.json')
            manifest.write_text(json.dumps(dict(status='complete',bytes=source.stat().st_size,sha256=dam.sha(source))))
            self.assertEqual(dam.sha(source),dam.parent_source_digest(source)[1])
            source.write_bytes(b'changed')
            with self.assertRaisesRegex(ValueError,'provenance'):
                dam.parent_source_digest(source)

    def reports(self):
        return ({'status':'complete','inputSha256':'a','missingRequiredWayMembers':0,'missingIgnoredWayMembers':0},
                {'status':'complete','inputSha256':'a','missingRequiredWayMembers':0})
    def test_complete_members_are_accepted(self):
        dam.verify_member_reports(*self.reports(),'a')
    def test_missing_inner_or_required_river_references_reject_publication(self):
        for index,key in [(0,'missingIgnoredWayMembers'),(0,'missingRequiredWayMembers'),(1,'missingRequiredWayMembers')]:
            reports=self.reports();reports[index][key]=1
            with self.assertRaises(ValueError):dam.verify_member_reports(*reports,'a')

    def test_stale_or_incomplete_reports_reject_publication(self):
        for index,key,value in [(0,'inputSha256','b'),(1,'status','incomplete')]:
            reports=self.reports();reports[index][key]=value
            with self.assertRaises(ValueError):dam.verify_member_reports(*reports,'a')

@unittest.skipUnless(os.name=='nt' and importlib.util.find_spec('osmium'),'Windows pinned GIS environment')
class DamTargetNativeFilteringTest(unittest.TestCase):
    def test_water_key_multipolygon_holes_cache_and_capacity(self):
        import osmium
        binary=Path(shutil.which('osmium')).with_suffix('.exe')
        with tempfile.TemporaryDirectory(prefix='dam-target-fixture-',dir=ROOT/'test-output') as temporary:
            root=Path(temporary);xml=root/'source.osm';source=root/'source.osm.pbf';output=root/'targets.osm.pbf';work=root/'work'
            coords=[(40,40),(41,40),(41,41),(40,41),(40.2,40.2),(40.4,40.2),(40.4,40.4),(40.2,40.4),(42,42),(42.1,42.1),(-20,-20),(-19,-19)]
            body=''.join(f'<node id="{i}" lon="{x}" lat="{y}" version="1"/>' for i,(x,y) in enumerate(coords,1))
            body+='<node id="20" lon="43" lat="43" version="1"><tag k="water" v="flood_gate"/></node><node id="30" lon="44" lat="44" version="1"><tag k="place" v="city"/></node>'
            def way(i,refs,tags=''):return f'<way id="{i}" version="1">'+''.join(f'<nd ref="{r}"/>' for r in refs)+tags+'</way>'
            body+=way(100,[1,2,3,4,1])+way(101,[5,6,7,8,5])+way(102,[9,10],'<tag k="water" v="weir"/>')+way(103,[11,12],'<tag k="highway" v="service"/><tag k="surface" v="asphalt"/>')
            body+='<relation id="500" version="1"><member type="way" ref="100" role="outer"/><member type="way" ref="101" role="inner"/><tag k="type" v="multipolygon"/><tag k="water" v="dam"/></relation>'
            xml.write_text('<osm version="0.6">'+body+'</osm>',encoding='utf-8')
            subprocess.run([str(binary),'cat',str(xml),'-o',str(source)],check=True,capture_output=True,creationflags=subprocess.CREATE_NO_WINDOW)
            command=[str(ROOT/'scripts/prepare-dam-targets.py'),'--input',str(source),'--output',str(output),'--work-directory',str(work),'--maximum-output-gib','.01','--maximum-context-gib','.01','--reserve-free-gib','0']
            def run(extra=()):
                captured=io.StringIO()
                # The fixture has no concurrent catalog acquisition. Keep this
                # smoke test independent of the developer's 535 large downloads.
                with patch.object(sys,'argv',command+list(extra)),patch.object(dam.base,'pending_download_bytes',return_value=0),contextlib.redirect_stdout(captured):dam.main()
                return captured.getvalue()
            run()
            nodes=set();ways=set();relations=set()
            for element in osmium.FileProcessor(str(output)):
                (nodes if isinstance(element,osmium.osm.Node) else ways if isinstance(element,osmium.osm.Way) else relations).add(element.id)
            self.assertEqual({*range(1,11),20},nodes);self.assertEqual({100,101,102},ways);self.assertEqual({500},relations)
            receipt=json.loads(Path(str(output)+'.source.json').read_text(encoding='utf-8-sig'))
            self.assertEqual('complete',receipt['areaMembers']['status']);self.assertEqual(0,receipt['areaMembers']['missingIgnoredWayMembers']);self.assertEqual([],receipt['sourceSelection']['completeLayers'])
            self.assertIn('CACHED',run())
            with patch.object(dam.shutil,'disk_usage',return_value=shutil.disk_usage(root)._replace(free=0)):
                with self.assertRaisesRegex(RuntimeError,'capacity preflight'):run(['--output',str(root/'no-space.osm.pbf'),'--work-directory',str(root/'no-space')])
            self.assertFalse((root/'no-space.osm.pbf').exists())
if __name__=='__main__':unittest.main()
