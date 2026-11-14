"""Real local HTTP transfers, offline cache reuse and interruption controls."""
from contextlib import contextmanager
import hashlib
import http.server
import json
import os
from pathlib import Path
import shutil
import sys
import tempfile
import threading
import unittest
from unittest.mock import patch
from urllib.request import Request, urlopen

ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/'scripts'))
from lib import overture_updates as updates

OLD='2026-09-23.1';NEW='2026-10-21.0'
PAYLOAD=b'PAR1'+b'abcd'*65536+b'PAR1'


class OvertureUpdatesTests(unittest.TestCase):
    def setUp(self):
        self.temporary=tempfile.TemporaryDirectory();self.addCleanup(self.temporary.cleanup)
        self.root=Path(self.temporary.name);self.store=self.root/'Overture';self.store.mkdir()
        self.catalog=self.root/'base.json'
        self.catalog.write_text(json.dumps({'overtureRelease':OLD,'upstreamCommit':'pinned-abt',
              'entries':[{'id':'other','path':'auxiliary/other'}]}))
        self.hardware=patch.object(updates,'detect_hardware',return_value={'effectiveCpuCount':20,'effectiveAvailableMemoryBytes':64*1024**3})
        self.hardware.start();self.addCleanup(self.hardware.stop)

    def entry(self,release=NEW,name='a.parquet',etag='fixture',payload=PAYLOAD):
        return {'id':'overture/'+name,'url':updates.BUCKET+f'release/{release}/theme%3Dbuildings/type%3Dbuilding/{name}',
                'path':f'overture/{release}/buildings/{name}','format':'geoparquet','zipped':False,
                'expectedBytes':len(payload),'etag':etag,'lastModified':'2026-10-21T00:00:00Z'}

    def seed(self,release=OLD,name='a.parquet',etag='fixture',payload=PAYLOAD):
        entry=self.entry(release,name,etag,payload);target=self.store/entry['path'][len('overture/'):]
        target.parent.mkdir(parents=True,exist_ok=True);target.write_bytes(payload)
        state={'status':'complete','url':entry['url'],'bytes':len(payload),'sha256':hashlib.sha256(payload).hexdigest(),
               'responseHeaders':'HTTP/1.1 200 OK\r\nETag: "'+etag+'"\r\n'}
        Path(str(target)+'.source.json').write_text(json.dumps(state))
        return target

    def listing(self,entries,truncated=False,token='next'):
        rows=[]
        for e in entries:
            name=e['id'][len('overture/'):];release=e['path'].split('/')[1]
            rows.append(f'<Contents><Key>release/{release}/theme=buildings/type=building/{name}</Key><Size>{e["expectedBytes"]}</Size><ETag>"{e["etag"]}"</ETag><LastModified>{e["lastModified"]}</LastModified></Contents>')
        return ('<ListBucketResult xmlns="http://s3.amazonaws.com/doc/2006-03-01/">'+''.join(rows)+
                f'<IsTruncated>{str(truncated).lower()}</IsTruncated><NextContinuationToken>{token}</NextContinuationToken></ListBucketResult>').encode()

    def plan(self,entries=None,release=NEW,name='request'):
        entries=entries or [self.entry(release)]
        with patch.object(updates,'get_metadata',return_value=self.listing(entries)):
            updates.check(self.store,self.catalog,self.root/name,release)
        return self.root/name/'plan.json'

    @contextmanager
    def server(self,interrupt=False,bad_etag=False,bad_range=False):
        calls=[]
        class Handler(http.server.BaseHTTPRequestHandler):
            def log_message(self,*args):pass
            def do_GET(self):
                offset=int(self.headers.get('Range','bytes=0-').split('=')[1].split('-')[0])
                calls.append({'offset':offset,'ifMatch':self.headers.get('If-Match')})
                self.send_response(206 if offset else 200)
                self.send_header('ETag','"wrong"' if bad_etag else '"fixture"')
                self.send_header('Content-Length',str(len(PAYLOAD)-offset))
                if offset:self.send_header('Content-Range',f'bytes {offset+int(bad_range)}-{len(PAYLOAD)-1}/{len(PAYLOAD)}')
                self.end_headers()
                self.wfile.write(PAYLOAD[offset:10000] if interrupt and not offset else PAYLOAD[offset:])
                self.wfile.flush();self.close_connection=True
        server=http.server.ThreadingHTTPServer(('127.0.0.1',0),Handler)
        thread=threading.Thread(target=server.serve_forever,daemon=True);thread.start()
        def redirect(request,timeout):
            return urlopen(Request(f'http://127.0.0.1:{server.server_port}/object',headers=dict(request.header_items())),timeout=timeout)
        try:
            with patch.object(updates,'urlopen',side_effect=redirect):yield calls
        finally:server.shutdown();thread.join();server.server_close()

    def test_latest_paginated_metadata_does_not_change_build_catalog(self):
        before=self.catalog.read_bytes();first=self.entry(name='a.parquet');second=self.entry(name='b.parquet')
        responses=[json.dumps({'latest':NEW}).encode(),self.listing([first],True),self.listing([second])]
        with patch.object(updates,'get_metadata',side_effect=responses) as fetch:
            result=updates.check(self.store,self.catalog,self.root/'latest')
        self.assertEqual(2,result['files']);self.assertTrue(result['releaseChanged'])
        self.assertIn('continuation-token=next',fetch.call_args_list[2].args[0])
        self.assertEqual(before,self.catalog.read_bytes())
        self.assertEqual('other',updates.read(self.root/'latest/catalog.json')['entries'][0]['id'])
        with self.assertRaisesRegex(ValueError,'fresh'):updates.check(self.store,self.catalog,self.root/'latest')

    def test_duplicate_listing_and_repeated_pagination_fail_closed(self):
        e=self.entry()
        for index,rows in enumerate([[e,e],[e]]):
            with patch.object(updates,'get_metadata',return_value=self.listing(rows,truncated=index==1)):
                with self.assertRaisesRegex(ValueError,'duplicate|pagination'):updates.check(self.store,self.catalog,self.root/f'bad{index}',NEW)

    def test_cross_release_reuse_is_verified_and_old_receipts_are_unchanged(self):
        origin=self.seed();sidecar=Path(str(origin)+'.source.json');before=sidecar.read_bytes()
        plan=self.plan()
        self.assertEqual(1,updates.read(plan)['summary']['reusableCandidates'])
        with patch.object(updates,'urlopen',side_effect=AssertionError('offline network')):
            result=updates.synchronize(plan,self.store,offline=True)
            again=updates.synchronize(plan,self.store,offline=True)
        target=self.store/f'{NEW}/buildings/a.parquet'
        self.assertTrue(os.path.samefile(origin,target));self.assertEqual(before,sidecar.read_bytes())
        self.assertEqual(0,result['downloadedBytes']);self.assertEqual(0,again['downloadedBytes'])
        self.assertEqual(5,result['workers'])

    def test_same_size_corruption_is_rejected_before_reuse(self):
        origin=self.seed();plan=self.plan();origin.write_bytes(b'PAR1'+b'X'*(len(PAYLOAD)-8)+b'PAR1')
        with self.assertRaisesRegex(RuntimeError,'sync failed'):updates.synchronize(plan,self.store,offline=True)
        self.assertFalse((self.store/f'{NEW}/buildings/a.parquet').exists())

    def test_changed_etag_requires_reviewed_download_budget(self):
        self.seed(etag='old');plan=self.plan()
        self.assertEqual(0,updates.read(plan)['summary']['reusableCandidates'])
        with self.assertRaisesRegex(ValueError,'increase'):updates.synchronize(plan,self.store)
        with self.assertRaisesRegex(ValueError,'Offline'):updates.synchronize(plan,self.store,offline=True)

    def test_real_http_download_and_offline_repeat(self):
        plan=self.plan()
        with self.server() as calls,patch.object(updates,'parquet_hash',side_effect=AssertionError('Transfer SHA must be reused')):
            result=updates.synchronize(plan,self.store,max_download_gib=.01)
        self.assertEqual([{'offset':0,'ifMatch':'"fixture"'}],calls)
        self.assertEqual(len(PAYLOAD),result['downloadedBytes'])
        with patch.object(updates,'urlopen',side_effect=AssertionError('offline network')):
            updates.synchronize(plan,self.store,offline=True)

    def test_unknown_validation_mode_rejected_before_loading_plan(self):
        with self.assertRaisesRegex(ValueError,'mode'):
            updates.synchronize(self.root/'unused.json',self.store,validation_mode='typo')

    def test_interrupted_transfer_resumes_exact_range_and_etag(self):
        plan=self.plan()
        with self.server(interrupt=True):
            with self.assertRaisesRegex(RuntimeError,'sync failed'):updates.synchronize(plan,self.store,max_download_gib=.01)
        partial=self.store/f'{NEW}/buildings/a.parquet.part'
        self.assertEqual(10000,partial.stat().st_size)
        with self.server() as calls:updates.synchronize(plan,self.store,max_download_gib=.01)
        self.assertEqual([{'offset':10000,'ifMatch':'"fixture"'}],calls)
        self.assertFalse(partial.exists())

    def test_wrong_response_validator_and_range_preserve_partial(self):
        plan=self.plan()
        with self.server(bad_etag=True):
            with self.assertRaisesRegex(RuntimeError,'sync failed'):updates.synchronize(plan,self.store,max_download_gib=.01)
        partial=self.store/f'{NEW}/buildings/a.parquet.part';partial.write_bytes(PAYLOAD[:10000])
        checkpoint=updates.read(Path(str(partial)+'.json'));checkpoint.update(committedBytes=10000,prefixSha256=hashlib.sha256(PAYLOAD[:10000]).hexdigest())
        updates.checkpoint_json(Path(str(partial)+'.json'),checkpoint)
        with self.server(bad_range=True):
            with self.assertRaisesRegex(RuntimeError,'sync failed'):updates.synchronize(plan,self.store,max_download_gib=.01)
        self.assertEqual(PAYLOAD[:10000],partial.read_bytes())

    def test_corrupt_resume_prefix_is_rejected_and_uncommitted_tail_is_refetched(self):
        plan=self.plan()
        with self.server(interrupt=True):
            with self.assertRaisesRegex(RuntimeError,'sync failed'):updates.synchronize(plan,self.store,max_download_gib=.01)
        partial=self.store/f'{NEW}/buildings/a.parquet.part'
        partial.write_bytes(b'X'*10000)
        with patch.object(updates,'urlopen',side_effect=AssertionError('corruption must fail before network')):
            with self.assertRaisesRegex(RuntimeError,'sync failed'):updates.synchronize(plan,self.store,max_download_gib=.01)
        partial.write_bytes(PAYLOAD[:10000]+b'uncommitted trailing bytes')
        with self.server() as calls:updates.synchronize(plan,self.store,max_download_gib=.01)
        self.assertEqual(10000,calls[0]['offset'])

    def test_publication_crash_recovers_payload_without_network(self):
        self.seed();plan=self.plan();original=updates.publish_json
        def fail_receipt(path,value):
            if str(path).endswith('.parquet.source.json'):raise OSError('simulated crash after linking payload')
            return original(path,value)
        with patch.object(updates,'publish_json',side_effect=fail_receipt):
            with self.assertRaisesRegex(RuntimeError,'sync failed'):updates.synchronize(plan,self.store,offline=True)
        with patch.object(updates,'urlopen',side_effect=AssertionError('offline network')):
            result=updates.synchronize(plan,self.store,offline=True)
        self.assertEqual(1,result['files'])
        self.assertFalse(list(self.store.glob('*/buildings/*.pending.json')))

    def test_lock_plan_tamper_traversal_and_worker_bounds(self):
        plan=self.plan()
        with updates.store_lock(self.store):
            with self.assertRaisesRegex(RuntimeError,'lock'):updates.synchronize(plan,self.store)
        for name in ['../escape','/absolute','a/../../escape','C:/escape','a\\escape']:
            with self.assertRaises(ValueError):updates.local_path(self.store,name)
        for value in [0,33,'five']:
            with self.assertRaises(ValueError):updates.select_workers(value)
        self.assertEqual(20,updates.select_workers('20')[0])
        document=updates.read(plan);document['release']=OLD;plan.write_text(json.dumps(document))
        with self.assertRaisesRegex(ValueError,'digest'):updates.load_plan(plan)

    def test_offline_store_relocation_uses_portable_paths(self):
        self.seed();plan=self.plan();moved=self.root/'other-disk';shutil.copytree(self.store,moved)
        shutil.rmtree(self.store)
        with patch.object(updates,'urlopen',side_effect=AssertionError('offline network')):
            result=updates.synchronize(plan,moved,offline=True)
        self.assertEqual(1,result['files'])


if __name__=='__main__':unittest.main()
