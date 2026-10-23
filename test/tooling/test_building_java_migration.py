import copy
import hashlib
import json
from pathlib import Path
import sqlite3
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / 'scripts'))
from lib.building_java_migration import revised_signature, transition, REPLACEMENTS, ADDITIONS
from lib.building_shards import canonical
from lib.building_relocation import digest


def sha(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


class SharedJavaMigrationTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.originals = {}
        pins = {}
        for relative in REPLACEMENTS | ADDITIONS | {'profile.jar'}:
            p = self.root / relative
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_bytes(('new ' + relative).encode())
            if relative in REPLACEMENTS:
                old = self.root / 'saved' / relative
                old.parent.mkdir(parents=True, exist_ok=True)
                old.write_bytes(('old ' + relative).encode())
                self.originals[relative] = str(old)
                pins[str(p)] = sha(old)
            elif relative not in ADDITIONS:
                pins[str(p)] = sha(p)
        self.original = {'pins': pins, 'heap': '4g', 'threads': 12, 'sourceMode': 'raw-proj'}
        self.reviewed = {p: sha(self.root / p) for p in REPLACEMENTS | ADDITIONS}

    def tearDown(self):
        self.temp.cleanup()

    def plan(self):
        return revised_signature(self.original, self.root, self.originals, self.reviewed, sha)

    def test_only_reviewed_helpers_change_and_dependencies_are_added(self):
        revised = self.plan()
        self.assertEqual(len(revised['pins']), len(self.original['pins']) + 2)
        self.assertEqual(revised['pins'][str(self.root / 'profile.jar')], self.original['pins'][str(self.root / 'profile.jar')])
        self.assertEqual(revised['heap'], '4g')
        self.assertEqual(revised['threads'], 12)

    def test_changed_frozen_profile_or_changed_recovery_copy_cannot_migrate(self):
        (self.root / 'profile.jar').write_bytes(b'changed frozen profile')
        with self.assertRaisesRegex(ValueError, 'Unreviewed'):
            self.plan()
        (self.root / 'profile.jar').write_bytes(b'new profile.jar')
        Path(next(iter(self.originals.values()))).write_bytes(b'wrong original')
        with self.assertRaisesRegex(ValueError, 'Unreviewed'):
            self.plan()

    def test_unreviewed_dependency_and_overbroad_plan_are_refused(self):
        (self.root / 'scripts/lib/java_toolchain.py').write_bytes(b'changed after review')
        with self.assertRaisesRegex(ValueError, 'dependency'):
            self.plan()
        with self.assertRaisesRegex(ValueError, 'Only the two'):
            revised_signature(self.original, self.root, {}, self.reviewed, sha)

    def test_transaction_preserves_tiles_history_and_rejects_replay_or_settings_change(self):
        revised = self.plan()
        db = sqlite3.connect(':memory:')
        try:
            db.executescript("CREATE TABLE _rbt_state(key TEXT PRIMARY KEY,value TEXT);CREATE TABLE tiles(data BLOB);INSERT INTO tiles VALUES(X'010203');")
            db.execute('INSERT INTO _rbt_state VALUES(?,?)', ('signature', canonical(self.original)))
            db.commit()
            receipt = {'backupVerified': True, 'runtimeIdentical': True, 'oldSignatureSha256': digest(self.original), 'newSignatureSha256': digest(revised)}
            transition(db, self.original, revised, receipt)
            self.assertEqual(db.execute('SELECT data FROM tiles').fetchone()[0], b'\x01\x02\x03')
            self.assertEqual(db.execute("SELECT value FROM _rbt_state WHERE key='signatureBeforeSharedJava'").fetchone()[0], canonical(self.original))
            with self.assertRaisesRegex(ValueError, 'signature changed'):
                transition(db, self.original, revised, receipt)
            invalid = copy.deepcopy(revised)
            invalid['threads'] = 16
            with self.assertRaisesRegex(ValueError, 'settings'):
                transition(db, self.original, invalid, receipt)
        finally:
            db.close()

    def test_failed_transaction_rolls_back_and_missing_backup_is_not_accepted(self):
        revised = self.plan()
        db = sqlite3.connect(':memory:')
        try:
            db.execute('CREATE TABLE _rbt_state(key TEXT PRIMARY KEY,value TEXT)')
            db.execute('INSERT INTO _rbt_state VALUES(?,?)', ('signature', canonical(self.original)))
            db.commit()
            receipt = {'backupVerified': True, 'runtimeIdentical': True, 'oldSignatureSha256': digest(self.original), 'newSignatureSha256': digest(revised)}
            with self.assertRaisesRegex(ValueError, 'backup'):
                transition(db, self.original, revised, {})
            db.execute("CREATE TRIGGER fail_update BEFORE UPDATE ON _rbt_state BEGIN SELECT RAISE(ABORT,'injected failure'); END")
            with self.assertRaisesRegex(sqlite3.IntegrityError, 'injected failure'):
                transition(db, self.original, revised, receipt)
            self.assertEqual(db.execute('SELECT * FROM _rbt_state').fetchall(), [('signature', canonical(self.original))])
        finally:
            db.close()


if __name__ == '__main__':
    unittest.main()
