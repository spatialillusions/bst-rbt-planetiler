"""Actual native gap recovery must use the identical parent and retain raw tags."""
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]


@unittest.skipUnless(os.name == 'nt', 'Pinned native Windows diagnostic tier')
class CountryGapTest(unittest.TestCase):
    def test_native_recovery_fills_only_missing_ways_with_their_nodes_and_rejects_parent_drift(self):
        import osmium
        with tempfile.TemporaryDirectory(dir=ROOT/'test-output', prefix='country-gap-') as tmp:
            folder = Path(tmp); base = folder/'base'; base.mkdir()
            parent = folder/'parent.osm'
            nodes = '<node id="1" lon="0" lat="0"/><node id="2" lon="0.1" lat="0"/><node id="3" lon="2" lat="2"><tag k="name" v="outside node"/></node><node id="4" lon="3" lat="2"/>'
            first = '<way id="10"><nd ref="1"/><nd ref="2"/><tag k="waterway" v="river"/></way>'
            missing = '<way id="20"><nd ref="3"/><nd ref="4"/><tag k="waterway" v="river"/><tag k="name" v="outside way"/></way>'
            relation = '<relation id="100" version="1"><member type="way" ref="10" role="main_stream"/><member type="way" ref="20" role="main_stream"/><tag k="type" v="waterway"/><tag k="waterway" v="river"/></relation>'
            parent.write_text('<osm version="0.6">'+nodes+first+missing+relation+'</osm>', encoding='utf-8', newline='')
            partial = folder/'partial.osm'; partial.write_text('<osm version="0.6">'+nodes+first+relation+'</osm>', encoding='utf-8', newline='')
            source = base/'country.staging.osm.pbf'
            tool = ROOT/'.tools/geo/Library/bin/osmium.exe'
            result = subprocess.run([str(tool), 'cat', str(partial), '-o', str(source)], capture_output=True)
            self.assertEqual(0, result.returncode, result.stderr)
            result = subprocess.run([sys.executable, str(ROOT/'scripts/check-osm-context.py'), str(source), '--work-directory', str(base/'context'), '--maximum-database-gib', '.1'], capture_output=True)
            self.assertEqual(1, result.returncode, result.stderr)
            digest = hashlib.sha256(source.read_bytes()).hexdigest()
            (base/'extraction.complete.json').write_text(json.dumps({'status': 'verified-native-extraction', 'bytes': source.stat().st_size, 'sha256': digest, 'artifacts': []}), encoding='utf-8')
            recipe = {'input': parent.relative_to(ROOT).as_posix(), 'inputSha256': hashlib.sha256(parent.read_bytes()).hexdigest(), 'inputBytes': parent.stat().st_size}
            config = folder/'request.json'; config.write_text(json.dumps(recipe), encoding='utf-8')
            work = folder/'diagnostic'
            command = [sys.executable, str(ROOT/'scripts/diagnose-country-member-gaps.py'), '--base-work', str(base), '--config', str(config), '--work-directory', str(work)]
            bounded = [sys.executable, str(ROOT/'scripts/run-windows-memory-bounded.py'), '--memory-mib', '512', '--seconds', '120', '--receipt', str(folder/'resource.json'), '--', *command]
            result = subprocess.run(bounded, capture_output=True, timeout=140)
            self.assertEqual(0, result.returncode, result.stderr.decode(errors='replace'))
            report = json.loads((work/'diagnostic.json').read_text()); self.assertEqual(1, report['missingWays'])
            self.assertEqual('complete-dependency-supplement-not-country-publication', report['status'])
            recovered = list(osmium.FileProcessor(report['path']).with_filter(osmium.filter.EntityFilter(osmium.osm.WAY)))
            # FileProcessor objects are ephemeral; inspect values in iteration.
            values = [(way.id, dict(way.tags), [node.ref for node in way.nodes]) for way in osmium.FileProcessor(report['path'], entities=osmium.osm.WAY)]
            self.assertEqual([(20, {'waterway': 'river', 'name': 'outside way'}, [3, 4])], values)
            node_values = [(node.id, dict(node.tags)) for node in osmium.FileProcessor(report['path'], entities=osmium.osm.NODE)]
            self.assertEqual([(3, {'name': 'outside node'}), (4, {})], node_values)
            self.assertEqual(digest, hashlib.sha256(source.read_bytes()).hexdigest())
            recipe['inputSha256'] = '0'*64; config.write_text(json.dumps(recipe), encoding='utf-8')
            command[-1] = str(folder/'wrong-parent')
            rejected = subprocess.run(command, capture_output=True, timeout=30)
            self.assertNotEqual(0, rejected.returncode); self.assertIn(b'differs from the pinned planet', rejected.stderr)


if __name__ == '__main__': unittest.main()
