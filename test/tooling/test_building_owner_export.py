"""Owner snapshots must conserve bytes, release source locks and reject drift."""
from contextlib import closing
import hashlib
import json
import os
from pathlib import Path
import sqlite3
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT/'scripts'))
from lib.building_owner_export import CommittedReader, copy_owner, subset_plan, require_source_manifest, validation_report_argument
from lib.building_shards import Assembly, canonical, file_sha
from lib.family_proofs import inspect_family


def plan():
    return {'formatVersion': 1, 'kind': 'independent-building-ownership', 'minzoom': 11, 'maxzoom': 12,
            'ownershipZoom': 11, 'haloPixelsAtMinimumZoom': 8, 'outputBounds': [0, 0, 1, 1],
            'tileRanges': {'11': {'minX': 1, 'maxX': 3, 'minY': 1, 'maxY': 2},
                           '12': {'minX': 2, 'maxX': 6, 'minY': 2, 'maxY': 4}},
            'jobs': [{'id': f'z11_x{x}_y1', 'owner': [11, x, 1], 'selection': {'formatVersion': 1, 'purpose': 'owned-building-shard'}} for x in [1, 2]]}


def write(path, value):
    Path(path).write_text(json.dumps(value), encoding='utf-8', newline='')


class OwnerExportTest(unittest.TestCase):
    def test_legacy_validator_alias_cannot_escape_real_generated_output_root(self):
        output=self.root/'test-output';output.mkdir();inside=output/'nested/report.json';inside.parent.mkdir()
        self.assertEqual(inside.resolve(),validation_report_argument(inside,self.root).resolve())
        for path in [output,self.root/'outside.json',output/'..'/'outside.json']:
            with self.assertRaisesRegex(ValueError,'escaped generated'):validation_report_argument(path,self.root)

    def test_source_manifest_alias_keeps_unique_path_and_content_binding(self):
        source=self.root/'manifest.json';source.write_bytes(b'authenticated manifest')
        alias_dir=self.root/'alias';alias_dir.mkdir();alias=alias_dir/'..'/'manifest.json'
        expected=file_sha(source)
        require_source_manifest({str(alias):expected},source,expected,file_sha)
        copy=self.root/'unrelated.json';copy.write_bytes(source.read_bytes())
        for pins in [{str(copy):expected},{str(source):expected,str(alias):expected},{str(source):'0'*64},{}]:
            with self.assertRaisesRegex(ValueError,'Parent building source manifest'):require_source_manifest(pins,source,expected,file_sha)
        source.write_bytes(b'changed manifest')
        with self.assertRaises(ValueError):require_source_manifest({str(alias):expected},source,expected,file_sha)

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(); self.root = Path(self.temp.name)
        self.source = self.root/'parent.partial.mbtiles'; self.final = self.root/'parent.mbtiles'
        self.parent = plan()
        shard = self.root/'shard.mbtiles'
        with closing(sqlite3.connect(shard)) as c, c:
            c.execute('CREATE TABLE tiles(zoom_level,tile_column,tile_row,tile_data)')
            c.executemany('INSERT INTO tiles VALUES(?,?,?,?)', [(11, 1, 2046, b'a'), (12, 2, 4093, b'b'), (12, 2, 4092, b'c'), (12, 3, 4092, b'd')])
        with Assembly(self.source, self.parent, {'source': 'frozen'}) as a:
            a.ingest('z11_x1_y1', shard, {'archiveSha256': file_sha(shard)})
        self.reader = CommittedReader([self.source, self.final], page_rows=1)
        self.owner = self.reader.owners(['z11_x1_y1'])['z11_x1_y1']
        self.selected = subset_plan(self.parent, ['z11_x1_y1'])
    def tearDown(self):
        self.temp.cleanup()

    def test_exact_copy_can_resume_and_neighbour_is_not_implicitly_complete(self):
        output = self.root/'out.mbtiles'
        with Assembly(output, self.selected, {}) as a:
            self.assertEqual(4, copy_owner(self.reader, a, 'z11_x1_y1', self.owner, 1024**2))
            a.verify_contents(); self.assertEqual(1, a.finalize_metadata('test', [])['owners'])
        with Assembly(output, self.selected, {}) as a:
            a.verify_contents(); self.assertEqual(4, a.completed()['z11_x1_y1']['tiles'])
        with self.assertRaisesRegex(ValueError, 'not transactionally committed'):
            self.reader.owners(['z11_x1_y1', 'z11_x2_y1'])

    def test_source_writer_can_commit_between_every_page(self):
        count = 0
        for tile in self.reader.tiles(self.selected, self.selected['jobs'][0]):
            with closing(sqlite3.connect(self.source, timeout=.01)) as c, c:
                c.execute('INSERT OR REPLACE INTO _rbt_state VALUES(?,?)', ('concurrent-observation', str(count)))
            count += 1
        self.assertEqual(4, count)

    def test_payload_or_marker_change_rolls_back_entire_destination_owner(self):
        with closing(sqlite3.connect(self.source)) as c, c:
            c.execute('UPDATE tiles SET tile_data=? WHERE zoom_level=11', (b'changed',))
        with Assembly(self.root/'out.mbtiles', self.selected, {}) as a:
            with self.assertRaisesRegex(ValueError, 'count/digest differs'):
                copy_owner(self.reader, a, 'z11_x1_y1', self.owner, 1024**2)
            self.assertEqual({}, a.completed()); self.assertEqual(0, a.connection.execute('SELECT count(*) FROM tiles').fetchone()[0])

    def test_complete_rename_keeps_file_identity_but_replacement_is_rejected(self):
        self.reader.state(); os.rename(self.source, self.final)
        self.assertEqual(self.owner, self.reader.owners(['z11_x1_y1'])['z11_x1_y1'])
        replacement = self.root/'other.mbtiles'
        replacement.write_bytes(b'replacement, not the original SQLite file')
        os.replace(replacement, self.final)
        with self.assertRaisesRegex(ValueError, 'file identity changed'):
            self.reader.state()

    def test_page_blob_limit_rejects_before_returning_oversized_data(self):
        reader = CommittedReader([self.source], maximum_tile_bytes=1)
        with closing(sqlite3.connect(self.source)) as c, c:
            c.execute('UPDATE tiles SET tile_data=?', (b'two',))
        with self.assertRaisesRegex(ValueError, 'copy-page budget'):
            list(reader.tiles(self.selected, self.selected['jobs'][0]))

    def test_unknown_duplicate_and_nonrectangular_selections_reject(self):
        with self.assertRaises(ValueError): subset_plan(self.parent, [])
        with self.assertRaises(ValueError): subset_plan(self.parent, ['unknown'])
        with self.assertRaises(ValueError): subset_plan(self.parent, ['z11_x1_y1']*2)
        p = plan(); p['tileRanges'] = {'11': {'minX': 1, 'maxX': 3, 'minY': 1, 'maxY': 3}, '12': {'minX': 2, 'maxX': 6, 'minY': 2, 'maxY': 6}}
        p['jobs'] = [dict(job, id=f'z11_x{x}_y{y}', owner=[11, x, y]) for x in [1, 2] for y in [1, 2] for job in p['jobs'][:1]]
        with self.assertRaisesRegex(ValueError, 'complete rectangle'):
            subset_plan(p, ['z11_x1_y1', 'z11_x2_y2'])

    def publication(self):
        # A synthetic receipt tests the extra provenance gates. Actual MVT QA
        # is exercised separately through the native exporter control.
        profile = self.root/'frozen-profile.jar'; profile.write_bytes(b'profile')
        contract = self.root/'config/layer-contract.json'; contract.parent.mkdir(); contract.write_bytes(b'contract')
        credits = self.root/'config/source-credits.json'; credits.write_bytes(b'credits')
        self.profile = file_sha(profile); self.contract = file_sha(contract); self.credits = file_sha(credits)
        original_profile = self.root/'original/frozen-profile.jar'; original_profile.parent.mkdir(); original_profile.write_bytes(b'profile')
        parent_signature = {'pins': {str(original_profile): self.profile}}
        source_state = {'signature': canonical(parent_signature), 'plan': canonical(self.parent)}
        request = {'owners': ['z11_x1_y1'], 'parentSignatureSha256': hashlib.sha256(source_state['signature'].encode()).hexdigest(),
                   'parentPlanCanonicalSha256': hashlib.sha256(source_state['plan'].encode()).hexdigest(),
                   'profileArtifactSha256': self.profile, 'comparisonBounds': self.selected['outputBounds']}
        artifacts = []
        build = {'status': 'partial-development', 'processingFailures': 0, 'sdkGeometryFailureCount': 0,
                 'profileArtifactSha256': self.profile, 'contractSha256': self.contract, 'enabledLayers': ['building_polygon']}
        for name, value in [('owner.mbtiles.build.json', build), ('owner.validation.json', {'status': 'pass', 'errors': 0, 'tiles': 4}), ('metrics.json', {'exitCode': 0})]:
            p = self.root/name; write(p, value); artifacts.append({'path': str(p), 'sha256': file_sha(p)})
        owner = dict(self.owner, evidence=canonical({'profileArtifactSha256': self.profile, 'artifacts': artifacts}))
        snapshot_path = self.root/'snapshot.json'
        snapshot = {'sourceState': source_state, 'request': request, 'owners': {'z11_x1_y1': owner},
                    'sourcePinCopies': [{'original': str(original_profile), 'copy': str(profile), 'sha256': self.profile}]}
        write(snapshot_path, snapshot)
        signature = {'pins': {str(profile): self.profile, str(contract): self.contract, str(credits): self.credits}}
        output = self.root/'published.mbtiles'
        with Assembly(output, self.selected, signature) as a:
            # Match the original snapshot evidence while retaining exact tile bytes.
            copy_owner(self.reader, a, 'z11_x1_y1', self.owner, 1024**2)
            a.connection.execute('UPDATE _rbt_shards SET evidence=?', (owner['evidence'],)); a.connection.commit()
            summary = a.finalize_metadata('test', [])
            with a.connection: a.connection.execute('INSERT INTO metadata VALUES(?,?)', ('rbt:ownership_scope', 'complete-selected-owner-plan'))
        summary.update(scope='complete-selected-owner-plan', parentOwners=2)
        report = self.root/'whole.validation.json'; write(report, {'status': 'pass', 'errors': 0, 'tiles': 4, 'archiveBytes': output.stat().st_size, 'layers': {'building_polygon': 4}})
        source_manifest = self.root/'manifest.json'; write(source_manifest, {'status': 'complete'})
        resource = self.root/'resource.json'; write(resource, {'status': 'complete', 'exitCode': 0, 'kernel': {'limitFlags': 0x2200, 'aggregateCommitLimitBytes': 4*1024**3}})
        self.state = {'status': 'partial-development', 'processingFailures': 0, 'profileArtifactSha256': self.profile,
                      'signature': signature, 'ownership': summary, 'outputBytes': output.stat().st_size, 'outputSha256': file_sha(output),
                      'validationReport': str(report), 'validationReportSha256': file_sha(report), 'sourceManifest': str(source_manifest), 'sourceManifestSha256': file_sha(source_manifest),
                      'sourceExport': {'kind': 'verified-committed-owner-subset-v1', 'snapshot': str(snapshot_path), 'snapshotSha256': file_sha(snapshot_path), 'memoryReceipt': str(resource), 'memoryReceiptSha256': file_sha(resource)}}
        self.output = output; self.receipt = Path(str(output)+'.build.json'); write(self.receipt, self.state)

    def inspect(self):
        return inspect_family(self.output, file_sha, self.contract, self.credits)

    def test_complete_subset_receipt_is_accepted_and_hash_updated_payload_tampering_rejects(self):
        self.publication(); accepted = self.inspect()
        self.assertEqual('verified-selected-building-owners', accepted['kind'])
        self.assertEqual(['z11_x1_y1'], accepted['context']['ownerIds'])
        with closing(sqlite3.connect(self.output)) as c, c:
            c.execute('UPDATE tiles SET tile_data=? WHERE zoom_level=11', (b'z',))
        self.state['outputSha256'] = file_sha(self.output); write(self.receipt, self.state)
        with self.assertRaisesRegex(ValueError, 'tile payload/count differs'): self.inspect()

    def test_scope_stripping_and_forged_resource_success_are_rejected(self):
        self.publication(); self.state['ownership'].pop('scope'); write(self.receipt, self.state)
        with self.assertRaisesRegex(ValueError, 'undeclared scope'): self.inspect()
        self.state['ownership']['scope'] = 'complete-selected-owner-plan'
        path = Path(self.state['sourceExport']['memoryReceipt']); value = json.loads(path.read_text()); value['exitCode'] = 7; write(path, value)
        self.state['sourceExport']['memoryReceiptSha256'] = file_sha(path); write(self.receipt, self.state)
        with self.assertRaisesRegex(ValueError, 'resource proof differs'): self.inspect()


if __name__ == '__main__': unittest.main()
