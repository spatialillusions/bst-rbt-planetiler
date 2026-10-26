from pathlib import Path
import sys
import unittest
sys.path.insert(0,str(Path(__file__).resolve().parents[2]/'scripts'))
from lib.residency_workers_v1 import select


class WorkerPolicyTest(unittest.TestCase):
    def test_cpu_and_quota_sizes_keep_distinct_bounded_pools(self):
        for cpu,query,validation in ((.5,1,2),(1,1,2),(2.5,3,6),(4,4,8),(20,8,32),(128,8,32)):
            with self.subTest(cpu=cpu):
                plan=select({'effectiveCpuCount':cpu})
                self.assertEqual(query,plan['queryWorkers'])
                self.assertEqual(validation,plan['validationWorkers'])
                self.assertEqual(cpu,plan['effectiveCpuCount'])

    def test_invalid_cpu_information_rejects(self):
        for cpu in (None,True,0,-1,float('nan'),float('inf'),'20',4097):
            with self.subTest(cpu=cpu),self.assertRaises(ValueError):select({'effectiveCpuCount':cpu})
