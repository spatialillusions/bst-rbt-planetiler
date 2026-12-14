from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
import zipfile


SCRIPT = Path(__file__).resolve().parents[2] / 'scripts/planetiler-sdk-archive.py'


class PlanetilerSdkArchiveTest(unittest.TestCase):
    def run_archive(self, command, *args):
        return subprocess.run([sys.executable, '-B', str(SCRIPT), command, *map(str, args)],
                              capture_output=True, text=True, timeout=30)

    def archive(self, path, date, service, content):
        members = {'planetiler/Map.class': content, 'META-INF/services/example.Adapter': service}
        with zipfile.ZipFile(path, 'x') as output:
            for name, value in members.items():
                entry = zipfile.ZipInfo(name, date_time=date)
                entry.compress_type = zipfile.ZIP_DEFLATED
                output.writestr(entry, value)

    def test_exact_restore_of_headers_and_metadata(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            original, rebuilt, recipe, restored = (root / name for name in ('original.jar', 'rebuilt.jar', 'recipe.gz', 'restored.jar'))
            self.archive(original, (2026, 10, 17, 0, 0, 0), b'example.Jdbc\n', b'unchanged class bytes')
            self.archive(rebuilt, (2026, 12, 10, 0, 0, 0), b'example.Jdbc\r\n', b'unchanged class bytes')
            creation = self.run_archive('create-recipe', original, rebuilt, recipe)
            self.assertEqual(0, creation.returncode, creation.stderr)
            installation = self.run_archive('restore', rebuilt, recipe, restored)
            self.assertEqual(0, installation.returncode, installation.stderr)
            self.assertEqual(original.read_bytes(), restored.read_bytes())
            changed, rejected = root / 'changed.jar', root / 'rejected.jar'
            self.archive(changed, (2026, 12, 10, 0, 0, 0), b'example.Jdbc\r\n', b'changed class bytes')
            failed_restore = self.run_archive('restore', changed, recipe, rejected)
            self.assertNotEqual(0, failed_restore.returncode)
            self.assertIn('compressed member differs', failed_restore.stderr)
            self.assertFalse(rejected.exists())
            rejected_recipe = root / 'rejected.gz'
            failed_recipe = self.run_archive('create-recipe', original, changed, rejected_recipe)
            self.assertNotEqual(0, failed_recipe.returncode)
            self.assertIn('changed outside the build metadata', failed_recipe.stderr)
            self.assertFalse(rejected_recipe.exists())


if __name__ == '__main__':
    unittest.main()
