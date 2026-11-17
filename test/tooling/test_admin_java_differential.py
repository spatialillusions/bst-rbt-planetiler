"""Optional bounded actual-source comparison of all six administrative outputs."""
import csv
import importlib.util
import itertools
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

from test_nga_java_differential import CLASSPATH, ROOT, digest, document


@unittest.skipUnless(CLASSPATH and os.environ.get('RBT_DUCKDB_JDBC_TEST_JAR') and os.environ.get('RBT_ADMIN_SOURCE_TEST_ROOT')
                     and os.environ.get('RBT_GDAL_CONFIG_TEST') and os.environ.get('RBT_SPATIAL_EXTENSION_TEST'),
                     'Set the installed GIS and bounded administrative source qualification paths')
class AdminJavaDifferentialTests(unittest.TestCase):
    def test_six_layers_match_previous_preparer(self):
        import duckdb
        from osgeo import gdal
        gdal.UseExceptions()
        source = Path(os.environ['RBT_ADMIN_SOURCE_TEST_ROOT'])
        config = Path(os.environ['RBT_GDAL_CONFIG_TEST'])
        with tempfile.TemporaryDirectory(prefix='admin-java-', dir=os.environ.get('RBT_JAVA_TEST_ROOT')) as directory:
            root = Path(directory).resolve()
            rule = root / 'vendor/rbt-schema/carto_sql/027_admin.sql'
            rule.parent.mkdir(parents=True)
            shutil.copyfile(ROOT / rule.relative_to(root), rule)
            document(root / 'vendor/rbt-schema-provenance.json', dict(files=[dict(path='carto_sql/027_admin.sql', sha256=digest(rule))]))
            for identifier in ('dos_lsib', 'fieldmaps_adm0_lines', 'fieldmaps_adm0_points', 'fieldmaps_adm0_polygons',
                               'fieldmaps_adm1_lines', 'fieldmaps_adm1_points', 'fieldmaps_adm2_lines', 'fieldmaps_adm2_points'):
                state = json.loads((source / 'test-data/prepared/auxiliary' / identifier / 'prepared.json').read_text())
                original = Path(state['validations'][0]['path'])
                original = original if original.is_absolute() else source / original
                output = root / 'test-data/prepared/auxiliary' / identifier / 'selected.gpkg'
                output.parent.mkdir(parents=True)
                dataset = gdal.VectorTranslate(str(output), str(original), options=gdal.VectorTranslateOptions(format='GPKG', limit=256))
                dataset = None
                document(output.parent / 'prepared.json', dict(status='complete', validations=[dict(path=str(output), logicalLayer=identifier)]))
            nga = root / 'test-data/auxiliary/nga-rest/global/administrative_regions/records.tsv'
            nga.parent.mkdir(parents=True)
            with (source / nga.relative_to(root)).open(encoding='utf-8', newline='') as incoming, nga.open('w', encoding='utf-8', newline='') as outgoing:
                writer = csv.writer(outgoing, delimiter='\t', lineterminator='\n')
                writer.writerows(itertools.islice(csv.reader(incoming, delimiter='\t'), 257))
            document(nga.with_name('records.source.json'), dict(status='complete', path=str(nga), sha256=digest(nga)))
            neState = json.loads((source / 'test-data/prepared/adapters/natural_earth_10m/selected.source.json').read_text())
            original = Path(neState['path'])
            ne = root / 'test-data/prepared/adapters/natural_earth_10m/ne.gpkg'
            ne.parent.mkdir(parents=True)
            dataset = gdal.VectorTranslate(str(ne), str(original if original.is_absolute() else source / original),
                                           options=gdal.VectorTranslateOptions(format='GPKG', layers=['ne_10m_admin_0_countries'], limit=256))
            dataset = None
            document(ne.parent / 'selected.source.json', dict(status='complete', path=str(ne), sha256=digest(ne)))
            environment = os.environ.copy()
            gis = json.loads(config.read_text(encoding='utf-8-sig'))
            environment['PATH'] = os.pathsep.join(gis['nativeDirectories']) + os.pathsep + environment['PATH']
            command = [shutil.which('java'), '-Xmx512m', '-XX:ActiveProcessorCount=1', '--enable-native-access=ALL-UNNAMED', '-cp',
                       CLASSPATH + os.pathsep + os.environ['RBT_DUCKDB_JDBC_TEST_JAR'], 'org.releasablebasemaptiles.rbt.PrepareAdmin',
                       '--context', str(root), '--spatial-extension', os.environ['RBT_SPATIAL_EXTENSION_TEST'], '--gdal-config', str(config)]
            result = subprocess.run(command, env=environment, capture_output=True, text=True, encoding='utf-8')
            self.assertEqual(0, result.returncode, result.stderr + result.stdout)
            spec = importlib.util.spec_from_file_location('previous_admin', ROOT / 'scripts/prepare-admin.py')
            previous = importlib.util.module_from_spec(spec)
            sys.path.insert(0, str(ROOT / 'scripts'))
            try:
                spec.loader.exec_module(previous)
            finally:
                sys.path.pop(0)
            # Both routes preserve the export whitelist. This diagnostic distance
            # audit contributes no values to any exported table.
            previous.ROOT, previous.RULE = root, rule
            (root / 'scripts/lib').mkdir(parents=True)
            shutil.copyfile(ROOT / 'scripts/lib/geodesy.py', root / 'scripts/lib/geodesy.py')
            java_output = root / 'test-data/prepared/adapters/admin'
            retained_java = root / 'test-output/java-admin'
            retained_java.parent.mkdir(exist_ok=True)
            java_output.rename(retained_java)
            with patch.object(sys, 'argv', ['prepare-admin.py']), patch.object(previous, 'audit_supplements', return_value=dict(mode='routine-fixture')):
                previous.main()
            with duckdb.connect() as database:
                database.execute('LOAD spatial')
                for layer in previous.LAYERS:
                    def rows(path):
                        cursor = database.execute('SELECT * EXCLUDE(geometry),hex(ST_AsWKB(geometry)) AS wkb FROM read_parquet(?)', [str(path)])
                        return [column[0] for column in cursor.description], sorted(cursor.fetchall(), key=repr)
                    self.assertEqual(rows(java_output / (layer + '.parquet')), rows(retained_java / (layer + '.parquet')), layer)


if __name__ == '__main__':
    unittest.main()
