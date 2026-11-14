"""Bounded real Parquet/product/extract fixtures; no remote requests."""
import hashlib
import importlib.util
import json
from pathlib import Path
import shutil
import sys
import tempfile
import unittest
from unittest.mock import patch
from urllib.parse import parse_qs,urlparse

ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/'scripts'))
from lib import overture_updates as u
from lib import overture_landcover as lc
try:import duckdb
except ImportError:duckdb=None

RELEASE='2026-10-21.0'
GEO={'version':'1.1.0','primary_column':'geometry','columns':{'geometry':{'encoding':'WKB','geometry_types':['Polygon']}}}
# Unit square in longitude/latitude WKB generated without network/extensions.
def polygon():
    import struct
    return struct.pack('<BIII',1,3,1,5)+b''.join(struct.pack('<dd',x,y) for x,y in [(0,0),(1,0),(1,1),(0,1),(0,0)])

@unittest.skipUnless(duckdb,'Use the pinned geo Python with DuckDB for real Parquet fixtures')
class ProductTests(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory();self.addCleanup(self.temp.cleanup)
        self.root=Path(self.temp.name).resolve();self.store=self.root/'store';self.store.mkdir()
        self.catalog=self.root/'catalog.json';self.catalog.write_text(json.dumps({'entries':[],'overtureRelease':RELEASE}))
        self.payloads={};self.entries={}
        for product in u.PRODUCTS:
            raw=self.root/(product.replace('/','-')+'.parquet')
            con=duckdb.connect(config={'threads':1,'memory_limit':'128MB'})
            con.execute('CREATE TABLE fixture (id VARCHAR,subtype VARCHAR,cartography STRUCT(min_zoom INTEGER,max_zoom INTEGER),geometry BLOB)')
            for i,(subtype,mn,mx) in enumerate([('urban',8,12),('urban',0,7),('forest',0,7),('future_class',0,7),('urban',9,12),('snow',2,7)]):
                con.execute('INSERT INTO fixture VALUES (?,?,{min_zoom: ?,max_zoom: ?},?)',[str(i),subtype,mn,mx,polygon()])
            con.execute("COPY fixture TO "+lc.sql_literal(raw)+" (FORMAT PARQUET, KV_METADATA {geo: "+lc.sql_literal(json.dumps(GEO))+"})")
            con.close();self.payloads[product]=raw.read_bytes()
            self.entries[product]={'name':'same.parquet','size':raw.stat().st_size,'etag':'multipart-2'}

    def listing(self,product,truncated=False,token='next',name=None):
        row=self.entries[product];theme,kind=product.split('/')
        return (f'<ListBucketResult><Prefix>release/{RELEASE}/theme={theme}/type={kind}/</Prefix><Contents><Key>release/{RELEASE}/theme={theme}/type={kind}/{name or row["name"]}</Key><Size>{row["size"]}</Size><ETag>"{row["etag"]}"</ETag></Contents><IsTruncated>{str(truncated).lower()}</IsTruncated><NextContinuationToken>{token}</NextContinuationToken></ListBucketResult>').encode()

    def plan(self,name='plan',sha=False):
        def listing(url):
            prefix=parse_qs(urlparse(url).query)['prefix'][0]
            return self.listing('base/land_cover' if 'theme=base/' in prefix else 'buildings/building')
        def checksum(url):
            product='base/land_cover' if 'theme%3Dbase/' in url else 'buildings/building'
            return hashlib.sha256(self.payloads[product]).hexdigest() if sha else None
        with patch.object(u,'get_metadata',side_effect=listing),patch.object(u,'checksum_metadata',side_effect=checksum):
            u.check(self.store,self.catalog,self.root/name,RELEASE,list(u.PRODUCTS))
        return self.root/name/'plan.json'

    def seed(self,plan,release=None):
        for item in u.load_plan(plan)['files']:
            entry=item['entry'];relative=item['relativePath']
            if release:relative=relative.replace(RELEASE,release)
            target=self.store/relative;target.parent.mkdir(parents=True,exist_ok=True)
            data=self.payloads[entry['product']];target.write_bytes(data)
            state={'status':'complete','url':entry['url'].replace(RELEASE,release or RELEASE),'etag':entry['etag'],
                   'bytes':len(data),'sha256':hashlib.sha256(data).hexdigest(),'product':entry['product']}
            Path(str(target)+'.source.json').write_text(json.dumps(state))

    def sync(self,plan):
        with patch.object(u,'urlopen',side_effect=AssertionError('No network in offline fixture')):
            return u.synchronize(plan,self.store,workers=1,offline=True,reserve_bytes=0)

    def test_same_filename_products_complete_offline_and_no_redownload(self):
        plan=self.plan();self.seed(plan);result=self.sync(plan);again=self.sync(plan)
        report=u.read(result['receipt'])
        self.assertEqual(2,result['files']);self.assertEqual(0,again['downloadedBytes'])
        self.assertEqual(set(u.PRODUCTS),set(report['products']))
        self.assertEqual([6,6],[r['parquet']['rows'] for r in report['files']])
        self.assertEqual(2,len({r['path'] for r in report['files']}))

    def test_missing_product_and_missing_listing_page_fail(self):
        plan=self.plan();self.seed(plan)
        missing=self.store/u.read(plan)['files'][-1]['relativePath'];missing.unlink()
        with self.assertRaises(ValueError):self.sync(plan)
        listing=self.root/'plan'/u.read(plan)['listings'][0]['pages'][0]['path'];listing.unlink()
        with self.assertRaises((ValueError,FileNotFoundError)):u.load_plan(plan)

    def test_multipart_etag_never_proves_cross_release_content(self):
        plan=self.plan();self.seed(plan,release='2026-09-23.1');next_plan=self.plan('next')
        self.assertEqual(0,u.read(next_plan)['summary']['reusableCandidates'])
        with self.assertRaisesRegex(ValueError,'Offline'):self.sync(next_plan)
        proven=self.plan('proven',sha=True)
        self.assertEqual(2,u.read(proven)['summary']['reusableCandidates'])
        self.assertEqual(0,self.sync(proven)['downloadedBytes'])

    def test_corrupt_parquet_markers_alone_do_not_pass(self):
        raw=self.root/'bad.parquet';raw.write_bytes(b'PAR1badPAR1')
        for mode in ('routine','deep'):
            with self.assertRaises(Exception):u.verify_parquet(raw,'base/land_cover',mode)
        plan=self.plan();self.seed(plan)
        item=u.read(plan)['files'][0];target=self.store/item['relativePath']
        data=bytearray(target.read_bytes());data[len(data)//2]^=0xFF;target.write_bytes(data)
        with self.assertRaisesRegex(RuntimeError,'sync failed'):self.sync(plan)

    def test_routine_receipt_is_bounded_and_deep_remains_explicit(self):
        raw=self.root/'many.parquet'
        with duckdb.connect() as con:
            con.execute("COPY (SELECT i::VARCHAR id, 'forest' subtype, {min_zoom: 0,max_zoom: 7} cartography, ?::BLOB geometry FROM range(200) t(i)) TO "+lc.sql_literal(raw)+" (FORMAT PARQUET, KV_METADATA {geo: "+lc.sql_literal(json.dumps(GEO))+"})",[polygon()])
        routine=u.verify_parquet(raw,'base/land_cover')
        deep=u.verify_parquet(raw,'base/land_cover','deep')
        self.assertEqual('parquet-footer-sample-v1',routine['kind'])
        self.assertEqual(200,routine['rows']);self.assertEqual(64,routine['sampleRows'])
        self.assertEqual('full-parquet-decode-v1',deep['kind']);self.assertEqual(200,deep['rows'])
        with self.assertRaisesRegex(ValueError,'mode'):u.verify_parquet(raw,'base/land_cover','typo')

    def test_legacy_receipts_hash_once_then_bind_unchanged_identity(self):
        plan=self.plan();self.seed(plan)
        first=self.sync(plan)
        self.assertTrue(all(Path(str(self.store/i['relativePath'])+'.identity.json').is_file() for i in u.read(plan)['files']))
        with patch.object(u,'parquet_hash',side_effect=AssertionError('Bound objects must not be reread')):
            again=self.sync(plan)
        self.assertEqual(0,again['downloadedBytes'])
        row=u.read(first['receipt'])['files'][0]
        self.assertEqual(u.file_identity(self.store/row['path']),row['fileIdentity'])
        target=self.store/row['path'];data=bytearray(target.read_bytes());data[len(data)//2]^=0xff;target.write_bytes(data)
        with self.assertRaisesRegex(RuntimeError,'sync failed'):self.sync(plan)

    def test_wrong_schema_and_crs_are_rejected_in_both_modes(self):
        for mode in ('routine','deep'):
            for name,query,geo in [('schema','SELECT 1 id',GEO),
                    ('crs',"SELECT 'x' id, 'forest' subtype, {min_zoom: 0,max_zoom: 7} cartography, 'x'::BLOB geometry",
                     {**GEO,'columns':{'geometry':{'encoding':'WKB','geometry_types':['Polygon'],'crs':{'id':{'authority':'EPSG','code':3857}}}}})]:
                raw=self.root/(mode+'-'+name+'.parquet')
                with duckdb.connect() as con:
                    con.execute('COPY ('+query+') TO '+lc.sql_literal(raw)+' (FORMAT PARQUET, KV_METADATA {geo: '+lc.sql_literal(json.dumps(geo))+'})')
                with self.assertRaises((ValueError,duckdb.Error)):u.verify_parquet(raw,'base/land_cover',mode)

    def test_corrupt_transfer_rejected_against_provider_digest(self):
        import io
        plan=self.plan(sha=True)
        class Response(io.BytesIO):
            status=200
        def response(request,timeout):
            product='base/land_cover' if 'theme%3Dbase/' in request.full_url else 'buildings/building'
            data=bytearray(self.payloads[product]);data[len(data)//2]^=0xff
            result=Response(data)
            result.headers={'ETag':'"multipart-2"','Content-Length':str(len(data))}
            return result
        with patch.object(u,'urlopen',side_effect=response):
            with self.assertRaisesRegex(RuntimeError,'sync failed'):
                u.synchronize(plan,self.store,workers=1,max_download_gib=.01,reserve_bytes=0)
        reports=list((self.store/'updates').glob('sync-*.json'))
        self.assertTrue(all('Provider SHA256 differs' in e['error'] for e in u.read(reports[0])['errors']))
        self.assertFalse(list(self.store.glob('*/products/*/*/*.source.json')))

    def test_listing_consumes_last_page_and_rejects_wrong_product(self):
        def listing(url):
            q=parse_qs(urlparse(url).query);base='theme=base/' in q['prefix'][0]
            product='base/land_cover' if base else 'buildings/building'
            return self.listing(product,truncated=base and 'continuation-token' not in q,name='last.parquet' if 'continuation-token' in q else None)
        with patch.object(u,'get_metadata',side_effect=listing),patch.object(u,'checksum_metadata',return_value=None):
            u.check(self.store,self.catalog,self.root/'paged',RELEASE,list(u.PRODUCTS))
        plan=u.load_plan(self.root/'paged/plan.json')
        self.assertEqual(3,len(plan['files']));self.assertEqual(2,len(plan['listings'][0]['pages']))

    def test_predicate_keeps_both_urban_bands_and_unlisted_classes(self):
        self.assertTrue(lc.selected('urban',8,12));self.assertTrue(lc.selected('urban',0,7))
        self.assertTrue(lc.selected('future_class',0,7));self.assertFalse(lc.selected('urban',9,12))
        self.assertFalse(lc.selected(None,None,None))

    def runtime_lock(self):
        from osgeo import _gdal
        extension=duckdb.connect().execute("select install_path from duckdb_extensions() where extension_name='spatial'").fetchone()[0]
        if not Path(extension).is_file():self.skipTest('Pinned spatial extension is not installed')
        proj=Path(_gdal.__file__).parent/'data/proj/proj.db'
        if not proj.is_file():proj=Path(sys.prefix)/'Library/share/proj/proj.db'
        rows=[]
        for role,path in [('python',Path(sys.executable)),('duckdb',Path(importlib.util.find_spec('_duckdb').origin)),('gdal',Path(_gdal.__file__)),('spatial-extension',Path(extension)),('proj-database',proj)]:
            rows.append({'role':role,'path':str(path),'bytes':path.stat().st_size,'sha256':u.sha(path)})
        lock=self.root/'runtime.json';lock.write_text(json.dumps({'schema':'abt.landcover-extract-runtime/v1','pins':rows}));return lock

    def test_fresh_extract_conserves_exact_predicate_and_raw_inputs(self):
        plan=self.plan();self.seed(plan);sync=self.sync(plan)
        output=self.root/'extract/overture_land_cover.fgb'
        result=lc.extract(plan,self.store,sync['receipt'],output,self.runtime_lock(),memory_mb=128,scratch_bytes=32*1024**2,reserve_bytes=0)
        self.assertEqual(5,result['rows']);self.assertTrue(result['rawInputsRetained'])
        from osgeo import ogr
        ds=ogr.Open(str(output));values=[(f.GetField('subtype'),f.GetField('min_zoom')) for f in ds.GetLayer(0)];ds=None
        self.assertIn(('urban',8),values);self.assertIn(('urban',0),values);self.assertIn(('future_class',0),values)
        self.assertTrue(all((self.store/i['relativePath']).exists() for i in u.read(plan)['files']))
        with self.assertRaisesRegex(ValueError,'Fresh'):lc.extract(plan,self.store,sync['receipt'],output,self.runtime_lock())

if __name__=='__main__':unittest.main()

