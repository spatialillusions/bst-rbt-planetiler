import copy
import hashlib
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location('landcover_threading', ROOT/'scripts/compare-landcover-threading.py')
module = importlib.util.module_from_spec(spec); spec.loader.exec_module(module)


class NativeConservationTest(unittest.TestCase):
    def record(self, operation='union', context='z13 cell 1,2'):
        return dict(operation=operation, context=context, inputGeometries=2, inputVertices=10, inputBytes=186,
                    inputSha256='a'*64, outputVertices=9, outputBytes=157, outputSha256='b'*64)

    def build(self, directory, groups):
        sessions = []
        for index, records in enumerate(groups):
            folder = directory/str(index); folder.mkdir(parents=True)
            calls = folder/'calls.jsonl'
            calls.write_text(''.join(json.dumps(dict(record, call=i+1))+'\n' for i, record in enumerate(records)), encoding='utf-8')
            (folder/'worker.json').write_text(json.dumps({'status': 'complete', 'calls': len(records)}), encoding='utf-8')
            sessions.append({'directory': str(folder), 'callsSha256': hashlib.sha256(calls.read_bytes()).hexdigest(),
                             'completedCalls': len(records), 'processAlive': False})
        return {'nativeGeometryPool': {'closedSessions': sessions}, 'landcoverSourceRepair': {},
                'deferredGeometry': {'landcover': {'nativeUnion': {}}}}

    def test_operation_scheduling_and_worker_assignment_do_not_change_complete_multisets(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp); union = self.record(); repair = self.record('make-valid', 'source-cascade')
            left = self.build(root/'left', [[union, union], [repair]])
            right = self.build(root/'right', [[repair, union], [union]])
            result = module.compare_native(left, right, root/'proof.sqlite')
            self.assertEqual(3, result['candidateCalls']); self.assertEqual(0, result['wkbMismatchSignatures'])
            self.assertEqual(0, result['contextMismatchSignatures'])

    def test_changed_wkb_missing_duplicates_and_changed_context_are_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp); original = self.record(); changed = copy.deepcopy(original); changed['outputSha256'] = 'c'*64
            left = self.build(root/'left', [[original, original]])
            for index, records in enumerate([[original, changed], [original]]):
                right = self.build(root/f'right-{index}', [records])
                self.assertGreater(module.compare_native(left, right, root/f'proof-{index}.sqlite')['wkbMismatchSignatures'], 0)
            changed = dict(original, context='another source')
            right = self.build(root/'context', [[original, changed]])
            result = module.compare_native(left, right, root/'context.sqlite')
            self.assertEqual(0, result['wkbMismatchSignatures']); self.assertGreater(result['contextMismatchSignatures'], 0)

    def test_unclosed_native_session_cannot_supply_conservation_evidence(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp); left = self.build(root/'left', [[self.record()]])
            right = self.build(root/'right', [[self.record()]])
            right['nativeGeometryPool']['closedSessions'][0]['processAlive'] = True
            with self.assertRaises(ValueError):
                module.compare_native(left, right, root/'proof.sqlite')
