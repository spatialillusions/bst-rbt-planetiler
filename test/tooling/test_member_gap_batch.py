"""Area/waterway gap semantics, original metadata and actual native recovery."""
from collections import Counter
import copy
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/'scripts'))
from lib import member_gap_inventory as gap


class MemberInventoryTest(unittest.TestCase):
    def test_exit_one_without_completed_scan_is_not_proof_of_original_absence(self):
        native={'stage':'dependencies','exitCode':1}
        log='[ 0:00] Closing input file...\nMissing way IDs: 30\n[ 0:00] Done.\n'
        self.assertEqual({30},gap.original_missing_ways(native,log,{20,30},{20}))
        for changed in [log.replace('Done.','Read error'),log.replace('30','40'),log.replace('Closing input file...','Read error')]:
            with self.assertRaises(ValueError):gap.original_missing_ways(native,changed,{20,30},{20})

    def test_typed_roles_mappings_duplicates_and_shared_way_inventory(self):
        relations={100:{'tags':[('type','multipolygon'),('landuse','forest')],
                        'members':[('w',20,'inner'),('w',20,'inner'),('r',50,'outer')]},
                   101:{'tags':[('type','boundary'),('landuse','forest')],'members':[('w',20,'outer')]},
                   200:{'tags':[('type','route'),('waterway','river')],
                        'members':[('w',10,'main_stream'),('w',20,''),('w',30,'main_stream'),('w',40,'tributary')]}}
        required,refs=gap.required(relations,[{'mapping':{'landuse':['forest']}}],{'mapping':{'waterway':['river']}})
        self.assertEqual({10,20,30},refs)
        expected={'area':Counter({(100,20,'inner'):2,(101,20,'outer'):1}),
                  'waterway':Counter({(200,20,''):1,(200,30,'main_stream'):1})}
        self.assertEqual({20,30},gap.reproduce(required,{10},expected))
        for kind in expected:
            changed=copy.deepcopy(expected);changed[kind].clear()
            with self.assertRaisesRegex(ValueError,'differ from audited'):gap.reproduce(required,{10},changed)

    def test_truncated_or_different_source_examples_never_count_as_complete(self):
        report={'status':'incomplete','missingRequiredWayMembers':1,'examples':[{'relation':100,'way':20,'role':'outer'}],
                'inputSha256':'source','inputBytes':100,'checker':'disk-bounded-merge-v1','checkerSha256':'checker','areaRulesSha256':'area'}
        river={**report,'status':'complete','missingRequiredWayMembers':0,'examples':[],'ruleSha256':'river','missingRelationsCount':0,'missingRelations':[]}
        self.assertEqual(Counter({(100,20,'outer'):1}),gap.examples(report,river,'source',100,'checker','area','river')['area'])
        for field,value in [('missingRequiredWayMembers',51),('inputSha256','other'),('inputBytes',101),('checkerSha256','other')]:
            changed={**report,field:value}
            with self.assertRaisesRegex(ValueError,'uncapped same-source'):gap.examples(changed,river,'source',100,'checker','area','river')

    def test_supervisor_command_kind_io_and_inputs_are_bound(self):
        base=ROOT/'test-output/base';work=ROOT/'test-output/work';recipe=ROOT/'config/europe-validation.json'
        command=list(map(str,[ROOT/'.tools/geo/python.exe',ROOT/'scripts/diagnose-country-members-batched.py','--base-work',base,'--config',recipe,'--work-directory',work]))
        receipt={'kind':'country-member-gap-batch-v2','execution':{'ioThreads':16,'requestedIoThreads':'auto','hardware':{'effectiveCpuCount':20},
                 'environment':{'OSMIUM_POOL_THREADS':'16','OSMIUM_USE_POOL_THREADS_FOR_PBF_PARSING':'true'}}}
        gap.verify_recovery_command(command,ROOT,base,recipe,work,receipt)
        for item in ['kind','execution']:
            changed=copy.deepcopy(receipt);changed.pop(item)
            with self.assertRaises(ValueError):gap.verify_recovery_command(command,ROOT,base,recipe,work,changed)
        changed=copy.deepcopy(receipt);changed['execution']['hardware']['effectiveCpuCount']=4
        with self.assertRaisesRegex(ValueError,'request/hardware'):gap.verify_recovery_command(command,ROOT,base,recipe,work,changed)
        for index,value in [(1,ROOT/'scripts/other.py'),(3,work),(5,work)]:
            changed=list(command);changed[index]=str(value)
            with self.assertRaises(ValueError):gap.verify_recovery_command(changed,ROOT,base,recipe,work,receipt)
        legacy=list(command);legacy[1]=str(ROOT/'scripts/diagnose-country-member-gaps.py')
        gap.verify_recovery_command(legacy,ROOT,base,recipe,work,{})
        with self.assertRaises(ValueError):gap.verify_recovery_command(legacy,ROOT,base,recipe,work,receipt)


