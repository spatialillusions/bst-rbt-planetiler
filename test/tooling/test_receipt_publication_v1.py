import json
from pathlib import Path
import sys,tempfile,threading,time,unittest
from unittest.mock import patch
sys.path.insert(0,str(Path(__file__).resolve().parents[2]/'scripts'))
from lib import receipt_publication_v1 as receipt
from lib import atomic_json_publisher_v1 as atomic


class ReceiptPublicationTest(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory();self.path=(Path(self.tmp.name)/'receipt.json').resolve();self.reporter=receipt.ReceiptReporter(self.path)
    def tearDown(self):
        self.reporter.publisher.cancel();self.assertTrue(self.reporter.publisher.done.wait(2));self.tmp.cleanup()
    def test_terminal_proof_binds_exact_receipt_and_drained_revision(self):
        state={'status':'complete','exitCode':0};self.reporter.publish({'status':'running'})
        self.assertTrue(self.reporter.finish(state));proof=receipt.verify(self.path,state)
        self.assertEqual(proof['terminalRevision'],proof['writer']['published'])
        self.assertTrue(proof['writer']['closed']);self.assertFalse(proof['writer']['active'])
        self.path.write_text(json.dumps({'status':'complete','exitCode':1}))
        with self.assertRaises(ValueError):receipt.verify(self.path,state)
    def test_missing_drain_proof_cannot_certify_a_complete_status(self):
        self.path.write_text('{"status":"complete"}')
        with self.assertRaises(OSError):receipt.verify(self.path,{'status':'complete'})
    def test_writer_failure_preserves_original_failure_in_separate_artifact(self):
        original=atomic.os.replace
        def replace(source,target):
            if Path(target)==self.path:raise OSError('injected receipt disk failure')
            return original(source,target)
        state={'status':'failed','exitCode':1,'error':'original producer failure','failureTraceback':'original stack'}
        with patch.object(atomic.os,'replace',side_effect=replace):
            self.assertFalse(self.reporter.finish(state))
        failed=json.loads(self.reporter.failure.read_text())
        self.assertEqual('original producer failure',failed['error']);self.assertEqual('original stack',failed['failureTraceback'])
        self.assertIn('publication failed',failed['publicationError']);self.assertTrue(self.reporter.publisher.temporary.exists())
        self.assertFalse(self.reporter.proof.exists())
    def test_proof_failure_rejects_even_after_complete_receipt_was_written(self):
        original=atomic.os.replace
        def replace(source,target):
            if Path(target)==self.reporter.proof:raise OSError('injected proof disk failure')
            return original(source,target)
        state={'status':'complete','exitCode':0}
        with patch.object(atomic.os,'replace',side_effect=replace):self.assertFalse(self.reporter.finish(state))
        self.assertEqual('complete',json.loads(self.path.read_text())['status'])
        self.assertEqual('failed',state['status']);self.assertEqual(1,state['exitCode'])
        self.assertTrue(self.reporter.failure.exists())
        with self.assertRaises((OSError,ValueError)):receipt.verify(self.path,state)
    def test_finish_does_not_return_success_while_terminal_write_is_pending(self):
        original=atomic.os.replace;entered=threading.Event();release=threading.Event();done=threading.Event();result=[]
        def replace(source,target):
            if Path(target)==self.path:entered.set();release.wait(2)
            return original(source,target)
        def finish():
            try:result.append(self.reporter.finish({'status':'complete','exitCode':0}))
            finally:done.set()
        with patch.object(atomic.os,'replace',side_effect=replace):
            thread=threading.Thread(target=finish);thread.start();self.assertTrue(entered.wait(1))
            try:self.assertFalse(done.is_set());self.assertFalse(self.reporter.proof.exists())
            finally:release.set()
            self.assertTrue(done.wait(2));thread.join()
        self.assertEqual([True],result)
    def test_closed_writer_and_no_failure_artifact_are_required(self):
        state={'status':'complete','exitCode':0};self.assertTrue(self.reporter.finish(state))
        evidence=json.loads(self.reporter.proof.read_text());evidence['writer']['closed']=False
        self.reporter.proof.write_text(json.dumps(evidence))
        with self.assertRaises(ValueError):receipt.verify(self.path,state)


if __name__=='__main__':unittest.main()
