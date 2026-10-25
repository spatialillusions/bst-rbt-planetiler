import argparse
import copy
import json
from pathlib import Path
import sys
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch

ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/'scripts'))
from lib import hardware_policy as hw

GIB=1024**3


class HardwarePolicyTest(unittest.TestCase):
    def hardware(self,cpu=20,memory=64,available=48):
        return {'effectiveCpuCount':cpu,'effectiveMemoryBytes':memory*GIB,
                'effectiveAvailableMemoryBytes':available*GIB}

    def test_measured_machine_policy_and_explicit_override(self):
        plan=hw.select_workers(self.hardware(),'8g',16384)
        self.assertEqual((16,8,8,8,2,8,16,4),tuple(plan[key] for key in [*hw.FIELDS,'io_threads','hash_threads']))
        self.assertEqual(20,hw.select_workers(self.hardware(),'8g',16384,{'threads':20})['threads'])
        self.assertEqual(6,hw.select_workers(self.hardware(),'8g',32768,preset='landcover')['geometry_native_workers'])

    def test_cpu_affinity_quota_small_heap_and_memory_bound_parallelism(self):
        # Effective CPU already includes the most restrictive affinity/quota.
        selected=hw.select_workers(self.hardware(cpu=2.5),'2g',8192)
        self.assertEqual((2,2,3,3),tuple(selected[key] for key in ['threads','join_threads','qa_threads','io_threads']))
        selected=hw.select_workers(self.hardware(),'2g',32768)
        self.assertEqual((8,4),tuple(selected[key] for key in ['threads','join_threads']))
        selected=hw.select_workers(self.hardware(memory=16,available=16),'8g',32768,preset='landcover')
        self.assertEqual(2,selected['geometry_native_workers'])
        with self.assertRaisesRegex(ValueError,'does not fit'):hw.select_workers(self.hardware(available=10),'8g',16384)
        with self.assertRaisesRegex(ValueError,'Explicit native'):hw.select_workers(self.hardware(),'8g',16384,{'geometry_native_workers':4})

    def test_cli_validation_rejects_ambiguous_or_out_of_range_counts(self):
        for value in [True,0,33,1.5,'01','1.0','all','AUTO ']:
            with self.assertRaises(argparse.ArgumentTypeError):hw.worker_argument(value)
        self.assertEqual('auto',hw.worker_argument('AUTO'))
        self.assertEqual(32,hw.worker_argument('32'))

    def test_job_limit_does_not_double_charge_physical_host_reserve(self):
        outside=self.hardware();inside=self.hardware(memory=8,available=8)
        inside['availableMemoryBytes']=48*GIB
        self.assertEqual(hw.select_workers(outside,'2g',8192),hw.select_workers(inside,'2g',8192))
        inside['availableMemoryBytes']=6*GIB
        with self.assertRaisesRegex(ValueError,'does not fit'):hw.select_workers(inside,'2g',8192)

    def test_frozen_resume_is_stable_and_changed_requests_or_tampering_reject(self):
        with tempfile.TemporaryDirectory() as temporary:
            path=Path(temporary)/'hardware.json'
            with patch.object(hw,'detect_hardware',return_value=self.hardware()):
                plan=hw.freeze_plan(path,'8g',16384,{})
            original=path.read_bytes()
            with patch.object(hw,'detect_hardware',side_effect=AssertionError('Resume must not retune')):
                self.assertEqual(plan,hw.freeze_plan(path,'8g',16384,{}))
            self.assertEqual(original,path.read_bytes())
            with self.assertRaisesRegex(ValueError,'request differs'):hw.freeze_plan(path,'8g',16384,{'threads':20})
            changed=copy.deepcopy(plan);changed['selected']['threads']=20
            path.write_text(json.dumps(changed))
            with self.assertRaisesRegex(ValueError,'selections differ'):hw.freeze_plan(path,'8g',16384,{})

    def test_resolved_arguments_are_integers_including_explicit_values(self):
        with tempfile.TemporaryDirectory() as temporary,patch.object(hw,'detect_hardware',return_value=self.hardware()):
            args=SimpleNamespace(heap='8g',threads=20,join_threads='auto',geometry_native_workers='auto')
            result=hw.resolve_arguments(args,Path(temporary)/'plan.json',16384)
            self.assertEqual((20,8,2),(args.threads,args.join_threads,args.geometry_native_workers))
            self.assertEqual('auto',result['request']['workers']['join_threads'])

    def cgroup(self,temporary,groups,mounts,files):
        root=Path(temporary);proc=root/'proc';(proc/'self').mkdir(parents=True)
        (proc/'self/cgroup').write_text(groups);(proc/'self/mountinfo').write_text(mounts)
        for name,value in files.items():
            path=root/name;path.parent.mkdir(parents=True,exist_ok=True);path.write_text(str(value))
        return hw.linux_constraints(proc,root)

    def test_nested_v2_enforces_ancestor_cpu_memory_and_headroom(self):
        with tempfile.TemporaryDirectory() as temporary:
            result=self.cgroup(temporary,'0::/parent/child\n','1 0 0:1 / /sys/fs/cgroup rw - cgroup2 cgroup rw\n',{
                'sys/fs/cgroup/cpu.max':'max 100000','sys/fs/cgroup/memory.max':'max',
                'sys/fs/cgroup/parent/cpu.max':'250000 100000',
                'sys/fs/cgroup/parent/memory.max':8*GIB,'sys/fs/cgroup/parent/memory.current':7*GIB,
                'sys/fs/cgroup/parent/child/cpu.max':'400000 100000',
                'sys/fs/cgroup/parent/child/memory.max':6*GIB,'sys/fs/cgroup/parent/child/memory.current':2*GIB})
            self.assertEqual((2.5,6*GIB,GIB),(result['cpuQuota'],result['memoryLimitBytes'],result['availableMemoryBytes']))

    def test_namespaced_v2_root_and_unlimited_values(self):
        with tempfile.TemporaryDirectory() as temporary:
            result=self.cgroup(temporary,'0::/\n','1 0 0:1 /host/container /sys/fs/cgroup rw - cgroup2 cgroup rw\n',{
                'sys/fs/cgroup/cpu.max':'max 100000','sys/fs/cgroup/memory.max':'max'})
            self.assertIsNone(result['cpuQuota']);self.assertIsNone(result['availableMemoryBytes'])
            self.assertEqual(1,len(result['controllerPaths']))

    def test_v1_separate_controllers_and_unlimited_sentinel(self):
        with tempfile.TemporaryDirectory() as temporary:
            result=self.cgroup(temporary,'2:cpu,cpuacct:/limited\n3:memory:/limited\n',
                '1 0 0:1 / /sys/fs/cgroup/cpu rw - cgroup cgroup rw,cpu,cpuacct\n'
                '2 0 0:2 / /sys/fs/cgroup/memory rw - cgroup cgroup rw,memory\n',{
                'sys/fs/cgroup/cpu/limited/cpu.cfs_quota_us':'150000',
                'sys/fs/cgroup/cpu/limited/cpu.cfs_period_us':'100000',
                'sys/fs/cgroup/memory/memory.limit_in_bytes':2**63-4096,
                'sys/fs/cgroup/memory/limited/memory.limit_in_bytes':4*GIB,
                'sys/fs/cgroup/memory/limited/memory.usage_in_bytes':GIB})
            self.assertEqual((1.5,4*GIB,3*GIB),(result['cpuQuota'],result['memoryLimitBytes'],result['availableMemoryBytes']))

    def test_namespaced_child_keeps_visible_ancestor_limits(self):
        with tempfile.TemporaryDirectory() as temporary:
            result=self.cgroup(temporary,'0::/child\n','1 0 0:1 /host/container /sys/fs/cgroup rw - cgroup2 cgroup rw\n',{
                'sys/fs/cgroup/cpu.max':'150000 100000','sys/fs/cgroup/memory.max':4*GIB,
                'sys/fs/cgroup/memory.current':3*GIB,'sys/fs/cgroup/child/cpu.max':'max 100000'})
            self.assertEqual((1.5,4*GIB,GIB),(result['cpuQuota'],result['memoryLimitBytes'],result['availableMemoryBytes']))

    def test_linux_physical_available_is_preserved_without_cgroup_limit(self):
        # Covers the ordinary WSL/unlimited case as well as a container cap.
        for available in [None,GIB]:
            with patch.object(hw.os,'name','posix'),patch.object(hw.platform,'system',return_value='Linux'),\
                 patch.object(hw.os,'cpu_count',return_value=20),patch.object(hw.os,'sched_getaffinity',return_value=set(range(4)),create=True),\
                 patch.object(hw.Path,'read_text',return_value='MemTotal: 16777216 kB\nMemAvailable: 8388608 kB\n'),\
                 patch.object(hw,'linux_constraints',return_value={'cpuQuota':2.5,'memoryLimitBytes':4*GIB,'availableMemoryBytes':available}):
                result=hw.detect_hardware()
            self.assertEqual(2.5,result['effectiveCpuCount'])
            self.assertEqual(8*GIB,result['availableMemoryBytes'])
            self.assertEqual(4*GIB if available is None else GIB,result['effectiveAvailableMemoryBytes'])


if __name__=='__main__':unittest.main()
