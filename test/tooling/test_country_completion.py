"""Native transitive-parent regression and strict same-snapshot publication."""
import hashlib
import json
import os
import shutil
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT/'scripts'))
from lib.country_completion import check_overlap, value


def write(path, data):
    Path(path).write_text(json.dumps(data), encoding='utf-8', newline='')


@unittest.skipUnless(os.name == 'nt', 'Native Windows completion resource tier')
class CountryCompletionTest(unittest.TestCase):
    def call(self, command, expected=0, seconds=160):
        result = subprocess.run(list(map(str, command)), cwd=ROOT, capture_output=True, timeout=seconds)
        self.assertEqual(expected, result.returncode, result.stderr.decode(errors='replace')[-3000:])
        return result

    def test_original_smart_parent_gap_is_repaired_and_published_with_cache_and_recovery_gates(self):
        self.exercise_completion('diagnose-country-member-gaps.py')

    def test_batched_recovery_is_published_with_the_same_native_conservation_and_resume_gates(self):
        self.exercise_completion('diagnose-country-members-batched.py')

    def exercise_completion(self,diagnostic_script):
        import osmium
        with tempfile.TemporaryDirectory(dir=ROOT/'test-output', prefix='country-completion-') as tmp:
            folder = Path(tmp); parent = folder/'parent.osm'; outline = folder/'outline.geojson'
            # The second river is retained as the parent of an intersecting
            # tributary. Its own main_stream ways are entirely outside the box.
            parent.write_text('''<osm version="0.6"><node id="1" lon="0" lat="0"/><node id="2" lon="0.01" lat="0"/><node id="3" lon="2" lat="2"><tag k="name" v="outside node"/></node><node id="4" lon="2.1" lat="2"/><node id="5" lon="3" lat="3"/><node id="6" lon="3.1" lat="3"/><way id="10"><nd ref="1"/><nd ref="2"/><tag k="waterway" v="river"/></way><way id="15"><nd ref="1"/><nd ref="3"/><tag k="highway" v="path"/></way><way id="20"><nd ref="3"/><nd ref="4"/><tag k="waterway" v="river"/><tag k="name" v="outside way"/></way><way id="30"><nd ref="5"/><nd ref="6"/><tag k="waterway" v="river"/></way><relation id="100"><member type="way" ref="10" role="main_stream"/><tag k="type" v="waterway"/><tag k="waterway" v="river"/></relation><relation id="200"><member type="way" ref="20" role="main_stream"/><member type="way" ref="30" role="main_stream"/><member type="relation" ref="100" role="tributary"/><tag k="type" v="waterway"/><tag k="waterway" v="river"/></relation></osm>''', encoding='utf-8', newline='')
            write(outline, {'type': 'Polygon', 'coordinates': [[[-.02, -.02], [.02, -.02], [.02, .02], [-.02, .02], [-.02, -.02]]]})
            recipe = {'formatVersion': 1, 'kind': 'country-validation-osm-v1', 'id': 'country-parent-gap',
                      'input': parent.relative_to(ROOT).as_posix(), 'inputSha256': hashlib.sha256(parent.read_bytes()).hexdigest(), 'inputBytes': parent.stat().st_size,
                      'strategy': 'smart', 'strategyOptions': ['types=multipolygon,boundary,waterway'],
                      'processingBounds': [-.1, -.1, .1, .1], 'comparisonBounds': [-.05, -.05, .05, .05],
                      'outline': {'path': outline.relative_to(ROOT).as_posix(), 'sha256': hashlib.sha256(outline.read_bytes()).hexdigest(), 'bounds': [-.02, -.02, .02, .02]},
                      'spatialContext': 'processing-bounds-not-global-closure'}
            config = folder/'recipe.json'; write(config, recipe); base = folder/'base'
            initial = [sys.executable, ROOT/'scripts/prepare-country-osm.py', '--config', config,
                       '--output', folder/'rejected.osm.pbf', '--work-directory', base, '--memory-mib', '512',
                       '--maximum-output-gib', '.05', '--maximum-work-gib', '.2', '--maximum-context-gib', '.1',
                       '--reserve-free-gib', '0', '--additional-reserved-gib', '0', '--minimum-host-free-gib', '0', '--maximum-seconds', '120']
            rejected = self.call(initial, expected=1)
            self.assertIn(b'context failed', rejected.stderr)
            self.assertFalse((folder/'rejected.osm.pbf').exists())
            source = base/'country.staging.osm.pbf'
            source_hash = hashlib.sha256(source.read_bytes()).hexdigest()
            gap = json.loads(Path(str(source)+'.river-check.json').read_text())
            self.assertEqual(2, gap['missingRequiredWayMembers']); self.assertEqual(200, gap['missingRelations'][0]['relation'])
            diagnostic = folder/'diagnostic'; resource = diagnostic/'resource.json'
            recover = [sys.executable, ROOT/'scripts/run-windows-memory-bounded.py', '--memory-mib', '512', '--seconds', '120', '--receipt', resource, '--',
                       sys.executable, ROOT/'scripts'/diagnostic_script, '--base-work', base, '--config', config, '--work-directory', diagnostic]
            self.call(recover)
            output = folder/'complete.osm.pbf'; work = folder/'completion'
            complete = [sys.executable, ROOT/'scripts/complete-country-members.py', '--config', config, '--base-work', base, '--diagnostic-work', diagnostic,
                        '--output', output, '--work-directory', work, '--memory-mib', '512', '--maximum-seconds', '120',
                        '--maximum-output-gib', '.05', '--maximum-work-gib', '.2', '--maximum-context-gib', '.1', '--reserve-free-gib', '0', '--additional-reserved-gib', '0']
            self.call(complete)
            state = json.loads(Path(str(output)+'.source.json').read_text())
            self.assertEqual('complete', state['status']); self.assertEqual(2, state['completion']['missingWaysRecovered'])
            self.assertEqual(recipe['inputSha256'], state['parentSourceSha256']); self.assertFalse(state['spatialContext']['globalClosureProven'])
            self.assertEqual(0, state['waterwayRelationReferences']['missingRequiredWayMembers'])
            self.assertEqual({'changesets': 0, 'nodes': 6, 'ways': 4, 'relations': 2}, state['fileInfo']['data']['count'])
            # Entire tiny object union, including source tags, refs and node
            # coordinates; original relations remain in the output unchanged.
            def all_values(path):
                values = []
                for obj in osmium.FileProcessor(str(path)):
                    if obj.type_str() == 'r':
                        values.append(('r', obj.id, dict(obj.tags), [(m.type, m.ref, m.role) for m in obj.members]))
                    else: values.append(value(obj))
                return values
            self.assertEqual({'nodes': 1, 'ways': 0}, state['completion']['objectConservation']['identicalOverlap'])
            self.assertEqual(all_values(parent), all_values(output))
            self.assertEqual(source_hash, hashlib.sha256(source.read_bytes()).hexdigest())
            cached = self.call(complete); self.assertIn(b'CACHED', cached.stdout)
            before = hashlib.sha256(output.read_bytes()).hexdigest()
            changed = self.call(complete+['--maximum-output-gib', '.06'], expected=1)
            self.assertIn(b'incompatible identity/budgets', changed.stderr)
            self.assertEqual(before, hashlib.sha256(output.read_bytes()).hexdigest())
            # Recover the narrow final rename/sidecar boundary from the pending
            # receipt, without rewriting the original rejected evidence.
            manifest = Path(str(output)+'.source.json'); pending = work/'pending-publication.json'
            write(pending, state); manifest.unlink(); Path(str(output)+'.river-check.json').unlink()
            self.call(complete); self.assertTrue(manifest.exists()); self.assertFalse(pending.exists())
            self.assertEqual(before, hashlib.sha256(output.read_bytes()).hexdigest())
            # Simulate interruption after the verified merge. Reuse only the
            # identical bytes/checkpoint; repeat post-merge checks with fresh
            # per-attempt logs rather than appending concatenated JSON.
            shutil.copyfile(output, work/'country.merged.osm.pbf')
            output.unlink(); manifest.unlink()
            Path(str(output)+'.area-check.json').unlink(); Path(str(output)+'.river-check.json').unlink()
            resumed = self.call(complete)
            self.assertIn(b'REUSED verified merged country checkpoint', resumed.stdout)
            self.assertEqual(before, hashlib.sha256(output.read_bytes()).hexdigest())

    def test_different_content_at_same_node_id_version_rejects_before_native_merge(self):
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp); base = folder/'base.osm'; supplement = folder/'supplement.osm'
            base.write_text('<osm version="0.6"><node id="1" version="1" lon="0" lat="0"/></osm>', encoding='utf-8')
            supplement.write_text('<osm version="0.6"><node id="1" version="1" lon="1" lat="0"/><node id="2" lon="2" lat="0"/><way id="20"><nd ref="1"/><nd ref="2"/></way></osm>', encoding='utf-8')
            with self.assertRaisesRegex(ValueError, 'different content/version'):
                check_overlap(base, supplement, {20})
            with self.assertRaisesRegex(ValueError, 'exactly requested ways'):
                check_overlap(base, supplement, {21})


if __name__ == '__main__': unittest.main()
