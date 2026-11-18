"""Run with RBT_JAVA_TEST_CLASSPATH pointing at the built profile and pinned SDK."""
import csv
import gzip
import hashlib
import io
import json
import math
import os
from pathlib import Path
import random
import shutil
import struct
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
CLASSPATH = os.environ.get('RBT_JAVA_TEST_CLASSPATH')


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def document(path, value):
    path.write_text(json.dumps(value, ensure_ascii=False, allow_nan=False), encoding='utf-8')


def preparation_wrapper(name):
    distribution = Path(os.environ['RBT_PREPARATION_DIST_TEST'])
    return [shutil.which('pwsh'), '-NoProfile', '-File', str(ROOT / 'scripts' / f'Prepare-{name}.ps1'),
            '-ProfileJar', str(distribution / 'planetiler-rbt.jar'),
            '-SdkJar', os.environ['RBT_SDK_TEST_JAR']]


def snapshot(root, fields, attributes, page_size=3000):
    raw = root / 'raw'
    (raw / 'pages').mkdir(parents=True)
    config = root / 'config.json'
    document(config, dict(fields=fields, pageSize=page_size))
    metadata = raw / 'service-metadata.json'
    document(metadata, dict(fields=[dict(name=name) for name in fields]))
    ids = [row['objectid'] for row in attributes]
    state = raw / 'snapshot.json'
    document(state, dict(service='differential-fixture', count=len(ids), objectIds=ids,
                         requestBounds=None, configSha256=digest(config), metadataSha256=digest(metadata)))
    text = io.StringIO(newline='')
    writer = csv.DictWriter(text, fieldnames=fields, delimiter='\t', lineterminator='\n')
    writer.writeheader()
    counts = {}
    for row in attributes:
        writer.writerow({field: row.get(field) for field in fields})
        country = row.get('cc_ft') or ''
        counts[country] = counts.get(country, 0) + 1
    expected = text.getvalue().encode('utf-8')
    for offset in range(0, len(attributes), page_size):
        batch = attributes[offset:offset + page_size]
        page = raw / 'pages' / f"{batch[0]['objectid']:012}-{batch[-1]['objectid']:012}.json.gz"
        with gzip.open(page, 'wt', encoding='utf-8') as stream:
            json.dump(dict(features=[dict(attributes=row) for row in batch]), stream, ensure_ascii=False, allow_nan=False)
        document(Path(str(page) + '.source.json'), dict(status='complete', rows=len(batch),
                 firstId=batch[0]['objectid'], lastId=batch[-1]['objectid'], sha256=digest(page)))
    document(raw / 'records.source.json', dict(status='complete', scope='global', requestBounds=None,
             service='differential-fixture', rows=len(ids), bytes=len(expected), sha256=hashlib.sha256(expected).hexdigest(),
             configSha256=digest(config), snapshotSha256=digest(state), countryCounts=counts))
    return dict(schema='bst.nga-fresh-snapshot/v1', source_directory=str(raw), configuration=str(config),
                output=str(root / 'java'), maximum_output_bytes=max(len(expected) + 1, 10000)), expected


