"""Raw-manifest preparation/recovery checks; no network or real GIS data."""
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import sys
import subprocess
import tempfile
import unittest
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'scripts'))
spec = importlib.util.spec_from_file_location('raw_overture', ROOT / 'scripts/prepare-overture-inputs.py')
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


class RawOvertureTests(unittest.TestCase):
    def test_shared_directory_is_allowed_but_traversal_is_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory)/'project';shared=Path(directory)/'geodata/Overture'
            shared.mkdir(parents=True);(root/'test-data').mkdir(parents=True)
            alias=root/'test-data/overture'
            if os.name=='nt':
                literal=lambda path:"'"+str(path).replace("'","''")+"'"
                subprocess.run(['powershell.exe','-NoProfile','-Command',
                    f'New-Item -ItemType Junction -Path {literal(alias)} -Target {literal(shared)} | Out-Null'],check=True,capture_output=True)
            else:alias.symlink_to(shared,target_is_directory=True)
            source=shared/'a.parquet';source.write_bytes(b'shared source fixture')
            entry={'id':'a','path':'overture/a.parquet','url':'https://example.invalid/a','expectedBytes':source.stat().st_size}
            Path(str(source)+'.source.json').write_text(json.dumps({'status':'complete','url':entry['url'],
                'bytes':entry['expectedBytes'],'sha256':hashlib.sha256(source.read_bytes()).hexdigest()}))
            catalog=root/'catalog.json';catalog.write_text(json.dumps({'overtureRelease':'frozen','entries':[entry]}))
            result=module.prepare(root,[entry],catalog,root/'test-output/shared.json',[0,0,1,1],'shared')
            self.assertEqual(str(source.resolve()),result['files'][0]['path'])
            for bad in ['overture/../../escape','../escape','other/a.parquet']:
                with self.assertRaisesRegex(ValueError,'escapes'):
                    module.prepare(root,[{**entry,'path':bad}],catalog,root/'test-output/rejected.json',[0,0,1,1],'bad')

    def test_hash_cache_recovery_scope_and_corruption(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            source = root / 'test-data/overture/a.parquet'
            source.parent.mkdir(parents=True)
            source.write_bytes(b'synthetic identity fixture')
            digest = hashlib.sha256(source.read_bytes()).hexdigest()
            entry = {'id': 'a', 'path': 'overture/a.parquet', 'url': 'https://example.invalid/a',
                     'expectedBytes': source.stat().st_size}
            sidecar = Path(str(source) + '.source.json')
            sidecar.write_text(json.dumps({'status': 'complete', 'url': entry['url'],
                                          'bytes': entry['expectedBytes'], 'sha256': digest}), encoding='utf-8')
            catalog = root / 'catalog.json'
            catalog.write_text(json.dumps({'overtureRelease': 'frozen', 'entries': [entry]}), encoding='utf-8')
            output = root / 'test-output/manifest.json'
            run = lambda: module.prepare(root, [entry], catalog, output, [0, 0, 10, 10], 'region')
            first = run()
            self.assertEqual(digest, first['files'][0]['sha256'])
            before = output.read_bytes()
            original_sha = module.sha
            def cached_sha(path):
                if path == source.resolve():
                    raise AssertionError('Unchanged verified file should reuse its hash')
                return original_sha(path)
            with patch.object(module, 'sha', cached_sha):
                run()
            self.assertEqual(before, output.read_bytes())
            # Interrupted publication can resume from independently verified files.
            output.unlink()
            with patch.object(module, 'sha', cached_sha):
                run()
            with self.assertRaisesRegex(ValueError, 'fresh output'):
                module.prepare(root, [entry], catalog, output, [0, 0, 20, 20], 'region')
            source.write_bytes(b'x' * entry['expectedBytes'])
            with self.assertRaisesRegex(ValueError, 'SHA differs'):
                run()
            output.unlink()
            sidecar.unlink()
            with self.assertRaisesRegex(ValueError, 'Finish pinned download'):
                run()


if __name__ == '__main__':
    unittest.main()
