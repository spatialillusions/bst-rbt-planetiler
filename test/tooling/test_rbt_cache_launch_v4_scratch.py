import copy,json
from pathlib import Path
import sys,tempfile,unittest
from unittest.mock import patch
sys.path.insert(0,str(Path(__file__).resolve().parents[2]/'scripts'))
from lib import rbt_cache_launch_v4 as launch


class NodeScratchRecipeTest(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory();self.root=Path(self.tmp.name).resolve()
        (self.root/'test-output').mkdir();self.profile=self.root/'profile.jar';self.profile.write_bytes(b'profile')
        self.source=self.root/'source.pbf';self.source.write_bytes(b'input');self.work=self.root/'test-output/build'
        self.node_tmp=tempfile.TemporaryDirectory();self.nodes=Path(self.node_tmp.name).resolve()/'fresh-nodes'
        self.doc={'schema':'rbt-cache-launch-v4','profile':{'path':str(self.profile),'sha256':sorted(launch.PROFILES)[0]},
            'sourceMode':'osm-path','input':{'path':str(self.source),'sha256':launch.sha(self.source)},
            'workRoot':str(self.work),'options':{'layers':'park_polygon','threads':'4'},'sources':{},'additionalPins':[],
            'nodeMap':'sparsearray','heapMiB':1024,'memoryMiB':4096,'seconds':120,
            'minimumFreeBytes':8*launch.GIB,'maximumWorkBytes':2*launch.GIB,
            'jvmPolicy':'off','nodeScratch':{'root':str(self.nodes),'minimumFreeBytes':64*launch.GIB,'maximumBytes':64*launch.GIB}}
        self.patch=patch.object(launch,'ROOT',self.root);self.patch.start()
    def tearDown(self):self.patch.stop();self.tmp.cleanup();self.node_tmp.cleanup()

    def test_separate_node_path_is_constructed_and_work_spools_stay_in_work(self):
        recipe=launch.parse_request(self.doc);args=launch.command(recipe,self.root/'java',self.root/'sdk')
        self.assertIn('--temp-nodes='+str(self.nodes/'node.db'),args)
        self.assertIn('--tmpdir='+str(self.work/'planetiler'),args)
        self.assertIn('--geometry-repair-directory='+str(self.work/'native'),args)
        self.assertEqual([self.nodes/'node.db'],launch.admitted_node_files(recipe))
        recipe['nodeMap']='sortedtable'
        self.assertEqual(64,len(launch.admitted_node_files(recipe)))
        self.assertIn(self.nodes/'node.db/values',launch.admitted_node_files(recipe))

    def test_none_keeps_default_storage_location(self):
        doc=copy.deepcopy(self.doc);doc['nodeScratch']=None;recipe=launch.parse_request(doc)
        self.assertFalse(any(a.startswith('--temp-nodes') for a in launch.command(recipe,self.root/'java',self.root/'sdk')))
        self.assertEqual([self.work/'planetiler/node.db'],launch.admitted_node_files(recipe))

    def test_scratch_cannot_write_into_repository_source_directories(self):
        for path in (self.root/'vendor/new-nodes',self.root/'src/new-nodes'):
            doc=copy.deepcopy(self.doc);doc['nodeScratch']['root']=str(path)
            with self.assertRaises(ValueError):launch.parse_request(doc)

    def test_caller_cannot_override_temp_nodes_or_admitted_paths(self):
        for field in ('temp-nodes','tmpdir','output'):
            doc=copy.deepcopy(self.doc);doc['options'][field]='old-input'
            with self.assertRaises(ValueError):launch.parse_request(doc)
        doc=copy.deepcopy(self.doc);doc['admittedNodeFiles']=['old-input']
        with self.assertRaises(ValueError):launch.parse_request(doc)

    def test_existing_root_or_work_overlap_or_input_overlap_reject(self):
        for path in (self.root,self.work,self.work/'nodes',self.work.parent,self.source.parent):
            doc=copy.deepcopy(self.doc);doc['nodeScratch']['root']=str(path)
            with self.assertRaises(ValueError):launch.parse_request(doc)

    def test_relative_missing_extra_fields_and_bad_node_budgets_reject(self):
        for change in ({'root':'relative'},{'minimumFreeBytes':True},{'minimumFreeBytes':8*launch.GIB-1},
                       {'maximumBytes':0},{'maximumBytes':True},{'extra':1}):
            doc=copy.deepcopy(self.doc);doc['nodeScratch'].update(change)
            with self.assertRaises(ValueError):launch.parse_request(doc)
        doc=copy.deepcopy(self.doc);del doc['nodeScratch']['root']
        with self.assertRaises(ValueError):launch.parse_request(doc)

    def test_additional_input_under_node_root_rejects_before_writing(self):
        # A supplied pin already exists, hence its containing scratch cannot be
        # fresh. Test rejects without changing that consumed file.
        self.nodes.mkdir();data=self.nodes/'input';data.write_bytes(b'keep')
        doc=copy.deepcopy(self.doc);doc['additionalPins']=[{'path':str(data),'sha256':launch.sha(data)}]
        with self.assertRaises(ValueError):launch.parse_request(doc)
        self.assertEqual(b'keep',data.read_bytes())

    def test_reviewed_core_budget_options_are_forwarded_but_unknown_paths_reject(self):
        doc=copy.deepcopy(self.doc);doc['options'].update(region='global',**{'max-join-records':'200000000','max-dam-dependency-records':'10000000'})
        recipe=launch.parse_request(doc);args=launch.command(recipe,self.root/'java',self.root/'sdk')
        self.assertIn('--max-join-records=200000000',args)
        doc['options']['osm-mapping']='unapproved'
        with self.assertRaises(ValueError):launch.parse_request(doc)


class VolumeAdmissionTest(unittest.TestCase):
    def roots(self):
        return [{'role':'work','path':'first','maximum':60,'minimumFree':8},
                {'role':'nodes','path':'second','maximum':50,'minimumFree':16}]
    def test_shared_volume_sums_peak_bytes_and_uses_larger_floor(self):
        plan=launch.volume_plan(self.roots(),identity=lambda p:{'volume':'SAME','mount':'root'},free=lambda p:126)
        self.assertEqual(1,len(plan));row=plan['same']
        self.assertEqual((110,16), (row['maximumBytes'],row['minimumFreeBytes']))

    def test_shared_volume_rejects_even_when_each_root_individually_fits(self):
        with self.assertRaises(RuntimeError):
            launch.volume_plan(self.roots(),identity=lambda p:{'volume':'same'},free=lambda p:125)

    def test_separate_volumes_admit_independently_and_do_not_share_free_bytes(self):
        plan=launch.volume_plan(self.roots(),identity=lambda p:{'volume':p},free=lambda p:68 if p=='first' else 66)
        self.assertEqual(2,len(plan))
        with self.assertRaises(RuntimeError):
            launch.volume_plan(self.roots(),identity=lambda p:{'volume':p},free=lambda p:1000 if p=='first' else 65)

    def test_volume_id_case_and_different_alias_names_cannot_double_count_space(self):
        with self.assertRaises(RuntimeError):
            launch.volume_plan(self.roots(),identity=lambda p:{'volume':'VOL' if p=='first' else 'vol','mount':p},free=lambda p:100)

    def test_lowest_free_snapshot_is_used_for_same_volume(self):
        with self.assertRaises(RuntimeError):
            launch.volume_plan(self.roots(),identity=lambda p:{'volume':'same'},free=lambda p:1000 if p=='first' else 120)


if __name__=='__main__':unittest.main()
