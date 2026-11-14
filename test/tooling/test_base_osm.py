"""Native base prefilter, bounded contexts and publication recovery on tiny synthetic OSM."""
import importlib.util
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
def load(name,file):
    spec=importlib.util.spec_from_file_location(name,ROOT/'scripts'/file);module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module);return module

@unittest.skipUnless(os.name=='nt' and importlib.util.find_spec('osmium'),'Windows pinned GIS environment')
class BaseOsmFiltering(unittest.TestCase):
    def test_dependencies_complete_contexts_reuse_corruption_and_capacity(self):
        import osmium
        binary=next((ROOT/'.tools/geo').rglob('osmium.exe'));environment=os.environ.copy();environment['PATH']=str(binary.parent)+os.pathsep+environment.get('PATH','')
        (ROOT/'test-output').mkdir(exist_ok=True)
        with tempfile.TemporaryDirectory(prefix='base-osm-fixture-',dir=ROOT/'test-output') as temporary:
            root=Path(temporary);self.assertTrue(root.resolve().is_relative_to((ROOT/'test-output').resolve()))
            xml=root/'source.osm';source=root/'source.osm.pbf';output=root/'base.osm.pbf';work=root/'work';catalog=root/'catalog.json'
            nodes='<node id="1" lat="1" lon="1" version="1"><tag k="place" v="city"/><tag k="name" v="City"/></node>'
            for i in [2,3,4,*range(10,30)]:nodes+=f'<node id="{i}" lat="{i/10}" lon="{i/10}" version="1"/>'
            def way(i,refs,tags=''):return f'<way id="{i}" version="1">'+''.join(f'<nd ref="{r}"/>' for r in refs)+tags+'</way>'
            body=nodes+way(100,[10,11,12,13,10],'<tag k="building" v="yes"/>')+way(101,[14,15,16,17,14],'<tag k="building" v="yes"/><tag k="tower:type" v="radar"/>')+way(102,[18,19,20,21,18],'<tag k="building" v="yes"/><tag k="man_made" v="water_tower"/>')+way(200,[3,4],'<tag k="highway" v="primary"/>')+way(300,[22,23])+way(400,[24,25],'<tag k="waterway" v="river"/>')+way(500,[26,27,28,29,26])
            body+='<relation id="500" version="1"><member type="way" ref="200" role=""/><member type="way" ref="300" role=""/><tag k="type" v="route"/><tag k="route" v="road"/><tag k="network" v="fixture"/></relation><relation id="600" version="1"><member type="way" ref="400" role="main_stream"/><tag k="type" v="waterway"/><tag k="waterway" v="river"/></relation><relation id="700" version="1"><member type="way" ref="500" role="outer"/><tag k="type" v="multipolygon"/><tag k="place" v="island"/><tag k="name" v="Island"/></relation>'
            xml.write_text('<osm version="0.6">'+body+'</osm>',encoding='utf-8');catalog.write_text(json.dumps({'entries':[]}),encoding='utf-8')
            subprocess.run([str(binary),'cat',str(xml),'-o',str(source)],env=environment,check=True,capture_output=True,creationflags=subprocess.CREATE_NO_WINDOW)
            command=[sys.executable,str(ROOT/'scripts/prepare-base-osm.py'),'--input',str(source),'--output',str(output),'--work-directory',str(work),'--maximum-output-gib','.01','--maximum-context-gib','.01','--reserve-free-gib','0','--source-catalog',str(catalog)]
            def run(extra=[]):return subprocess.run(command+extra,cwd=ROOT,env=environment,capture_output=True,timeout=50,creationflags=subprocess.CREATE_NO_WINDOW)
            first=run();self.assertEqual(0,first.returncode,first.stdout.decode()+first.stderr.decode())
            state=json.loads(Path(str(output)+'.source.json').read_text(encoding='utf-8'));self.assertEqual('complete',state['status']);self.assertEqual(63,len(state['sourceSelection']['completeLayers']))
            self.assertEqual(19,state['fileInfo']['data']['count']['nodes']);self.assertEqual(6,state['fileInfo']['data']['count']['ways'])
            self.assertEqual(1,state['waterwayRelationReferences']['requiredWayMembers']);self.assertEqual(0,state['waterwayRelationReferences']['missingRequiredWayMembers'])
            class Inspect(osmium.SimpleHandler):
                def __init__(self):super().__init__();self.ways=set()
                def way(self,w):self.ways.add(w.id)
            seen=Inspect();seen.apply_file(str(output));self.assertEqual({101,102,200,300,400,500},seen.ways)
            # Recover a publication interrupted after data/pending manifest, before final sidecars.
            manifest=Path(str(output)+'.source.json');manifest.rename(Path(str(manifest)+'.pending'));Path(str(output)+'.river-check.json').unlink()
            second=run();self.assertEqual(0,second.returncode,second.stderr.decode());self.assertIn(b'CACHED',second.stdout);self.assertTrue(manifest.exists());self.assertTrue(Path(str(output)+'.river-check.json').exists())
            bounded=load('bounded_context','check-osm-context.py');old_area=load('old_area','check-osm-areas.py');old_river=load('old_river','check-osm-rivers.py')
            area,river=bounded.check(output,root/'checker');a=old_area.check(output);r=old_river.check(output)
            for key in ['status','areaRelations','ways','missingRequiredWayMembers','missingIgnoredWayMembers','examples']:self.assertEqual(a[key],area[key])
            for key in ['status','ways','matchedRelations','requiredWayMembers','missingRequiredWayMembers','missingRelations','examples']:self.assertEqual(r[key],river[key])
            missing=root/'missing.osm.pbf';subprocess.run([str(binary),'removeid',str(output),'w400','w500','-o',str(missing)],env=environment,check=True,capture_output=True,creationflags=subprocess.CREATE_NO_WINDOW)
            area,river=bounded.check(missing,root/'checker-missing');self.assertEqual('incomplete',area['status']);self.assertEqual(1,area['missingRequiredWayMembers']);self.assertEqual(1,river['missingRequiredWayMembers']);self.assertEqual(1,river['missingRelationsCount'])
            self.assertEqual([{'relation':700,'way':500,'role':'outer'}],area['examples']);self.assertEqual([{'relation':600,'way':400,'role':'main_stream'}],river['examples'])
            corrupted=output.read_bytes();output.write_bytes(corrupted[:-1]+bytes([corrupted[-1]^1]));self.assertNotEqual(0,run().returncode)
            # Simulate exhausted storage independently of the host's disk size.
            base=load('base_capacity','prepare-base-osm.py')
            with patch.object(sys,'argv',command[1:]+['--output',str(root/'no-capacity.osm.pbf'),'--work-directory',str(root/'no-capacity')]),patch.object(base.shutil,'disk_usage',return_value=shutil.disk_usage(root)._replace(free=0)):
                with self.assertRaisesRegex(RuntimeError,'Capacity preflight failed'):base.main()
            self.assertFalse((root/'no-capacity.osm.pbf').exists())

if __name__=='__main__':unittest.main()
