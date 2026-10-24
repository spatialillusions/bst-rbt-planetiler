"""An independent stage must reject incomplete context and stop its owned children."""
import copy
import argparse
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

class IndependentFamilyProfileOptionsTest(unittest.TestCase):
    def options(self,arguments=(),kind='landcover'):
        parser=argparse.ArgumentParser();family.add_profile_options(parser)
        args=parser.parse_args(arguments);args.family=kind
        return family.profile_options(args)

    def test_original_combination_is_forwarded_and_wrong_family_or_grid_rejects(self):
        requested=['--tag-compatibility=upstream','--multipolygon-segments=imposm','--landcover-simplifier=postgis','--landcover-union=geos','--polygon-grid=tippecanoe','--point-grid=tippecanoe','--point-placement=imposm','--tiny-polygon-reduction=landcover']
        options=self.options(requested)
        self.assertEqual(set(requested),set(family.profile_arguments(options)))
        for bad,kind in [(['--tiny-polygon-reduction=landcover'],'landcover'),(['--tiny-polygon-reduction=landcover','--polygon-grid=tippecanoe'],'cemeteries'),(['--tiny-polygon-reduction=cemeteries'],'landcover'),(['--landcover-union=geos'],'cemeteries'),(['--landcover-simplifier=postgis'],'cemeteries')]:
            with self.assertRaises(ValueError):self.options(bad,kind)
        defaults=self.options()
        self.assertEqual({'tagCompatibility':'reference-2026-09','multipolygonSegments':'planetiler','landcoverSimplifier':'jts','landcoverUnion':'jts','polygonGrid':'planetiler','pointGrid':'planetiler','pointPlacement':'planetiler','tinyPolygonReduction':'off'},defaults)
        self.assertFalse(family.native_profile_pins(defaults))
        self.assertTrue(family.native_profile_pins(options))

    def test_ignored_or_unrecorded_mode_cannot_produce_signed_family_receipt(self):
        options=self.options(['--point-grid=tippecanoe'])
        family.verify_profile_options(dict(options),options)
        for field in options:
            missing=dict(options);missing.pop(field)
            with self.assertRaisesRegex(ValueError,'profile options differ'):family.verify_profile_options(missing,options)
            wrong=dict(options);wrong[field]='silently-ignored'
            with self.assertRaisesRegex(ValueError,'profile options differ'):family.verify_profile_options(wrong,options)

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
