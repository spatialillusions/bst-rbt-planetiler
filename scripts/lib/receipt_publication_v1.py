"""Progress publication, explicit terminal drain and an immutable drain proof.

Failures use a distinct fresh artifact: a late blocked OS operation can still
replace the original receipt, so consumers must require the drain proof and
the controller's successful completion, never just a status string.
"""
import hashlib
import json
from pathlib import Path
import time
import traceback
from lib.atomic_json_publisher_v1 import Publisher

KIND='async-owned-json-v1'
PROOF='atomic-json-final-publication-v1'


def drain(publisher,guard):
    publisher.close()
    while not publisher.done.is_set():
        guard();publisher.poll();time.sleep(.005)
    result=publisher.poll()
    if result['published']!=result['submitted'] or result['pending'] or result['active'] or not result['closed']:
        raise RuntimeError('Final JSON publication has not drained')
    return result


class ReceiptReporter:
    def __init__(self,path):
        self.path=Path(path).resolve()
        self.proof=Path(str(self.path)+'.publication.json')
        self.failure=Path(str(self.path)+'.publication-failure.json')
        for p in (self.proof,self.failure):
            if p.exists() or Path(str(p)+'.tmp').exists():raise ValueError('Preserve previous publication artifacts')
        self.publisher=Publisher(self.path,maximum_seconds=2)

    def publish(self,state):
        state['receiptPublication']={'kind':KIND,'maximumSeconds':2,'guardLoopFileIo':False}
        return self.publisher.submit(state)

    def poll(self):return self.publisher.poll()

    def finish(self,state):
        """Call only after producer termination and final resource cleanup.

        Five-second cleanup window does not extend the producer's deadline.
        All file I/O remains in bounded daemon workers except a bounded read
        of the now-immutable, fully drained final receipt for its digest.
        """
        end=time.monotonic()+5
        def guard():
            if time.monotonic()>=end:raise TimeoutError('Terminal publication cleanup deadline exceeded')
        extra=None
        try:
            ticket=self.publish(state);writer=drain(self.publisher,guard)
            with self.path.open('rb') as stream:raw=stream.read(4*1024**2+1)
            if len(raw)>4*1024**2:raise ValueError('Drained receipt exceeds bound')
            if json.loads(raw)!=state:raise ValueError('Drained terminal receipt differs from submitted state')
            evidence={'kind':PROOF,'status':'complete','receipt':str(self.path),
                'receiptSha256':hashlib.sha256(raw).hexdigest(),'terminalRevision':ticket,'writer':writer,
                'generationStatus':state['status']}
            extra=Publisher(self.proof,maximum_seconds=2);extra.submit(evidence);drain(extra,guard)
            return True
        except BaseException as error:
            self.publisher.cancel()
            if extra is not None:extra.cancel()
            state.update(status='failed',exitCode=1,publicationError=repr(error),publicationTraceback=traceback.format_exc(),
                         lateReceiptWritePossible=not self.publisher.done.is_set())
            try:
                # This fresh name is not the locked/possibly late original.
                extra=Publisher(self.failure,maximum_seconds=2);extra.submit(state);drain(extra,guard)
            finally:
                if extra is not None:extra.cancel()
            return False


def verify(path,record):
    """Independent consumer check; caller separately verifies producer/tree QA."""
    path=Path(path).resolve()
    with path.open('rb') as stream:raw=stream.read(4*1024**2+1)
    if len(raw)>4*1024**2:raise ValueError('Publication receipt exceeds bound')
    proof=json.loads(Path(str(path)+'.publication.json').read_text(encoding='utf-8'))
    writer=proof.get('writer',{});revision=proof.get('terminalRevision')
    if (proof.get('kind')!=PROOF or proof.get('status')!='complete' or proof.get('receipt')!=str(path)
            or proof.get('receiptSha256')!=hashlib.sha256(raw).hexdigest() or json.loads(raw)!=record
            or proof.get('generationStatus')!=record.get('status') or type(revision) is not int or revision<1
            or writer.get('submitted')!=revision or writer.get('published')!=revision
            or writer.get('closed') is not True or writer.get('pending') is not False or writer.get('active') is not False
            or record.get('receiptPublication')!={'kind':KIND,'maximumSeconds':2,'guardLoopFileIo':False}
            or Path(str(path)+'.publication-failure.json').exists()):
        raise ValueError('Missing/incomplete/different terminal receipt publication proof')
    return proof
