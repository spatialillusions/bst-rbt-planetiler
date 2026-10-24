from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[2]/'scripts'))
from lib.generated_files import apparent_bytes


class GeneratedFilesTest(unittest.TestCase):
    def test_nested_files_and_absent_generated_tree(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp); (root/'nested').mkdir(); (root/'one').write_bytes(b'123')
            (root/'nested/two').write_bytes(b'12345')
            self.assertEqual(8, apparent_bytes(root)); self.assertEqual(0, apparent_bytes(root/'absent'))

    def test_disappearing_temporary_file_does_not_abort_monitor(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp); stable = root/'worker.json'; stable.write_bytes(b'123')
            removed = root/'worker.partial.json'
            with patch.object(Path, 'rglob', return_value=iter([removed, stable])):
                self.assertEqual(3, apparent_bytes(root))

    def test_permission_and_io_failures_remain_fatal(self):
        with tempfile.TemporaryDirectory() as tmp:
            for error in [PermissionError('denied'), OSError('disk failure')]:
                with patch.object(Path, 'rglob', return_value=iter([Path(tmp)/'file'])), patch.object(Path, 'stat', side_effect=error):
                    with self.assertRaises(type(error)): apparent_bytes(Path(tmp))
