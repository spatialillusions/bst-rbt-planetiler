import ctypes
from pathlib import Path
import sys
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import Mock,patch

sys.path.insert(0,str(Path(__file__).resolve().parents[2]/'scripts'))
from lib import windows_clean_file_lease_v1 as clean
from lib import windows_mapped_residency_v1 as residency


class CleanLeaseV1Test(unittest.TestCase):
    def setUp(self):
        self.temporary=tempfile.TemporaryDirectory()
        self.root=Path(self.temporary.name).resolve()
        self.file=self.root/'fresh.bin'
        self.metadata={'creationFileTime':100,'attributes':32,'identity':'volume:file','bytes':65536,'writeFileTime':101}

    def tearDown(self):self.temporary.cleanup()

    def test_owned_fresh_regular_file_passes_at_exact_birth(self):
        clean.validate_owned_file(self.file,self.root,self.metadata,100)

    def test_old_directory_outside_or_volume_root_are_rejected(self):
        for file,root,metadata,birth in (
            (self.file,self.root,self.metadata,101),
            (self.root,self.root,self.metadata,99),
            (self.root.parent/'outside.bin',self.root,self.metadata,99),
            (self.file,Path(self.root.anchor),self.metadata,99),
            (self.file,self.root,{**self.metadata,'attributes':0x10},99)):
            with self.subTest(file=file,birth=birth):
                with self.assertRaises(ValueError):clean.validate_owned_file(file,root,metadata,birth)

    def test_missing_or_malformed_creation_identity_rejects(self):
        for value in (None,True,'100',-1,0):
            with self.assertRaises(ValueError):
                clean.validate_owned_file(self.file,self.root,{**self.metadata,'creationFileTime':value},99)
        for value in (True,None,'99',0,-1):
            with self.assertRaises(ValueError):clean.validate_owned_file(self.file,self.root,self.metadata,value)

    def execute(self,*,inside=True,preliminary=None,after=None,flush=True,duplicate=True,
                filesystem='NTFS',final_path=None):
        closed=[]
        def job(current,handle,pointer):pointer._obj.value=int(inside);return 1
        def name(handle,buffer,length,flags):
            buffer.value=(str(final_path or self.file) if flags==0 else '\\Device\\Fixture\\fresh.bin')
            return len(buffer.value)
        def volume(handle,buf,length,serial,component,flags,filesystem_buffer,size):
            filesystem_buffer.value=filesystem;return 1
        def dup(current,writer,target,pointer,access,inherit,options):
            self.assertEqual(clean.FILE_GENERIC_READ,access)
            self.assertFalse(inherit);self.assertEqual(0,options)
            if duplicate:pointer._obj.value=201
            return int(duplicate)
        k=SimpleNamespace(GetCurrentProcess=lambda:1,IsProcessInJob=job,
            CreateFileW=Mock(return_value=100),GetFinalPathNameByHandleW=name,
            GetVolumeInformationByHandleW=volume,FlushFileBuffers=Mock(return_value=int(flush)),
            DuplicateHandle=Mock(side_effect=dup),CloseHandle=Mock(side_effect=lambda h:closed.append(h) or 1))
        initial=SimpleNamespace(metadata=preliminary or self.metadata)
        context=Mock();context.__enter__=Mock(return_value=initial);context.__exit__=Mock(return_value=False)
        results=[self.metadata,after or self.metadata]
        with patch.object(clean,'_apis',return_value=k),patch.object(residency,'creation_time',return_value=99), \
                patch.object(residency,'ReadonlyFileLease',return_value=context), \
                patch.object(clean.CleanReadonlyFileLease,'_metadata',side_effect=results), \
                patch.object(clean.ctypes,'WinError',return_value=OSError('API failed'),create=True), \
                patch.object(clean.ctypes,'get_last_error',return_value=5,create=True):
            try:
                with clean.CleanReadonlyFileLease(self.file,owned_work_root=self.root,job_handle=44) as lease:
                    self.assertEqual(201,lease.handle)
                    self.assertEqual(clean.FILE_GENERIC_READ,lease.preparation['retainedAccessMask'])
            except (RuntimeError,ValueError,OSError) as error:
                return k,closed,error
        return k,closed,None

    def test_success_closes_writer_then_readonly_duplicate_exactly_once(self):
        k,closed,error=self.execute()
        self.assertIsNone(error)
        self.assertEqual([100,201],closed)
        self.assertEqual(1,k.FlushFileBuffers.call_count)

    def test_foreign_job_fails_before_file_open(self):
        k,closed,error=self.execute(inside=False)
        self.assertIsInstance(error,RuntimeError)
        self.assertEqual([],closed)
        k.CreateFileW.assert_not_called()

    def test_old_preliminary_file_fails_before_writable_open(self):
        k,closed,error=self.execute(preliminary={**self.metadata,'creationFileTime':98})
        self.assertIsInstance(error,ValueError)
        self.assertEqual([],closed)
        k.CreateFileW.assert_not_called()

    def test_identity_race_rejects_before_flush_and_releases_writer(self):
        k,closed,error=self.execute(preliminary={**self.metadata,'identity':'changed'})
        self.assertIsInstance(error,RuntimeError)
        self.assertEqual([100],closed)
        k.FlushFileBuffers.assert_not_called()

    def test_non_ntfs_and_final_path_escape_reject_before_flush(self):
        for args in ({'filesystem':'ReFS'},{'final_path':self.root.parent/'outside.bin'}):
            k,closed,error=self.execute(**args)
            self.assertIsNotNone(error)
            self.assertEqual([100],closed)
            k.FlushFileBuffers.assert_not_called()

    def test_flush_failure_closes_writer_and_does_not_duplicate(self):
        k,closed,error=self.execute(flush=False)
        self.assertIsInstance(error,OSError)
        self.assertEqual([100],closed)
        k.DuplicateHandle.assert_not_called()

    def test_duplicate_failure_closes_writer(self):
        _,closed,error=self.execute(duplicate=False)
        self.assertIsInstance(error,OSError)
        self.assertEqual([100],closed)

    def test_metadata_change_after_flush_closes_both_handles(self):
        _,closed,error=self.execute(after={**self.metadata,'writeFileTime':102})
        self.assertIsInstance(error,RuntimeError)
        self.assertEqual([100,201],closed)


