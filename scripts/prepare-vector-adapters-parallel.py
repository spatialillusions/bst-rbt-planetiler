"""Qualify parallel auxiliary adapters in fresh test-output paths.

Run inside the aggregate Windows job guard (initially 4 GiB). GDAL datasets
belong to separate processes. Canonical adapters/raw inputs are read-only.
"""
import argparse
from concurrent.futures import ThreadPoolExecutor, wait, FIRST_COMPLETED
from contextlib import closing
import hashlib
import json
import os
from pathlib import Path
import re
import sqlite3
import struct
import subprocess
import sys
import threading
import time
from lib.generated_files import apparent_bytes

ROOT = Path(__file__).resolve().parents[1]
SOURCES = ('natural_earth_10m', 'disdi', 'ne_physical_centerlines')


def read(path):
    return json.loads(Path(path).read_text(encoding='utf-8-sig'))


def sha(path):
    with Path(path).open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def write(path, value):
    Path(path).write_text(json.dumps(value, indent=2)+'\n', encoding='utf-8')


def fingerprint(path, name, *, normalize_geometry=False):
    """Streaming identity of FID/order, typed fields/nulls, CRS and exact WKB."""
    from osgeo import ogr
    ogr.UseExceptions()
    dataset = ogr.Open(str(path), 0)
    if dataset is None: raise ValueError('Cannot read adapter '+str(path))
    layer = dataset.GetLayerByName(name)
    if layer is None: raise ValueError('Missing adapter layer '+name)
    definition = layer.GetLayerDefn()
    fields = []
    for i in range(definition.GetFieldCount()):
        field = definition.GetFieldDefn(i)
        fields.append([field.GetName(), field.GetType(), field.GetSubType(), field.GetWidth(),
                       field.GetPrecision(), field.IsNullable(), field.GetDefault()])
    spatial = layer.GetSpatialRef()
    schema = dict(fields=fields, geometryType=layer.GetGeomType(), crs=spatial.ExportToWkt() if spatial else None)
    digest = hashlib.sha256(); count = 0
    for feature in layer:
        values = []
        for i in range(len(fields)):
            value = feature.GetField(i)
            if isinstance(value, (bytes, bytearray)): value = {'binaryHex': value.hex()}
            values.append([bool(feature.IsFieldSet(i)), bool(feature.IsFieldNull(i)), value])
        attributes = json.dumps([feature.GetFID(), values], ensure_ascii=True, separators=(',', ':'), allow_nan=False).encode()
        geometry = feature.GetGeometryRef()
        if geometry is not None and normalize_geometry:
            geometry = geometry.Normalize()
            if geometry is None: raise ValueError('Cannot canonicalize adapter geometry')
        raw = geometry.ExportToIsoWkb(ogr.wkbNDR) if geometry is not None else b''
        digest.update(struct.pack('>QQ', len(attributes), len(raw))); digest.update(attributes); digest.update(raw)
        count += 1
    layer = None; dataset = None
    return dict(schema=schema, features=count, orderedFeatureSha256=digest.hexdigest())


