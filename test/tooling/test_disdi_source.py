"""Raw-source authentication controls; no downloaded geodata is needed."""
import hashlib
import importlib.util
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
import zipfile
import zlib

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/'scripts'))
spec = importlib.util.spec_from_file_location('disdi_raw_preparer',ROOT/'scripts/prepare-disdi-source.py')
module = importlib.util.module_from_spec(spec); spec.loader.exec_module(module)


class DisdiSourceTest(unittest.TestCase):
    def test_extracted_members_must_match_every_authenticated_zip_byte(self):
        with tempfile.TemporaryDirectory() as temporary:
            root=Path(temporary).resolve(); dataset=root/'data.gdb'; dataset.mkdir(); data=b'complete raw member'
            archive=root/'raw.zip'; member=dataset/'table.gdbtable'; member.write_bytes(data)
            with zipfile.ZipFile(archive,'w') as zipped: zipped.writestr('data.gdb/table.gdbtable',data)
            row={'path':'data.gdb/table.gdbtable','bytes':len(data),'crc32':f'{zlib.crc32(data):08x}'}
            with patch.object(module,'ROOT',root):
                result=module.check_member((archive,dataset,row))
                self.assertEqual(hashlib.sha256(data).hexdigest(),result['sha256'])
                member.write_bytes(b'changed raw member!')
                row['bytes']=member.stat().st_size
                with self.assertRaisesRegex(ValueError,'differs from authenticated ZIP'): module.check_member((archive,dataset,row))

    def test_member_coverage_rejects_wrong_crc_and_directory_escape(self):
        with tempfile.TemporaryDirectory() as temporary:
            root=Path(temporary).resolve(); dataset=root/'data.gdb'; dataset.mkdir(); member=dataset/'table'; member.write_bytes(b'raw')
            archive=root/'raw.zip'
            with zipfile.ZipFile(archive,'w') as zipped: zipped.writestr('data.gdb/table',b'raw')
            with patch.object(module,'ROOT',root):
                with self.assertRaisesRegex(ValueError,'different CRC'):module.check_member((archive,dataset,{'path':'data.gdb/table','bytes':3,'crc32':'00000000'}))
                outside=root/'outside';outside.write_bytes(b'raw')
                with self.assertRaisesRegex(ValueError,'path/size'):module.check_member((archive,dataset,{'path':'outside','bytes':3,'crc32':'00000000'}))

    def test_preparation_signature_uses_canonical_utf8_without_path_or_key_order_drift(self):
        value={'z':2,'a':{'path':'D:\\geodata\\test','unicode':'Åland'}}
        expected='{"a":{"path":"D:\\\\geodata\\\\test","unicode":"Åland"},"z":2}'.encode('utf-8')
        self.assertEqual(hashlib.sha256(expected).hexdigest(),module.canonical_sha(value))
        self.assertNotEqual(module.canonical_sha(value),module.canonical_sha({'z':3,'a':value['a']}))

    def test_actual_cli_rejects_external_outputs_before_reading_raw_data(self):
        with tempfile.TemporaryDirectory() as temporary:
            root=Path(temporary); output=root/'outside'; work=root/'work'
            result=subprocess.run([sys.executable,str(ROOT/'scripts/prepare-disdi-source.py'),'--output-directory',str(output),'--work-directory',str(work)],cwd=ROOT,capture_output=True,timeout=15)
            self.assertNotEqual(0,result.returncode); self.assertIn(b'Use fresh versioned adapter output',result.stderr)
            self.assertFalse(output.exists()); self.assertFalse(work.exists())


if __name__=='__main__':unittest.main()
