"""Pin schemas must preserve all declared identity and content checks."""
import importlib.util
from pathlib import Path
import sys,tempfile,unittest
from unittest.mock import patch
ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/'scripts'))
spec=importlib.util.spec_from_file_location('leaf_v2',ROOT/'scripts/regional-rbt-v2.py')
leaf=importlib.util.module_from_spec(spec);spec.loader.exec_module(leaf)
class PinTests(unittest.TestCase):
 def setUp(self):
  self.tmp=tempfile.TemporaryDirectory();self.addCleanup(self.tmp.cleanup)
  self.p=Path(self.tmp.name)/'input';self.p.write_bytes(b'original')
  self.full=leaf.hashed(self.p);self.content={k:self.full[k] for k in ('path','size','sha256')}
 def test_both_declared_schemas(self):
  for row in (self.full,self.content):self.assertEqual(leaf.verify_bound_file(row),self.full)
 def test_content_change_rejected_even_same_size(self):
  self.p.write_bytes(b'modified')
  for row in (self.full,self.content):
   with self.assertRaises(ValueError):leaf.verify_bound_file(row)
 def test_identity_change_rejected(self):
  for key in ('mtime_ns','device','file_id'):
   row=dict(self.full);row[key]+=1
   with self.assertRaises(ValueError):leaf.verify_bound_file(row)
 def test_partial_or_unknown_schema_rejected(self):
  for row in ({**self.content,'mtime_ns':1},{**self.full,'extra':1},{'path':str(self.p)}):
   with self.assertRaises(ValueError):leaf.verify_bound_file(row)
 def test_invalid_hash_or_size_rejected(self):
  for row in ({**self.content,'sha256':'x'*64},{**self.content,'size':True}):
   with self.assertRaises(ValueError):leaf.verify_bound_file(row)
 def test_hashing_race_not_swallowed(self):
  with patch.object(leaf,'hashed',side_effect=ValueError('Input changed during hashing')):
   with self.assertRaisesRegex(ValueError,'during hashing'):leaf.verify_bound_file(self.content)
 def test_missing_file_rejected(self):
  self.p.unlink()
  with self.assertRaises(FileNotFoundError):leaf.verify_bound_file(self.content)
if __name__=='__main__':unittest.main()
