"""Two bounded daemon I/O workers; caller retains guards and whole deadline."""
import hashlib
from pathlib import Path
import queue
import threading
import time


def copy(source,target,*,maximum_bytes,guard,clock=time.monotonic,stall_seconds=120):
    source=Path(source);target=Path(target)
    if source.resolve()==target.resolve() or target.exists() or type(maximum_bytes) is not int or maximum_bytes<1:
        raise ValueError('Use distinct input/fresh output and a positive copy budget')
    if source.stat().st_size>maximum_bytes:raise ValueError('Copy source exceeds output budget')
    before=source.stat();original=(before.st_size,before.st_mtime_ns,before.st_ino)
    chunks=queue.Queue(4);cancel=threading.Event();lock=threading.Lock();done=[False,False]
    state={'bytes':0,'readBytes':0,'lastProgress':clock(),'error':None,'sha256':None}
    def fail(error):
        with lock:
            if state['error'] is None:state['error']=error
        cancel.set()
    def reader():
        try:
            digest=hashlib.sha256()
            with source.open('rb') as stream:
                while not cancel.is_set():
                    block=stream.read(8*1024**2)
                    if not block:break
                    digest.update(block)
                    with lock:
                        state['readBytes']+=len(block);state['lastProgress']=clock()
                        if state['readBytes']>maximum_bytes:raise RuntimeError('Copy source grew beyond its byte budget')
                    while not cancel.is_set():
                        try:chunks.put(block,timeout=.1);break
                        except queue.Full:pass
            while not cancel.is_set():
                try:chunks.put(None,timeout=.1);break
                except queue.Full:pass
            with lock:state['sha256']=digest.hexdigest()
        except BaseException as error:fail(error)
        finally:
            with lock:done[0]=True
    def writer():
        try:
            with target.open('xb') as stream:
                while not cancel.is_set():
                    try:block=chunks.get(timeout=.1)
                    except queue.Empty:continue
                    if block is None:break
                    if stream.write(block)!=len(block):raise OSError('Short publication write')
                    with lock:state['bytes']+=len(block);state['lastProgress']=clock()
            with lock:state['lastProgress']=clock()
        except BaseException as error:fail(error)
        finally:
            with lock:done[1]=True
    guard()
    for work in (reader,writer):threading.Thread(target=work,daemon=True,name='rbt-copy-v1').start()
    try:
        while True:
            guard()
            with lock:finished=all(done);error=state['error'];last=state['lastProgress']
            if error is not None:raise RuntimeError('Publication copy failed') from error
            if finished:break
            if clock()-last>=stall_seconds:raise TimeoutError('Publication I/O made no progress')
            time.sleep(.05)
        after=source.stat()
        if (after.st_size,after.st_mtime_ns,after.st_ino)!=original or state['bytes']!=state['readBytes'] or state['bytes']!=before.st_size:
            raise RuntimeError('Publication copy source changed or byte count differs')
        return {'bytes':state['bytes'],'sha256':state['sha256'],'workers':2,'queueChunks':4,'chunkBytes':8*1024**2}
    finally:cancel.set()
