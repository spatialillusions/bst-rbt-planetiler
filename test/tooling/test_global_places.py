"""Tiny native global-filter workflow; no planet or external downloads required."""
import importlib.util
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[2]

@unittest.skipUnless(os.name=='nt' and importlib.util.find_spec('osmium'),'Windows pinned GIS environment')
class GlobalPlaceFiltering(unittest.TestCase):
    def test_mapping_superset_preserves_island_references_and_rejects_corrupt_cache(self):
        import osmium
        binary=next((ROOT/'.tools/geo').rglob('osmium.exe'))
        environment=os.environ.copy();environment['PATH']=str(binary.parent)+os.pathsep+environment.get('PATH','')
        (ROOT/'test-output').mkdir(exist_ok=True)
        with tempfile.TemporaryDirectory(prefix='global-place-fixture-',dir=ROOT/'test-output') as temporary:
            root=Path(temporary);self.assertTrue(root.resolve().is_relative_to((ROOT/'test-output').resolve()))
            xml=root/'source.osm';source=root/'source.osm.pbf';output=root/'filtered.osm.pbf';work=root/'work'
            nodes='<node id="1" lat="1" lon="1" version="1"><tag k="place" v="city"/><tag k="name" v="City"/></node><node id="2" lat="2" lon="2" version="1"><tag k="place" v="village"/><tag k="name" v="Village"/></node><node id="3" lat="3" lon="3" version="1"><tag k="place" v="island"/><tag k="name" v="Node island"/></node>'
            for i in list(range(10,18))+[30,31]:nodes+=f'<node id="{i}" lat="{i/10}" lon="{i/10}" version="1"/>'
            body=nodes+'<way id="20" version="1"><nd ref="10"/><nd ref="11"/><nd ref="12"/><nd ref="13"/><nd ref="10"/><tag k="place" v="island"/><tag k="name" v="Way island"/></way><way id="21" version="1"><nd ref="14"/><nd ref="15"/><nd ref="16"/><nd ref="17"/><nd ref="14"/></way><way id="40" version="1"><nd ref="30"/><nd ref="31"/><tag k="highway" v="primary"/></way><relation id="51" version="1"><member type="way" ref="21" role="outer"/><tag k="type" v="multipolygon"/><tag k="place" v="islet"/><tag k="name" v="Relation islet"/></relation>'
            xml.write_text('<osm version="0.6">'+body+'</osm>',encoding='utf-8')
            subprocess.run([str(binary),'cat',str(xml),'-o',str(source)],env=environment,check=True,capture_output=True,creationflags=subprocess.CREATE_NO_WINDOW)
            command=[sys.executable,str(ROOT/'scripts/prepare-global-places.py'),'--input',str(source),'--output',str(output),'--work-directory',str(work)]
            def run():return subprocess.run(command,cwd=ROOT,env=environment,capture_output=True,timeout=40,creationflags=subprocess.CREATE_NO_WINDOW)
            first=run();self.assertEqual(0,first.returncode,first.stdout.decode()+first.stderr.decode())
            state=json.loads(Path(str(output)+'.source.json').read_text(encoding='utf-8'))
            self.assertEqual('complete',state['status']);self.assertEqual('complete',state['nodeReferences']);self.assertEqual(0,state['mappedAreaRelationReferences']['missingRequiredWayMembers'])
            self.assertEqual(11,state['fileInfo']['data']['count']['nodes']);self.assertEqual(2,state['fileInfo']['data']['count']['ways'])
            class Inspect(osmium.SimpleHandler):
                def __init__(self):super().__init__();self.nodes=set();self.ways=set();self.relations=set()
                def node(self,item):self.nodes.add(item.id)
                def way(self,item):self.ways.add(item.id)
                def relation(self,item):self.relations.add(item.id)
            observed=Inspect();observed.apply_file(str(output))
            self.assertEqual({1,2,3,*range(10,18)},observed.nodes);self.assertEqual({20,21},observed.ways);self.assertEqual({51},observed.relations)
            second=run();self.assertEqual(0,second.returncode,second.stderr.decode());self.assertIn(b'CACHED',second.stdout)
            original=output.read_bytes();output.write_bytes(original[:-1]+bytes([original[-1]^1]))
            corrupt=run();self.assertNotEqual(0,corrupt.returncode);self.assertIn(b'Existing output has different/unverified provenance',corrupt.stderr)

if __name__=='__main__':unittest.main()
