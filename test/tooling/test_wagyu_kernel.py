import gzip
import io
import json
from pathlib import Path
import struct
import sys
import tempfile
import unittest
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT/'scripts'))
from lib.wagyu_kernel import Wagyu, commands_from_wkb, wkb_from_commands
import lib.wagyu_kernel as kernel_module


class WagyuKernelTest(unittest.TestCase):
    def test_wrong_binary_hash_is_rejected_before_loading(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary); (root/'config').mkdir(); (root/'.tools').mkdir()
            (root/'.tools/bad.dll').write_bytes(b'not a library')
            (root/'config/wagyu-kernel.json').write_text(json.dumps({'library': '.tools/bad.dll', 'binarySha256': '0'*64, 'maximumVertices': 100}), encoding='utf-8')
            with patch.object(kernel_module, 'ROOT', root), self.assertRaisesRegex(ValueError, 'differs from qualified lock'):
                Wagyu()
    def test_every_actual_original_cleanup_stage_keeps_ordered_commands(self):
        with gzip.open(ROOT/'src/test/resources/fixtures/military-wagyu-original.json.gz', 'rt', encoding='utf-8') as stream:
            fixture = json.load(stream)
        kernel = Wagyu(); count = 0
        for row in fixture['cases']:
            actual = [kernel.clean_commands(commands, 2_000_000) for commands in row['scaled']]
            # Capture order between independent feature threads is unspecified.
            # Every ring's commands and complete per-tile multiset must agree.
            key = lambda commands: json.dumps(commands, separators=(',', ':'))
            self.assertEqual(sorted(map(key, row['cleaned'])), sorted(map(key, actual)), str(row['xyz']))
            count += len(actual)
        self.assertEqual(175, len(fixture['cases'])); self.assertEqual(189, count)

    def test_wkb_transport_retains_self_intersection_and_ring_order(self):
        commands = [(1, 0, 0), (2, 4, 4), (2, 0, 4), (2, 4, 0), (2, 0, 0)]
        raw = struct.pack('>BIII', 0, 3, 1, len(commands))+b''.join(struct.pack('>dd', x, y) for _, x, y in commands)
        self.assertEqual(commands, commands_from_wkb(raw, 5))
        with self.assertRaises(ValueError): commands_from_wkb(raw, 4)
        with self.assertRaises(ValueError): commands_from_wkb(raw+b'x', 5)
        with self.assertRaises(ValueError): commands_from_wkb(raw[:-1], 5)

    def test_protocol_receipt_and_integer_validation(self):
        commands = [(1, 0, 0), (2, 8, 0), (2, 8, 8), (2, 0, 8), (2, 0, 0)]
        raw = wkb_from_commands(commands); stream = io.BytesIO(struct.pack('>I', len(raw))+raw)
        output, receipt = Wagyu().request(stream, 1, 100, lambda source, length: source.read(length))
        self.assertEqual(5, receipt['inputVertices']); self.assertEqual(5, receipt['outputVertices'])
        self.assertEqual('wagyu-clean', receipt['operation']); self.assertEqual(5, len(commands_from_wkb(output, 100)))
        bad = bytearray(raw); struct.pack_into('<d', bad, 22, .5)
        with self.assertRaises(ValueError): commands_from_wkb(bad, 100)
        with self.assertRaises(ValueError): Wagyu().clean_commands([(1, 2**26, 0)], 100)
        with self.assertRaises(ValueError): Wagyu().request(io.BytesIO(), 2, 100, lambda source, length: source.read(length))


if __name__ == '__main__': unittest.main()
