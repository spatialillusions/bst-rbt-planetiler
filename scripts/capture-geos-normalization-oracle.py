"""Capture actual pinned GEOSNormalize results, independently of the Java port."""
import argparse
import ctypes as c
import gzip
import hashlib
import importlib.util
import json
import math
from pathlib import Path
import random
import sys
import time

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'scripts'))
from lib.native_memory import memory_budget, MEMORY_LIMIT


def sha(path):
    with Path(path).open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    output = args.output.resolve()
    if output.exists() or not output.is_relative_to((ROOT / 'test-output').resolve()) or not str(output).endswith('.json.gz'):
        raise ValueError('Use a fresh .json.gz below test-output')
    peak = memory_budget()
    started = time.monotonic()
    spec = importlib.util.spec_from_file_location('native_kernel', ROOT / 'scripts/landcover-union-worker.py')
    worker = importlib.util.module_from_spec(spec); spec.loader.exec_module(worker)
    geos = worker.Geos()
    normalize = geos.bind('GEOSNormalize_r', [c.c_void_p, c.c_void_p], c.c_int)
    from osgeo import ogr
    rng = random.Random(66871)
    inputs = [('empty', 'POLYGON EMPTY')]
    for index in range(100):
        rings = ['-500 -500,500 -500,500 500,-500 500,-500 -500']
        holes = []
        for hole in range(rng.randrange(1, 8)):
            count = rng.randrange(3, 15)
            center_x, center_y = -300+hole*80, (-1 if hole % 2 else 1)*50
            points = [(round(center_x+10*math.cos(i*2*math.pi/count), 6), round(center_y+10*math.sin(i*2*math.pi/count), 6)) for i in range(count)]
            start = rng.randrange(count); points = points[start:]+points[:start]
            if index % 2:
                points.reverse()
            points.append(points[0]);holes.append(','.join(f'{x} {y}' for x, y in points))
        rng.shuffle(holes);rings += holes
        inputs.append((f'polygon-{index}', 'POLYGON('+','.join('('+ring+')' for ring in rings)+')'))
    context = geos.init();cases = []
    if not context:
        raise RuntimeError('GEOS context failed')
    try:
        for name, wkt in inputs:
            raw = bytes(ogr.CreateGeometryFromWkt(wkt).ExportToWkb())
            if len(raw) > 1024**2 or time.monotonic()-started > 120:
                raise ValueError('Normalization capture byte/time budget exceeded')
            geometry = geos.read(context, raw, len(raw));buffer = None
            if not geometry:
                raise ValueError('Native input parsing failed')
            try:
                if geos.valid(context, geometry) != 1 or normalize(context, geometry) != 0:
                    raise ValueError('Native normalization/input validity failed')
                length = c.c_size_t();buffer = geos.write(context, geometry, c.byref(length))
                if not buffer or length.value > 1024**2:
                    raise ValueError('Native normalization result exceeded budget')
                cases.append({'id': name, 'inputWkbHex': raw.hex(), 'normalizedWkbHex': c.string_at(buffer, length.value).hex()})
            finally:
                if buffer:
                    geos.free(context, buffer)
                geos.destroy(context, geometry)
    finally:
        geos.finish(context)
    report = {'formatVersion': 1, 'scope': 'actual-GEOSNormalize-per-polygon-component', 'geosVersion': geos.version,
              'geosLibrarySha256': geos.library_sha256, 'geosCoreLibrarySha256': geos.core_library_sha256,
              'environmentLockSha256': geos.environment_lock_sha256, 'captureSha256': sha(Path(__file__)),
              'loaderSha256': sha(ROOT / 'scripts/landcover-union-worker.py'), 'memoryHelperSha256': sha(ROOT / 'scripts/lib/native_memory.py'),
              'processMemoryLimitBytes': MEMORY_LIMIT, 'peakProcessMemoryBytes': peak(), 'seed': 66871, 'cases': cases}
    output.parent.mkdir(parents=True, exist_ok=True)
    with output.open('xb') as stream:
        with gzip.GzipFile(fileobj=stream, mode='wb', mtime=0) as compressed:
            compressed.write((json.dumps(report, separators=(',', ':'))+'\n').encode())
    print(json.dumps({'cases': len(cases), 'output': str(output), 'sha256': sha(output)}))


if __name__ == '__main__':
    main()
