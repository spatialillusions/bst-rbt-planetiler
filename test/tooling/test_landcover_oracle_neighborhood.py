"""Complete-envelope selection must retain enclosing geometry and recursive members."""
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
OSMIUM = ROOT / '.tools/geo/Library/bin/osmium.exe'


@unittest.skipUnless(os.name == 'nt' and OSMIUM.is_file() and importlib.util.find_spec('osmium'), 'Pinned Windows GIS environment is required')
class NeighborhoodSelectionTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(prefix='neighborhood-selector-', dir=ROOT / 'test-output')
        self.directory = Path(self.temporary.name)
        points = [(-2, -2), (2, -2), (2, 2), (-2, 2), (20, 20), (21, 20), (21, 21), (20, 21), (40, 40), (41, 40), (41, 41), (40, 41)]
        xml = '<osm version="0.6">'+''.join(f'<node id="{index}" version="1" lon="{x}" lat="{y}"/>' for index, (x, y) in enumerate(points, 1))
        for identifier, refs in [(1, [1, 2, 3, 4, 1]), (2, [5, 6, 7, 8, 5]), (3, [9, 10, 11, 12, 9])]:
            xml += f'<way id="{identifier}" version="1">'+''.join(f'<nd ref="{ref}"/>' for ref in refs)+f'<tag k="landuse" v="forest"/><tag k="name" v="original-way-{identifier}"/></way>'
        xml += '<relation id="1" version="1"><member type="way" ref="1" role="outer"/><member type="way" ref="2" role="outer"/><tag k="type" v="multipolygon"/></relation>'
        xml += '<relation id="2" version="1"><member type="relation" ref="1" role="outer"/><tag k="type" v="multipolygon"/></relation>'
        xml += '<relation id="3" version="1"><member type="way" ref="3" role="outer"/><tag k="type" v="multipolygon"/></relation></osm>'
        source = self.directory / 'parent.osm'
        source.write_text(xml, encoding='utf-8')
        self.source = self.directory / 'parent.osm.pbf'
        subprocess.run([OSMIUM, 'cat', source, '-o', self.source, '--no-progress'], check=True, capture_output=True, timeout=30)
        self.digest = hashlib.sha256(self.source.read_bytes()).hexdigest()

    def tearDown(self):
        self.temporary.cleanup()

    def select(self, digest):
        work = self.directory / 'selection'
        command = [sys.executable, ROOT / 'scripts/select-landcover-oracle-neighborhood.py', '--input', self.source,
                   '--expected-input-sha256', digest, '--bounds=-0.1,-0.1,0.1,0.1', '--work-directory', work]
        return subprocess.run(list(map(str, command)), cwd=ROOT, capture_output=True, text=True, timeout=60), work

    def test_enclosing_way_and_nested_relation_keep_complete_outside_members_and_tags(self):
        completed, work = self.select(self.digest)
        self.assertEqual(0, completed.returncode, completed.stderr)
        report = json.loads((work / 'selection.json').read_text(encoding='utf-8'))
        self.assertEqual('complete-selected-graphs', report['status'])
        self.assertEqual([1], report['selectedWayIds'])
        self.assertEqual([1, 2], report['selectedRelationIds'])
        self.assertEqual(0, report['subgraph']['missingReferences'])
        self.assertEqual((8, 2, 2), tuple(report['subgraph'][name] for name in ['nodes', 'ways', 'relations']))
        import osmium
        objects = {}
        for item in osmium.FileProcessor(str(work / 'neighborhood.osm.pbf')):
            if isinstance(item, osmium.osm.Way):
                objects[item.id] = {'tags': dict(item.tags), 'refs': [node.ref for node in item.nodes]}
        self.assertEqual('original-way-2', objects[2]['tags']['name'])
        self.assertEqual([5, 6, 7, 8, 5], objects[2]['refs'])
        self.assertNotIn(3, objects)
        self.assertFalse(report['sourceTagsOrCoordinatesEdited'])
        self.assertFalse(report['fullRegionalUnionContext'])

    def test_parent_digest_mismatch_records_failure_before_extracting_any_data(self):
        completed, work = self.select('0'*64)
        self.assertNotEqual(0, completed.returncode)
        report = json.loads((work / 'selection.json').read_text(encoding='utf-8'))
        self.assertEqual('failed', report['status'])
        self.assertIn('SHA mismatch', report['error'])
        self.assertFalse((work / 'neighborhood.osm.pbf').exists())


if __name__ == '__main__':
    unittest.main()
