"""Bounded checkpoint cadence with a complete, flushed native receipt journal.
Original GEOS/main/reply validation and original write_json delegate remain unchanged.
"""
from pathlib import Path
import hashlib,json,math,os,sys
RECEIPT_FIELDS={'operation','inputGeometries','inputVertices','outputVertices','inputBytes','outputBytes','inputSha256','outputSha256','seconds','call'}
class ReceiptPolicy:
    def __init__(self,receipt,publisher,enabled,max_bytes=256*1024**2):
        if type(enabled)is not bool or type(max_bytes)is not int or not 1<=max_bytes<=256*1024**2:raise ValueError('Explicit finite native receipt policy required')
        self.receipt=Path(receipt);self.publisher=publisher;self.enabled=enabled;self.max_bytes=max_bytes;self.journal_path=self.receipt.parent/'validated-native-receipts.jsonl';self.file=None;self.rows=0;self.bytes=0;self.publications=0;self.checkpoint=0;self.maximum_acknowledged_lag=0;self.fsyncs=0;self.first_failure=None;self.closed=False;self.final_fsync=False;self.last_status=None;self.last_receipt=None
    def _remember(self,error):
        if self.first_failure is None:self.first_failure=error
        elif error is not self.first_failure:self.first_failure.add_note('Additional receipt evidence error: '+repr(error))
    def _open(self):
        if self.file is None:self.file=self.journal_path.open('xb',buffering=0)
    def _sync(self):
        if self.file is not None:self.file.flush();os.fsync(self.file.fileno());self.fsyncs+=1
    def _append(self,state):
        receipt=state.get('lastCall')
        if not isinstance(receipt,dict)or set(receipt)!=RECEIPT_FIELDS or type(state['calls'])is not int or state['calls']!=self.rows+1 or receipt.get('call')!=state['calls']:raise ValueError('Every native receipt must have the exact next sequence/schema')
        for key in ['inputGeometries','inputVertices','outputVertices','inputBytes','outputBytes','call']:
            if type(receipt[key])is not int or receipt[key]<0:raise ValueError('Exact finite native receipt integer required')
        if receipt['operation']not in('union','make-valid')or type(receipt['seconds'])is not float or not math.isfinite(receipt['seconds'])or receipt['seconds']<0:raise ValueError('Native receipt operation/finite binary64 time required')
        for key in ['inputSha256','outputSha256']:
            if type(receipt[key])is not str or len(receipt[key])!=64 or any(c not in'0123456789abcdef'for c in receipt[key]):raise ValueError('Native receipt exact digest required')
        raw=(json.dumps(receipt,ensure_ascii=True,separators=(',',':'),allow_nan=False)+chr(10)).encode('utf-8')
        if len(raw)>65536 or self.bytes+len(raw)>self.max_bytes:raise ValueError('Native receipt journal exceeds admitted byte bound')
        self._open();written=self.file.write(raw)
        if written!=len(raw):raise OSError('Partial native receipt journal write; no replay permitted')
        self.file.flush();self.rows+=1;self.bytes+=len(raw);self.last_receipt=raw
        if self.rows%64==0:self._sync()
    def __call__(self,path,state):
        if self.closed:raise RuntimeError('Receipt policy already closed')
        active_primary=sys.exception()if isinstance(state,dict)and state.get('status')=='failed'else None
        try:
            if not isinstance(state,dict)or Path(path)!=self.receipt or type(state.get('calls'))is not int or state['calls']<0 or state.get('status')not in('running','complete','failed'):raise ValueError('Bound original native receipt path/status/call count required')
            if self.first_failure is not None and state['status']!='failed':raise self.first_failure
            if state['status']=='running'and state['calls']>0:self._append(state)
            elif self.first_failure is None:
                self._open()
                if state['calls']!=self.rows:raise ValueError('Native checkpoint is not bound to the complete journal prefix')
                if state['calls']and (json.dumps(state.get('lastCall'),ensure_ascii=True,separators=(',',':'),allow_nan=False)+chr(10)).encode('utf-8')!=self.last_receipt:raise ValueError('Final native checkpoint receipt changed after journal snapshot')
            force=state['status']!='running'or state['calls']==0
            publish=force or not self.enabled or state['calls']%64==0
            if publish:
                if force and self.first_failure is None:self._sync()
                self.publisher(path,state);self.publications+=1;self.checkpoint=state['calls']
            lag=state['calls']-self.checkpoint
            if state['status']=='running'and not 0<=lag<=63:raise ValueError('Acknowledged native checkpoint lag exceeds63')
            self.maximum_acknowledged_lag=max(self.maximum_acknowledged_lag,lag);self.last_status=state['status']
        except BaseException as error:
            primary=active_primary if active_primary is not None else self.first_failure if self.first_failure is not None else error
            if error is not primary:primary.add_note('Receipt checkpoint evidence failed: '+repr(error))
            self._remember(primary);raise primary
    def finish(self,primary=None):
        if self.closed:raise RuntimeError('Receipt policy finish cannot replay')
        error=primary if primary is not None else self.first_failure
        try:
            if error is None:
                if self.last_status!='complete'or self.checkpoint!=self.rows:raise ValueError('Native receipt policy lacks a complete final checkpoint')
                self._sync();self.final_fsync=True
        except BaseException as fault:
            if error is None:error=fault
            else:error.add_note('Final native journal fsync failed: '+repr(fault))
        finally:
            try:
                if self.file is not None:self.file.close()
            except BaseException as fault:
                if error is None:error=fault
                else:error.add_note('Native journal close failed: '+repr(fault))
            self.closed=True
        proof=dict(enabled=self.enabled,checkpointEveryCalls=64,maximumAcknowledgedLag=63,maximumJournalBytes=self.max_bytes,journal=str(self.journal_path),journalRows=self.rows,journalBytesAccounted=self.bytes,checkpointPublications=self.publications,lastPublishedCall=self.checkpoint,peakAcknowledgedLag=self.maximum_acknowledged_lag,journalFsyncs=self.fsyncs,finalJournalFsynced=self.final_fsync,complete=error is None,firstFailure=repr(self.first_failure)if self.first_failure else None)
        try:
            if self.journal_path.exists():
                proof['actualJournalBytes']=self.journal_path.stat().st_size
                with self.journal_path.open('rb')as source:proof['journalSha256']=hashlib.file_digest(source,'sha256').hexdigest()
        except BaseException as fault:
            proof['journalHashError']=repr(fault)
            if error is None:error=fault
            else:error.add_note('Native journal checksum publication failed: '+repr(fault))
        proof['complete']=error is None
        if error is not None:
            if primary is not None:
                if error is not primary:primary.add_note('Receipt policy finalization failed: '+repr(error))
                return proof
            raise error
        return proof
