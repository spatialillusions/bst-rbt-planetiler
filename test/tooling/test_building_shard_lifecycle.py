"""Exercise process ownership with tiny native children, without a map dataset."""
import importlib.util
import json
import os
from pathlib import Path
import sys
import tempfile
import time
import unittest

ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/'scripts'))
spec=importlib.util.spec_from_file_location('building_shard_runner',ROOT/'scripts/build-building-shards.py')
runner=importlib.util.module_from_spec(spec);spec.loader.exec_module(runner)


class ShardLifecycleTests(unittest.TestCase):
    def test_successful_stage_and_live_orphan_guard(self):
        with tempfile.TemporaryDirectory() as directory:
            work=Path(directory)
            runner.run([sys.executable,'-c','print("stage complete")'],work,'success',os.environ.copy(),lambda:None)
            state=runner.common.read(work/'native-run.json');self.assertEqual('complete',state['status']);self.assertEqual(0,state['exitCode'])
            runner.common.write(work/'native-run.json',{'status':'running','pid':os.getpid()})
            with self.assertRaisesRegex(RuntimeError,'still alive'):
                runner.run([sys.executable,'-c','raise RuntimeError("must never start")'],work,'blocked',os.environ.copy(),lambda:None)
            self.assertFalse((work/'blocked.stdout.log').exists());self.assertTrue(runner.common.alive(os.getpid()))

    def test_budget_failure_terminates_only_the_new_owned_process_tree(self):
        with tempfile.TemporaryDirectory() as directory:
            work=Path(directory);ready=work/'child.json';parent=work/'parent.py'
            parent.write_text('import subprocess,sys,time,json\nfrom pathlib import Path\np=subprocess.Popen([sys.executable,"-c","import time;time.sleep(120)"])\nPath(sys.argv[1]).write_text(json.dumps({"pid":p.pid}))\ntime.sleep(120)\n',encoding='utf-8')
            deadline=time.monotonic()+20
            def guard():
                if ready.exists():
                    child=json.loads(ready.read_text(encoding='utf-8'))['pid']
                    if runner.common.alive(child):raise RuntimeError('synthetic scratch budget exceeded')
                if time.monotonic()>deadline:raise RuntimeError('child readiness timed out')
            with self.assertRaisesRegex(RuntimeError,'scratch budget'):
                runner.run([sys.executable,parent,ready],work,'budget',os.environ.copy(),guard)
            state=runner.common.read(work/'native-run.json');child=json.loads(ready.read_text(encoding='utf-8'))['pid']
            self.assertEqual('failed',state['status']);self.assertFalse(runner.common.alive(state['pid']))
            for _ in range(30):
                if not runner.common.alive(child):break
                time.sleep(.1)
            self.assertFalse(runner.common.alive(child));self.assertTrue(runner.common.alive(os.getpid()))


if __name__=='__main__':unittest.main()
