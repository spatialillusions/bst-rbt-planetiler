"""Native complete-family filtering must retain every mapping and outside member."""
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
class LandcoverSourceTest(unittest.TestCase):
    def test_all_mapping_values_and_complete_inner_outer_members_survive(self):
        import osmium
        binary=ROOT/'.tools/geo/Library/bin/osmium.exe'
        mapping=next(row['mapping'] for row in json.loads((ROOT/'config/osm-area-rules.json').read_text()) if row['table']=='landcover_polygon')
        with tempfile.TemporaryDirectory(prefix='landcover-source-',dir=ROOT/'test-output') as temporary:
            root=Path(temporary);nodes=[];ways=[];expected=set();node_id=1
            def add_way(identity,key=None,value=None):
                nonlocal node_id
                refs=[];offset=identity*.001
                for x,y in [(10+offset,10),(10+offset+.0001,10),(10+offset+.0001,10.0001),(10+offset,10.0001)]:
                    nodes.append(f'<node id="{node_id}" lon="{x}" lat="{y}" version="1"/>');refs.append(node_id);node_id+=1
                refs.append(refs[0]);tags=f'<tag k="{key}" v="{value}"/>' if key else ''
                ways.append(f'<way id="{identity}" version="1">'+''.join(f'<nd ref="{ref}"/>' for ref in refs)+tags+'</way>')
            identity=100
            for key,values in sorted(mapping.items()):
                for value in values:
                    add_way(identity,key,value);expected.add(identity);identity+=1
            add_way(900);add_way(901);expected.update([900,901])
            add_way(999,'highway','service')
            relation='<relation id="500" version="1"><member type="way" ref="900" role="outer"/><member type="way" ref="901" role="inner"/><tag k="type" v="multipolygon"/><tag k="natural" v="forest"/></relation>'
            xml=root/'parent.osm';source=root/'parent.osm.pbf';output=root/'selected.osm.pbf';work=root/'work';catalog=root/'catalog.json'
            xml.write_text('<osm version="0.6">'+''.join(nodes+ways)+relation+'</osm>',encoding='utf-8');catalog.write_text('{"entries":[]}',encoding='utf-8')
            subprocess.run([str(binary),'cat',str(xml),'-o',str(source)],check=True,capture_output=True,creationflags=subprocess.CREATE_NO_WINDOW)
            command=[sys.executable,str(ROOT/'scripts/prepare-independent-osm.py'),'--family','landcover','--input',str(source),'--output',str(output),'--work-directory',str(work),'--source-catalog',str(catalog),'--maximum-output-gib','.01','--maximum-context-gib','.01','--reserve-free-gib','0','--additional-reserved-gib','0']
            result=subprocess.run(command,cwd=ROOT,capture_output=True,timeout=60,creationflags=subprocess.CREATE_NO_WINDOW)
            self.assertEqual(0,result.returncode,result.stdout.decode()+result.stderr.decode())
            actual=set();relations=set()
            for obj in osmium.FileProcessor(str(output)):
                if isinstance(obj,osmium.osm.Way):actual.add(obj.id)
                elif isinstance(obj,osmium.osm.Relation):relations.add(obj.id)
            self.assertEqual(expected,actual);self.assertEqual({500},relations)
            state=json.loads(Path(str(output)+'.source.json').read_text())
            self.assertEqual('complete-parent-input',state['sourceSelection']['contextScope'])
            self.assertEqual({'landcover_label','landcover_polygon'},set(state['sourceSelection']['completeLayers']))
            self.assertEqual(0,state['areaMembers']['missingIgnoredWayMembers']);self.assertEqual(0,state['areaMembers']['missingRequiredWayMembers'])

if __name__=='__main__':unittest.main()
