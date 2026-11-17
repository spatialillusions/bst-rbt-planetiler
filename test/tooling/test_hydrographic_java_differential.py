"""Matched small-source qualification for the Java JDBC production entrypoint."""
import importlib.util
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


@unittest.skipUnless(CLASSPATH and os.environ.get('RBT_DUCKDB_JDBC_TEST_JAR')
                     and os.environ.get('RBT_SPATIAL_EXTENSION_TEST'), 'Set the Java JDBC qualification paths')
class HydrographicJavaDifferentialTests(unittest.TestCase):
    def invoke(self, context, extension):
        if os.environ.get('RBT_PREPARATION_DIST_TEST'):
            distribution = Path(os.environ['RBT_PREPARATION_DIST_TEST'])
            return subprocess.run(preparation_wrapper('Hydrographic') + ['-Context', str(context),
                                  '-SpatialExtension', str(extension), '-DuckdbJar',
                                  str(distribution / 'lib/duckdb_jdbc-1.5.6.0-classes.jar')],
                                  capture_output=True, text=True, encoding='utf-8')
        return subprocess.run([shutil.which('java'), '-Xmx512m', '-XX:ActiveProcessorCount=1', '--enable-native-access=ALL-UNNAMED',
                               '-cp', CLASSPATH + os.pathsep + os.environ['RBT_DUCKDB_JDBC_TEST_JAR'],
                               'org.releasablebasemaptiles.rbt.PrepareHydrographic', '--context', str(context),
                               '--spatial-extension', str(extension)], capture_output=True, text=True, encoding='utf-8')

    def test_full_entrypoint_matches_python_and_reuses_matching_output(self):
        import duckdb
        from osgeo import ogr, osr
        ogr.UseExceptions()
        with tempfile.TemporaryDirectory(prefix='hydro-java-', dir=os.environ.get('RBT_JAVA_TEST_ROOT')) as directory:
            root = Path(directory).resolve()
            rule = root / 'vendor/rbt-schema/carto_sql/006_geonames_hydrographic.sql'
            rule.parent.mkdir(parents=True)
            shutil.copyfile(ROOT / rule.relative_to(root), rule)
            document(root / 'vendor/rbt-schema-provenance.json', dict(files=[dict(path='carto_sql/006_geonames_hydrographic.sql', sha256=digest(rule))]))
            nga = root / 'test-data/auxiliary/nga-rest/global/hydrographic/records.tsv'
            nga.parent.mkdir(parents=True)
            nga.write_text('full_nm_nd\tdesig_cd\tname_rank\tdisplay\tnt\tlong_dd\tlat_dd\n'
                           'Conventional\tBAY\t\t\tC\t1\t1\nNative\tLK\t\t\tN\t1\t1\n'
                           'Variant\tSTM\t\t\tV\t2\t2\nMajor lake\tLKI\t\t\tN\t4\t4\n', encoding='utf-8')
            document(nga.with_name('records.source.json'), dict(status='complete', path=str(nga), sha256=digest(nga), rows=4, requestBounds=None))
            usgs = root / 'test-data/prepared/auxiliary/usgs_domestic_names/names.txt'
            usgs.parent.mkdir(parents=True)
            usgs.write_text('feature_name|feature_class|bgn_type|prim_long_dec|prim_lat_dec\n'
                            'Domestic stream|Stream|Official|-100|40\nOrigin excluded|Lake|Official|0|0\n'
                            'Wrapped longitude|Lake|Official|200|40\n', encoding='utf-8')
            document(usgs.parent / 'prepared.json', dict(status='complete', deep=False, validations=[dict(path=str(usgs), rows=3)]))
            ne = root / 'test-data/prepared/adapters/natural_earth_10m/ne.gpkg'
            ne.parent.mkdir(parents=True)
            spatial = osr.SpatialReference()
            spatial.ImportFromEPSG(4326)
            dataset = ogr.GetDriverByName('GPKG').CreateDataSource(str(ne))
            for name, rows in {
                'ne_10m_geography_marine_polys': [(123, 'Gulf of Mexico', 'Gulf', 2, 2.5)],
                'ne_10m_lakes': [(200, 'Major lake', 'Lake', 2, 3), (201, 'Lake Ontario', 'Lake', 1, 2)],
            }.items():
                layer = dataset.CreateLayer(name, spatial, ogr.wkbPolygon, options=['GEOMETRY_NAME=geom'])
                for field, kind in [('ne_id', ogr.OFTInteger64), ('name', ogr.OFTString), ('featurecla', ogr.OFTString),
                                    ('scalerank', ogr.OFTInteger), ('min_label', ogr.OFTReal)]:
                    layer.CreateField(ogr.FieldDefn(field, kind))
                for row in rows:
                    feature = ogr.Feature(layer.GetLayerDefn())
                    for index, value in enumerate(row):
                        feature.SetField(index, value)
                    feature.SetGeometry(ogr.CreateGeometryFromWkt('POLYGON((10 20,12 20,12 22,10 22,10 20))'))
                    layer.CreateFeature(feature)
                    feature = None
                layer = None
            dataset = None
            document(ne.parent / 'selected.source.json', dict(status='complete', path=str(ne), sha256=digest(ne)))
            extension = Path(os.environ['RBT_SPATIAL_EXTENSION_TEST'])
            first = self.invoke(root, extension)
            self.assertEqual(0, first.returncode, first.stderr + first.stdout)
            java_output = root / 'test-data/prepared/adapters/hydrographic-label/labels.parquet'
            spec = importlib.util.spec_from_file_location('previous_hydrographic', ROOT / 'scripts/prepare-hydrographic.py')
            previous = importlib.util.module_from_spec(spec)
            spec.loader.exec_module(previous)
            previous.ROOT, previous.RULE = root, rule
            python_output = root / 'test-output/python-hydrographic'
            with patch.object(sys, 'argv', ['prepare-hydrographic.py', '--output-directory', str(python_output)]):
                previous.main()
            with duckdb.connect() as database:
                database.execute('LOAD spatial')
                def rows(path):
                    cursor = database.execute('SELECT * EXCLUDE(geometry),hex(ST_AsWKB(geometry)) AS wkb FROM read_parquet(?) ORDER BY name', [str(path)])
                    return [item[0] for item in cursor.description], cursor.fetchall()
                self.assertEqual(rows(python_output / 'labels.parquet'), rows(java_output))
            cached = self.invoke(root, extension)
            self.assertEqual(0, cached.returncode, cached.stderr)
            self.assertIn('CACHED', cached.stdout)
            self.assertFalse(list((root / 'test-output/tmp').glob('hydrographic-java-*')))
            nga.write_text('changed source', encoding='utf-8')
            self.assertNotEqual(0, self.invoke(root, extension).returncode)


if __name__ == '__main__':
    unittest.main()
