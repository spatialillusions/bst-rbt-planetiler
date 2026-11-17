"""Published JDBC Java classes and external native-library provenance."""
import hashlib
import json
import os
from pathlib import Path
import unittest
import zipfile


@unittest.skipUnless(os.environ.get('RBT_PREPARATION_DIST_TEST') and os.environ.get('RBT_DUCKDB_UPSTREAM_TEST_JAR'),
                     'Set published distribution and original Maven JDBC artifact')
class JavaDistributionTests(unittest.TestCase):
    def test_published_classes_match_upstream_and_native_library_is_external(self):
        root = Path(os.environ['RBT_PREPARATION_DIST_TEST'])
        upstream = Path(os.environ['RBT_DUCKDB_UPSTREAM_TEST_JAR'])
        metadata = json.loads((root / 'planetiler-rbt.jar.build.json').read_text(encoding='utf-8-sig'))
        dependencies = {row['artifact']: row for row in metadata['dependencies']}
        jdbc = root / 'lib/duckdb_jdbc-1.5.6.0-classes.jar'
        with zipfile.ZipFile(upstream) as original, zipfile.ZipFile(jdbc) as published:
            self.assertFalse(any(name.startswith('libduckdb_java.so_') for name in published.namelist()))
            names = [name for name in original.namelist() if name.endswith('.class')]
            self.assertGreater(len(names), 50)
            for name in names:
                self.assertEqual(original.read(name), published.read(name), name)
            self.assertEqual(original.read('libduckdb_java.so_windows_amd64'), (root / 'native/duckdb_java.dll').read_bytes())
        for member, row in dependencies.items():
            self.assertEqual(row['sha256'], hashlib.sha256((root / member).read_bytes()).hexdigest())
        self.assertEqual(hashlib.sha256(upstream.read_bytes()).hexdigest(), dependencies[jdbc.relative_to(root).as_posix()]['upstream_sha256'])


if __name__ == '__main__':
    unittest.main()
