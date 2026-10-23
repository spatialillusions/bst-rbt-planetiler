"""Independent cemetery scope, full-member retention, recovery and refusal tests."""
import copy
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
spec=importlib.util.spec_from_file_location('rbt_independent_osm',ROOT/'scripts/prepare-independent-osm.py')
family=importlib.util.module_from_spec(spec);spec.loader.exec_module(family)

class IndependentFamilyScopeTest(unittest.TestCase):
    def test_recipe_cannot_claim_other_layers_or_omit_any_cemetery_key(self):
        config=family.read(ROOT/'config/independent-osm-families.json');rules=ROOT/'config/osm-area-rules.json'
        self.assertEqual({'cemetery_polygon','cemetery_label'},set(family.family_recipe('cemeteries',config,rules)['completeLayers']))
        for changed in ['filter','layer','mapping','scope']:
            bad=copy.deepcopy(config);recipe=bad['families']['cemeteries']
            if changed=='filter':recipe['filters'].remove('nwr/cemetery')
            elif changed=='layer':recipe['completeLayers'].append('road_line')
            elif changed=='mapping':recipe['areaRulesSha256']='0'*64
            else:recipe['contextScope']='cropped-shard'
            with self.assertRaises(ValueError):family.family_recipe('cemeteries',bad,rules)
        with self.assertRaises(ValueError):family.family_recipe('roads',config,rules)

    def test_landcover_filters_cover_every_pinned_mapping_value_and_scope_is_fixed(self):
        config=family.read(ROOT/'config/independent-osm-families.json');rules=ROOT/'config/osm-area-rules.json'
        recipe=family.family_recipe('landcover',config,rules)
        mapping=next(row['mapping'] for row in family.read(rules) if row['table']=='landcover_polygon')
        self.assertEqual({key:set(values) for key,values in mapping.items()},{rule.split('/')[1].split('=')[0]:set(rule.split('=')[1].split(',')) for rule in recipe['filters']})
        self.assertEqual((4,13),(recipe['minzoom'],recipe['maxzoom']))
        self.assertEqual({'landcover_polygon','landcover_label'},set(recipe['completeLayers']))
        for key,value in [('mappingTable','water_polygon'),('completeLayers',['landcover_polygon']),('contextScope','cropped'),('minzoom',9),('maxzoom',12),('filters',[])]:
            bad=copy.deepcopy(config);bad['families']['landcover'][key]=value
            with self.assertRaises(ValueError):family.family_recipe('landcover',bad,rules)

@unittest.skipUnless(os.name=='nt' and importlib.util.find_spec('osmium'),'Windows pinned GIS environment')
class IndependentCemeteryFilteringTest(unittest.TestCase):
    def test_complete_parts_scope_cache_recovery_corruption_and_capacity(self):
        import osmium
        binary=ROOT/'.tools/geo/Library/bin/osmium.exe'
        with tempfile.TemporaryDirectory(prefix='cemetery-family-fixture-',dir=ROOT/'test-output') as temporary:
            root=Path(temporary);self.assertTrue(root.resolve().is_relative_to((ROOT/'test-output').resolve()))
            source=root/'source.osm.pbf';output=root/'cemeteries.osm.pbf';work=root/'work';catalog=root/'catalog.json';catalog.write_text('{"entries":[]}',encoding='utf-8')
            nodes=''.join(f'<node id="{i}" lat="{10+i*.001}" lon="{10+i*.002}" version="1"/>' for i in range(1,17))
            def way(id,refs,tags=''):return f'<way id="{id}" version="1">'+''.join(f'<nd ref="{r}"/>' for r in refs)+tags+'</way>'
            body=nodes+way(100,[1,2,3,4,1],'<tag k="cemetery" v="GrAvEyArD"/>')+way(101,[5,6,7,8,5],'<tag k="memorial" v="graveyard"/>')+way(102,[9,10,11,12,9])+way(103,[13,14,15,16,13])+way(104,[1,2],'<tag k="highway" v="service"/>')
            body+='<relation id="500" version="1"><member type="way" ref="102" role="outer"/><member type="way" ref="103" role="inner"/><tag k="type" v="multipolygon"/><tag k="landuse" v="cemetery"/></relation>'
            xml=root/'source.osm';xml.write_text('<osm version="0.6">'+body+'</osm>',encoding='utf-8')
            subprocess.run([str(binary),'cat',str(xml),'-o',str(source)],check=True,capture_output=True,creationflags=subprocess.CREATE_NO_WINDOW)
            command=[sys.executable,str(ROOT/'scripts/prepare-independent-osm.py'),'--family','cemeteries','--input',str(source),'--output',str(output),'--work-directory',str(work),'--maximum-output-gib','.01','--maximum-context-gib','.01','--reserve-free-gib','0','--additional-reserved-gib','0','--source-catalog',str(catalog)]
            def run(extra=()):return subprocess.run(command+list(extra),capture_output=True,creationflags=subprocess.CREATE_NO_WINDOW)
            result=run();self.assertEqual(0,result.returncode,result.stderr.decode())
            ids={'n':set(),'w':set(),'r':set()}
            for item in osmium.FileProcessor(str(output)):
                ids['n' if isinstance(item,osmium.osm.Node) else 'w' if isinstance(item,osmium.osm.Way) else 'r'].add(item.id)
            self.assertEqual({*range(1,17)},ids['n']);self.assertEqual({100,101,102,103},ids['w']);self.assertEqual({500},ids['r'])
            manifest=Path(str(output)+'.source.json');state=family.read(manifest)
            self.assertEqual(['cemetery_polygon','cemetery_label'],state['sourceSelection']['completeLayers']);self.assertEqual('complete-parent-input',state['sourceSelection']['contextScope'])
            self.assertEqual(0,state['areaMembers']['missingRequiredWayMembers']);self.assertEqual(0,state['areaMembers']['missingIgnoredWayMembers'])
            manifest.rename(work/'completed.source.json');Path(str(output)+'.area-check.json').unlink()
            recovered=run();self.assertEqual(0,recovered.returncode,recovered.stderr.decode());self.assertIn(b'CACHED',recovered.stdout);self.assertTrue(manifest.exists());self.assertTrue(Path(str(output)+'.area-check.json').exists())
            with patch.object(sys,'argv',command[1:]+['--output',str(root/'no-space.osm.pbf'),'--work-directory',str(root/'no-space')]),patch.object(family.shutil,'disk_usage',return_value=shutil.disk_usage(root)._replace(free=0)):
                with self.assertRaisesRegex(RuntimeError,'capacity preflight'):family.main()
            self.assertFalse((root/'no-space.osm.pbf').exists())
            content=output.read_bytes();output.write_bytes(content[:-1]+bytes([content[-1]^1]))
            self.assertNotEqual(0,run().returncode)

if __name__=='__main__':unittest.main()
