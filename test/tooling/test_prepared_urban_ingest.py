import json
from pathlib import Path
import sqlite3
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0,str(Path(__file__).resolve().parents[2]/'scripts'))
from lib import abt220_geometry as geometry
from lib import prepared_urban_ingest_v1 as ingest
from shapely.geometry import box


class UrbanIngestTest(unittest.TestCase):
    def setUp(self):
        temporary=tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root=Path(temporary.name)
        extract=self.root/'extract.bin'
        extract.write_bytes(b'fixture source identity')
        receipt=self.root/'extract.json'
        receipt.write_text(json.dumps(dict(status='complete',schema='abt.overture-landcover-extract/v1',
            upstreamCommit=geometry.UPSTREAM,source='fresh-raw-parquet',product='base/land_cover',
            bytes=extract.stat().st_size,sha256=ingest.pin(extract)['sha256'])))
        self.source=ingest.bindings(ingest.pin(extract),ingest.pin(receipt))
        self.rows=[dict(geometry=box(i,-.03,i+.06,.03),subtype='urban',min_zoom=8) for i in (0,1)]
        self.store=self.root/'ingest.sqlite'
        store=geometry.DiskIndex(self.store)
        for row in self.rows:store.add(geometry.urban_open(row,10000))
        store.db.commit()
        self.receipt=self.root/'ingest.json'
        ingest.checkpoint(store.db,self.store,self.receipt,self.source,ingest.pin(geometry.__file__),10000)
        store.close()

    def test_partial_seen_recovery_resets_all_and_preserves_original(self):
        db=sqlite3.connect(self.store)
        db.execute('UPDATE features SET seen=1 WHERE id=1')
        db.execute('CREATE TABLE queue(id INTEGER PRIMARY KEY,done INTEGER DEFAULT 0)')
        db.execute('INSERT INTO queue VALUES(1,1)')
        db.commit();db.close()
        before=ingest.pin(self.store)
        expected=list(geometry.builtup(self.rows,self.root/'reference.sqlite',10000))
        recovered=list(geometry.builtup(iter(()),self.root/'recovered.sqlite',10000,workers=2,
            ingest_receipt=self.receipt,source_binding=self.source))
        def encoded(rows):
            return [(geometry.to_wkb(r['geometry']),r['area'],r['class'],r['subclass']) for r in rows]
        self.assertEqual(encoded(expected),encoded(recovered))
        self.assertEqual(2,len(recovered))
        self.assertEqual(before,ingest.pin(self.store))

    def test_store_mutation_rejected_before_destination_creation(self):
        db=sqlite3.connect(self.store)
        db.execute('UPDATE features SET g=? WHERE id=1',(geometry.to_wkb(box(0,0,1,1)),))
        db.commit();db.close()
        destination=self.root/'rejected.sqlite'
        with self.assertRaisesRegex(ValueError,'content changed'):
            ingest.recover(self.receipt,destination,self.source,10000)
        self.assertFalse(destination.exists())

    def test_changed_source_and_vertex_policy_are_rejected(self):
        Path(self.source['extract']['path']).write_bytes(b'changed')
        with self.assertRaisesRegex(ValueError,'dependency changed'):
            ingest.recover(self.receipt,self.root/'changed.sqlite',self.source,10000)
        with self.assertRaisesRegex(ValueError,'Compatible explicit'):
            ingest.recover(self.receipt,self.root/'policy.sqlite',self.source,20000)

    def test_legacy_requires_known_producer_queue_and_closed_evidence(self):
        db=sqlite3.connect(self.store)
        producer=ingest.pin(geometry.__file__)
        evidence=self.root/'closed.json'
        evidence.write_text('{"status":"closed"}')
        arguments=(db,self.store,self.root/'legacy.json',self.source,producer,10000)
        with self.assertRaisesRegex(ValueError,'Recognized legacy'):
            ingest.checkpoint(*arguments,legacy=True)
        with patch.object(ingest,'LEGACY_IMPLEMENTATION',producer['sha256']):
            with self.assertRaisesRegex(ValueError,'queue marker'):
                ingest.checkpoint(*arguments,legacy=True,closed_evidence=[ingest.pin(evidence)])
            db.execute('CREATE TABLE queue(id INTEGER PRIMARY KEY,done INTEGER DEFAULT 0)')
            db.commit()
            ingest.checkpoint(*arguments,legacy=True,closed_evidence=[ingest.pin(evidence)])
            restored=ingest.recover(self.root/'legacy.json',self.root/'legacy-copy.sqlite',self.source,10000)
            self.assertEqual(0,restored.execute('SELECT sum(seen) FROM features').fetchone()[0])
            restored.close()
        db.close()


if __name__=='__main__':unittest.main()
