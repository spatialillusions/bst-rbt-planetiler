import hashlib,json
from pathlib import Path
import sqlite3
import sys
import tempfile
import unittest

sys.path.insert(0,str(Path(__file__).resolve().parents[2]/'scripts'))
from lib.building_relocation import rebase_signature,transition,digest
from lib.building_shards import canonical

def sha(path):return hashlib.sha256(Path(path).read_bytes()).hexdigest()

class RelocationTests(unittest.TestCase):
    def setUp(self):self.temp=tempfile.TemporaryDirectory();self.root=Path(self.temp.name);self.old=self.root/'old';self.new=self.root/'new';self.new.mkdir();self.pin=self.new/'profile.jar';self.pin.write_bytes(b'frozen profile');self.original={'pins':{str(self.old/'profile.jar'):sha(self.pin)},'heap':'4g','threads':12,'sourceMode':'raw-proj'}
    def tearDown(self):self.temp.cleanup()
    def test_only_namespaces_change_with_identical_pin_bytes(self):
        result,mapping=rebase_signature(self.original,self.old,self.new,sha)
        self.assertEqual(result['pins'],{str(self.pin.resolve()):sha(self.pin)});self.assertEqual(result['heap'],'4g');self.assertNotEqual(digest(result),digest(self.original));self.assertEqual(mapping[0]['original'],str(self.old/'profile.jar'))
    def test_changed_missing_and_outside_pins_are_refused(self):
        self.pin.write_bytes(b'changed')
        with self.assertRaisesRegex(ValueError,'bytes differ'):rebase_signature(self.original,self.old,self.new,sha)
        self.pin.unlink()
        with self.assertRaisesRegex(ValueError,'bytes differ'):rebase_signature(self.original,self.old,self.new,sha)
        self.original['pins']={str(self.root/'outside.jar'):'0'*64}
        with self.assertRaisesRegex(ValueError,'outside original'):rebase_signature(self.original,self.old,self.new,sha)
    def test_transaction_preserves_tiles_and_original_signature_and_rejects_stale_replay(self):
        relocated,_=rebase_signature(self.original,self.old,self.new,sha);db=sqlite3.connect(':memory:')
        try:
            db.executescript('CREATE TABLE _rbt_state(key TEXT PRIMARY KEY,value TEXT);CREATE TABLE tiles(data BLOB);INSERT INTO tiles VALUES(X\'010203\');')
            db.execute('INSERT INTO _rbt_state VALUES(?,?)',('signature',canonical(self.original)));db.commit();receipt={'old':digest(self.original),'new':digest(relocated)}
            result=transition(db,self.original,relocated,receipt)
            self.assertEqual(result,digest(receipt));self.assertEqual(db.execute('SELECT data FROM tiles').fetchone()[0],b'\x01\x02\x03');self.assertEqual(db.execute("SELECT value FROM _rbt_state WHERE key='signatureBeforeRelocation'").fetchone()[0],canonical(self.original))
            with self.assertRaisesRegex(ValueError,'signature changed'):transition(db,self.original,relocated,receipt)
            self.assertEqual(db.execute("SELECT value FROM _rbt_state WHERE key='signature'").fetchone()[0],canonical(relocated))
        finally:db.close()
    def test_failed_signature_update_rolls_back_both_ledger_entries(self):
        relocated,_=rebase_signature(self.original,self.old,self.new,sha);db=sqlite3.connect(':memory:')
        try:
            db.execute('CREATE TABLE _rbt_state(key TEXT PRIMARY KEY,value TEXT)')
            db.execute('INSERT INTO _rbt_state VALUES(?,?)',('signature',canonical(self.original)));db.commit()
            db.execute("CREATE TRIGGER reject_update BEFORE UPDATE ON _rbt_state BEGIN SELECT RAISE(ABORT,'simulated metadata write failure'); END")
            with self.assertRaisesRegex(sqlite3.IntegrityError,'simulated metadata write failure'):transition(db,self.original,relocated,{'old':digest(self.original),'new':digest(relocated)})
            self.assertEqual([('signature',canonical(self.original))],db.execute('SELECT key,value FROM _rbt_state').fetchall())
        finally:db.close()
    def test_runtime_or_content_changes_cannot_be_called_relocation(self):
        relocated,_=rebase_signature(self.original,self.old,self.new,sha);db=sqlite3.connect(':memory:')
        try:
            relocated['heap']='8g'
            with self.assertRaisesRegex(ValueError,'non-path'):transition(db,self.original,relocated,{})
            relocated['heap']='4g';relocated['pins'][str(self.pin)]='f'*64
            with self.assertRaisesRegex(ValueError,'content identities'):transition(db,self.original,relocated,{})
        finally:db.close()

if __name__=='__main__':unittest.main()
