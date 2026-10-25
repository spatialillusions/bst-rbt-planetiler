"""Opt-in mixed server, adding original Wagyu to the existing shared worker pool.

Protocol v2 retains the original union/MakeValid operations; code 3 cleans one
complete integer-grid polygon group. Each process retains the 2-GiB job limit.
"""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import struct
import sys
from lib.native_memory import MEMORY_LIMIT, memory_budget
from lib.wagyu_kernel import Wagyu

ROOT = Path(__file__).resolve().parents[1]
BASE = ROOT/'scripts/geometry-kernel-worker.py'
spec = importlib.util.spec_from_file_location('original_mixed_worker', BASE)
base = importlib.util.module_from_spec(spec); spec.loader.exec_module(base)
legacy = base.legacy


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--maximum-vertices', type=int, required=True)
    parser.add_argument('--receipt', type=Path, required=True)
    parser.add_argument('--operation', choices=['mixed'], required=True)
    args = parser.parse_args(); receipt = args.receipt.resolve()
    if receipt.exists() or not receipt.is_relative_to((ROOT/'test-output').resolve()) or not 1 <= args.maximum_vertices <= 100_000_000:
        raise ValueError('Use fresh project output receipt and finite vertex budget')
    receipt.parent.mkdir(parents=True, exist_ok=True); peak = memory_budget()
    state = {'status': 'starting', 'formatVersion': 2, 'pid': os.getpid(), 'calls': 0, 'operation': 'mixed',
             'maximumVertices': args.maximum_vertices, 'maximumBytesPerRequest': legacy.MAX_BYTES, 'processMemoryLimitBytes': MEMORY_LIMIT,
             'originalHelperSha256': hashlib.sha256(base.LEGACY.read_bytes()).hexdigest(),
             'mixedHelperSha256': hashlib.sha256(BASE.read_bytes()).hexdigest()}
    try:
        geos = legacy.Geos(); wagyu = Wagyu()
        state.update(status='running', operations=['union', 'make-valid', 'wagyu-clean'], geosVersion=geos.version,
                     geosLibrarySha256=geos.library_sha256, geosCoreLibrarySha256=geos.core_library_sha256,
                     environmentLockSha256=geos.environment_lock_sha256, wagyuConfigSha256=wagyu.config_sha256, wagyuLibrarySha256=wagyu.library_sha256)
        base.write_json(receipt, state); source, output = sys.stdin.buffer, sys.stdout.buffer
        legacy.frame(output, json.dumps(state).encode()); output.flush()
        while True:
            code = struct.unpack('>I', legacy.exact(source, 4))[0]
            if code == 0: break
            if code not in (1, 2, 3): raise ValueError('Unknown native operation')
            count = struct.unpack('>I', legacy.exact(source, 4))[0]
            if not count: raise ValueError('Native operation requires input')
            raw, result = (wagyu.request(source, count, args.maximum_vertices, legacy.exact) if code == 3 else
                           geos.request(source, count, args.maximum_vertices, 'union' if code == 1 else 'make-valid'))
            state['calls'] += 1; result['call'] = state['calls']
            state.update(lastCall=result, peakCommittedMemoryBytes=peak()); base.write_json(receipt, state)
            legacy.frame(output, raw); legacy.frame(output, json.dumps(result).encode()); output.flush()
        state.update(status='complete', peakCommittedMemoryBytes=peak()); base.write_json(receipt, state)
    except BaseException as error:
        state.update(status='failed', error=str(error), peakCommittedMemoryBytes=peak()); base.write_json(receipt, state)
        raise


if __name__ == '__main__':
    main()
