"""One bounded daemon writer; guard loops poll instead of waiting on file I/O.

Use only for an owned progress receipt. Source plans and signatures that a
caller must immediately hash need an explicit drained-publication barrier.
The owner must poll deadlines, terminate its producer on error, and preserve
the temporary file. Cancellation never closes another thread's live handle.
"""
import json
import math
import os
from pathlib import Path
import threading
import time


class Publisher:
    def __init__(self,path,*,maximum_seconds=2,clock=time.monotonic):
        if (type(maximum_seconds) not in (int,float) or not math.isfinite(maximum_seconds)
                or not .05<=maximum_seconds<=15):
            raise ValueError('Publication deadline must be finite, between .05 and 15 seconds')
        self.path=Path(path).resolve();self.temporary=self.path.with_name(self.path.name+'.tmp')
        if not self.path.parent.is_dir() or self.temporary.exists():
            raise ValueError('Use an existing owned parent and no retained publication temporary')
        self.seconds=maximum_seconds;self.clock=clock
        self.condition=threading.Condition();self.cancelled=threading.Event();self.done=threading.Event()
        self.pending=None;self.active=None;self.error=None;self.closing=False
        self.submitted=self.published=self.retries=0
        self.thread=threading.Thread(target=self._work,daemon=True,name='rbt-receipt-publisher-v1')
        self.thread.start()

    def submit(self,value):
        if type(value) is not dict:raise ValueError('Publish a JSON object')
        data=(json.dumps(value,indent=2,allow_nan=False)+'\n').encode('utf-8')
        if len(data)>4*1024**2:raise ValueError('Publication exceeds four-MiB bound')
        with self.condition:
            self._check()
            if self.closing or self.cancelled.is_set():raise RuntimeError('Publisher is closing or cancelled')
            self.submitted+=1
            self.pending=(self.submitted,data)
            self.condition.notify_all()
            return self.submitted

    def _check(self):
        if self.error is not None:raise RuntimeError('Owned JSON publication failed') from self.error
        if self.active is not None and self.clock()>=self.active['deadline']:
            self.error=TimeoutError('Owned JSON publication deadline exceeded')
            self.cancelled.set();self.condition.notify_all()
            raise self.error

    def poll(self):
        with self.condition:
            self._check()
            return {'submitted':self.submitted,'published':self.published,'replaceRetries':self.retries,
                    'pending':self.pending is not None,'active':self.active is not None,'closed':self.done.is_set()}

    def close(self):
        """Request a drain; return immediately. Keep polling until done."""
        with self.condition:
            self._check();self.closing=True;self.condition.notify_all()
            return self.done.is_set()

    def cancel(self):
        """Cooperative cancellation; no live handle is closed from this thread."""
        with self.condition:
            self.cancelled.set();self.pending=None;self.condition.notify_all()
            return self.done.is_set()

    def _work(self):
        try:
            while not self.cancelled.is_set():
                with self.condition:
                    while self.pending is None and not self.closing and not self.cancelled.is_set():
                        self.condition.wait(.05)
                    if self.cancelled.is_set() or (self.pending is None and self.closing):return
                    revision,data=self.pending;self.pending=None
                    self.active={'revision':revision,'deadline':self.clock()+self.seconds}
                written=False
                while not self.cancelled.is_set():
                    with self.condition:self._check()
                    try:
                        if not written:
                            with self.temporary.open('wb') as stream:
                                if stream.write(data)!=len(data):raise OSError('Short publication write')
                            written=True
                        if self.cancelled.is_set():return
                        os.replace(self.temporary,self.path)
                        with self.condition:self.published=revision;self.active=None
                        break
                    except OSError as error:
                        # Fail promptly for other errors. A readonly target can
                        # also return 5; it still fails after the fixed deadline.
                        if getattr(error,'winerror',None) not in (5,32,33):raise
                        with self.condition:self.retries+=1
                        self.cancelled.wait(.005)
        except BaseException as error:
            with self.condition:
                if self.error is None:self.error=error
            self.cancelled.set()
        finally:
            self.done.set()
