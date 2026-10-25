"""Experimental flush/freeze lease for fresh owned NTFS build intermediates.

This does not authorize a cache-policy exception or establish the provenance
of a worker's mapping-offset registry. It is never used for old input maps.
FlushFileBuffers can block: a future enforcing wrapper must supervise this
preparation in a bounded owned helper, outside its memory-guard polling loop.
"""
import ctypes
from functools import lru_cache
from pathlib import Path
import time
from lib import windows_mapped_residency_v1 as residency

FILE_GENERIC_READ = 0x120089


def validate_owned_file(path,root,metadata,owner_birth):
    if (not path.is_relative_to(root) or path==root or root==Path(root.anchor) or
            type(owner_birth) is not int or owner_birth<=0 or
            type(metadata.get('creationFileTime')) is not int or
            metadata['creationFileTime']<owner_birth or metadata.get('attributes',0)&0x10):
        raise ValueError('Use a fresh regular intermediate inside the explicit owned work root')


@lru_cache(maxsize=1)
def _apis():
    k,_=residency._apis()
    H=ctypes.c_void_p;D=ctypes.c_uint32;B=ctypes.c_int
    specs=[('GetCurrentProcess',[],H),('FlushFileBuffers',[H],B),
           ('DuplicateHandle',[H,H,H,ctypes.POINTER(H),D,B,D],B),
           ('GetVolumeInformationByHandleW',[H,ctypes.c_wchar_p,D,ctypes.POINTER(D),
              ctypes.POINTER(D),ctypes.POINTER(D),ctypes.c_wchar_p,D],B)]
    for name,args,result in specs:
        method=getattr(k,name);method.argtypes=args;method.restype=result
    return k


class CleanReadonlyFileLease(residency.ReadonlyFileLease):
    def __init__(self,path,*,owned_work_root,job_handle):
        self.path=Path(path).resolve()
        root=Path(owned_work_root).resolve()
        if not self.path.is_relative_to(root) or self.path==root or root==Path(root.anchor):
            raise ValueError('Intermediate is outside the explicit owned work root')
        self.k=_apis()
        self.handle=None
        current=self.k.GetCurrentProcess()
        inside=ctypes.c_int()
        if not job_handle or not self.k.IsProcessInJob(current,job_handle,ctypes.byref(inside)) or not inside.value:
            raise RuntimeError('Preparation must run inside its explicitly owned job')
        birth=residency.creation_time(current)
        # Reject old/non-owned artifacts using a read-only handle first.
        with residency.ReadonlyFileLease(self.path) as initial:
            preliminary=dict(initial.metadata)
            validate_owned_file(self.path,root,preliminary,birth)
        # Share READ only excludes existing/new writable handles or sections.
        # A native control separately verifies the closed-handle section case.
        writer=self.k.CreateFileW(str(self.path),0xc0000000,1,None,3,0x20000080,None)
        if writer in (None,ctypes.c_void_p(-1).value):
            raise ctypes.WinError(ctypes.get_last_error())
        self.handle=writer
        try:
            before=self._metadata()
            validate_owned_file(self.path,root,before,birth)
            if before!=preliminary:raise RuntimeError('Intermediate changed before exclusive preparation')
            buffer=ctypes.create_unicode_buffer(32768)
            size=self.k.GetFinalPathNameByHandleW(writer,buffer,len(buffer),0)
            if not 0<size<len(buffer):raise RuntimeError('Unable to verify final owned path')
            name=buffer.value
            if name.startswith('\\\\?\\'):name=name[4:]
            validate_owned_file(Path(name).resolve(),root,before,birth)
            filesystem=ctypes.create_unicode_buffer(64)
            serial=ctypes.c_uint32();component=ctypes.c_uint32();flags=ctypes.c_uint32()
            if not self.k.GetVolumeInformationByHandleW(writer,None,0,ctypes.byref(serial),
                    ctypes.byref(component),ctypes.byref(flags),filesystem,len(filesystem)):
                raise ctypes.WinError(ctypes.get_last_error())
            if filesystem.value!='NTFS':raise RuntimeError('Clean lease is qualified only for local NTFS')
            started=time.monotonic_ns()
            if not self.k.FlushFileBuffers(writer):raise ctypes.WinError(ctypes.get_last_error())
            self.flush_nanoseconds=time.monotonic_ns()-started
            readonly=ctypes.c_void_p()
            if not self.k.DuplicateHandle(current,writer,current,ctypes.byref(readonly),FILE_GENERIC_READ,False,0):
                raise ctypes.WinError(ctypes.get_last_error())
            self.handle=readonly.value
            if not self.k.CloseHandle(writer):
                self.k.CloseHandle(self.handle);self.handle=None
                raise ctypes.WinError(ctypes.get_last_error())
            writer=None
            if self._metadata()!=before:raise RuntimeError('Intermediate metadata changed during flush/freeze')
            self.metadata=before
            size=self.k.GetFinalPathNameByHandleW(self.handle,buffer,len(buffer),2)
            if not 0<size<len(buffer):raise RuntimeError('Unable to resolve complete NT file name')
            self.nt_path=buffer.value
            self.preparation={'method':'writer-excluded-file-flush-readonly-duplicate-v1',
                'ownerCreationFileTime':birth,'fileCreationFileTime':before['creationFileTime'],
                'ownedWorkRoot':str(root),'filesystem':'NTFS','flushNanoseconds':self.flush_nanoseconds,
                'retainedAccessMask':FILE_GENERIC_READ,
                'limitations':['Not an SSD power-loss durability certification.',
                    'Mapping offset provenance remains a separate trusted-worker requirement.',
                    'A future production preparer requires its own supervised deadline.']}
        except BaseException:
            if self.handle and self.handle!=writer:self.k.CloseHandle(self.handle)
            if writer:self.k.CloseHandle(writer)
            self.handle=None
            raise
