import importlib.util
import hashlib
import json
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location('relation_audit', ROOT/'scripts/audit-osm-relations.py')
import sys
sys.path.insert(0, str(ROOT/'scripts'))
audit = importlib.util.module_from_spec(spec)
spec.loader.exec_module(audit)


class RelationAuditTests(unittest.TestCase):
    def test_frozen_duplicate_edge_context_has_every_original_reference(self):
        fixture = ROOT/'src/test/resources/fixtures/landcover-duplicate-edges.osm.pbf'
        metadata = json.loads((fixture.parent/'landcover-duplicate-edges.metadata.json').read_text(encoding='utf-8'))
        self.assertEqual(metadata['fixture']['sha256'], hashlib.sha256(fixture.read_bytes()).hexdigest())
        self.assertFalse(metadata['sourceExceptionApproved'])
        result = audit.inspect(fixture, metadata['relationIds'])
        self.assertEqual((114, 14, 2, 0), tuple(result[k] for k in ['nodes', 'ways', 'relations', 'missingReferences']))
        self.assertEqual([{'1557416807': 2}, {'1560123808': 2}], [c['outer']['duplicateWayReferences'] for c in result['cases']])

    def test_ids_reject_duplicates_and_invalid_or_unbounded_input(self):
        self.assertEqual([1, 3], audit.relation_ids('3\n1\n'))
        for value in ['', '1 1', '-1', 'r123', '0', str(2**63), '١', ' '.join(map(str, range(1, 1002)))]:
            with self.subTest(value=value[:30]), self.assertRaises(ValueError):
                audit.relation_ids(value)

    def test_endpoint_graph_distinguishes_closed_parts_gaps_duplicates_and_roles(self):
        members = [{'type': 'w', 'ref': i, 'role': role} for i, role in [(1, 'outer'), (2, ''), (3, 'inner'), (4, 'outer'), (4, 'outer'), (5, 'outer'), (6, 'outer')]]
        ways = {1: [1, 2, 1], 2: [3, 4], 3: [5, 6, 5], 4: [7, 8], 5: [9]}
        nodes = {3: [10, 20], 4: [10.01, 20], 7: [30, 30], 8: [30.1, 30]}
        outer = audit.endpoint_graph(members, ways, nodes, 'outer')
        self.assertEqual([1], outer['closedWays'])
        self.assertEqual([3, 4], outer['oddEndpointNodes'])
        self.assertEqual({'4': 2}, outer['duplicateWayReferences'])
        self.assertEqual([5], outer['shortWays'])
        self.assertEqual([6], outer['missingWays'])
        self.assertEqual([3, 4], outer['nearestOddEndpointPair']['nodes'])
        self.assertAlmostEqual(.01, outer['nearestOddEndpointPair']['degreesEuclidean'])
        self.assertEqual([3], audit.endpoint_graph(members, ways, nodes, 'inner')['closedWays'])

    def test_even_graph_does_not_claim_validity_and_large_gap_search_is_bounded(self):
        members = [{'type': 'w', 'ref': i, 'role': 'outer'} for i in range(1001)]
        ways = {i: [2*i+1, 2*i+2] for i in range(1001)}
        result = audit.endpoint_graph(members, ways, {}, 'outer')
        self.assertEqual(2002, len(result['oddEndpointNodes']))
        self.assertTrue(result['gapSearchSkipped'])
        self.assertIsNone(result['nearestOddEndpointPair'])
        self.assertIn('do not prove', result['interpretation'])


if __name__ == '__main__':
    unittest.main()
