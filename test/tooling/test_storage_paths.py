import sys
import subprocess
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2]/'scripts'))
from lib.storage_paths import repository_relative


@unittest.skipUnless(sys.platform == 'win32', 'Actual Windows junction control')
class StoragePathsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temporary = tempfile.TemporaryDirectory()
        cls.base = Path(cls.temporary.name)
        cls.repo = cls.base/'repo'; cls.repo.mkdir()
        cls.external = cls.base/'central-outputs'; cls.external.mkdir()
        script = cls.base/'junction.ps1'
        script.write_text('param($Alias,$Target)\n$ErrorActionPreference="Stop"\nNew-Item -ItemType Junction -Path $Alias -Target $Target | Out-Null\n', encoding='utf-8')
        subprocess.run(['powershell.exe', '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File',
                        str(script), str(cls.repo/'test-output'), str(cls.external)], check=True, capture_output=True)

    @classmethod
    def tearDownClass(cls):
        cls.temporary.cleanup()

    def test_both_names_keep_the_same_evidence_key(self):
        expected = Path('test-output/fresh/nested/report.json')
        self.assertEqual(expected, repository_relative(self.external/'fresh/nested/report.json', self.repo))
        self.assertEqual(expected, repository_relative(self.repo/expected, self.repo))

    def test_unrelated_shared_data_is_not_repository_owned(self):
        with self.assertRaises(ValueError):
            repository_relative(self.base/'other-project/report.json', self.repo)

    def test_parent_traversal_cannot_escape_the_configured_root(self):
        with self.assertRaises(ValueError):
            repository_relative(self.repo/'test-output/../../escape/report.json', self.repo)

    def test_code_files_keep_repository_relative_names(self):
        self.assertEqual(Path('scripts/tool.py'), repository_relative(self.repo/'scripts/tool.py', self.repo))


if __name__ == '__main__':
    unittest.main()
