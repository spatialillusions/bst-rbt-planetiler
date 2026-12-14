"""Check the published producer, its runtime assets, and JDBC provenance."""
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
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


@unittest.skipUnless(os.environ.get('RBT_STANDALONE_DIST_TEST'),
                     'Set RBT_STANDALONE_DIST_TEST to a published standalone distribution')
class StandaloneDistributionTests(unittest.TestCase):
    def setUp(self):
        self.root = Path(os.environ['RBT_STANDALONE_DIST_TEST']).resolve()
        self.source = Path(__file__).resolve().parents[2]
        self.fixtures = self.source / 'src/test/resources/fixtures'
        java_home = os.environ.get('JAVA_HOME')
        self.java = str(Path(java_home) / 'bin/java.exe') if java_home else 'java'

    def run_jar(self, cwd, *arguments, heap='512m', environment=None):
        return subprocess.run(
            [self.java, f'-Xmx{heap}', '-XX:ActiveProcessorCount=2', '-jar',
             str(self.root / 'planetiler-rbt.jar'), *arguments],
            cwd=cwd, check=False, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
            text=True, timeout=90, env=environment,
        )

    def assert_jar_succeeds(self, cwd, *arguments, heap='512m'):
        result = self.run_jar(cwd, *arguments, heap=heap)
        self.assertEqual(0, result.returncode, result.stdout)

    def verify_single_layer(self, context, archive, layer, *, expect_osm):
        build = json.loads(archive.with_suffix('.mbtiles.build.json').read_text(encoding='utf-8'))
        self.assertIs(expect_osm, build['osmPbfSourceRead'])
        self.assertEqual([layer], build['enabledLayers'])
        self.assertEqual(0, build['processingFailures'])
        self.assertEqual(0, build['sdkGeometryFailureCount'])
        self.assertEqual(archive.stat().st_size, build['outputBytes'])
        report = context / 'test-output' / f'{layer}-qa.json'
        self.assert_jar_succeeds(
            context, 'verify', str(archive), str(report), '--mode', 'deep', '--threads', '2'
        )
        audit = json.loads(report.read_text(encoding='utf-8'))
        self.assertEqual('pass', audit['status'])
        self.assertEqual(0, audit['errors'])
        self.assertGreater(audit['tiles'], 0)
        self.assertEqual({layer: audit['features']}, audit['layers'])
        self.assertGreater(audit['features'], 0)
        return build

    def test_inventory_contains_required_resources_and_notices(self):
        manifest = json.loads((self.root / 'distribution.json').read_text(encoding='utf-8-sig'))
        inventory = {row['path']: row for row in manifest['files']}
        self.assertEqual('windows-x86_64', manifest['platform'])
        self.assertFalse(manifest['python_runtime_required'])

        catalog = json.loads((self.root / 'resources/config/auxiliary-sources.json').read_text(encoding='utf-8-sig'))
        centerlines = next(row for row in catalog['entries'] if row['id'] == 'ne_physical_centerlines')
        required = {
            'LICENSE': 'vendor/planetiler/LICENSE',
            'NOTICE.md': 'NOTICE.md',
            'resources/config/runway-surfaces.json': 'config/runway-surfaces.json',
            f"resources/vendor/rbt-schema/{centerlines['localSource']}":
                f"vendor/rbt-schema/{centerlines['localSource']}",
        }
        for vendor_notice in (
            'planetiler/LICENSE', 'planetiler/NOTICE.md', 'rbt-schema/LICENSE', 'rbt-schema/NOTICE',
            'imposm/LICENSE', 'wagyu/LICENSE.md', 'wagyu/mapbox/LICENSE-wagyu',
            'wagyu/mapbox/LICENSE-geometry.hpp', 'wagyu/mapbox/LICENSE-variant',
        ):
            required[f'licenses/{vendor_notice}'] = f'vendor/{vendor_notice}'
        embedded = self.source / 'src/main/resources/META-INF/licenses'
        for notice in embedded.iterdir():
            required[f'licenses/embedded/{notice.name}'] = notice.relative_to(self.source)
        runtime_lock = json.loads((self.source / 'config/windows-runtime-lock.json').read_text(encoding='utf-8-sig'))
        notices = runtime_lock['notices']
        trees = runtime_lock['trees']
        files = runtime_lock['files']
        if manifest.get('runtime', {}).get('gis') == 'external':
            external_files = {'native/geodesic.h', 'native/spatial.duckdb_extension'}
            expected_pins = [row for row in files if row['path'] in external_files]
            self.assertEqual(expected_pins, manifest['runtime']['gisFiles'])
            self.assertEqual(trees + [runtime_lock['sourceGisGeos']['tree'], runtime_lock['sourcePreparationGeos']['tree']],
                             manifest['runtime']['gisTrees'])
            self.assertFalse(external_files.intersection(inventory))
            for name in ('native/runtime-layout.json', 'native/abt-geos.json'):
                self.assertNotIn(name, inventory)
            for tree in trees:
                self.assertFalse(any(path.startswith(tree['path'] + '/') for path in inventory))
            files = [row for row in files if row['path'] not in external_files]
            trees = []
            notices = [notice for notice in notices if notice['path'].startswith(('duckdb-1.5.6/', 'duckdb-jdbc-1.5.6.0/'))]
        else:
            geos = json.loads((self.root / 'native/abt-geos.json').read_text(encoding='utf-8-sig'))
            source_geos = runtime_lock.get('sourcePreparationGeos')
            if source_geos and all(geos[key].lower() == source_geos[key] for key in ('librarySha256', 'coreLibrarySha256')):
                notices = [notice for notice in notices if not notice['path'].startswith('shapely-2.2.0/')]
                notices.append(source_geos['notice'])
                tree = source_geos['tree']
                trees = [locked for locked in trees if locked['path'] != tree['path']] + [tree]
            source_gis = runtime_lock['sourceGisGeos']
            tree = source_gis['tree']
            if all(inventory[f"{tree['path']}/{library['name']}"]['sha256'] == library['sha256']
                   for library in source_gis['libraries']):
                trees = [locked for locked in trees if locked['path'] != tree['path']] + [tree]
        self.assertEqual({f"licenses/windows-runtime/{notice['path']}" for notice in notices},
                         {path for path in inventory if path.startswith('licenses/windows-runtime/')})
        for notice in notices:
            relative = notice['path']
            required[f'licenses/windows-runtime/{relative}'] = f'vendor/windows-runtime/{relative}'
            self.assertEqual(notice['sha256'], inventory[f'licenses/windows-runtime/{relative}']['sha256'])
        for locked in files:
            self.assertEqual(locked, inventory[locked['path']])
        for locked in trees:
            prefix = locked['path'] + '/'
            entries = [inventory[path] for path in sorted(inventory) if path.startswith(prefix)]
            rows = ''.join(f"{row['path'][len(prefix):]}\t{row['bytes']}\t{row['sha256']}\n" for row in entries)
            self.assertEqual(locked['fileCount'], len(entries))
            self.assertEqual(locked['inventorySha256'], hashlib.sha256(rows.encode('utf-8')).hexdigest())

        for member, source in required.items():
            with self.subTest(member=member):
                actual = (self.root / member).read_bytes()
                self.assertEqual((self.source / source).read_bytes(), actual)
                self.assertEqual(len(actual), inventory[member]['bytes'])
                self.assertEqual(hashlib.sha256(actual).hexdigest(), inventory[member]['sha256'])
        with zipfile.ZipFile(self.root / 'planetiler-rbt.jar') as jar:
            for name in ('LICENSE', 'NOTICE.md'):
                self.assertEqual((self.root / name).read_bytes(), jar.read(f'META-INF/{name}'))
            for notice in embedded.iterdir():
                self.assertEqual(notice.read_bytes(), jar.read(f'META-INF/licenses/{notice.name}'))

    def test_external_gis_binding_is_required_only_for_gis_commands(self):
        manifest = json.loads((self.root / 'distribution.json').read_text(encoding='utf-8-sig'))
        if manifest.get('runtime', {}).get('gis') != 'external':
            self.skipTest('External GIS manifest required')
        environment = os.environ.copy()
        environment.pop('RBT_WINDOWS_GIS_ROOT', None)
        with tempfile.TemporaryDirectory(prefix='rbt external GIS ') as temporary:
            for arguments in (('doctor',), ('prepare-hydrographic', '--context', temporary)):
                missing = self.run_jar(temporary, *arguments, environment=environment)
                self.assertNotEqual(0, missing.returncode, missing.stdout)
                self.assertIn('Set RBT_WINDOWS_GIS_ROOT', missing.stdout)
            environment['RBT_WINDOWS_GIS_ROOT'] = 'relative'
            help_result = self.run_jar(temporary, '--help', environment=environment)
            self.assertEqual(0, help_result.returncode, help_result.stdout)
            self.assertIn('RBT_WINDOWS_GIS_ROOT', help_result.stdout)
            relative = self.run_jar(temporary, 'doctor', environment=environment)
            self.assertNotEqual(0, relative.returncode, relative.stdout)
            self.assertIn('RBT_WINDOWS_GIS_ROOT must be an absolute path', relative.stdout)
            if installed := os.environ.get('RBT_EXTERNAL_WINDOWS_GIS_TEST_ROOT'):
                environment['RBT_WINDOWS_GIS_ROOT'] = installed
                doctor = self.run_jar(temporary, 'doctor', heap='1g', environment=environment)
                self.assertEqual(0, doctor.returncode, doctor.stdout)
                self.assertIn('"status":"pass"', doctor.stdout)
                requested = Path(temporary) / 'not-spatial.duckdb_extension'
                requested.write_bytes(b'wrong extension')
                unpinned = self.run_jar(temporary, 'prepare-hydrographic', '--context', temporary,
                                        '--spatial-extension', str(requested), environment=environment)
                self.assertNotEqual(0, unpinned.returncode, unpinned.stdout)
                self.assertIn('Requested DuckDB Spatial extension differs from the runtime pin', unpinned.stdout)

    def test_legacy_build_with_output_first_initializes_context(self):
        with tempfile.TemporaryDirectory(prefix='rbt legacy build ') as temporary:
            context = Path(temporary).resolve() / 'fresh context'
            result = self.run_jar(
                temporary, '--output=unused.mbtiles', '--osm-path=missing.osm.pbf',
                '--layers=building_polygon', f'--working-directory={context}', heap='256m',
            )
            self.assertNotEqual(0, result.returncode, result.stdout)
            self.assertIn('Input is missing/not finalized: missing.osm.pbf', result.stdout)
            for relative in (
                'config/layer-contract.json', 'config/runway-surfaces.json',
                'vendor/rbt-schema/static_data/ne_physical_centerlines.fgb.zip',
            ):
                self.assertTrue((context / relative).is_file(), relative)


    def test_local_pbf_build_and_archive_verification(self):
        with tempfile.TemporaryDirectory(prefix='rbt local PBF ') as temporary:
            work = Path(temporary).resolve()
            context = work / 'fresh context'
            osm = self.fixtures / 'washington-parks.osm.pbf'
            archive = work / 'parks.mbtiles'
            self.assert_jar_succeeds(
                work, f'--output={archive}', f'--osm-path={osm}', '--layers=park_polygon',
                f'--working-directory={context}', '--minzoom=9', '--maxzoom=13',
                '--threads=2', '--bounds=world', '--nodemap-type=sortedtable',
                '--nodemap-storage=mmap', '--free-osm-after-read=false', heap='1g',
            )
            self.verify_single_layer(context, archive, 'park_polygon', expect_osm=True)

    def test_verified_local_buildings_store_and_archive_verification(self):
        with tempfile.TemporaryDirectory(prefix='rbt local buildings ') as temporary:
            work = Path(temporary).resolve()
            context = work / 'fresh context'
            self.assert_jar_succeeds(work, 'init', '--directory', str(context))

            store = work / 'synthetic local store'
            shard = store / 'synthetic.parquet'
            store.mkdir()
            shutil.copyfile(self.fixtures / 'building-dateline-synthetic.parquet', shard)
            size = shard.stat().st_size
            digest = hashlib.sha256(shard.read_bytes()).hexdigest()
            url = 'https://example.invalid/synthetic-buildings.parquet'
            catalog = {'overtureRelease': 'synthetic', 'entries': [{
                'id': 'synthetic-building', 'product': 'buildings/building',
                'path': 'overture/synthetic.parquet', 'format': 'geoparquet',
                'expectedBytes': size, 'url': url,
            }]}
            (context / 'config/auxiliary-sources.json').write_text(json.dumps(catalog), encoding='utf-8')
            shard.with_suffix('.parquet.source.json').write_text(json.dumps({
                'status': 'complete', 'bytes': size, 'sha256': digest, 'url': url,
            }), encoding='utf-8')
            bounds = [179, 19, 180, 23]
            request = work / 'prepare-buildings.json'
            manifest = work / 'verified-buildings.json'
            request.write_text(json.dumps({
                'context': str(context), 'store': str(store), 'output': str(manifest),
                'scope': 'regional', 'processingBounds': bounds,
            }), encoding='utf-8')
            self.assert_jar_succeeds(
                context, 'prepare-building-inputs', '--request', str(request)
            )
            archive = work / 'buildings.mbtiles'
            osm = self.fixtures / 'washington-parks.osm.pbf'
            self.assert_jar_succeeds(
                context, 'build', f'--osm-path={osm}', f'--output={archive}',
                '--layers=building_polygon', '--buildings-mode=raw', f'--buildings-manifest={manifest}',
                f'--bounds={",".join(map(str, bounds))}', '--minzoom=11', '--maxzoom=13', '--threads=2',
                heap='1g',
            )
            build = self.verify_single_layer(context, archive, 'building_polygon', expect_osm=False)
            source, = build['auxiliaryInputs']
            self.assertEqual('overture_buildings', source['id'])
            self.assertEqual('raw', source['mode'])
            verified_shard, = source['files']
            self.assertEqual(digest, verified_shard['sha256'])

    def test_import_user_regional_buildings_without_a_catalog_or_download_receipt(self):
        with tempfile.TemporaryDirectory(prefix='rbt imported buildings ') as temporary:
            work = Path(temporary).resolve()
            context = work / 'fresh context'
            self.assert_jar_succeeds(work, 'init', '--directory', str(context))
            shard = work / 'user supplied buildings.parquet'
            shutil.copyfile(self.fixtures / 'building-dateline-synthetic.parquet', shard)
            digest = hashlib.sha256(shard.read_bytes()).hexdigest()
            manifest = work / 'imported-buildings.json'
            request = work / 'request.json'
            bounds = [179, 19, 180, 23]
            request.write_text(json.dumps({
                'schema': 'bst.rbt.overture-regional-buildings/v1',
                'release': '2026-11-18.0', 'sourceDescription': 'Synthetic regional fixture',
                'processingBounds': bounds, 'output': str(manifest),
                'files': [{'path': str(shard), 'sha256': digest}],
            }), encoding='utf-8')
            self.assert_jar_succeeds(context, 'import-overture-buildings', '--request', str(request))
            archive = work / 'imported.mbtiles'
            osm = self.fixtures / 'washington-parks.osm.pbf'
            self.assert_jar_succeeds(
                context, 'build', f'--osm-path={osm}', f'--output={archive}',
                '--layers=building_polygon', '--buildings-mode=raw', f'--buildings-manifest={manifest}',
                f'--bounds={",".join(map(str, bounds))}', '--minzoom=11', '--maxzoom=13', '--threads=2',
                heap='1g',
            )
            build = self.verify_single_layer(context, archive, 'building_polygon', expect_osm=False)
            source, = build['auxiliaryInputs']
            self.assertEqual('raw-regional-import', source['mode'])
            self.assertEqual('caller-declared', source['coverageEvidence'])
            self.assertEqual(digest, source['files'][0]['sha256'])


if __name__ == '__main__':
    unittest.main()
