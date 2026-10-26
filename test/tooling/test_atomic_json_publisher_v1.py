import json
from pathlib import Path
import sys,tempfile,threading,time,unittest
from unittest.mock import patch
sys.path.insert(0,str(Path(__file__).resolve().parents[2]/'scripts'))
from lib import atomic_json_publisher_v1 as publication


class AtomicPublisherTest(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory();self.path=Path(self.tmp.name)/'receipt.json';self.publisher=None
    def tearDown(self):
        if self.publisher:
            self.publisher.cancel();self.assertTrue(self.publisher.done.wait(2))
        self.tmp.cleanup()
    def create(self,**options):
        self.publisher=publication.Publisher(self.path,**options);return self.publisher
    def drain(self,p):
        p.close();deadline=time.monotonic()+2
        while not p.done.is_set():p.poll();self.assertLess(time.monotonic(),deadline);time.sleep(.001)
        return p.poll()
    def test_complete_utf8_json_and_closed_drain(self):
        p=self.create();ticket=p.submit({'value':'Ångström'});state=self.drain(p)
        self.assertEqual(ticket,state['published']);self.assertTrue(state['closed'])
        self.assertEqual({'value':'Ångström'},json.loads(self.path.read_text(encoding='utf-8')))
        self.assertFalse(p.temporary.exists())
        with self.assertRaises(RuntimeError):p.submit({})
    def test_transient_windows_replace_errors_retry_without_losing_final_payload(self):
        original=publication.os.replace;calls=[]
        def replace(*args):
            calls.append(1)
            if len(calls)<4:
                error=PermissionError('held reader');error.winerror=5;raise error
            return original(*args)
        with patch.object(publication.os,'replace',side_effect=replace):
            p=self.create();p.submit({'final':1});state=self.drain(p)
        self.assertEqual(3,state['replaceRetries']);self.assertEqual({'final':1},json.loads(self.path.read_text()))
    def test_guard_poll_and_latest_pending_submission_never_wait_for_blocked_io(self):
        entered=threading.Event();release=threading.Event();original=publication.os.replace
        def replace(*args):entered.set();release.wait(2);return original(*args)
        with patch.object(publication.os,'replace',side_effect=replace):
            p=self.create();p.submit({'v':1});self.assertTrue(entered.wait(1))
            try:
                start=time.monotonic();p.submit({'v':2});last=p.submit({'v':3})
                self.assertTrue(p.poll()['active']);self.assertFalse(p.close())
                self.assertLess(time.monotonic()-start,.1);self.assertFalse(p.done.is_set())
            finally:release.set()
            state=self.drain(p)
        self.assertEqual(last,state['published']);self.assertEqual({'v':3},json.loads(self.path.read_text()))
    def test_nontransient_error_returns_no_success_and_preserves_temporary(self):
        with patch.object(publication.os,'replace',side_effect=OSError('disk failure')):
            p=self.create();p.submit({'v':1});self.assertTrue(p.done.wait(1))
            with self.assertRaisesRegex(RuntimeError,'publication failed'):p.poll()
        self.assertFalse(self.path.exists());self.assertTrue(p.temporary.exists())
    def test_blocking_native_call_deadline_does_not_close_its_handle(self):
        entered=threading.Event();release=threading.Event();original=publication.os.replace;clock=[0]
        def replace(*args):entered.set();release.wait(2);return original(*args)
        with patch.object(publication.os,'replace',side_effect=replace):
            p=self.create(clock=lambda:clock[0],maximum_seconds=.1);p.submit({'v':1});self.assertTrue(entered.wait(1))
            try:
                clock[0]=.1
                with self.assertRaises(TimeoutError):p.poll()
                self.assertFalse(p.done.is_set());self.assertFalse(p.cancel())
            finally:release.set()
            self.assertTrue(p.done.wait(1))
            with self.assertRaisesRegex(RuntimeError,'publication failed'):p.poll()
    def test_invalid_options_nonfinite_or_oversized_json_and_retained_tmp_reject(self):
        for value in (True,0,float('nan'),16):
            with self.subTest(value=value),self.assertRaises(ValueError):publication.Publisher(self.path,maximum_seconds=value)
        p=self.create()
        for value in ([],{'nan':float('nan')},{'huge':'x'*(4*1024**2)}):
            with self.assertRaises(ValueError):p.submit(value)
        self.assertEqual(0,p.poll()['submitted'])
        other=self.path.with_name('other.json');Path(str(other)+'.tmp').write_text('retained')
        with self.assertRaisesRegex(ValueError,'retained'):publication.Publisher(other)


if __name__=='__main__':unittest.main()