@unittest.skipUnless(os.name=='nt','Qualified Windows native supervisor/runtime')
class NativeBatchedGapTest(unittest.TestCase):
    def call(self,command,success=True):
        result=subprocess.run(list(map(str,command)),cwd=ROOT,capture_output=True,timeout=140)
        self.assertEqual(success,result.returncode==0,result.stderr.decode(errors='replace')[-3000:])
        return result

    def fixture(self,folder,missing_in_parent=False,different_version=False):
        base=folder/'base';base.mkdir();parent=folder/'parent.osm';partial=folder/'partial.osm'
        nodes=['<node id="'+str(i)+'" version="1" lon="'+str(i/10)+'" lat="0"><tag k="name" v="node '+str(i)+'"/></node>' for i in range(1,7)]
        first='<way id="10" version="2"><nd ref="1"/><nd ref="2"/><tag k="waterway" v="river"/></way>'
        second='<way id="20" version="3"><nd ref="3"/><nd ref="4"/><nd ref="3"/><tag k="name" v="outside area"/></way>'
        third='<way id="30" version="4"><nd ref="5"/><nd ref="6"/><tag k="waterway" v="river"/></way>'
        relations='''<relation id="100" version="5"><member type="way" ref="20" role="inner"/><member type="way" ref="20" role="inner"/><tag k="type" v="multipolygon"/><tag k="landuse" v="forest"/></relation>
<relation id="101" version="6"><member type="way" ref="20" role="outer"/><tag k="type" v="boundary"/><tag k="landuse" v="forest"/></relation>
<relation id="200" version="7"><member type="way" ref="10" role="main_stream"/><member type="way" ref="20" role=""/><member type="way" ref="30" role="main_stream"/><member type="way" ref="40" role="tributary"/><tag k="type" v="route"/><tag k="waterway" v="river"/></relation>'''
        parent.write_text('<osm version="0.6">'+''.join(nodes)+first+second+('' if missing_in_parent else third)+relations+'</osm>')
        selected=relations.replace('id="100" version="5"','id="100" version="6"') if different_version else relations
        partial.write_text('<osm version="0.6">'+''.join(nodes[:3])+first+selected+'</osm>')
        source=base/'country.staging.osm.pbf'
        self.call([ROOT/'.tools/geo/Library/bin/osmium.exe','cat',partial,'-o',source])
        self.call([sys.executable,ROOT/'scripts/check-osm-context.py',source,'--work-directory',base/'context','--maximum-database-gib','.1'],False)
        digest=hashlib.sha256(source.read_bytes()).hexdigest()
        (base/'extraction.complete.json').write_text(json.dumps({'status':'verified-native-extraction','sha256':digest,'bytes':source.stat().st_size,'artifacts':[]}))
        recipe=folder/'recipe.json';recipe.write_text(json.dumps({'input':parent.relative_to(ROOT).as_posix(),'inputBytes':parent.stat().st_size,'inputSha256':hashlib.sha256(parent.read_bytes()).hexdigest()}))
        return base,recipe,source

    def recover(self,folder,base,recipe):
        work=folder/'diagnostic'
        command=[sys.executable,ROOT/'scripts/run-windows-memory-bounded.py','--memory-mib','512','--seconds','120','--receipt',folder/'resource.json','--',
                 sys.executable,ROOT/'scripts/diagnose-country-members-batched.py','--base-work',base,'--config',recipe,'--work-directory',work]
        return work,command

    def test_actual_native_mixed_area_waterway_recovery_preserves_complete_objects(self):
        import osmium
        with tempfile.TemporaryDirectory(dir=ROOT/'test-output',prefix='member-batch-') as temporary:
            folder=Path(temporary);base,recipe,source=self.fixture(folder);before=source.read_bytes()
            work,command=self.recover(folder,base,recipe);self.call(command)
            report=json.loads((work/'diagnostic.json').read_text());detail=json.loads((work/'missing-inventory.json').read_text())
            self.assertEqual((2,3,2),(report['missingWays'],detail['areaMemberOccurrences'],detail['waterwayMemberOccurrences']))
            self.assertEqual(3,len(detail['relations']));self.assertEqual({'nodes':1,'ways':0},json.loads((work/'supplement-overlap.json').read_text())['identicalOverlap'])
            ways=[(obj.id,obj.version,dict(obj.tags),[node.ref for node in obj.nodes]) for obj in osmium.FileProcessor(report['path'],entities=osmium.osm.WAY)]
            self.assertEqual([(20,3,{'name':'outside area'},[3,4,3]),(30,4,{'waterway':'river'},[5,6])],ways)
            nodes=[(obj.id,dict(obj.tags)) for obj in osmium.FileProcessor(report['path'],entities=osmium.osm.NODE)]
            self.assertEqual([(i,{'name':'node '+str(i)}) for i in range(3,7)],nodes)
            self.assertEqual(before,source.read_bytes())
            self.assertTrue((work/'parent-relations.stdout.log').exists())
            self.assertFalse((work/'100-parent.opl').exists())

    def test_original_dangling_way_cannot_publish_a_complete_supplement(self):
        with tempfile.TemporaryDirectory(dir=ROOT/'test-output',prefix='member-batch-dangling-') as temporary:
            folder=Path(temporary);base,recipe,source=self.fixture(folder,True)
            work,command=self.recover(folder,base,recipe);result=self.call(command,False)
            self.assertFalse((work/'diagnostic.json').exists())
            self.assertIn(b'Original planet lacks required ways',result.stderr)
            self.assertEqual([30],json.loads((work/'parent-missing-ways.json').read_text())['missingWays'])

    def test_same_relation_id_with_changed_version_rejects_before_dependency_recovery(self):
        with tempfile.TemporaryDirectory(dir=ROOT/'test-output',prefix='member-batch-version-') as temporary:
            folder=Path(temporary);base,recipe,source=self.fixture(folder,different_version=True)
            work,command=self.recover(folder,base,recipe);result=self.call(command,False)
            self.assertIn(b'relation metadata/tags/member order differ',result.stderr)
            self.assertFalse((work/'missing-dependencies.osm.pbf').exists())


if __name__=='__main__':unittest.main()
