"""Regional imports must prove kernel aggregate limits before DB creation."""
import importlib.util
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

ROOT=Path(__file__).resolve().parents[2]
spec=importlib.util.spec_from_file_location('oracle_resources',ROOT/'scripts/lib/oracle_resources.py');resources=importlib.util.module_from_spec(spec);spec.loader.exec_module(resources)

class OracleResourceGateTest(unittest.TestCase):
    def test_unbounded_swap_partial_oom_and_non_oracle_groups_reject(self):
        with tempfile.TemporaryDirectory() as temporary,patch.dict(os.environ,{'INVOCATION_ID':'fixture'}):
            work=Path(temporary);proc=work/'proc/self';proc.mkdir(parents=True);root=work/'cgroup';group=root/'user.slice/rbt-oracle-fixture.service';group.mkdir(parents=True)
            (proc/'cgroup').write_text('0::/user.slice/rbt-oracle-fixture.service\n')
            values={'memory.max':str(resources.REGIONAL['memoryBytes']),'pids.max':'512','memory.swap.max':'0','memory.oom.group':'1'}
            for name,value in values.items():(group/name).write_text(value)
            service={'InvocationID':'fixture','MainPID':str(os.getpid()),'RuntimeMaxUSec':'30min','KillMode':'control-group','OOMPolicy':'kill'}
            def verify(**kwargs):return resources.require_regional_cgroup(work/'proc',root,service=kwargs.get('service',service))
            self.assertEqual('fixture',verify()['invocationId'])
            for name,value in [('memory.max','max'),('memory.max',str(13*1024**3)),('pids.max','max'),('memory.swap.max','1'),('memory.oom.group','0')]:
                (group/name).write_text(value)
                with self.assertRaises(ValueError):verify()
                (group/name).write_text(values[name])
            for field,value in [('InvocationID','different'),('MainPID','0'),('RuntimeMaxUSec','infinity'),('KillMode','process'),('OOMPolicy','continue')]:
                with self.assertRaises(ValueError):verify(service=dict(service,**{field:value}))
            (proc/'cgroup').write_text('0::/user.slice/unrelated.service\n')
            with self.assertRaises(ValueError):verify()
