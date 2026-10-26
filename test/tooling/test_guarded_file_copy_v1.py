import hashlib
from pathlib import Path
import sys,tempfile,unittest
sys.path.insert(0,str(Path(__file__).resolve().parents[2]/'scripts'))
from lib import guarded_file_copy_v1 as copying


class GuardedCopyTest(unittest.TestCase):
    def test_full_content_and_source_preserved_with_active_guards(self):
        with tempfile.TemporaryDirectory() as directory:
            source=Path(directory)/'source';target=Path(directory)/'target';data=bytes(range(256))*70000;source.write_bytes(data)
            guards=[];result=copying.copy(source,target,maximum_bytes=len(data),guard=lambda:guards.append(1))
            self.assertEqual(data,source.read_bytes());self.assertEqual(data,target.read_bytes())
            self.assertEqual(hashlib.sha256(data).hexdigest(),result['sha256']);self.assertGreaterEqual(len(guards),2)

    def test_existing_output_and_source_budget_reject_without_overwriting(self):
        with tempfile.TemporaryDirectory() as directory:
            source=Path(directory)/'source';target=Path(directory)/'target';source.write_bytes(b'input');target.write_bytes(b'keep')
            with self.assertRaises(ValueError):copying.copy(source,target,maximum_bytes=10,guard=lambda:None)
            self.assertEqual(b'keep',target.read_bytes());target.unlink()
            with self.assertRaises(ValueError):copying.copy(source,target,maximum_bytes=1,guard=lambda:None)
            self.assertFalse(target.exists())

    def test_guard_rejects_before_io_workers_start(self):
        with tempfile.TemporaryDirectory() as directory:
            source=Path(directory)/'source';target=Path(directory)/'target';source.write_bytes(b'input')
            def fail():raise RuntimeError('guard rejected')
            with self.assertRaisesRegex(RuntimeError,'guard rejected'):copying.copy(source,target,maximum_bytes=10,guard=fail)
            self.assertFalse(target.exists())


if __name__=='__main__':unittest.main()
