"""Prepare a versioned complete linear DISDI adapter directly from verified FileGDB.

Run under the aggregate Windows job wrapper (4 GiB initially). Raw ZIP/member
verification uses four bounded hash readers; separate GDAL processes convert and
verify layers concurrently. GeoPackage assembly has one bounded writer. Existing
raw/canonical/linear adapters are read-only and never overwritten.
"""
from concurrent.futures import ThreadPoolExecutor, as_completed
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import shutil
import sqlite3
import sys
import threading
import time
import zipfile
import zlib
from lib.generated_files import apparent_bytes
from lib.owned_process import now, run

ROOT = Path(__file__).resolve().parents[1]
CONFIG = ROOT/'config/disdi-source-preparation.json'
FINGERPRINT_HELPER = ROOT/'scripts/prepare-vector-adapters-parallel.py'


def read(path): return json.loads(Path(path).read_text(encoding='utf-8-sig'))
def write(path, value): Path(path).write_text(json.dumps(value, indent=2)+'\n', encoding='utf-8', newline='\n')
def sha(path):
    with Path(path).open('rb') as stream: return hashlib.file_digest(stream, 'sha256').hexdigest()
def canonical_sha(value): return hashlib.sha256(json.dumps(value, sort_keys=True, separators=(',', ':'), ensure_ascii=False).encode()).hexdigest()


def gis_runtime():
    import osgeo
    package = Path(osgeo.__file__).resolve().parent
    native = package if (package/'gdal.dll').is_file() else Path(sys.prefix)/'Library/bin'
    share = package/'data' if (package/'data/gdal').is_dir() else Path(sys.prefix)/'Library/share'
    gdal_data = Path(os.environ.get('GDAL_DATA', str(share/'gdal'))).resolve()
    proj_data = Path(os.environ.get('PROJ_DATA', str(share/'proj'))).resolve()
    if not gdal_data.is_dir() or not (proj_data/'proj.db').is_file():
        raise ValueError('Selected Python GIS installation lacks GDAL/PROJ reference data')
    python_dll = Path(sys.base_prefix)/f'python{sys.version_info.major}{sys.version_info.minor}.dll'
    files = [Path(sys.executable).resolve(), python_dll, Path(osgeo.__file__).resolve()]
    files += sorted(native.glob('*.dll')) + sorted(package.glob('*.pyd'))
    if len(files) > 256 or any(not path.is_file() for path in files):
        raise ValueError('Selected Python GIS runtime inventory is missing or unbounded')
    return {'GDAL_DATA': str(gdal_data), 'PROJ_DATA': str(proj_data)}, sorted(set(files))


def fingerprint(path, layer, *, normalize_geometry=False):
    spec = importlib.util.spec_from_file_location('disdi_fingerprint', FINGERPRINT_HELPER)
    module = importlib.util.module_from_spec(spec); spec.loader.exec_module(module)
    return module.fingerprint(path, layer, normalize_geometry=normalize_geometry)


def check_member(job):
    archive, dataset, row = job; path = (ROOT/row['path']).resolve()
    if not path.is_relative_to(dataset) or path.stat().st_size != row['bytes']:
        raise ValueError('DISDI extracted member path/size differs')
    member = dataset.name+'/'+path.relative_to(dataset).as_posix()
    before = path.stat(); digest = hashlib.sha256(); crc = 0
    with zipfile.ZipFile(archive) as zipped, zipped.open(member) as original, path.open('rb') as actual:
        while True:
            left = original.read(1024**2); right = actual.read(1024**2)
            if left != right: raise ValueError('DISDI extracted member differs from authenticated ZIP: '+member)
            if not left: break
            digest.update(left); crc = zlib.crc32(left, crc)
    after = path.stat()
    if (before.st_size,before.st_mtime_ns,before.st_ino) != (after.st_size,after.st_mtime_ns,after.st_ino) or f'{crc:08x}' != row['crc32']:
        raise ValueError('DISDI member changed or has a different CRC: '+member)
    return {'path': str(path), 'member': member, 'bytes': after.st_size, 'sha256': digest.hexdigest(), 'crc32': row['crc32']}


