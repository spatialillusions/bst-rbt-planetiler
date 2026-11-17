"""Complete global city/island OSM subset for low-zoom builds and island context.

Raw planet bytes are unchanged. Native filters retain referenced objects, and
publication requires node/member checks, full output hashes and stable input identity.
"""
import argparse
from contextlib import contextmanager
import ctypes
from datetime import datetime,timezone
import hashlib
import importlib.util
import importlib.metadata
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import uuid

ROOT=Path(__file__).resolve().parents[1]
def now():return datetime.now(timezone.utc).isoformat()
def read(path):return json.loads(path.read_text(encoding='utf-8-sig'))
def sha(path):
    with path.open('rb') as stream:return hashlib.file_digest(stream,'sha256').hexdigest()

def osm_runtime_signature():
    """Bind the installed OSM tools actually used by these converters."""
    executable=shutil.which('osmium')
    module=importlib.util.find_spec('osmium._osmium')
    if not executable or module is None or not module.origin:
        raise ValueError('Install the documented Osmium CLI and Python osmium package')
    tools=dict(python=Path(sys.executable).resolve(),osmium=Path(executable).resolve(),pyosmium=Path(module.origin).resolve())
    return dict(pyosmiumVersion=importlib.metadata.version('osmium'),
        tools={name:dict(path=str(path),sha256=sha(path)) for name,path in tools.items()})
def write(path,value):
    temporary=path.with_name(path.name+'.tmp-'+uuid.uuid4().hex)
    temporary.write_text(json.dumps(value,indent=2)+'\n',encoding='utf-8');os.replace(temporary,path)
@contextmanager
def lock(path):
    with path.open('a+b') as stream:
        if stream.tell()==0:stream.write(b'0');stream.flush()
        stream.seek(0)
        if os.name=='nt':
            import msvcrt
            msvcrt.locking(stream.fileno(),msvcrt.LK_NBLCK,1)
        else:
            import fcntl
            fcntl.flock(stream.fileno(),fcntl.LOCK_EX|fcntl.LOCK_NB)
        try:yield
        finally:
            if os.name=='nt':stream.seek(0);msvcrt.locking(stream.fileno(),msvcrt.LK_UNLCK,1)
            else:fcntl.flock(stream.fileno(),fcntl.LOCK_UN)
def alive(pid):
    if os.name=='nt':
        kernel=ctypes.WinDLL('kernel32',use_last_error=True)
        kernel.OpenProcess.argtypes=[ctypes.c_ulong,ctypes.c_int,ctypes.c_ulong];kernel.OpenProcess.restype=ctypes.c_void_p
        kernel.GetExitCodeProcess.argtypes=[ctypes.c_void_p,ctypes.POINTER(ctypes.c_ulong)];kernel.CloseHandle.argtypes=[ctypes.c_void_p]
        handle=kernel.OpenProcess(0x1000,False,pid)
        if not handle:return False
        try:
            code=ctypes.c_ulong();return bool(kernel.GetExitCodeProcess(handle,ctypes.byref(code))) and code.value==259
        finally:kernel.CloseHandle(handle)
    try:os.kill(pid,0);return True
    except ProcessLookupError:return False
def native(arguments,work,stage):
    record=work/'native-run.json'
    print('RUN '+stage,flush=True)
    with (work/(stage+'.stdout.log')).open('wb') as stdout,(work/(stage+'.stderr.log')).open('wb') as stderr:
        process=subprocess.Popen(list(map(str,arguments)),cwd=ROOT,stdout=stdout,stderr=stderr,creationflags=subprocess.CREATE_NO_WINDOW if os.name=='nt' else 0)
        state={'stage':stage,'pid':process.pid,'startedUtc':now(),'status':'running','arguments':list(map(str,arguments))};write(record,state)
        try:code=process.wait()
        finally:
            if process.poll() is None:process.terminate();process.wait()
        state.update(status='complete' if code==0 else 'failed',exitCode=code,completedUtc=now());write(record,state)
        if code:
            detail=(work/(stage+'.stderr.log')).read_text(encoding='utf-8',errors='replace')[-4000:]
            raise RuntimeError(f'{stage} failed with exit {code}; inspect {work}/{stage}.stderr.log\n{detail}')