class SamplerFailureV1Test(unittest.TestCase):
    def fake(self):
        nt='\\Device\\Fixture\\cache.bin'
        def name(handle,base,buffer,size):buffer.value=nt;return len(nt)
        def region(handle,address,pointer,size):
            info=pointer._obj
            info.base=65536;info.allocationBase=65536;info.regionSize=65536
            info.state=residency.MEM_COMMIT;info.kind=residency.MEM_MAPPED
            info.protect=2;info.allocationProtect=2
            return ctypes.sizeof(info)
        def query(handle,pointer,size):
            values=ctypes.cast(pointer,ctypes.POINTER(ctypes.c_uint64))
            for i in range(size//16):values[2*i+1]=1|(2<<4)|(1<<15)
            return 1
        process=SimpleNamespace(pid=7,birth=99,handle=123,validate=Mock(),memory=lambda:{'pageFaultCount':0},
            k=SimpleNamespace(VirtualQueryEx=Mock(side_effect=region)),
            p=SimpleNamespace(GetMappedFileNameW=Mock(side_effect=name),QueryWorkingSetEx=Mock(side_effect=query)))
        lease=SimpleNamespace(nt_path=nt,validate=Mock(),metadata={'identity':'file','bytes':65536})
        return process,lease,[residency.RegisteredView('a',65536,0,65536)]

    def test_bounded_partial_query_returns_observations_only(self):
        process,lease,views=self.fake()
        result=residency.sample_registered_views(process,{'a':lease},views,maximum_query_pages=4,batch_pages=2)
        self.assertEqual((4,16384,2),tuple(result[k] for k in (
            'queriedPages','observedReadonlySharedResidentBytesLowerBound','batchCount')))
        self.assertTrue(result['coverageBudgetReached'])
        self.assertFalse(result['policyEligible'])

    def test_query_api_failure_never_returns_partial_approved_evidence(self):
        process,lease,views=self.fake()
        process.p.QueryWorkingSetEx=Mock(return_value=0)
        with patch.object(residency.ctypes,'WinError',return_value=OSError('query failed'),create=True), \
                patch.object(residency.ctypes,'get_last_error',return_value=5,create=True):
            with self.assertRaisesRegex(OSError,'query failed'):
                residency.sample_registered_views(process,{'a':lease},views)

    def test_name_or_region_failure_rejects_before_page_query(self):
        for method in ('name','region'):
            process,lease,views=self.fake()
            if method=='name':process.p.GetMappedFileNameW=Mock(return_value=0)
            else:process.k.VirtualQueryEx=Mock(return_value=0)
            with self.assertRaises(RuntimeError):residency.sample_registered_views(process,{'a':lease},views)
            process.p.QueryWorkingSetEx.assert_not_called()

    def test_file_or_process_change_after_query_discards_observation(self):
        for changed in ('file','process'):
            process,lease,views=self.fake()
            if changed=='file':lease.validate.side_effect=[None,RuntimeError('file changed')]
            else:process.validate.side_effect=[None,None,RuntimeError('process exited')]
            with self.assertRaises(RuntimeError):residency.sample_registered_views(process,{'a':lease},views)

    def test_bad_query_budgets_and_geometry_fail_before_api(self):
        for args in ({'maximum_query_pages':True},{'maximum_query_pages':0},
                     {'maximum_query_pages':16_777_217},{'batch_pages':True},
                     {'batch_pages':65537},{'page_size':8192}):
            process,lease,views=self.fake()
            with self.assertRaises(ValueError):residency.sample_registered_views(process,{'a':lease},views,**args)
            process.p.QueryWorkingSetEx.assert_not_called()


if __name__=='__main__':unittest.main()
