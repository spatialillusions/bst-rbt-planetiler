"""Offline Windows transfer lifecycle: stop owned workers, retain bytes, resume by ETag."""
import http.server
import json
import os
from pathlib import Path
import subprocess
import tempfile
import threading
import time
import unittest
from datetime import datetime, timezone

ROOT=Path(__file__).resolve().parents[2]

@unittest.skipUnless(os.name=='nt','Windows PowerShell/curl lifecycle fixture')
class AuxiliaryDownloadLifecycle(unittest.TestCase):
    def test_stop_resume_and_second_manager_lock(self):
        payload=b'PAR1'+b'x'*(2*1024*1024)+b'PAR1'
        requests=[]
        release_initial=threading.Event()
        class Handler(http.server.BaseHTTPRequestHandler):
            def log_message(self,*args): pass
            def do_GET(self):
                start=int(self.headers.get('Range','bytes=0-').split('=')[1].split('-')[0])
                requests.append({'start':start,'ifMatch':self.headers.get('If-Match')})
                self.send_response(206 if start else 200)
                self.send_header('ETag','"fixture"');self.send_header('Accept-Ranges','bytes')
                self.send_header('Content-Length',str(len(payload)-start))
                if start:self.send_header('Content-Range',f'bytes {start}-{len(payload)-1}/{len(payload)}')
                self.end_headers()
                try:
                    for position in range(start,len(payload),16384):
                        # Hold the first request after a known partial payload.
                        # Process startup/stop can exceed a timed transfer under load.
                        if not start and position==65536:
                            if not release_initial.wait(45):return
                        self.wfile.write(payload[position:position+16384]);self.wfile.flush()
                except (BrokenPipeError,ConnectionResetError,ConnectionAbortedError):pass
        server=http.server.ThreadingHTTPServer(('127.0.0.1',0),Handler)
        thread=threading.Thread(target=server.serve_forever,daemon=True);thread.start()
        def powershell(script,*args):
            return ['powershell.exe','-NoProfile','-ExecutionPolicy','Bypass','-File',str(ROOT/'scripts'/script),*map(str,args)]
        with tempfile.TemporaryDirectory(prefix='rbt-download-') as temp:
            root=Path(temp);data=root/'data';catalog=root/'catalog.json';log=root/'manager.log'
            catalog.write_text(json.dumps({'upstreamCommit':'fixture','overtureRelease':'fixture','entries':[{'id':'fixture','path':'fixture.parquet','format':'geoparquet','etag':'fixture','url':f'http://127.0.0.1:{server.server_port}/fixture','expectedBytes':len(payload),'zipped':False}]}))
            command=powershell('Get-AuxiliarySources.ps1','-CatalogFile',catalog,'-DataDirectory',data,'-Concurrency',1)
            manager=None
            try:
                with log.open('wb') as output:
                    started=datetime.now(timezone.utc).isoformat()
                    manager=subprocess.Popen(command,cwd=ROOT,stdout=output,stderr=subprocess.STDOUT,creationflags=subprocess.CREATE_NO_WINDOW)
                    partial=data/'fixture.parquet.part';deadline=time.monotonic()+25
                    while not partial.exists() or partial.stat().st_size<65536:
                        if manager.poll() is not None or time.monotonic()>deadline:self.fail(log.read_text(errors='replace'))
                        time.sleep(.05)
                    metadata=data/'download-logs/current-run.json'
                    metadata.write_text(json.dumps({'pid':manager.pid,'startedUtc':started}))
                    duplicate=subprocess.run(command,cwd=ROOT,capture_output=True,timeout=15,creationflags=subprocess.CREATE_NO_WINDOW)
                    self.assertNotEqual(0,duplicate.returncode)
                    stopped=subprocess.run(powershell('Stop-AuxiliaryDownloads.ps1','-DataDirectory',data),cwd=ROOT,capture_output=True,timeout=20,creationflags=subprocess.CREATE_NO_WINDOW)
                    self.assertEqual(0,stopped.returncode,stopped.stderr.decode(errors='replace'))
                    manager.wait(timeout=10);before=partial.stat().st_size
                    self.assertGreater(before,0);self.assertLess(before,len(payload));self.assertFalse((data/'fixture.parquet').exists())
                    release_initial.set()
                resumed=subprocess.run(command,cwd=ROOT,capture_output=True,timeout=30,creationflags=subprocess.CREATE_NO_WINDOW)
                self.assertEqual(0,resumed.returncode,resumed.stdout.decode(errors='replace')+resumed.stderr.decode(errors='replace'))
                self.assertEqual(payload,(data/'fixture.parquet').read_bytes())
                state=json.loads((data/'fixture.parquet.source.json').read_text(encoding='utf-8-sig'))
                self.assertEqual('complete',state['status'])
                self.assertTrue(any(r['start']>=before and r['ifMatch']=='"fixture"' for r in requests),requests)
                self.assertFalse(partial.exists())
            finally:
                release_initial.set()
                if manager and manager.poll() is None:
                    subprocess.run(powershell('Stop-AuxiliaryDownloads.ps1','-DataDirectory',data),cwd=ROOT,capture_output=True,timeout=20,creationflags=subprocess.CREATE_NO_WINDOW)
                    manager.wait(timeout=10)
        server.shutdown();server.server_close();thread.join(timeout=5)

if __name__=='__main__':unittest.main()
