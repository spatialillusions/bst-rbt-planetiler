import argparse
import copy
import importlib.util
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch
import zipfile
from types import SimpleNamespace

ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/'scripts'))
from lib import graph_keys, core_family

def load(name,filename):
    spec=importlib.util.spec_from_file_location(name,ROOT/'scripts'/filename)
    module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module);return module

family=load('graph_key_parallel_family','build-independent-family-parallel.py')
core=load('graph_key_parallel_core','build-country-core-parallel.py')

class GraphKeyModeTest(unittest.TestCase):
    def test_independent_publication_requires_the_exact_consumed_source_review_policy(self):
        expected='a'*64
        family.verify_source_review_policy({'sourceExceptionConfigSha256':expected},expected)
        for build in [{},{'sourceExceptionConfigSha256':'b'*64},{'sourceExceptionConfigSha256':None}]:
            with self.assertRaisesRegex(ValueError,'source-review policy'):
                family.verify_source_review_policy(build,expected)

    def test_independent_actual_worker_arguments_must_match_resolved_request(self):
        args=SimpleNamespace(threads=16,join_threads=8,finish_render_threads=8,geometry_native_workers=2,job_memory_mib=16384)
        build={'joinThreads':8,'finishRenderThreads':8,'geometryNativeWorkers':2,'commandArguments':[
            '--threads=16','--join-threads=8','--finish-render-threads=8','--geometry-native-workers=2','--geometry-job-memory-mib=16384']}
        family.verify_execution(build,args)
        for argument in build['commandArguments']:
            changed=copy.deepcopy(build);changed['commandArguments'].remove(argument)
            with self.assertRaisesRegex(ValueError,'worker settings'):family.verify_execution(changed,args)

    def test_family_mode_defaults_explicit_command_and_actual_manifest_are_required(self):
        for mode in ['legacy','uniform']:
            parser=argparse.ArgumentParser();family.add_profile_options(parser)
            args=parser.parse_args([] if mode=='legacy' else ['--jts-graph-keys=uniform']);args.family='landcover'
            options=family.profile_options(args)
            self.assertEqual(mode,options['jtsGraphKeys'])
            arguments=family.profile_arguments(options)
            self.assertIn('--jts-graph-keys='+mode,arguments)
            build={**options,'commandArguments':arguments}
            family.verify_profile_options(build,options)
            for field in ['jtsGraphKeys','commandArguments']:
                bad=copy.deepcopy(build);bad.pop(field)
                with self.assertRaises(ValueError):family.verify_profile_options(bad,options)
            bad=copy.deepcopy(build);bad['jtsGraphKeys']='uniform' if mode=='legacy' else 'legacy'
            with self.assertRaises(ValueError):family.verify_profile_options(bad,options)
            bad=copy.deepcopy(build);bad['commandArguments']=['--jts-graph-keys=ignored']
            with self.assertRaises(ValueError):family.verify_profile_options(bad,options)

    def test_core_mode_changes_signature_and_child_command_without_mutating_defaults(self):
        a,b=core.profile_options('legacy'),core.profile_options('uniform')
        self.assertNotEqual(json.dumps(a,sort_keys=True),json.dumps(b,sort_keys=True))
        for mode,options in [('legacy',a),('uniform',b)]:
            self.assertIn('--jts-graph-keys='+mode,core.profile_arguments(options))
        self.assertNotIn('jtsGraphKeys',core.OPTIONS)
        with self.assertRaises(ValueError):core.profile_options('typo')

    def test_dam_legacy_contract_and_mode_separation(self):
        old={'version':'dam-target-envelopes-v1','profileSha256':'same','sourceSha256':'same'}
        self.assertEqual(old,graph_keys.context_identity(old,'legacy'))
        uniform=graph_keys.context_identity(old,'uniform')
        self.assertEqual('dam-target-envelopes-v2',uniform['version'])
        self.assertEqual('uniform',uniform['jtsGraphKeys'])
        self.assertNotEqual(old,uniform)
        with tempfile.TemporaryDirectory() as temporary:
            path=Path(temporary)/'context.sqlite';path.write_bytes(b'context')
            state={'status':'complete','identity':old,'bytes':path.stat().st_size,'sha256':core_family.sha(path),
                   'sourceGeometryAudit':{'status':'pass','identity':old,'targetFailureCount':0},
                   'sdkGeometryFailures':{},'partialSourceGeometryAudit':[]}
            Path(str(path)+'.source.json').write_text(json.dumps(state),encoding='utf-8')
            core_family.verify_dam(path,old)
            with self.assertRaisesRegex(ValueError,'different source/profile/rules'):core_family.verify_dam(path,uniform)

    def test_old_profile_is_rejected_before_independent_source_inventory(self):
        with tempfile.TemporaryDirectory(dir=ROOT/'test-output') as temporary:
            work=Path(temporary)/'work';work.mkdir()
            profile=work/'frozen-profile.jar'
            with zipfile.ZipFile(profile,'w') as jar:
                jar.writestr('org/releasablebasemaptiles/rbt/RbtMain.class',b'old-main')
            argv=['build-independent-family-parallel.py','--family=landcover','--input='+str(Path(temporary)/'missing-source.pbf'),
                  '--output='+str(Path(temporary)/'result.mbtiles'),'--work-directory='+str(work)]
            with patch.object(sys,'argv',argv),patch.object(family,'validate_source') as inventory:
                with self.assertRaisesRegex(ValueError,'explicit signed JTS'):family.main()
                inventory.assert_not_called()
            with self.assertRaisesRegex(ValueError,'explicit signed JTS'):core.require_parallel_profile(profile)

if __name__=='__main__':unittest.main()
