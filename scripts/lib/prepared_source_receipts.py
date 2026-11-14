"""Standalone receipts, immutable file identities and shared raw-input locking."""
from contextlib import contextmanager
from datetime import datetime,timezone
import hashlib
import json
import os
from pathlib import Path
import stat


def _regular(path):
    value=path.lstat()
    if not stat.S_ISREG(value.st_mode) or getattr(value,'st_file_attributes',0)&0x400:
        raise ValueError('Regular non-reparse producer file required: '+str(path))
    return value


def _identity(value):
    return value.st_dev,value.st_ino,value.st_size,value.st_mtime_ns


def evidence_pin(path):
    path=Path(path).resolve(strict=True);before=_regular(path);digest=hashlib.sha256()
    with path.open('rb') as stream:
        if _identity(os.fstat(stream.fileno()))!=_identity(before):
            raise ValueError('Producer input changed before hashing')
        while block:=stream.read(1024**2):digest.update(block)
        if _identity(os.fstat(stream.fileno()))!=_identity(before):
            raise ValueError('Producer input changed during hashing')
    if _identity(_regular(path))!=_identity(before):
        raise ValueError('Producer input replaced during hashing')
    return dict(path=str(path),bytes=before.st_size,sha256=digest.hexdigest())


def read_json(path):
    return json.loads(Path(path).read_text(encoding='utf-8-sig'))


def stamp(path):
    path=Path(path).absolute()
    for parent in (path,*path.parents):
        if parent.is_symlink() or parent.is_junction():raise ValueError('Physical producer paths required')
    value=_regular(path)
    return dict(device=value.st_dev,inode=value.st_ino,size=value.st_size,mtime_ns=value.st_mtime_ns)


def utc():
    return datetime.now(timezone.utc).isoformat()


def publish(path,value,*,trailing_newline=True):
    path=Path(path);temporary=path.with_name(path.name+'.partial')
    with temporary.open('x',encoding='utf-8') as stream:
        json.dump(value,stream,indent=2)
        if trailing_newline:stream.write('\n')
        stream.flush();os.fsync(stream.fileno())
    if os.name=='nt':os.rename(temporary,path)
    else:os.link(temporary,path);temporary.unlink()


@contextmanager
def file_lock(path):
    """Hold the existing shared download lock until snapshot assembly finishes."""
    path=Path(path);path.parent.mkdir(parents=True,exist_ok=True)
    with path.open('a+b') as stream:
        if not path.stat().st_size:stream.write(b'0');stream.flush()
        stream.seek(0)
        if os.name=='nt':
            import msvcrt
            msvcrt.locking(stream.fileno(),msvcrt.LK_NBLCK,1)
        else:
            import fcntl
            fcntl.flock(stream,fcntl.LOCK_EX|fcntl.LOCK_NB)
        try:yield
        finally:
            stream.seek(0)
            if os.name=='nt':msvcrt.locking(stream.fileno(),msvcrt.LK_UNLCK,1)
            else:fcntl.flock(stream,fcntl.LOCK_UN)