@unittest.skipUnless(CLASSPATH, 'Set RBT_JAVA_TEST_CLASSPATH after building the producer')
class NgaJavaDifferentialTests(unittest.TestCase):
    def invoke(self, request):
        if os.environ.get('RBT_PREPARATION_DIST_TEST'):
            request_file = Path(request['output']).with_suffix('.request.json')
            document(request_file, request)
            return subprocess.run(preparation_wrapper('NgaSnapshot') + ['-Request', str(request_file)],
                                  capture_output=True, text=True, encoding='utf-8')
        return subprocess.run([shutil.which('java'), '-Xmx512m', '-XX:ActiveProcessorCount=1', '-cp', CLASSPATH,
                               'org.releasablebasemaptiles.rbt.PrepareNgaSnapshot', '--request-json', json.dumps(request)],
                              capture_output=True, text=True, encoding='utf-8')

    def root(self):
        return tempfile.TemporaryDirectory(prefix='nga-java-', dir=os.environ.get('RBT_JAVA_TEST_ROOT'))

    def compare(self, root, fields, attributes, page_size=3000):
        request, expected = snapshot(root, fields, attributes, page_size)
        result = self.invoke(request)
        self.assertEqual(0, result.returncode, result.stderr)
        actual = (root / 'java/records.tsv').read_bytes()
        self.assertEqual(expected, actual)
        # Run the previous maintained entrypoint as an independent differential oracle.
        request['output'] = str(root / 'python')
        reference = subprocess.run([sys.executable, '-B', str(ROOT / 'scripts/prepare-nga-snapshot.py'),
                                    '--request-json', json.dumps(request)], capture_output=True, text=True, encoding='utf-8')
        self.assertEqual(0, reference.returncode, reference.stderr)
        self.assertEqual(actual, (root / 'python/records.tsv').read_bytes())
        self.assertFalse((root / 'raw/records.tsv').exists())

    def test_random_finite_doubles_and_tsv_values_match_python(self):
        randomizer = random.Random(20261117)
        values = [0.0, -0.0, 5e-324, -5e-324, 1e-5, 1e-4, 1e15, 1e16, 1e23]
        while len(values) < 10000:
            value = struct.unpack('>d', randomizer.getrandbits(64).to_bytes(8, 'big'))[0]
            if math.isfinite(value):
                values.append(value)
        attributes = [dict(objectid=index + 1, long_dd=10.0, lat_dd=20.0, cc_ft='SE', value=value,
                           name='å\t"quoted"\nCR\rname' if index % 3 == 0 else '', flag=bool(index % 2))
                      for index, value in enumerate(values)]
        with self.root() as directory:
            self.compare(Path(directory).resolve(), ['objectid', 'long_dd', 'lat_dd', 'cc_ft', 'value', 'name', 'flag'], attributes)

    @unittest.skipUnless(os.name == 'nt', 'Windows Python/Java byte-range lock compatibility')
    def test_python_download_lock_blocks_java_assembly(self):
        import msvcrt
        with self.root() as directory:
            root = Path(directory).resolve()
            request, expected = snapshot(root, ['objectid', 'long_dd', 'lat_dd', 'cc_ft'],
                                         [dict(objectid=1, long_dd=1.0, lat_dd=2.0, cc_ft='SE')])
            with (root / 'raw/download.lock').open('w+b') as lock:
                lock.write(b'0')
                lock.flush()
                lock.seek(0)
                msvcrt.locking(lock.fileno(), msvcrt.LK_NBLCK, 1)
                try:
                    self.assertNotEqual(0, self.invoke(request).returncode)
                    self.assertFalse((root / 'java/records.tsv').exists())
                finally:
                    lock.seek(0)
                    msvcrt.locking(lock.fileno(), msvcrt.LK_UNLCK, 1)
            request['output'] = str(root / 'after-unlock')
            self.assertEqual(0, self.invoke(request).returncode)
            self.assertEqual(expected, (root / 'after-unlock/records.tsv').read_bytes())

    @unittest.skipUnless(os.environ.get('RBT_NGA_RAW_TEST_ROOT'), 'Optional retained official NGA page qualification')
    def test_retained_pages_for_all_three_families(self):
        raw = Path(os.environ['RBT_NGA_RAW_TEST_ROOT'])
        fields = json.loads((ROOT / 'config/nga-rest-sources.json').read_text())['fields']
        for family in ('populated_places', 'hydrographic', 'administrative_regions'):
            page = next((raw / family / 'pages').glob('*.json.gz'))
            with gzip.open(page, 'rt', encoding='utf-8') as stream:
                attributes = [row['attributes'] for row in json.load(stream)['features']]
            with self.subTest(family=family), self.root() as directory:
                self.compare(Path(directory).resolve(), fields, attributes)


if __name__ == '__main__':
    unittest.main()
