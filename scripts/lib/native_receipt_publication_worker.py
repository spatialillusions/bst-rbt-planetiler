"""Bounded aggregate accounting around the unchanged original mixed GEOS worker.
No geometry, operation, protocol bytes, helper checks or per-call publication is removed.
"""
import argparse,hashlib,importlib.util,json,os,sys,time,types
from pathlib import Path
sys.dont_write_bytecode=True
EXPECTED_MIXED='0931303e063434d2fdf5c4b657bdca179bd3031997502e3b05045388451f9ca6'
EXPECTED_LEGACY='c46c8c62667db3231b21ad6d41c2bb850ab956132f2ad30545fdbe816ba5cd18'
MAX_KEYS=32
class Accounting:
    def __init__(self):self.rows={};self.inside_request=0
    def invoke(self,name,function,args,kwargs=None,weight=0):
        if name not in self.rows:
            if len(self.rows)>=MAX_KEYS:raise ValueError('Native boundary accounting exceeds32scopekeys')
            self.rows[name]=[0,0,0,0,0]
        row=self.rows[name];row[0]+=1;row[4]+=weight;start=time.perf_counter_ns();cpu=time.process_time_ns();failed=False
        try:return function(*args,**({}if kwargs is None else kwargs))
        except BaseException:failed=True;raise
        finally:row[1]+=time.perf_counter_ns()-start;row[2]+=time.process_time_ns()-cpu;row[3]+=int(failed)
    def wrap(self,name,function,weight=None):
        def wrapped(*args,**kwargs):return self.invoke(name,function,args,kwargs,0 if weight is None else weight(args))
        return wrapped
    def install(self,module):
        legacy=module.legacy
        originals=dict(main=module.main,write_json=module.write_json,request=legacy.Geos.request,bind=legacy.Geos.bind,exact=legacy.exact,frame=legacy.frame,json_dumps=module.json.dumps)
        # The function bodies remain those loaded from the exact pinned original files.
        module.write_json=self.wrap('receipt-publication',originals['write_json'])
        module.json=types.SimpleNamespace(dumps=self.wrap('mixed-json-encode',originals['json_dumps']))
        def exact(stream,length):return self.invoke('request-input-read'if self.inside_request else'dispatch-input-read',originals['exact'],(stream,length),weight=length)
        legacy.exact=exact
        legacy.frame=self.wrap('reply-frame-write',originals['frame'],lambda args:len(args[1])+4)
        def bind(instance,name,arguments,result):return self.wrap('ffi:'+name,originals['bind'](instance,name,arguments,result))
        legacy.Geos.bind=bind
        def request(*args,**kwargs):
            self.inside_request+=1
            try:return self.invoke('whole-request-including-read-and-ffi',originals['request'],args,kwargs)
            finally:self.inside_request-=1
        legacy.Geos.request=request
        return originals
    def snapshot(self):return dict(scopeCounterOrder=['calls','elapsedNanos','processCpuNanos','failures','framedBytes'],scopes={k:list(v)for k,v in self.rows.items()},maximumScopeKeys=MAX_KEYS)
class FlushBuffer:
    def __init__(self,actual,account):self.actual=actual;self.account=account
    def __getattr__(self,key):return getattr(self.actual,key)
    def flush(self):return self.account.invoke('reply-flush',self.actual.flush,())
class StdoutFacade:
    def __init__(self,actual,account):self.actual=actual;self.buffer=FlushBuffer(actual.buffer,account)
    def __getattr__(self,key):return getattr(self.actual,key)
def file_sha(path):
    with path.open('rb')as source:return hashlib.file_digest(source,'sha256').hexdigest()
