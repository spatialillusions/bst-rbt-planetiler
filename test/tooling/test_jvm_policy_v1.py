from pathlib import Path
import sys,tempfile,unittest
sys.path.insert(0,str(Path(__file__).resolve().parents[2]/'scripts'))
from lib import jvm_policy_v1 as policy


class JvmPolicyTest(unittest.TestCase):
    def test_finite_arguments_and_off(self):
        self.assertEqual([],policy.arguments('off'))
        args=policy.arguments('g1-return-v1');self.assertIn('-XX:G1PeriodicGCInterval=30000',args)
        args.append('injected');self.assertNotIn('injected',policy.arguments('g1-return-v1'))
        for name in (True,None,'-Xmx100g','g1-return-v2'):
            with self.assertRaises(ValueError):policy.arguments(name)

    def test_actual_flag_parser_rejects_missing_wrong_or_duplicate_effective_values(self):
        with tempfile.TemporaryDirectory() as directory:
            path=Path(directory)/'stdout.log'
            text='\n'.join('uintx '+k+' = '+v+' {product} {command line}' for k,v in policy.EFFECTIVE.items())+'\n'
            path.write_text(text);self.assertEqual(policy.EFFECTIVE,policy.verify_startup('g1-return-v1',path)['effectiveFlags'])
            for bad in ('',text.replace('30000','0'),text+'uintx MaxHeapFreeRatio = 40\n'):
                path.write_text(bad)
                with self.assertRaises(ValueError):policy.verify_startup('g1-return-v1',path)

    def test_parser_only_reads_bounded_startup_prefix(self):
        with tempfile.TemporaryDirectory() as directory:
            path=Path(directory)/'stdout.log';text='\n'.join('uintx '+k+' = '+v for k,v in policy.EFFECTIVE.items())+'\n'
            path.write_text(text+'x'*600000);self.assertEqual(policy.EFFECTIVE,policy.verify_startup('g1-return-v1',path)['effectiveFlags'])
            path.write_text('x'*600000+'\n'+text)
            with self.assertRaises(ValueError):policy.verify_startup('g1-return-v1',path)


if __name__=='__main__':unittest.main()
