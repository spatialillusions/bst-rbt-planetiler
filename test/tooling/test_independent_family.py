"""An independent stage must reject incomplete context and stop its owned children."""
import copy
import importlib.util
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import time
import unittest
from unittest.mock import patch

ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/'scripts'))
spec=importlib.util.spec_from_file_location('rbt_family_build',ROOT/'scripts/build-independent-family.py')
family=importlib.util.module_from_spec(spec);spec.loader.exec_module(family)
from lib import owned_process

class IndependentFamilySourceScopeTest(unittest.TestCase):
    def test_only_complete_family_and_parent_scope_can_generate_output(self):
        recipe=family.read(ROOT/'config/independent-osm-families.json')['families']['cemeteries']
        report={'status':'complete','inputSha256':'data','missingRequiredWayMembers':0,'missingIgnoredWayMembers':0}
        state={'status':'complete','kind':'independent-osm-family-v1','family':'cemeteries','sha256':'data','bytes':123,'nodeReferences':'complete','parentSourceSha256':'parent','signature':{'recipe':recipe,'parentSourceSha256':'parent'},'sourceSelection':{'completeLayers':recipe['completeLayers'],'contextScope':'complete-parent-input'},'areaMembers':report,'waterwayMembers':report}
        family.validate_source(state,'cemeteries',recipe,123,'data','parent')
        for field,value in [('sha256','changed'),('family','roads'),('nodeReferences','incomplete')]:
            bad=copy.deepcopy(state);bad[field]=value
            with self.assertRaises(ValueError):family.validate_source(bad,'cemeteries',recipe,123,'data','parent')
        with self.assertRaises(ValueError):family.validate_source(state,'cemeteries',recipe,123,'data','different-parent')
        bad=copy.deepcopy(state);bad['sourceSelection']['contextScope']='cropped-owner'
        with self.assertRaises(ValueError):family.validate_source(bad,'cemeteries',recipe,123,'data')
        bad=copy.deepcopy(state);bad['sourceSelection']['completeLayers']=['cemetery_polygon']
        with self.assertRaises(ValueError):family.validate_source(bad,'cemeteries',recipe,123,'data')

class OwnedProcessLifecycleTest(unittest.TestCase):
    def test_guard_stops_the_new_tree_and_preserves_failed_record(self):
        with tempfile.TemporaryDirectory(prefix='independent-child-',dir=ROOT/'test-output') as temporary:
            work=Path(temporary);self.assertTrue(work.resolve().is_relative_to((ROOT/'test-output').resolve()))
            grandchild=work/'grandchild.pid';marker=work/'complete.txt'
            child_code='import os,time;from pathlib import Path;Path('+repr(str(grandchild))+').write_text(str(os.getpid()));time.sleep(5);Path('+repr(str(marker))+').write_text("unexpected")'
            parent_code='import subprocess,sys,time;subprocess.Popen([sys.executable,"-c",'+repr(child_code)+']);time.sleep(10)'
            def guard():
                if grandchild.exists():raise RuntimeError('intentional test budget limit')
            with self.assertRaisesRegex(RuntimeError,'intentional test budget'):owned_process.run([sys.executable,'-c',parent_code],work,'fixture',os.environ.copy(),guard,ROOT)
            state=json.loads((work/'native-run.json').read_text());self.assertEqual('failed',state['status']);self.assertIn('intentional test budget',state['error'])
            time.sleep(5);self.assertFalse(marker.exists());self.assertTrue(family.common.alive(os.getpid()))
    def test_failure_writing_initial_process_record_leaves_no_owned_child(self):
        with tempfile.TemporaryDirectory(prefix='independent-record-',dir=ROOT/'test-output') as temporary:
            work=Path(temporary);self.assertTrue(work.resolve().is_relative_to((ROOT/'test-output').resolve()))
            launched=[];original=subprocess.Popen
            def launch(*args,**kwargs):
                process=original(*args,**kwargs);launched.append(process);return process
            with patch.object(owned_process,'_write',side_effect=OSError('record unavailable')),patch.object(subprocess,'Popen',side_effect=launch):
                with self.assertRaisesRegex(OSError,'record unavailable'):owned_process.run([sys.executable,'-c','import time;time.sleep(20)'],work,'record-failure',os.environ.copy(),lambda:None,ROOT)
            self.assertTrue(launched);self.assertIsNotNone(launched[0].poll())

if __name__=='__main__':unittest.main()