def worker(specification):
    from osgeo import gdal, ogr
    gdal.UseExceptions(); ogr.UseExceptions(); gdal.SetCacheMax(64*1024**2)
    gdal.SetConfigOption('GDAL_NUM_THREADS', '1')
    job = read(specification); mode = job['mode']; started = time.monotonic()
    if mode == 'convert':
        output = Path(job['output'])
        if output.exists(): raise ValueError('Preserve existing conversion output')
        options = ['-preserve_fid', '-t_srs', 'EPSG:4326', '-nlt', 'GEOMETRY', '-nln', job['layer'], '-lco', 'SPATIAL_INDEX=YES']
        result = gdal.VectorTranslate(str(output), job['source'], format='GPKG', layers=[job['sourceLayer']], options=options)
        if result is None: raise ValueError('GDAL conversion failed')
        result = None
        actual = fingerprint(output, job['layer']); expected = fingerprint(job['reference'], job['layer'])
        if actual != expected or actual['features'] != job['expectedFeatures']:
            raise ValueError('Converted FID/typed fields/CRS/WKB/order differs: '+job['layer'])
        result = actual
    elif mode == 'merge':
        output = Path(job['output'])
        if output.exists(): raise ValueError('Preserve existing merged adapter')
        for item in job['layers']:
            options = ['-preserve_fid', '-nlt', 'GEOMETRY', '-nln', item['layer'], '-lco', 'SPATIAL_INDEX=YES']
            if output.exists(): options += ['-update']
            dataset = gdal.VectorTranslate(str(output), item['output'], format='GPKG', layers=[item['layer']], options=options)
            if dataset is None: raise ValueError('GDAL adapter assembly failed')
            dataset = None
        with closing(sqlite3.connect(output.as_uri()+'?mode=ro', uri=True)) as connection:
            if connection.execute('PRAGMA quick_check').fetchone()[0] != 'ok': raise ValueError('Adapter integrity failed')
        result = {'bytes': output.stat().st_size, 'sha256': sha(output)}
    elif mode == 'verify':
        result = fingerprint(job['output'], job['layer'])
        if result != job['expected']: raise ValueError('Assembled adapter changed feature data: '+job['layer'])
    else:
        raise ValueError('Unknown adapter worker task')
    write(job['result'], dict(status='pass', pid=os.getpid(), elapsedSeconds=time.monotonic()-started,
                              gdalVersion=gdal.VersionInfo('RELEASE_NAME'), result=result))


