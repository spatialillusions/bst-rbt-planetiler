"""Run one admitted heavy tree with aggregate commit and host-memory guards."""
import argparse
from contextlib import contextmanager, ExitStack
import json
import hashlib
import os
from pathlib import Path
import subprocess
import sys
import time
from lib.windows_large_job import LargeMemoryJob, host_memory as physical_memory
from lib.owned_process import now

ROOT = Path(__file__).resolve().parents[1]


@contextmanager
def heavy_slot():
    import msvcrt
    path = ROOT/'test-output/resource-admission/heavy-job.lock'; path.parent.mkdir(parents=True, exist_ok=True)
    with path.open('a+b') as stream:
        if not path.stat().st_size: stream.write(b'0'); stream.flush()
        stream.seek(0)
        try: msvcrt.locking(stream.fileno(), msvcrt.LK_NBLCK, 1)
        except OSError as error: raise RuntimeError('Another admitted heavy worker holds the host slot') from error
        try: yield
        finally:
            stream.seek(0); msvcrt.locking(stream.fileno(), msvcrt.LK_UNLCK, 1)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--memory-mib', type=int, required=True)
    parser.add_argument('--seconds', type=int, required=True)
    parser.add_argument('--receipt', type=Path, required=True)
    parser.add_argument('--reserve-host-mib', type=int, default=16384)
    parser.add_argument('--reserve-other-mib', type=int, default=10240)
    parser.add_argument('--minimum-host-free-mib', type=int, default=8192)
    parser.add_argument('command', nargs=argparse.REMAINDER)
    args = parser.parse_args(); command = args.command[1:] if args.command[:1] == ['--'] else args.command
    output = args.receipt.resolve()
    if os.name != 'nt' or output.exists() or not output.is_relative_to((ROOT/'test-output').resolve()) or not command or not 2 <= args.seconds <= 86400 or not 64 <= args.memory_mib <= 49152 or any(not 0 <= x <= 65536 for x in [args.reserve_host_mib, args.reserve_other_mib, args.minimum_host_free_mib]):
        raise ValueError('Use a fresh generated Windows receipt, explicit command and valid memory/deadline reservations')
    output.parent.mkdir(parents=True, exist_ok=True)
    started = time.monotonic(); child = None; job = None; host = physical_memory(); admission = ExitStack()
    maximum = args.memory_mib*1024**2; minimum_free = args.minimum_host_free_mib*1024**2
    state = {'status': 'starting', 'startedUtc': now(), 'command': command, 'tier': 'expanded-aggregate-v1',
             'scope': 'Private worker and inherited descendants; committed-memory cap plus sampled physical-memory guard, not a resident-memory cap',
             'hostAtStart': host, 'reservedHostBytes': args.reserve_host_mib*1024**2,
             'reservedOtherBytes': args.reserve_other_mib*1024**2, 'minimumHostFreeBytes': minimum_free,
             'sampledMinimumAvailablePhysicalBytes': host['availablePhysicalBytes'], 'hostSamples': 1,
             'heavySlotRequired': maximum > 16*1024**3}
    pin_paths = [Path(__file__).resolve(), ROOT/'scripts/lib/windows_large_job.py', ROOT/'scripts/lib/windows_job.py', ROOT/'scripts/lib/owned_process.py', Path(sys.executable).resolve()]
    def fingerprint(path):
        with path.open('rb') as stream: return hashlib.file_digest(stream, 'sha256').hexdigest()
    state['resourcePins'] = {str(p): fingerprint(p) for p in pin_paths}
    identities = {p: (p.stat().st_size, p.stat().st_mtime_ns) for p in pin_paths}
    def write():
        temporary = output.with_name(output.name+'.tmp')
        temporary.write_text(json.dumps(state, indent=2)+'\n', encoding='utf-8', newline=''); os.replace(temporary, output)
    try:
        envelope = maximum+state['reservedHostBytes']+state['reservedOtherBytes']
        state['admittedEnvelopeBytes'] = envelope
        if envelope > host['physicalBytes'] or host['availablePhysicalBytes'] < minimum_free:
            raise ValueError('Requested job plus host/concurrent reservations does not fit current physical capacity')
        if state['heavySlotRequired']: admission.enter_context(heavy_slot())
        job = LargeMemoryJob(maximum); state.update(status='running', admission=job.snapshot()); write()
        child = subprocess.Popen(command, cwd=ROOT, stdin=subprocess.DEVNULL, stdout=sys.stdout, stderr=sys.stderr, creationflags=subprocess.CREATE_NO_WINDOW)
        state['childPid'] = child.pid; write()
        while child.poll() is None:
            current = physical_memory(); state['hostSamples'] += 1
            state['sampledMinimumAvailablePhysicalBytes'] = min(state['sampledMinimumAvailablePhysicalBytes'], current['availablePhysicalBytes'])
            if current['availablePhysicalBytes'] < minimum_free: raise RuntimeError('Expanded worker reached host physical-memory headroom')
            if time.monotonic()-started > args.seconds: raise TimeoutError('Expanded worker deadline exceeded')
            if any((p.stat().st_size, p.stat().st_mtime_ns) != identity for p, identity in identities.items()):
                raise RuntimeError('Expanded resource-worker code/runtime changed')
            time.sleep(.5)
        if any(fingerprint(p) != state['resourcePins'][str(p)] for p in pin_paths):
            raise RuntimeError('Expanded resource-worker pins changed')
        state.update(status='complete' if child.returncode == 0 else 'failed', exitCode=child.returncode)
    except BaseException as error:
        state.update(status='failed', error=repr(error))
        if child is not None and child.poll() is None:
            subprocess.run(['taskkill', '/PID', str(child.pid), '/T', '/F'], capture_output=True, creationflags=subprocess.CREATE_NO_WINDOW, timeout=30)
            child.wait(timeout=10)
    finally:
        if job is not None: state['kernel'] = job.snapshot()
        final_host = physical_memory(); state['hostSamples'] += 1
        state['sampledMinimumAvailablePhysicalBytes'] = min(state['sampledMinimumAvailablePhysicalBytes'], final_host['availablePhysicalBytes'])
        state.update(completedUtc=now(), elapsedSeconds=time.monotonic()-started, hostAtEnd=final_host); write()
        admission.close()
    return 0 if state['status'] == 'complete' else 1


if __name__ == '__main__': sys.exit(main())
