"""Military comparisons must use frozen shared bytes and the smaller cgroup tier."""
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import tempfile
import sys
import types
import unittest
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location('military_oracle',ROOT/'scripts/wsl/run-military-oracle.py')
oracle = importlib.util.module_from_spec(spec)
# Windows has no pwd module; these pure admission tests never perform Linux
# account lookup. The actual Linux runner is exercised by native integration.
with patch.dict(sys.modules, {'pwd':types.ModuleType('pwd')} if os.name=='nt' else {}):
    spec.loader.exec_module(oracle)


class MilitaryOracleAdmissionTest(unittest.TestCase):
    def test_explicit_gdal_linearization_matches_independent_original_geometry_bytes(self):
        from osgeo import ogr
        fixture=json.loads((ROOT/'src/test/resources/fixtures/military-curved-disdi-native.json').read_text())
        for row in fixture['cases']:
            raw=ogr.CreateGeometryFromWkb(bytes.fromhex(row['rawCurvedWkb']))
            self.assertTrue(raw.HasCurveGeometry())
            self.assertEqual(bytes.fromhex(row['nativePolygonWkb']),bytes(raw.GetLinearGeometry(4).ExportToWkb()),row['siteName'])

    def test_changed_bytes_size_and_oversize_inputs_reject_before_database_creation(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory)/'shared.gpkg'; path.write_bytes(b'original shared input')
            manifest = {'kind':'original-abt-military-oracle-v1','source':{'bytes':path.stat().st_size,'sha256':hashlib.sha256(path.read_bytes()).hexdigest()},'resourceLimits':{'inputBytes':100}}
            oracle.validate_input(path,manifest)
            path.write_bytes(b'changed shared input!')
            with self.assertRaisesRegex(ValueError,'identity/admission'): oracle.validate_input(path,manifest)
            path.write_bytes(b'original shared input'); manifest['resourceLimits']['inputBytes']=1
            with self.assertRaisesRegex(ValueError,'identity/admission'): oracle.validate_input(path,manifest)

    def test_auxiliary_tier_rejects_larger_or_unbounded_cgroups(self):
        from lib.oracle_resources import require_regional_cgroup
        limits = json.loads((ROOT/'config/abt-military-oracle.json').read_text())['resourceLimits']
        with tempfile.TemporaryDirectory() as directory,patch.dict(os.environ,{'INVOCATION_ID':'military-test'}):
            root = Path(directory); proc = root/'proc/self'; proc.mkdir(parents=True)
            group = root/'groups/rbt-oracle-fixture.service'; group.mkdir(parents=True)
            (proc/'cgroup').write_text('0::/rbt-oracle-fixture.service\n')
            for name,value in {'memory.max':str(4*1024**3),'pids.max':'512','memory.swap.max':'0','memory.oom.group':'1'}.items(): (group/name).write_text(value)
            service = {'InvocationID':'military-test','MainPID':str(os.getpid()),'RuntimeMaxUSec':'30min','KillMode':'control-group','OOMPolicy':'kill'}
            require_regional_cgroup(root/'proc',root/'groups',limits=limits,service=service)
            for value in [str(8*1024**3),'max']:
                (group/'memory.max').write_text(value)
                with self.assertRaisesRegex(ValueError,'limit missing/excessive'): require_regional_cgroup(root/'proc',root/'groups',limits=limits,service=service)


if __name__ == '__main__': unittest.main()