def run_tasks(jobs, work, threads, guard, task_seconds=300):
    stop = threading.Event(); records = []
    def execute(job):
        specification = work/(job['id']+'.job.json'); write(specification, job)
        started = time.monotonic(); command = [sys.executable, str(Path(__file__).resolve()), '--worker', str(specification)]
        environment = os.environ.copy()
        with (work/(job['id']+'.log')).open('wb') as log:
            process = subprocess.Popen(command, stdout=log, stderr=subprocess.STDOUT,
                                       env=environment,
                                       creationflags=subprocess.CREATE_NO_WINDOW if os.name == 'nt' else 0)
            try:
                while process.poll() is None:
                    if stop.is_set(): raise RuntimeError('Another adapter task failed')
                    if time.monotonic()-started > task_seconds: raise TimeoutError('Adapter task deadline exceeded')
                    time.sleep(.1)
                if process.returncode: raise RuntimeError('Adapter task failed; inspect '+str(work/(job['id']+'.log')))
            finally:
                if process.poll() is None:
                    process.terminate()
                    try: process.wait(5)
                    except subprocess.TimeoutExpired: process.kill(); process.wait(5)
        return dict(read(job['result']), processStartedMonotonicSeconds=started,
                    processCompletedMonotonicSeconds=time.monotonic())
    with ThreadPoolExecutor(max_workers=threads) as pool:
        pending = {pool.submit(execute, job): job for job in jobs}
        try:
            while pending:
                guard(); done, _ = wait(pending, timeout=1, return_when=FIRST_COMPLETED)
                for future in done:
                    job = pending.pop(future); result = future.result(); records.append(dict(id=job['id'], **result))
        except BaseException:
            stop.set()
            for future in pending: future.cancel()
            raise
    return sorted(records, key=lambda row: row['id'])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--worker', type=Path)
    parser.add_argument('--output-directory', type=Path)
    parser.add_argument('--threads', type=int, default=4)
    parser.add_argument('--only', default=','.join(SOURCES))
    args = parser.parse_args()
    if args.worker: worker(args.worker); return
    if not args.output_directory: parser.error('--output-directory is required')
    work = args.output_directory.resolve(); names = args.only.split(',')
    if work.exists() or work == (ROOT/'test-output').resolve() or not work.is_relative_to((ROOT/'test-output').resolve()):
        raise ValueError('Use fresh test-output directory')
    if not 1 <= args.threads <= 8 or len(names) != len(set(names)) or not set(names) <= set(SOURCES):
        raise ValueError('Invalid adapter worker/source settings')
    work.mkdir(parents=True); started = time.monotonic(); jobs = []; packages = {}; files = {Path(__file__).resolve(), ROOT/'scripts/lib/generated_files.py', ROOT/'config/geo-environment-win-64.lock', Path(sys.executable)}
    referenced = set()
    for sql in (ROOT/'vendor/rbt-schema/carto_sql').glob('*.sql'):
        files.add(sql); referenced.update(re.findall(r'aux_data\.(ne_\w+)', sql.read_text(encoding='utf-8')))
    for name in names:
        manifest = ROOT/'test-data/prepared/auxiliary'/name/'prepared.json'; source = read(manifest)
        baseline = ROOT/'test-data/prepared/adapters'/name/'selected.gpkg'; baseline_manifest = baseline.with_name('selected.source.json')
        old = read(baseline_manifest)
        if source.get('status') != 'complete' or old.get('status') != 'complete' or sha(baseline) != old['sha256']:
            raise ValueError('Incomplete/changed source or canonical adapter')
        files.update([manifest, baseline, baseline_manifest]); selected = source['validations']
        if name == 'natural_earth_10m':
            selected = [row for row in selected if row['logicalLayer'] in referenced]
            if referenced - {row['logicalLayer'] for row in selected} - {'ne_physical_centerlines'}:
                raise ValueError('Missing selected NE layer')
        layers = []; package = work/name; package.mkdir()
        for item in selected:
            data = ROOT/item['path']; files.update(data.rglob('*') if data.is_dir() else [data])
            layer = item['logicalLayer']; identifier = name+'-'+layer
            job = dict(id=identifier, mode='convert', source=str(data), sourceLayer=item['sourceLayer'], layer=layer,
                       reference=str(baseline), expectedFeatures=item['featureCount'], output=str(package/(layer+'.gpkg')), result=str(work/(identifier+'.result.json')))
            jobs.append(job); layers.append(job)
        packages[name] = dict(id='merge-'+name, mode='merge', layers=layers, output=str(package/'selected.gpkg'), result=str(work/('merge-'+name+'.result.json')))
    if not jobs or len(jobs) > 64: raise ValueError('Adapter control supports 1..64 bounded layer tasks')
    pins = {str(path): sha(path) for path in files if path.is_file()}
    stats = {Path(path): (Path(path).stat().st_size, Path(path).stat().st_mtime_ns) for path in pins}
    def guard():
        if apparent_bytes(work) > 2*1024**3: raise RuntimeError('Adapter scratch exceeds 2 GiB')
        if any((p.stat().st_size, p.stat().st_mtime_ns) != value for p, value in stats.items()): raise RuntimeError('Frozen adapter input changed')
    converted = run_tasks(jobs, work, args.threads, guard)
    expected = {row['id']: row['result'] for row in converted}
    merged = run_tasks(list(packages.values()), work, args.threads, guard)
    verification = []
    for job in jobs:
        owner = next(name for name in names if job['id'].startswith(name+'-'))
        verification.append(dict(job, id='verify-'+job['id'], mode='verify', output=packages[owner]['output'], expected=expected[job['id']], result=str(work/('verify-'+job['id']+'.result.json'))))
    verified = run_tasks(verification, work, args.threads, guard); guard()
    if any(sha(path) != digest for path, digest in pins.items()): raise ValueError('Adapter input/helper changed during qualification')
    report = dict(status='complete-feature-exact-parallel-adapter-control', canonicalAdaptersReplaced=False, parityAccepted=False,
                  threads=args.threads, sourcePins=pins, converted=converted, merged=merged, verified=verified,
                  elapsedSeconds=time.monotonic()-started, maximumScratchBytes=2*1024**3,
                  scope='Every selected FID/order/typed field/null/CRS/WKB agrees; GeoPackage container bytes may differ; converter adoption remains separate')
    write(work/'verification.json', report); print(report['status'], len(verified), flush=True)


if __name__ == '__main__': main()