def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('--input',type=Path,default=ROOT/'test-data/openstreetmap/planet-260921.osm.pbf')
    parser.add_argument('--output',type=Path,default=ROOT/'test-data/extracts/global-places.osm.pbf')
    parser.add_argument('--work-directory',type=Path,default=ROOT/'test-output/extraction/global-places')
    parser.add_argument('--rehash-input',action='store_true')
    args=parser.parse_args();source=args.input.resolve();output=args.output.resolve();work=args.work_directory.resolve()
    if not any(output.is_relative_to((ROOT/p).resolve()) for p in ['test-data/extracts','test-output']) or output==source:raise ValueError('Output must be a fresh generated extract, outside original reference inputs')
    if not work.is_relative_to((ROOT/'test-output').resolve()):raise ValueError('Work directory must be under test-output')
    work.mkdir(parents=True,exist_ok=True);output.parent.mkdir(parents=True,exist_ok=True)
    with lock(Path(str(output)+'.prepare.lock')),lock(work/'prepare.lock'):
        native_record=work/'native-run.json'
        if native_record.exists():
            previous=read(native_record)
            if previous.get('status')=='running' and alive(previous['pid']):raise RuntimeError('A recorded native worker still runs; do not start another writer')
        stat=source.stat();source_identity={'path':str(source),'bytes':stat.st_size,'mtimeNs':stat.st_mtime_ns}
        cache=Path(str(source)+'.sha256.json')
        cached=read(cache) if cache.exists() else {}
        if not args.rehash_input and cached.get('status')=='complete' and all(cached.get(k)==v for k,v in source_identity.items()):
            source_identity['sha256']=cached['sha256']
        else:
            print(f'Hashing complete source ({stat.st_size:,} bytes): {source}',flush=True)
            source_identity['sha256']=sha(source)
            if source.stat().st_size!=stat.st_size or source.stat().st_mtime_ns!=stat.st_mtime_ns:raise RuntimeError('Source changed while hashing')
            write(cache,dict(source_identity,status='complete',verifiedUtc=now()))
        rules=ROOT/'config/osm-global-place-filters.json';expressions=read(rules)
        signature={'input':source_identity,'filters':expressions,'filterRulesSha256':sha(rules),'adapterSha256':sha(Path(__file__)),'osmRuntime':osm_runtime_signature(),'areaRulesSha256':sha(ROOT/'config/osm-area-rules.json'),'areaCheckerSha256':sha(ROOT/'scripts/check-osm-areas.py')}
        digest=hashlib.sha256(json.dumps(signature,sort_keys=True).encode()).hexdigest()
        manifest=Path(str(output)+'.source.json');pending=Path(str(manifest)+'.pending')
        if output.exists():
            state=read(manifest if manifest.exists() else pending) if manifest.exists() or pending.exists() else {}
            if state.get('status')=='complete' and state.get('signatureSha256')==digest and output.stat().st_size==state.get('bytes') and sha(output)==state.get('sha256'):
                if not manifest.exists():os.replace(pending,manifest)
                print(f'CACHED {output}',flush=True);return
            raise ValueError('Existing output has different/unverified provenance; preserve it and select a fresh output path')
        started=now();staging=work/'global-places.partial.osm.pbf';marker=work/'filter-complete.json'
        complete=read(marker) if marker.exists() else {}
        reuse=staging.exists() and complete.get('signatureSha256')==digest and complete.get('sha256')==sha(staging)
        osmium=shutil.which('osmium')
        if not osmium:raise ValueError('Initialize the pinned GIS toolchain and run through Start-GlobalPlaces.ps1')
        # Windows shutil.which can return .EXE; osmium's multicall argv[0] parser
        # recognizes only lowercase .exe, even on a case-insensitive filesystem.
        if os.name=='nt':osmium=str(Path(osmium).with_suffix('.exe'))
        if not reuse:
            if staging.exists():staging.rename(staging.with_name(staging.name+'.abandoned-'+uuid.uuid4().hex))
            expression_file=work/'filters.txt';expression_file.write_text('\n'.join(expressions)+'\n',encoding='utf-8')
            native([osmium,'tags-filter',source,'-e',expression_file,'-f','pbf','-o',staging],work,'filter')
            write(marker,{'status':'complete','signatureSha256':digest,'sha256':sha(staging),'completedUtc':now()})
        native([osmium,'check-refs',staging],work,'node-references')
        native([sys.executable,ROOT/'scripts/check-osm-areas.py',staging],work,'area-references')
        area=read(Path(str(staging)+'.area-check.json'))
        native([osmium,'fileinfo','-e','-j',staging],work,'fileinfo')
        information=read(work/'fileinfo.stdout.log')
        if not information.get('data',{}).get('count',{}).get('nodes'):raise ValueError('Filtered source is empty')
        if source.stat().st_size!=stat.st_size or source.stat().st_mtime_ns!=stat.st_mtime_ns:raise RuntimeError('Original source changed during filtering')
        selection={'mappingTables':['city_point','island_point','island_polygon'],'completeLayers':['place_labels'],'auxiliaryOnlyMaxzoom':3,'auxiliaryOnlyLayers':['adm0_label','adm0_line','adm1_label','adm1_line','glacier_polygon','hydrographic_label','ocean_polygon','physical_labels','water_polygon']}
        state={'status':'complete','id':'global-places','path':str(output),'signatureSha256':digest,'signature':signature,'inputSha256':source_identity['sha256'],'inputBytes':stat.st_size,'bytes':staging.stat().st_size,'sha256':sha(staging),'nodeReferences':'complete','mappedAreaRelationReferences':area,'fileInfo':information,'scope':'Global city/island mapping superset with full referenced objects; not a complete OSM planet','sourceSelection':selection,'startedUtc':started,'completedUtc':now()}
        write(pending,state);os.rename(staging,output);os.replace(pending,manifest)
        os.replace(Path(str(staging)+'.area-check.json'),Path(str(output)+'.area-check.json'))
        print(f'READY {output}: {state["bytes"]:,} bytes, SHA256 {state["sha256"]}',flush=True)
if __name__=='__main__':main()