def worker(job_path):
    from osgeo import gdal, ogr
    gdal.UseExceptions(); ogr.UseExceptions(); gdal.SetCacheMax(64*1024**2)
    settings, _ = gis_runtime()
    settings.update({'GDAL_NUM_THREADS':'1','OGR_ARC_STEPSIZE':'4'})
    for key,value in settings.items(): gdal.SetConfigOption(key,value)
    job = read(job_path); started = time.monotonic()
    if gdal.VersionInfo('RELEASE_NAME') != read(CONFIG)['gdalVersion']: raise ValueError('DISDI GDAL runtime differs from lock')
    if job['mode'] == 'convert':
        output = Path(job['output'])
        if output.exists(): raise ValueError('Preserve existing DISDI conversion evidence')
        result = gdal.VectorTranslate(str(output), job['source'], format='GPKG', layers=[job['sourceLayer']],
                 options=['-preserve_fid','-t_srs','EPSG:4326','-nlt','CONVERT_TO_LINEAR','-nln',job['layer'],'-lco','SPATIAL_INDEX=YES'])
        if result is None: raise ValueError('DISDI raw layer conversion failed')
        result = None; proof = {'outputBytes': output.stat().st_size, 'outputSha256': sha(output)}
    elif job['mode'] == 'assemble':
        output = Path(job['output'])
        if output.exists(): raise ValueError('Preserve existing DISDI assembled output')
        for layer in job['layers']:
            options = ['-preserve_fid','-nlt','GEOMETRY','-nln',layer['layer'],'-lco','SPATIAL_INDEX=YES']
            if output.exists(): options += ['-update']
            result = gdal.VectorTranslate(str(output), layer['output'], format='GPKG', layers=[layer['layer']], options=options)
            if result is None: raise ValueError('DISDI assembly failed')
            result = None
        with sqlite3.connect(output.as_uri()+'?mode=ro', uri=True) as database:
            if database.execute('PRAGMA quick_check').fetchone()[0] != 'ok': raise ValueError('DISDI GeoPackage integrity failed')
        proof = {'outputBytes': output.stat().st_size, 'outputSha256': sha(output)}
    elif job['mode'] == 'verify':
        actual = fingerprint(Path(job['output']),job['layer'])
        comparison = 'exact-wkb'
        accepted = actual
        if actual != job['expected']:
            accepted = fingerprint(Path(job['output']),job['layer'],normalize_geometry=True)
            if accepted != job.get('normalizedExpected'):
                raise ValueError('DISDI FID/order/typed-null/schema/CRS/canonical geometry stream differs: '+job['layer'])
            comparison = 'canonical-geometry'
        proof = {'layer':job['layer'],'comparison':comparison,'fingerprint':accepted,'actualFingerprint':actual,
                 'referenceFingerprintSha256':canonical_sha(job['expected'])}
    else: raise ValueError('Unknown DISDI worker task')
    write(job['result'], {'status':'pass','mode':job['mode'],'pid':os.getpid(),'elapsedSeconds':time.monotonic()-started,'result':proof})


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output-directory',type=Path)
    parser.add_argument('--work-directory',type=Path)
    parser.add_argument('--threads',type=int,default=2)
    parser.add_argument('--maximum-seconds',type=int,default=300)
    parser.add_argument('--worker',type=Path)
    args = parser.parse_args()
    if args.worker: worker(args.worker); return
    if not args.output_directory or not args.work_directory: parser.error('Provide fresh output and work directories')
    output = args.output_directory.resolve(); work = args.work_directory.resolve()
    allowed = (ROOT/'test-data/prepared/adapters').resolve(); generated = (ROOT/'test-output').resolve()
    if output.exists() or work.exists() or output==allowed or work==generated or not output.is_relative_to(allowed) or not work.is_relative_to(generated):
        raise ValueError('Use fresh versioned adapter output and generated work paths')
    if not 1<=args.threads<=4 or not 30<=args.maximum_seconds<=1800: raise ValueError('Invalid bounded DISDI worker/deadline settings')
    started = time.monotonic(); config = read(CONFIG); prepared_path = ROOT/config['sourceManifest']; prepared = read(prepared_path)
    archive = (ROOT/prepared['rawPath']).resolve(); dataset = (ROOT/config['sourceDataset']).resolve()
    if prepared.get('status')!='complete' or prepared.get('id')!='disdi' or prepared.get('rawSha256')!=config['rawArchiveSha256'] or prepared.get('upstreamCommit')!=config['upstreamCommit'] or archive.stat().st_size>config['maximumArchiveBytes'] or sha(archive)!=config['rawArchiveSha256']:
        raise ValueError('DISDI raw ZIP/preparation/upstream identity differs')
    members = prepared.get('members',[])
    if len(members)!=config['expectedMembers'] or sum(r['bytes'] for r in members)>config['maximumExtractedBytes']:
        raise ValueError('DISDI raw member coverage/size differs')
    expected = {(ROOT/r['path']).resolve() for r in members}
    if expected != {p.resolve() for p in dataset.rglob('*') if p.is_file()} or len(expected)!=len(members):
        raise ValueError('DISDI FileGDB inventory differs')
    with ThreadPoolExecutor(max_workers=4) as pool: verified = list(pool.map(check_member,[(archive,dataset,row) for row in members]))
    declared = {r['logicalLayer']:(r['sourceLayer'],r['featureCount'],(ROOT/r['path']).resolve()) for r in prepared['validations']}
    if declared != {r['layer']:(r['sourceLayer'],r['features'],dataset) for r in config['layers']}:
        raise ValueError('DISDI source layer/count selection differs')
    gis_settings, runtime = gis_runtime()
    files = [Path(__file__).resolve(),CONFIG,FINGERPRINT_HELPER,ROOT/'scripts/lib/owned_process.py',ROOT/'scripts/lib/generated_files.py',prepared_path,archive,*runtime,*[Path(r['path']) for r in verified]]
    with ThreadPoolExecutor(max_workers=4) as pool: pins = dict(zip(map(str,files),pool.map(sha,files)))
    stats = {Path(p):(Path(p).stat().st_size,Path(p).stat().st_mtime_ns) for p in pins}
    output.mkdir(parents=True); work.mkdir(parents=True)
    snapshot = work/'source-snapshot'; snapshot.mkdir()
    for p in [Path(__file__).resolve(),CONFIG,FINGERPRINT_HELPER,prepared_path]: shutil.copyfile(p,snapshot/p.name)
    signature = {'kind':config['kind'],'sourceSha256':config['rawArchiveSha256'],'configurationSha256':sha(CONFIG),'pins':pins,
                 'output':str(output),'work':str(work),'threads':args.threads,'maximumSeconds':args.maximum_seconds,'arcStepDegrees':config['arcStepDegrees'],
                 'gisData':gis_settings,'pythonVersion':sys.version}
    write(work/'request.json',signature); write(work/'verified-members.json',verified)
    stop = threading.Event()
    def guard():
        if stop.is_set() or time.monotonic()-started>args.maximum_seconds: raise RuntimeError('DISDI preparation cancelled or deadline exceeded')
        if apparent_bytes(work)+apparent_bytes(output)>config['maximumScratchBytes']: raise RuntimeError('DISDI scratch/output budget exceeded')
        if any((p.stat().st_size,p.stat().st_mtime_ns)!=value for p,value in stats.items()): raise RuntimeError('DISDI source/runtime/helper changed')
    def execute(job):
        task = work/job['id']; task.mkdir(); job['result']=str(task/'result.json'); specification=task/'job.json'; write(specification,job)
        run([sys.executable,Path(__file__).resolve(),'--worker',specification],task,'worker',os.environ.copy(),guard,ROOT)
        return read(job['result'])
    def parallel(jobs):
        results=[]
        with ThreadPoolExecutor(max_workers=args.threads) as pool:
            pending=[pool.submit(execute,job) for job in jobs]
            try:
                for future in as_completed(pending): results.append(future.result())
            except BaseException:
                stop.set()
                for future in pending: future.cancel()
                raise
        return results
    parts=[]
    for row in config['layers']:
        parts.append({'id':'convert-'+row['layer'],'mode':'convert','source':str(dataset),'sourceLayer':row['sourceLayer'],'layer':row['layer'],'output':str(work/(row['layer']+'.gpkg'))})
    converted = parallel(parts); temporary = output/'selected.partial.gpkg'
    assembled = execute({'id':'assemble','mode':'assemble','layers':parts,'output':str(temporary)})
    checked = parallel([{'id':'verify-'+row['layer'],'mode':'verify','layer':row['layer'],'output':str(temporary),
                         'expected':row['fingerprint'],'normalizedExpected':{**row['fingerprint'],
                         'orderedFeatureSha256':row.get('normalizedOrderedFeatureSha256')}} for row in config['layers']])
    guard()
    with ThreadPoolExecutor(max_workers=4) as pool:
        if any(pins[str(p)]!=h for p,h in zip(files,pool.map(sha,files))): raise ValueError('DISDI source/helper/runtime changed')
    final = output/'selected.gpkg'; temporary.rename(final)
    state = {'status':'complete','kind':config['kind'],'path':str(final),'bytes':final.stat().st_size,'sha256':sha(final),
             'sourceSha256':config['rawArchiveSha256'],'sourceManifestSha256':sha(prepared_path),'configurationSha256':sha(CONFIG),
             'gdalVersion':config['gdalVersion'],'arcStepDegrees':config['arcStepDegrees'],'rawMembers':len(verified),
             'signature':signature,'signatureSha256':canonical_sha(signature),'layers':[{'layer':r['result']['layer'],
                 'features':r['result']['fingerprint']['features'],'comparison':r['result']['comparison'],
                 'fingerprintSha256':canonical_sha(r['result']['fingerprint']),
                 'actualFingerprintSha256':canonical_sha(r['result']['actualFingerprint']),
                 'referenceFingerprintSha256':r['result']['referenceFingerprintSha256']} for r in sorted(checked,key=lambda r:r['result']['layer'])],
             'scope':'Complete verified raw FileGDB, explicit GDAL linearization, ordered FID/field/null/schema/CRS and exact or canonical geometry fingerprints against pinned reference data; emitted geometry is unchanged.'}
    write(output/'selected.source.json',state)
    write(work/'verification.json',{'status':'complete-raw-disdi-linear-source-preparation','parityAccepted':False,'sourcePins':pins,'converted':converted,'assembled':assembled,'verified':checked,'adapter':state,'elapsedSeconds':time.monotonic()-started,'completedUtc':now()})
    print('READY raw DISDI',str(final),state['sha256'],flush=True)


if __name__=='__main__': main()
