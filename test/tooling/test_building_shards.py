import hashlib
from contextlib import ExitStack
import importlib.util
import json
from pathlib import Path
import sqlite3
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[2]
spec=importlib.util.spec_from_file_location('building_shards',ROOT/'scripts/lib/building_shards.py')
module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module)


def plan():
    return {'formatVersion':1,'kind':'independent-building-ownership','minzoom':11,'maxzoom':12,'ownershipZoom':11,
            'haloPixelsAtMinimumZoom':8,'outputBounds':[0,0,1,1],
            'tileRanges':{'11':{'minX':1,'maxX':3,'minY':1,'maxY':2},'12':{'minX':2,'maxX':6,'minY':2,'maxY':4}},
            'jobs':[{'id':f'z11_x{x}_y1','owner':[11,x,1],'selection':{'formatVersion':1,'purpose':'owned-building-shard'}} for x in [1,2]]}


def archive(path,rows):
    connection=sqlite3.connect(path)
    connection.execute('CREATE TABLE tiles(zoom_level INTEGER,tile_column INTEGER,tile_row INTEGER,tile_data BLOB)')
    connection.executemany('INSERT INTO tiles VALUES(?,?,?,?)',[(z,x,2**z-y-1,data) for z,x,y,data in rows]);connection.commit();connection.close()
    return {'archiveSha256':module.file_sha(path),'validationSha256':'synthetic-unit-test'}


class BuildingShardsTest(unittest.TestCase):
    def test_ownership_filters_halos_and_resumes_committed_and_empty_owners(self):
        with tempfile.TemporaryDirectory() as directory, ExitStack() as stack:
            root=Path(directory);a=root/'a.mbtiles';b=root/'b.mbtiles';output=root/'assembly.mbtiles';p=plan()
            first=archive(a,[(11,1,1,b'a'),(11,2,1,b'neighbour-halo'),(12,2,2,b'b'),(12,3,3,b'c'),(12,4,3,b'neighbour-halo')])
            second=archive(b,[(11,2,1,b'd'),(11,1,1,b'neighbour-halo'),(12,4,2,b'e'),(12,5,3,b'f')])
            assembly=stack.enter_context(module.Assembly(output,p,{'frozen':'one'}))
            self.assertEqual(3,assembly.ingest('z11_x1_y1',a,first));assembly.close()
            assembly=stack.enter_context(module.Assembly(output,p,{'frozen':'one'}))
            self.assertEqual(3,assembly.ingest('z11_x1_y1',a,first))
            with self.assertRaisesRegex(ValueError,'incomplete'):assembly.finalize_metadata('test',[])
            self.assertEqual(3,assembly.ingest('z11_x2_y1',b,second))
            result=assembly.finalize_metadata('test',[]);self.assertEqual(6,result['tiles']);self.assertEqual(2,result['owners'])
            assembly.verify_contents()
            self.assertEqual([b'a',b'd',b'b',b'c',b'e',b'f'],[row[0] for row in assembly.connection.execute('SELECT tile_data FROM tiles ORDER BY zoom_level,tile_column,tile_row')])
            assembly.close()
            with self.assertRaisesRegex(ValueError,'different frozen'):module.Assembly(output,p,{'frozen':'two'})
            empty=root/'empty.mbtiles';empty_evidence=archive(empty,[]);other=stack.enter_context(module.Assembly(root/'empty-assembly.mbtiles',p,{}))
            for job in p['jobs']:self.assertEqual(0,other.ingest(job['id'],empty,empty_evidence))
            self.assertEqual(2,len(other.finalize_metadata('test',[])['emptyOwners']));other.close()

    def test_valid_sqlite_blob_mutation_is_detected_by_owner_digest(self):
        with tempfile.TemporaryDirectory() as directory, ExitStack() as stack:
            root=Path(directory);source=root/'a.mbtiles';evidence=archive(source,[(11,1,1,b'original')])
            assembly=stack.enter_context(module.Assembly(root/'assembly.mbtiles',plan(),{}));assembly.ingest('z11_x1_y1',source,evidence);assembly.verify_contents()
            assembly.connection.execute("UPDATE tiles SET tile_data=?",(b'changed-valid-sqlite-value',));assembly.connection.commit()
            self.assertEqual('ok',assembly.connection.execute('PRAGMA quick_check').fetchone()[0])
            with self.assertRaisesRegex(ValueError,'tile bytes changed'):assembly.verify_contents()

    def test_duplicate_tile_rejects_entire_owner_and_corrupt_source_cannot_enter(self):
        with tempfile.TemporaryDirectory() as directory, ExitStack() as stack:
            root=Path(directory);a=root/'a.mbtiles';output=root/'assembly.mbtiles'
            evidence=archive(a,[(11,1,1,b'a'),(11,1,1,b'duplicate')]);assembly=stack.enter_context(module.Assembly(output,plan(),{}))
            with self.assertRaises(sqlite3.IntegrityError):assembly.ingest('z11_x1_y1',a,evidence)
            self.assertEqual({},assembly.completed());self.assertEqual(0,assembly.connection.execute('SELECT count(*) FROM tiles').fetchone()[0])
            evidence['archiveSha256']='0'*64
            with self.assertRaisesRegex(ValueError,'SHA differs'):assembly.ingest('z11_x1_y1',a,evidence)
            assembly.close()

    def test_invalid_ownership_and_halo_budgets_are_rejected(self):
        p=plan();p['jobs'].pop()
        with self.assertRaisesRegex(ValueError,'cover SDK'):module.validate_plan(p)
        p=plan();p['jobs'].append(p['jobs'][0])
        with self.assertRaisesRegex(ValueError,'Duplicate'):module.validate_plan(p)
        p=plan();p['haloPixelsAtMinimumZoom']=5
        with self.assertRaisesRegex(ValueError,'halo'):module.validate_plan(p)

    def test_hard_database_budget_rolls_back_owned_tiles(self):
        with tempfile.TemporaryDirectory() as directory, ExitStack() as stack:
            root=Path(directory);source=root/'large.mbtiles';evidence=archive(source,[(11,1,1,b'x'*200_000)])
            assembly=stack.enter_context(module.Assembly(root/'assembly.mbtiles',plan(),{}))
            with self.assertRaises(sqlite3.OperationalError):assembly.ingest('z11_x1_y1',source,evidence,maximum_bytes=64*1024)
            self.assertEqual({},assembly.completed());self.assertEqual(0,assembly.connection.execute('SELECT count(*) FROM tiles').fetchone()[0]);assembly.close()


if __name__=='__main__':unittest.main()
