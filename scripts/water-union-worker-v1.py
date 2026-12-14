"""Whole-water GEOS operations with bounded, owned file exchange.

The original SQL reduces each source on its 1e-6 degree grid, then unions the
complete component. Components are never independently partitioned. This worker
has its own measured 4 GiB job; generic 2 GiB geometry workers are unchanged.
"""
import argparse
import ctypes as c
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import re
import stat
import struct
import sys
import time
import traceback
from lib.windows_job import MemoryJob

ROOT = Path(__file__).resolve().parents[1]
MEMORY_BYTES = 4 * 1024**3
COMPONENT_BYTES = 256 * 1024**2
GEOMETRY_BYTES = 64 * 1024**2
MEMBER_VERTICES = 2_000_000
MAGIC = 0x52425731


def sha(path):
    with Path(path).open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def write_json(path, value):
    temporary = path.with_suffix('.partial.json')
    temporary.write_text(json.dumps(value, indent=2) + '\n', encoding='utf-8')
    os.replace(temporary, path)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--directory', type=Path, required=True)
    parser.add_argument('--maximum-vertices', type=int, required=True)
    parser.add_argument('--profile-sha256', required=True)
    args = parser.parse_args()
    root = args.directory.resolve()
    generated = (ROOT / 'test-output').resolve()
    if not root.is_relative_to(generated) or root == generated or not root.is_dir():
        raise ValueError('Use an existing private generated session directory')
    if not 1 <= args.maximum_vertices <= 10_000_000 or not re.fullmatch('[0-9a-f]{64}', args.profile_sha256):
        raise ValueError('Unqualified component limit or profile identity')
    receipt = root / 'worker.json'
    if receipt.exists():
        raise ValueError('Fresh worker receipt required')
    job = MemoryJob(MEMORY_BYTES)
    spec = importlib.util.spec_from_file_location('water_geos', ROOT / 'scripts/landcover-union-worker.py')
    native = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(native)
    geos = native.Geos()
    precision = geos.bind('GEOSGeom_setPrecision_r', [c.c_void_p, c.c_void_p, c.c_double, c.c_int], c.c_void_p)
    # The Java caller keys these pins by its absolute context paths. Preserve
    # that namespace when scripts is a junction; ROOT remains physical for
    # library/input/output containment checks.
    invoked_root = Path(__file__).absolute().parents[1]
    helper_pins = {str(p): sha(p) for p in [invoked_root / 'scripts/water-union-worker-v1.py',
                  invoked_root / 'scripts/landcover-union-worker.py', invoked_root / 'scripts/lib/windows_job.py']}
    state = {'status': 'running', 'formatVersion': 1, 'pid': os.getpid(), 'calls': 0,
             'profileArtifactSha256': args.profile_sha256, 'maximumComponentVertices': args.maximum_vertices,
             'maximumMemberVertices': MEMBER_VERTICES, 'maximumGeometryBytes': GEOMETRY_BYTES,
             'maximumComponentBytes': COMPONENT_BYTES, 'processMemoryLimitBytes': MEMORY_BYTES,
             'gridSizeDegrees': 0.000001, 'geosVersion': geos.version,
             'librarySha256': geos.library_sha256, 'coreLibrarySha256': geos.core_library_sha256,
             'environmentLockSha256': geos.environment_lock_sha256, 'helperPins': helper_pins,
             'transport': 'owned-file-v1', 'kernel': job.snapshot()}
    write_json(receipt, state)
    print(json.dumps(state), flush=True)
    clean_close = False
    try:
        while True:
            line = sys.stdin.buffer.readline(65537)
            if not line or len(line) > 65536:
                raise ValueError('Truncated/oversized water control message')
            request = json.loads(line)
            if request.get('operation') == 'close':
                clean_close = True
                break
            if request.get('operation') != 'union' or not re.fullmatch(r'component-[0-9]{9}\.bin', request.get('input', '')):
                raise ValueError('Invalid owned water request')
            for path, digest in helper_pins.items():
                if sha(path) != digest:
                    raise ValueError('Water helper changed during session')
            source = root / request['input']
            identity = source.lstat()
            if (identity.st_file_attributes & stat.FILE_ATTRIBUTE_REPARSE_POINT or source.resolve() != source
                    or not 8 <= identity.st_size <= COMPONENT_BYTES or request.get('inputBytes') != identity.st_size):
                raise ValueError('Water input identity/byte budget differs')
            output = source.with_suffix('.wkb')
            partial = source.with_suffix('.partial.wkb')
            if output.exists() or partial.exists():
                raise ValueError('Fresh output required')
            ctx = geos.init()
            if not ctx:
                raise RuntimeError('GEOS context initialization failed')
            inputs = []
            group = result = buffer = None
            started = time.monotonic()
            digest = hashlib.sha256()
            raw_vertices = reduced_vertices = input_bytes = 0
            def budget_exceeded(stage, vertices):
                state['calls'] += 1
                state['kernel'] = job.snapshot()
                call = {'status': 'vertex-budget-exceeded', 'input': source.name, 'inputBytes': input_bytes,
                        'inputSha256': digest.hexdigest(), 'inputVertices': raw_vertices,
                        'inputGeometries': count, 'budgetStage': stage, 'observedVertices': vertices}
                with (root / 'calls.jsonl').open('a', encoding='utf-8') as log:
                    log.write(json.dumps(call) + '\n')
                write_json(receipt, state)
                print(json.dumps(call), flush=True)

            try:
                with source.open('rb') as stream:
                    def exact(length):
                        nonlocal input_bytes
                        raw = stream.read(length)
                        if len(raw) != length:
                            raise ValueError('Truncated whole-water input')
                        digest.update(raw)
                        input_bytes += length
                        if input_bytes > COMPONENT_BYTES:
                            raise ValueError('Whole-water byte budget exceeded')
                        return raw
                    magic, count = struct.unpack('>II', exact(8))
                    if magic != MAGIC or not 1 <= count <= 2_500_000:
                        raise ValueError('Invalid whole-water header')
                    for _ in range(count):
                        length = struct.unpack('>I', exact(4))[0]
                        if not 0 < length <= GEOMETRY_BYTES:
                            raise ValueError('Water member byte budget exceeded')
                        blob = exact(length)
                        raw = geos.read(ctx, blob, length)
                        if not raw:
                            raise ValueError('Invalid source WKB')
                        try:
                            points = geos.coordinates(ctx, raw)
                            if not 0 < points <= MEMBER_VERTICES or geos.kind(ctx, raw) not in (3, 6):
                                raise ValueError('Water member vertex/type budget exceeded')
                            raw_vertices += points
                            if raw_vertices > args.maximum_vertices:
                                raise ValueError('Water component vertex budget exceeded')
                            if reduced_vertices <= args.maximum_vertices:
                                reduced = precision(ctx, raw, 0.000001, 0)
                                if not reduced:
                                    raise RuntimeError('Original water precision reduction failed')
                                inputs.append(reduced)
                                reduced_points = geos.coordinates(ctx, reduced)
                                if reduced_points < 0:
                                    raise ValueError('Cannot count reduced water vertices')
                                reduced_vertices += reduced_points
                        finally:
                            geos.destroy(ctx, raw)
                    if stream.read(1):
                        raise ValueError('Trailing whole-water input bytes')
                after = source.stat()
                if ((after.st_ino, after.st_size, after.st_mtime_ns) !=
                        (identity.st_ino, identity.st_size, identity.st_mtime_ns)
                        or digest.hexdigest() != request.get('inputSha256')
                        or raw_vertices != request.get('inputVertices') or count != request.get('inputGeometries')):
                    raise ValueError('Whole-water input changed or accounting differs')
                if reduced_vertices > args.maximum_vertices:
                    budget_exceeded('precision', reduced_vertices)
                    continue
                group = geos.collection(ctx, 7, (c.c_void_p * len(inputs))(*inputs), len(inputs))
                if not group:
                    raise RuntimeError('GEOS collection construction failed')
                inputs.clear()
                reduced_seconds = time.monotonic() - started
                begin_union = time.monotonic()
                result = geos.union(ctx, group, 0.000001)
                if not result:
                    raise RuntimeError('Original whole-water union failed')
                union_seconds = time.monotonic() - begin_union
                points = geos.coordinates(ctx, result)
                if points < 0 or geos.valid(ctx, result) != 1:
                    raise ValueError('Whole-water result is invalid')
                if geos.empty(ctx, result) != 1 and geos.kind(ctx, result) not in (3, 6):
                    raise ValueError('Whole-water result changed dimension')
                if points > args.maximum_vertices:
                    budget_exceeded('output', points)
                    continue
                length = c.c_size_t()
                buffer = geos.write(ctx, result, c.byref(length))
                if not buffer or not 0 < length.value <= COMPONENT_BYTES:
                    raise ValueError('Whole-water output byte budget exceeded')
                out_hash = hashlib.sha256()
                with partial.open('xb') as target:
                    for offset in range(0, length.value, 8 * 1024**2):
                        block = c.string_at(buffer + offset, min(8 * 1024**2, length.value - offset))
                        target.write(block)
                        out_hash.update(block)
                os.replace(partial, output)
                state['calls'] += 1
                state['kernel'] = job.snapshot()
                call = {'status': 'complete', 'operation': 'union', 'input': source.name, 'output': output.name,
                        'inputBytes': input_bytes, 'inputSha256': digest.hexdigest(), 'inputVertices': raw_vertices,
                        'inputGeometries': count, 'reducedVertices': reduced_vertices, 'outputVertices': points,
                        'outputBytes': length.value, 'outputSha256': out_hash.hexdigest(), 'valid': True,
                        'reduceSeconds': reduced_seconds, 'unionSeconds': union_seconds,
                        'seconds': time.monotonic() - started, 'kernel': job.snapshot()}
                with (root / 'calls.jsonl').open('a', encoding='utf-8') as log:
                    log.write(json.dumps(call) + '\n')
                write_json(receipt, state)
                print(json.dumps(call), flush=True)
            finally:
                if buffer:
                    geos.free(ctx, buffer)
                if result:
                    geos.destroy(ctx, result)
                if group:
                    geos.destroy(ctx, group)
                for geometry in inputs:
                    geos.destroy(ctx, geometry)
                geos.finish(ctx)
    except BaseException as error:
        state.update(status='failed', error=repr(error), traceback=traceback.format_exc(), kernel=job.snapshot())
        write_json(receipt, state)
        print(json.dumps({'status': 'failed', 'error': repr(error)}), flush=True)
        raise
    finally:
        if clean_close:
            for path, digest in helper_pins.items():
                if sha(path) != digest:
                    raise ValueError('Water helper changed before close')
            state.update(status='complete', kernel=job.snapshot())
            write_json(receipt, state)


if __name__ == '__main__':
    main()