def run():
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--boundary-original-helper',type=Path,required=True);parser.add_argument('--boundary-profile-sha256',required=True);parser.add_argument('--boundary-observer-sha256',required=True);parser.add_argument('--boundary-accounting-enabled',choices=['true','false'],required=True);parser.add_argument('--boundary-receipt-publication-batch',choices=['true','false'],required=True);args,remaining=parser.parse_known_args()
    original=args.boundary_original_helper.resolve();observer=Path(__file__).resolve();root=original.parent.parent;receipt=Path(remaining[remaining.index('--receipt')+1]).resolve();accounting_enabled=args.boundary_accounting_enabled=='true';batch=args.boundary_receipt_publication_batch=='true'
    if original!=root/'scripts/geometry-kernel-worker.py'or not receipt.is_relative_to((root/'test-output').resolve()):raise ValueError('Original helper/owned receipt binding differs')
    if len(args.boundary_profile_sha256)!=64 or any(x not in'0123456789abcdef'for x in args.boundary_profile_sha256):raise ValueError('Profile binding required')
    if file_sha(observer)!=args.boundary_observer_sha256 or file_sha(original)!=EXPECTED_MIXED or file_sha(root/'scripts/landcover-union-worker.py')!=EXPECTED_LEGACY:raise ValueError('Exact native boundary source binding differs')
    policy_source=observer.with_name('native_receipt_policy.py')
    if file_sha(policy_source)!='c7e53429926e9905178624f11ee255e1156632717ca3c52a851abcea753b65a9':raise ValueError('Native receipt policy source differs')
    policy_spec=importlib.util.spec_from_file_location('exact_native_receipt_policy_v1',policy_source);policy_module=importlib.util.module_from_spec(policy_spec);policy_spec.loader.exec_module(policy_module)
    sys.path.insert(0,str(original.parent));spec=importlib.util.spec_from_file_location('boundary_exact_original_mixed_worker',original);module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module)
    if module.ROOT!=root or module.LEGACY!=root/'scripts/landcover-union-worker.py':raise ValueError('Original helper ROOT/source differs')
    accounting=Accounting()if accounting_enabled else None
    if accounting is not None:originals=accounting.install(module)
    else:originals=dict(main=module.main,write_json=module.write_json,request=module.legacy.Geos.request,bind=module.legacy.Geos.bind,exact=module.legacy.exact,frame=module.legacy.frame,json_dumps=module.json.dumps)
    policy=policy_module.ReceiptPolicy(receipt,module.write_json,batch)
    module.write_json=accounting.wrap('receipt-policy-journal-and-checkpoint',policy)if accounting is not None else policy
    sys.argv=[str(original),*remaining];stdout=sys.stdout
    if accounting is not None:sys.stdout=StdoutFacade(stdout,accounting)
    primary=None;started=time.perf_counter_ns();cpu=time.process_time_ns()
    try:originals['main']()
    except BaseException as error:primary=error;raise
    finally:
        sys.stdout=stdout;policy_proof=None;finish_error=None
        try:policy_proof=policy.finish(primary)
        except BaseException as error:
            if primary is not None:primary.add_note('Native receipt policy finalization failed: '+repr(error))
            else:finish_error=error
        try:
            state=json.loads(receipt.read_text(encoding='utf-8'));clock=accounting.snapshot()if accounting is not None else dict(scopeCounterOrder=['calls','elapsedNanos','processCpuNanos','failures','framedBytes'],scopes={},maximumScopeKeys=32)
            record=dict(format='native-boundary-accounting-v1',status='complete'if primary is None and finish_error is None else'failed',pid=os.getpid(),profileSha256=args.boundary_profile_sha256,observer=str(observer),observerSha256=args.boundary_observer_sha256,policySourceSha256='c7e53429926e9905178624f11ee255e1156632717ca3c52a851abcea753b65a9',accountingEnabled=accounting_enabled,receiptPublicationBatchEnabled=batch,receiptPolicy=policy_proof,policyFinalizationError=repr(finish_error)if finish_error else None,originalHelper=str(original),originalHelperSha256=EXPECTED_MIXED,originalGeosHelperSha256=EXPECTED_LEGACY,actualOriginalFunctionFiles={k:str(v.__code__.co_filename)for k,v in originals.items()if hasattr(v,'__code__')},workerStatus=state['status'],workerCalls=state['calls'],wholeMainAndReceiptCloseElapsedNanos=time.perf_counter_ns()-started,wholeMainAndReceiptCloseProcessCpuNanos=time.process_time_ns()-cpu,**clock,scope='Original perrequest helper checks/GEOS/contexts/replyframes/Java integrity kept. Complete unbuffered receiptjournal flushed before everyreply; snapshots eachcall or64 by signedflag. Journal-close/hash/manifest costs included nativeprocess lifetime. Nested clocks are not additive wallshares/pureIPC or speedup.')
            with (receipt.parent/'boundary-cost.json').open('x',encoding='utf-8')as output:json.dump(record,output,indent=2);output.write(chr(10));output.flush();os.fsync(output.fileno())
        except BaseException as evidence:
            if primary is not None:primary.add_note('Boundary accounting publication failed: '+repr(evidence))
            elif finish_error is not None:finish_error.add_note('Boundary accounting publication failed: '+repr(evidence))
            else:raise
        if primary is None and finish_error is not None:raise finish_error
if __name__=='__main__':run()
