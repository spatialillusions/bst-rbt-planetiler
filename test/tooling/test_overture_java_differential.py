"""Small raw-partition fixture through the production Java land-cover entrypoint."""
import copy
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

from test_nga_java_differential import CLASSPATH, ROOT, digest, document, preparation_wrapper


def fingerprint(value):
    return hashlib.sha256(json.dumps(value, sort_keys=True, separators=(',', ':')).encode()).hexdigest()


@unittest.skipUnless(CLASSPATH and os.environ.get('RBT_DUCKDB_JDBC_TEST_JAR') and os.environ.get('RBT_SPATIAL_EXTENSION_TEST'),
                     'Set Java JDBC qualification paths')
class OvertureJavaDifferentialTests(unittest.TestCase):
    def invoke(self, request):
        if os.environ.get('RBT_PREPARATION_DIST_TEST'):
            distribution = Path(os.environ['RBT_PREPARATION_DIST_TEST'])
            request_file = Path(request['output']).with_suffix('.request.json')
            document(request_file, request)
            return subprocess.run(preparation_wrapper('OvertureLandcover') + ['-Request', str(request_file),
                                  '-DuckdbJar', str(distribution / 'lib/duckdb_jdbc-1.5.6.0-classes.jar')],
                                  capture_output=True, text=True, encoding='utf-8')
        return subprocess.run([shutil.which('java'), '-Xmx512m', '-XX:ActiveProcessorCount=1', '--enable-native-access=ALL-UNNAMED',
                               '-cp', CLASSPATH + os.pathsep + os.environ['RBT_DUCKDB_JDBC_TEST_JAR'],
                               'org.releasablebasemaptiles.rbt.PrepareOvertureLandcover', '--request-json', json.dumps(request)],
                              capture_output=True, text=True, encoding='utf-8')

    def fixture(self, root):
        import duckdb
        release = '2026-10-21.0'
        store = root / 'raw'
        store.mkdir()
        metadata = root / 'metadata'
        metadata.mkdir()
        files, entries, observations = [], [], []
        sys.path.insert(0, str(ROOT / 'scripts'))
        try:
            from lib import overture_updates as updates
            with duckdb.connect(config={'threads': 1, 'memory_limit': '128MB'}) as database:
                database.execute('LOAD spatial')
                for part in range(2):
                    name = f'part-{part:05}.parquet'
                    relative = f'{release}/products/base/land_cover/{name}'
                    target = store / relative
                    target.parent.mkdir(parents=True, exist_ok=True)
                    query = f"""SELECT id,subtype,struct_pack(min_zoom:=minimum,max_zoom:=maximum) AS cartography,
                        ST_GeomFromText('POLYGON((0 0,1 0,1 1,0 1,0 0))') AS geometry FROM (VALUES
                        ('urban-{part}','urban',8,10),('excluded-{part}','urban',10,12),
                        ('forest-{part}','forest',3,7),('future-{part}','future-class',4,6)) t(id,subtype,minimum,maximum)"""
                    database.execute(f"COPY ({query}) TO '{target.as_posix()}' (FORMAT PARQUET)")
                    readable = updates.verify_parquet(target, 'base/land_cover')
                    sha = digest(target)
                    entry = dict(id=f'overture/base/land_cover/{name}', path='overture/' + relative, format='geoparquet', zipped=False,
                                 url=f'https://overturemaps-us-west-2.s3.us-west-2.amazonaws.com/release/{release}/theme%3Dbase/type%3Dland_cover/{name}',
                                 expectedBytes=target.stat().st_size, etag='a' * 32, product='base/land_cover', expectedSha256=None)
                    info = target.stat()
                    document(Path(str(target) + '.source.json'), dict(status='complete', url=entry['url'], etag=entry['etag'],
                             bytes=entry['expectedBytes'], sha256=sha, fileIdentity=dict(device=info.st_dev, inode=info.st_ino,
                             bytes=info.st_size, mtimeNs=info.st_mtime_ns)))
                    entries.append(entry)
                    files.append(dict(entry=entry, relativePath=relative))
                    observations.append(dict(path=relative, product='base/land_cover', sha256=sha, parquet=readable))
        finally:
            sys.path.pop(0)
        catalog = dict(entries=entries)
        document(metadata / 'catalog.json', catalog)
        page = metadata / 'listing.xml'
        page.write_text('<ListBucketResult/>')
        plan = dict(kind='overture-update-plan-v2', release=release, files=files, catalogSha256=fingerprint(catalog),
                    products=['base/land_cover'], listings=[dict(product='base/land_cover', objects=2, complete=True,
                    pages=[dict(path=page.name, sha256=digest(page))])])
        plan['planSha256'] = fingerprint(plan)
        document(metadata / 'plan.json', plan)
        receipt = dict(kind='overture-sync-receipt-v2', status='complete', errors=[], planSha256=plan['planSha256'],
                       release=release, store=str(store), products=plan['products'], files=observations)
        document(metadata / 'receipt.json', receipt)
        return dict(schema='bst.overture-landcover-jdbc/v1', plan=str(metadata / 'plan.json'), sync_receipt=str(metadata / 'receipt.json'),
                    store=str(store), output=str(root / 'java.fgb'), spatial_extension=os.environ['RBT_SPATIAL_EXTENSION_TEST'],
                    memory_mb=128, scratch_bytes=64 * 1024 ** 2, reserve_bytes=0)

    def test_matches_previous_extraction_with_complete_partition_inventory(self):
        from osgeo import ogr
        with tempfile.TemporaryDirectory(prefix='overture-java-', dir=os.environ.get('RBT_JAVA_TEST_ROOT')) as directory:
            root = Path(directory).resolve()
            request = self.fixture(root)
            java = self.invoke(request)
            self.assertEqual(0, java.returncode, java.stderr)
            state = json.loads(java.stdout)
            self.assertEqual(6, state['rows'])
            self.assertEqual(2, state['inheritedSourceDigests'])
            self.assertEqual(0, state['rehashedSourceBytes'])
            sys.path.insert(0, str(ROOT / 'scripts'))
            try:
                from lib import overture_landcover as previous
                lock = root / 'runtime.json'
                document(lock, dict(scope='fixture selects the same installed spatial engine'))
                with patch.object(previous, 'runtime_check', return_value=Path(request['spatial_extension'])):
                    reference = previous.extract(request['plan'], request['store'], request['sync_receipt'], root / 'python.fgb',
                                                 lock, memory_mb=128, scratch_bytes=64 * 1024 ** 2, reserve_bytes=0)
            finally:
                sys.path.pop(0)
            self.assertEqual(reference['rows'], state['rows'])
            def records(path):
                dataset = ogr.Open(str(path), 0)
                rows = sorted((row.GetField('subtype'), row.GetField('min_zoom'), row.GetField('max_zoom'),
                               bytes(row.GetGeometryRef().ExportToWkb())) for row in dataset.GetLayer(0))
                dataset = None
                return rows
            self.assertEqual(records(root / 'python.fgb'), records(root / 'java.fgb'))
            self.assertFalse((root / 'java.fgb.partial').exists())
            self.assertTrue(all(Path(row['path']).is_file() for row in state['sources']))

    def test_missing_partition_receipt_rejects_before_publication(self):
        with tempfile.TemporaryDirectory(prefix='overture-java-', dir=os.environ.get('RBT_JAVA_TEST_ROOT')) as directory:
            root = Path(directory).resolve()
            request = self.fixture(root)
            receipt = json.loads(Path(request['sync_receipt']).read_text())
            receipt['files'].pop()
            document(Path(request['sync_receipt']), receipt)
            result = self.invoke(request)
            self.assertNotEqual(0, result.returncode)
            self.assertFalse(Path(request['output']).exists())
            self.assertFalse(Path(request['output'] + '.source.json').exists())

    def test_legacy_unbound_sources_are_hashed_once_and_receive_compatible_identity_cache(self):
        with tempfile.TemporaryDirectory(prefix='overture-java-', dir=os.environ.get('RBT_JAVA_TEST_ROOT')) as directory:
            root = Path(directory).resolve()
            request = self.fixture(root)
            sidecars = list((root / 'raw').rglob('*.parquet.source.json'))
            for path in sidecars:
                value = json.loads(path.read_text())
                value.pop('fileIdentity')
                document(path, value)
            first = self.invoke(request)
            self.assertEqual(0, first.returncode, first.stderr)
            self.assertGreater(json.loads(first.stdout)['rehashedSourceBytes'], 0)
            self.assertEqual(2, len(list((root / 'raw').rglob('*.parquet.identity.json'))))
            request['output'] = str(root / 'second.fgb')
            second = self.invoke(request)
            self.assertEqual(0, second.returncode, second.stderr)
            self.assertEqual(0, json.loads(second.stdout)['rehashedSourceBytes'])


if __name__ == '__main__':
    unittest.main()
