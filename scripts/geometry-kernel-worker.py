"""Version-two native server: bounded workers can alternate union and MakeValid.

The original frozen worker's Geos.request implementation performs each operation
unchanged. Only request dispatch differs: uint32 operation (0 close, 1 union,
2 MakeValid), uint32 count, then the original WKB frames and reply frames.
"""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import struct
import sys
import time
from lib.native_memory import MEMORY_LIMIT, memory_budget

ROOT = Path(__file__).resolve().parents[1]
LEGACY = ROOT/'scripts/landcover-union-worker.py'
spec = importlib.util.spec_from_file_location('frozen_landcover_geos', LEGACY)
legacy = importlib.util.module_from_spec(spec)
spec.loader.exec_module(legacy)


def write_json(path, value):
    """Atomic receipt publication tolerating short Windows reader/scanner locks.

    Retry only sharing/access-denied replacement errors, with at most .71s backoff.
    Keep the original frozen GEOS helper and operation implementation unchanged.
    """
    temporary = path.with_suffix('.partial.json')
    temporary.write_text(json.dumps(value, indent=2) + '\n', encoding='utf-8')
    for attempt in range(8):
        try:
            os.replace(temporary, path)
            return
        except PermissionError as error:
            if getattr(error, 'winerror', None) not in (5, 32, 33) or attempt == 7:
                raise
            time.sleep(min(.01 * 2**attempt, .2))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--maximum-vertices', type=int, required=True)
    parser.add_argument('--receipt', type=Path, required=True)
    parser.add_argument('--operation', choices=['mixed'], required=True)
    args = parser.parse_args(); receipt = args.receipt.resolve()
    if receipt.exists() or not receipt.is_relative_to((ROOT/'test-output').resolve()) or not 1 <= args.maximum_vertices <= 100_000_000:
        raise ValueError('Use fresh generated receipt and a finite vertex budget')
    receipt.parent.mkdir(parents=True, exist_ok=True)
    peak = memory_budget()
    state = {'status': 'starting', 'formatVersion': 2, 'pid': os.getpid(), 'calls': 0,
             'operation': 'mixed', 'maximumVertices': args.maximum_vertices,
             'maximumBytesPerRequest': legacy.MAX_BYTES, 'processMemoryLimitBytes': MEMORY_LIMIT,
             'originalHelperSha256': hashlib.sha256(LEGACY.read_bytes()).hexdigest()}
    try:
        geos = legacy.Geos()
        state.update(status='running', geosVersion=geos.version, geosLibrarySha256=geos.library_sha256,
                     geosCoreLibrarySha256=geos.core_library_sha256, environmentLockSha256=geos.environment_lock_sha256)
        write_json(receipt, state); source, output = sys.stdin.buffer, sys.stdout.buffer
        legacy.frame(output, json.dumps(state).encode()); output.flush()
        while True:
            code = struct.unpack('>I', legacy.exact(source, 4))[0]
            if code == 0:
                break
            if code not in (1, 2):
                raise ValueError('Unknown native operation')
            count = struct.unpack('>I', legacy.exact(source, 4))[0]
            if count == 0:
                raise ValueError('Native operation requires input')
            raw, result = geos.request(source, count, args.maximum_vertices, 'union' if code == 1 else 'make-valid')
            state['calls'] += 1; result['call'] = state['calls']
            state.update(lastCall=result, peakCommittedMemoryBytes=peak())
            write_json(receipt, state)
            legacy.frame(output, raw); legacy.frame(output, json.dumps(result).encode()); output.flush()
        state.update(status='complete', peakCommittedMemoryBytes=peak()); write_json(receipt, state)
    except BaseException as error:
        state.update(status='failed', error=str(error), peakCommittedMemoryBytes=peak()); write_json(receipt, state)
        raise


if __name__ == '__main__':
    main()
