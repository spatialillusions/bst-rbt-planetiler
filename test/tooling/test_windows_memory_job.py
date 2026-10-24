"""Real kernel controls: aggregate memory and descendant cleanup, not just CLI flags."""
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import time
import unittest

ROOT=Path(__file__).resolve().parents[2]


@unittest.skipUnless(os.name=='nt','Windows job-object control')
class WindowsMemoryJobTest(unittest.TestCase):
    def invoke(self,work,name,code):
        receipt=work/(name+'.json')
        process=subprocess.run([sys.executable,str(ROOT/'scripts/run-windows-memory-bounded.py'),'--memory-mib','256','--seconds','15','--receipt',str(receipt),'--',sys.executable,'-c',code],cwd=ROOT,capture_output=True,timeout=25,creationflags=subprocess.CREATE_NO_WINDOW)
        self.assertTrue(receipt.exists(),process.stderr.decode(errors='replace'))
        return process,json.loads(receipt.read_text(encoding='utf-8'))

    def test_success_and_combined_children_exceeding_the_same_limit(self):
        with tempfile.TemporaryDirectory(dir=ROOT/'test-output',prefix='memory-job-') as tmp:
            work=Path(tmp)
            success,state=self.invoke(work,'single','allocation=bytearray(144*1024**2)')
            self.assertEqual(0,success.returncode,success.stderr.decode(errors='replace'));self.assertEqual('complete',state['status'])
            self.assertEqual(256*1024**2,state['kernel']['aggregateCommitLimitBytes'])
            worker="import time,sys\ntry:\n allocation=bytearray(144*1024**2);time.sleep(2)\nexcept MemoryError:sys.exit(23)"
            code='import subprocess,sys,json;workers=[subprocess.Popen([sys.executable,"-c",'+repr(worker)+']) for _ in range(2)];codes=[p.wait() for p in workers];print(json.dumps(codes));sys.exit(0 if all(c==0 for c in codes) else 1)'
            failure,state=self.invoke(work,'aggregate',code)
            self.assertEqual(1,failure.returncode);self.assertEqual('failed',state['status'])
            codes=json.loads(failure.stdout.decode().strip())
            self.assertEqual(2,len(codes));self.assertIn(23,codes);self.assertTrue(set(codes)<={0,23})
            self.assertEqual(0,state['kernel']['processCommitLimitBytes'],'This must exercise a job-wide limit, not individual process caps')
            self.assertGreater(state['kernel']['peakJobMemoryUsedBytes'],144*1024**2)
            # Keep the literal kernel high-water counter. On this host it can
            # include a refused allocation and exceed the configured limit;
            # actual MemoryError exits above prove admission was refused.

    def test_worker_exit_kills_its_orphan_descendant(self):
        with tempfile.TemporaryDirectory(dir=ROOT/'test-output',prefix='memory-job-exit-') as tmp:
            work=Path(tmp);marker=work/'unexpected.txt';pidfile=work/'descendant.pid'
            child='from pathlib import Path;import time;time.sleep(3);Path('+repr(str(marker))+').write_text("unexpected")'
            parent='import subprocess,sys;from pathlib import Path;p=subprocess.Popen([sys.executable,"-c",'+repr(child)+']);Path('+repr(str(pidfile))+').write_text(str(p.pid))'
            process,state=self.invoke(work,'orphan',parent)
            self.assertEqual(0,process.returncode,process.stderr.decode(errors='replace'));self.assertTrue(pidfile.exists());self.assertEqual(0x2200,state['kernel']['limitFlags'])
            time.sleep(3.5);self.assertFalse(marker.exists(),'An orphan must not outlive its private job')


if __name__=='__main__':unittest.main()
