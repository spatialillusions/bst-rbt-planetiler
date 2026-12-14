"""Persistent, bounded GEOSUnaryUnionPrec worker for whole land-cover groups.

Binary protocol: greeting JSON frame; requests contain a big-endian uint32
geometry count followed by WKB frames. Zero count closes the worker. Replies
contain one WKB frame and one JSON receipt frame. A validated result above
the output size budget has an empty WKB frame and a sizeLimit receipt.
The worker passes the supplied inputs directly to GEOS.
"""
import argparse
import ctypes as c
import hashlib
import importlib.util
import importlib.metadata
import json
import os
from pathlib import Path
import struct
import sys
import time
from lib.native_memory import MEMORY_LIMIT, memory_budget

ROOT = Path(__file__).resolve().parents[1]
MAX_BYTES = 64 * 1024**2


def write_json(path, value):
    temporary = path.with_suffix('.partial.json')
    temporary.write_text(json.dumps(value, indent=2) + '\n', encoding='utf-8')
    os.replace(temporary, path)


def exact(stream, length):
    result = stream.read(length)
    if len(result) != length:
        raise ValueError('Truncated native union request')
    return result


def frame(stream, data):
    stream.write(struct.pack('>I', len(data)))
    stream.write(data)


class Geos:
    def __init__(self):
        # Load the same pinned GIS installation without loading GDAL's geometry
        # adapters or changing the operation into floating union + precision reduction.
        configured = os.environ.get('RBT_GEOS_LIBRARY')
        if configured:
            library = Path(configured).resolve(strict=True)
        else:
            package = importlib.util.find_spec('osgeo')
            if package is None or package.origin is None:
                raise ValueError('Install the qualified GDAL wheel or set RBT_GEOS_LIBRARY')
            library = Path(package.origin).resolve().parent / 'geos_c.dll'
        if not library.is_file() or not (library.parent / 'geos.dll').is_file():
            raise ValueError('Selected GEOS installation must contain geos_c.dll and geos.dll')
        self.directory = os.add_dll_directory(str(library.parent)) if os.name == 'nt' else None
        if os.name != 'nt':
            raise ValueError('This native worker currently requires the pinned Windows GIS environment')
        self.library_sha256 = hashlib.sha256(library.read_bytes()).hexdigest()
        self.core_library_sha256 = hashlib.sha256((library.parent / 'geos.dll').read_bytes()).hexdigest()
        if configured:
            lock = Path(os.environ.get('RBT_GEOS_ENVIRONMENT_LOCK', str(ROOT / 'config/geo-environment-win-64.lock')))
            self.environment_lock_sha256 = hashlib.sha256(lock.read_bytes()).hexdigest()
        else:
            distribution = importlib.metadata.distribution('GDAL')
            manifest = {'kind': 'installed-python-gdal-geos/v1', 'python': sys.executable,
                        'pythonVersion': sys.version, 'gdalVersion': distribution.version,
                        'pythonExecutableSha256': hashlib.sha256(Path(sys.executable).read_bytes()).hexdigest(),
                        'gdalMetadataSha256': hashlib.sha256(distribution.read_text('METADATA').encode('utf-8')).hexdigest(),
                        'librarySha256': self.library_sha256, 'coreLibrarySha256': self.core_library_sha256}
            self.environment_lock_sha256 = hashlib.sha256(json.dumps(manifest, sort_keys=True).encode('utf-8')).hexdigest()
        self.lib = c.CDLL(str(library))
        p = c.c_void_p
        self.init = self.bind('GEOS_init_r', [], p)
        self.finish = self.bind('GEOS_finish_r', [p], None)
        self.read = self.bind('GEOSGeomFromWKB_buf_r', [p, c.c_char_p, c.c_size_t], p)
        self.collection = self.bind('GEOSGeom_createCollection_r', [p, c.c_int, c.POINTER(p), c.c_uint], p)
        self.union = self.bind('GEOSUnaryUnionPrec_r', [p, p, c.c_double], p)
        self.make_valid = self.bind('GEOSMakeValid_r', [p, p], p)
        self.write = self.bind('GEOSGeomToWKB_buf_r', [p, p, c.POINTER(c.c_size_t)], p)
        self.free = self.bind('GEOSFree_r', [p, p], None)
        self.destroy = self.bind('GEOSGeom_destroy_r', [p, p], None)
        self.coordinates = self.bind('GEOSGetNumCoordinates_r', [p, p], c.c_int)
        self.kind = self.bind('GEOSGeomTypeId_r', [p, p], c.c_int)
        self.valid = self.bind('GEOSisValid_r', [p, p], c.c_byte)
        self.empty = self.bind('GEOSisEmpty_r', [p, p], c.c_byte)
        self.version = self.bind('GEOSversion', [], c.c_char_p)().decode('ascii')
        expected_version = os.environ.get('RBT_GEOS_VERSION', '3.14.1' if configured else '3.15.0')
        if not self.version.startswith(expected_version + '-'):
            raise ValueError('Expected the selected GEOS ' + expected_version + ' kernel, received ' + self.version)

    def bind(self, name, arguments, result):
        method = getattr(self.lib, name)
        method.argtypes = arguments
        method.restype = result
        return method

    def request(self, stream, count, maximum_vertices, operation='union'):
        ctx = self.init()
        if not ctx:
            raise RuntimeError('GEOS context initialization failed')
        inputs = []
        group = result = buffer = None
        started = time.monotonic()
        input_bytes = vertices = 0
        digest = hashlib.sha256()
        try:
            if operation not in ('union', 'make-valid') or operation == 'make-valid' and count != 1:
                raise ValueError('MakeValid requires exactly one geometry')
            if count > maximum_vertices:
                raise ValueError('Native union geometry count exceeds its record budget')
            for _ in range(count):
                header = exact(stream, 4)
                length = struct.unpack('>I', header)[0]
                input_bytes += length
                if not 0 < length <= MAX_BYTES or input_bytes > MAX_BYTES:
                    raise ValueError('Native union input exceeds the byte budget')
                raw = exact(stream, length)
                digest.update(header)
                digest.update(raw)
                geometry = self.read(ctx, raw, length)
                if not geometry:
                    raise ValueError('GEOS cannot read input WKB')
                inputs.append(geometry)
                points = self.coordinates(ctx, geometry)
                if points < 0 or operation == 'union' and (self.kind(ctx, geometry) not in (3, 6) or self.valid(ctx, geometry) != 1):
                    raise ValueError('Native union requires individually valid polygonal input')
                vertices += points
                if vertices > maximum_vertices:
                    raise ValueError('Native union input exceeds the vertex budget')
            group = self.collection(ctx, 7, (c.c_void_p * count)(*inputs), count) if operation == 'union' else inputs[0]
            if not group:
                raise RuntimeError('GEOS collection construction failed')
            inputs.clear()  # GEOS collection owns all source geometries now.
            result = self.union(ctx, group, .001) if operation == 'union' else self.make_valid(ctx, group)
            if not result:
                raise RuntimeError('GEOS fixed-precision union failed')
            output_vertices = self.coordinates(ctx, result)
            if output_vertices < 0 or self.valid(ctx, result) != 1:
                raise ValueError('Native union violates output validity')
            if operation == 'union' and self.empty(ctx, result) != 1 and self.kind(ctx, result) not in (3, 6):
                raise ValueError('Native union changed output dimension')
            def response(raw, **extra):
                return raw, dict(operation=operation, inputGeometries=count, inputVertices=vertices,
                                 outputVertices=output_vertices, inputBytes=input_bytes, outputBytes=len(raw),
                                 inputSha256=digest.hexdigest(), outputSha256=hashlib.sha256(raw).hexdigest(),
                                 seconds=time.monotonic() - started, **extra)
            if output_vertices > maximum_vertices:
                return response(b'', sizeLimit='output-vertices', observedOutputSize=output_vertices)
            length = c.c_size_t()
            buffer = self.write(ctx, result, c.byref(length))
            if not buffer or not length.value:
                raise ValueError('Native union output cannot be serialized')
            if length.value > MAX_BYTES:
                return response(b'', sizeLimit='output-bytes', observedOutputSize=length.value)
            return response(c.string_at(buffer, length.value))
        finally:
            if buffer:
                self.free(ctx, buffer)
            if result:
                self.destroy(ctx, result)
            if group:
                self.destroy(ctx, group)
            for geometry in inputs:
                self.destroy(ctx, geometry)
            self.finish(ctx)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--maximum-vertices', type=int, required=True)
    parser.add_argument('--receipt', type=Path, required=True)
    parser.add_argument('--operation', choices=['union', 'make-valid'], default='union')
    args = parser.parse_args()
    receipt = args.receipt.resolve()
    if not receipt.is_relative_to((ROOT / 'test-output').resolve()) or receipt.exists():
        raise ValueError('Native receipt must be a fresh generated path')
    if not 1 <= args.maximum_vertices <= 100_000_000:
        raise ValueError('Invalid native vertex budget')
    receipt.parent.mkdir(parents=True, exist_ok=True)
    state = {'status': 'starting', 'formatVersion': 1, 'pid': os.getpid(), 'calls': 0,
             'operation': args.operation, 'gridSizeMetres': .001 if args.operation == 'union' else None, 'maximumVertices': args.maximum_vertices,
             'maximumBytesPerRequest': MAX_BYTES, 'processMemoryLimitBytes': MEMORY_LIMIT}
    peak_memory = memory_budget()
    try:
        geos = Geos()
        state.update(status='running', geosVersion=geos.version, geosLibrarySha256=geos.library_sha256,
                     geosCoreLibrarySha256=geos.core_library_sha256, environmentLockSha256=geos.environment_lock_sha256)
        write_json(receipt, state)
        source, output = sys.stdin.buffer, sys.stdout.buffer
        frame(output, json.dumps(state).encode('utf-8'))
        output.flush()
        while True:
            count = struct.unpack('>I', exact(source, 4))[0]
            if count == 0:
                break
            raw, result = geos.request(source, count, args.maximum_vertices, args.operation)
            state['calls'] += 1
            result['call'] = state['calls']
            state.update(lastCall=result, peakCommittedMemoryBytes=peak_memory())
            write_json(receipt, state)
            frame(output, raw)
            frame(output, json.dumps(result).encode('utf-8'))
            output.flush()
        state.update(status='complete', peakCommittedMemoryBytes=peak_memory())
        write_json(receipt, state)
    except BaseException as error:
        state.update(status='failed', error=str(error), peakCommittedMemoryBytes=peak_memory())
        write_json(receipt, state)
        raise


if __name__ == '__main__':
    main()
