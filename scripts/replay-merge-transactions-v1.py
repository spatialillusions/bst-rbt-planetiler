"""Interleave 500/2000/8000-row merge qualifications on frozen owned family archives.

No producer build or distribution mutation. Supply the existing Java entrypoint's
classpath, a regional owned merge plan, a fresh work root beneath its ownedRoot,
and a durable evidence path outside Temp. Completed bulk output is retired after
its report is retained; failed attempts remain for diagnosis. This measures only
merge transactions, not native conversion. It does not enable a production default.
"""
import argparse
import copy
import ctypes
import hashlib
import json
import os
from pathlib import Path
import shutil
import statistics
import subprocess
import time


def unaliased(path):
    path = Path(os.path.abspath(path))
    for item in (path, *path.parents):
        if item.exists() and (item.is_symlink() or item.resolve() != item):
            raise ValueError(f'Alias traversal refused: {item}')
    return path


def peak_commit(pid):
    """Windows process committed private bytes; absent on other platforms."""
    if os.name != 'nt':
        return None
    from ctypes import wintypes

    class Counters(ctypes.Structure):
        _fields_ = [('cb', wintypes.DWORD), ('PageFaultCount', wintypes.DWORD)] + [
            (name, ctypes.c_size_t) for name in (
                'PeakWorkingSetSize', 'WorkingSetSize', 'QuotaPeakPagedPoolUsage',
                'QuotaPagedPoolUsage', 'QuotaPeakNonPagedPoolUsage', 'QuotaNonPagedPoolUsage',
                'PagefileUsage', 'PeakPagefileUsage', 'PrivateUsage')]

    kernel = ctypes.WinDLL('kernel32', use_last_error=True)
    kernel.OpenProcess.restype = wintypes.HANDLE
    kernel.OpenProcess.argtypes = [wintypes.DWORD, wintypes.BOOL, wintypes.DWORD]
    kernel.CloseHandle.argtypes = [wintypes.HANDLE]
    psapi = ctypes.WinDLL('psapi', use_last_error=True)
    psapi.GetProcessMemoryInfo.argtypes = [wintypes.HANDLE, ctypes.POINTER(Counters), wintypes.DWORD]
    handle = kernel.OpenProcess(0x410, False, pid)
    if not handle:
        return None
    try:
        counters = Counters()
        counters.cb = ctypes.sizeof(counters)
        return counters.PeakPagefileUsage if psapi.GetProcessMemoryInfo(handle, ctypes.byref(counters), counters.cb) else None
    finally:
        kernel.CloseHandle(handle)


def fingerprint(plan):
    # Matches SourceJson's sorted, ASCII-escaped canonical JSON spelling.
    return hashlib.sha256(json.dumps(plan, sort_keys=True, separators=(',', ':'), ensure_ascii=True).encode()).hexdigest()


def checkpoint_evidence(path, result):
    pending = path.with_name(path.name + '.pending')
    with pending.open('w', encoding='utf-8') as output:
        output.write(json.dumps(result, indent=2) + '\n')
        output.flush()
        os.fsync(output.fileno())
    os.replace(pending, path)


def retire_completed(plan, attempt):
    """Delete only explicit run-owned files; never recursively traverse anything."""
    recovery = Path(plan['ownedRoot']) / 'merge-recovery' / fingerprint(plan)
    files = [Path(plan['output']), Path(plan['report']), Path(plan['output'] + '.merge.lock')]
    files += [recovery / name for name in ('binding.json', 'pending.json', 'retired.jsonl', 'output.mbtiles', 'report.json')]
    files = [unaliased(path) for path in files]
    if os.name == 'nt':
        # Send data via stdin. All deletion uses native literal-path PowerShell.
        cleanup = r"""
$ErrorActionPreference='Stop'
$taskCleanupRequest=[Console]::In.ReadToEnd() | ConvertFrom-Json
$taskCleanupRoot=[IO.Path]::GetFullPath($taskCleanupRequest.root)
function Assert-OwnedLiteral([string]$target) {
  $resolved=[IO.Path]::GetFullPath($target)
  if(-not $resolved.StartsWith($taskCleanupRoot+[IO.Path]::DirectorySeparatorChar,[StringComparison]::OrdinalIgnoreCase)){throw 'Cleanup escaped owned root'}
  $ancestor=$resolved
  while($ancestor) {
    if(Test-Path -LiteralPath $ancestor) {
      $item=Get-Item -LiteralPath $ancestor -Force
      if(($item.Attributes -band [IO.FileAttributes]::ReparsePoint) -ne 0){throw 'Cleanup traverses reparse point'}
    }
    $ancestor=[IO.Path]::GetDirectoryName($ancestor)
  }
  return $resolved
}
foreach($target in $taskCleanupRequest.files) {
  $resolved=Assert-OwnedLiteral $target
  if(Test-Path -LiteralPath $resolved) {
    if((Get-Item -LiteralPath $resolved -Force).PSIsContainer){throw 'Non-file cleanup target'}
    Remove-Item -LiteralPath $resolved -Force
  }
}
$directory=Assert-OwnedLiteral $taskCleanupRequest.directory
if(Test-Path -LiteralPath $directory) {
  if(@(Get-ChildItem -LiteralPath $directory -Force).Count -ne 0){throw 'Unknown files prevent retirement'}
  Remove-Item -LiteralPath $directory
}
"""
        subprocess.run(['powershell.exe', '-NoProfile', '-NonInteractive', '-Command', cleanup],
                       input=json.dumps(dict(root=str(unaliased(plan['ownedRoot'])),
                                            files=[str(path) for path in files], directory=str(recovery))),
                       text=True, check=True, capture_output=True)
    else:
        for path in files:
            if path.exists():
                if not path.is_file():
                    raise ValueError(f'Non-file cleanup target: {path}')
                path.unlink()
        if recovery.exists():
            unaliased(recovery).rmdir()  # Unknown files prevent retirement.


def run(args):
    original = json.loads(args.plan.read_text(encoding='utf-8-sig'))
    root = unaliased(original['ownedRoot'])
    work = unaliased(args.work_root)
    evidence = unaliased(args.evidence)
    if work == root or not work.is_relative_to(root) or work.exists():
        raise ValueError('Use a fresh work root strictly beneath the plan ownedRoot')
    if work.drive.lower() != Path(original['output']).drive.lower():
        raise ValueError('Replay output must use the original intended output volume')
    if evidence.is_relative_to(work) or evidence.exists():
        raise ValueError('Use a fresh durable evidence file outside the work root')
    if original.get('verificationMode', 'routine') != 'routine':
        raise ValueError('Use routine mode for timing; deep parity is a separate qualification')
    work.mkdir(parents=True)
    evidence.parent.mkdir(parents=True, exist_ok=True)
    result = dict(schema='bst.merge-transaction-replay/v1', plan=str(args.plan.resolve()), inputPlan=original,
                  workRoot=str(work), transactionBytes=args.transaction_bytes, runs=[],
                  promotionAccepted=False, retention='Failed attempts need diagnosis; completed database outputs are deleted.')
    reference = None
    try:
        # Rotating order avoids assigning each transaction size the same cache position.
        for round_index, order in enumerate(((500, 2000, 8000), (2000, 8000, 500), (8000, 500, 2000)), 1):
            for rows in order:
                required = original['maximumOutputBytes'] * 2 + args.minimum_free_bytes
                if shutil.disk_usage(work).free < required:
                    raise ValueError(f'Insufficient actual free space for output/journal plus reserve: {required}')
                attempt = work / f'round-{round_index}-rows-{rows}'
                attempt.mkdir()
                plan = copy.deepcopy(original)
                plan['output'] = str(attempt / 'output.mbtiles')
                plan['report'] = str(attempt / 'report.json')
                plan['mergeQualification'] = dict(enabled=True, transactionRows=rows, transactionBytes=args.transaction_bytes)
                request = attempt / 'request.json'
                request.write_text(json.dumps(plan, ensure_ascii=True), encoding='utf-8')
                command = [str(args.java), '-Xmx2g', '-XX:ActiveProcessorCount=2', '--enable-native-access=ALL-UNNAMED',
                           '-cp', args.classpath, 'org.releasablebasemaptiles.rbt.MergeOwnedArchives', '--request', str(request)]
                started = time.monotonic()
                peak = None
                with (attempt / 'process.log').open('w', encoding='utf-8') as log:
                    process = subprocess.Popen(command, stdout=log, stderr=subprocess.STDOUT, cwd=attempt)
                    try:
                        while process.poll() is None:
                            sample = peak_commit(process.pid)
                            if sample is not None:
                                peak = max(peak or 0, sample)
                            time.sleep(0.05)
                        if process.returncode:
                            raise RuntimeError(f'Merge failed ({process.returncode}); retained {attempt}')
                    except BaseException:
                        if process.poll() is None:
                            process.terminate()
                            try:
                                process.wait(timeout=60)
                            except subprocess.TimeoutExpired:
                                process.kill()
                                process.wait()
                        raise
                wall = time.monotonic() - started
                report = json.loads(Path(plan['report']).read_text())
                inventory = {key: report[key] for key in ('tiles', 'copiedTiles', 'combinedTiles', 'layerCounts', 'sources')}
                if reference is None:
                    reference = inventory
                elif inventory != reference:
                    raise ValueError('Replay inventory changed; outputs retained for diagnosis')
                metrics = report['mergeQualification']
                binding = root / 'merge-recovery' / fingerprint(plan) / 'binding.json'
                result['runs'].append(dict(round=round_index, rows=rows, wallSeconds=wall,
                    peakProcessCommitBytes=peak, commitWallFraction=metrics['commitNanos'] / (wall * 1e9),
                    command=command, binding=json.loads(binding.read_text(encoding='utf-8-sig')), report=report))
                checkpoint_evidence(evidence, result)
                retire_completed(plan, attempt)
                print(json.dumps(dict(round=round_index, rows=rows, wallSeconds=wall)), flush=True)
        summary = {}
        for rows in (500, 2000, 8000):
            samples = [run['wallSeconds'] for run in result['runs'] if run['rows'] == rows]
            summary[str(rows)] = dict(medianSeconds=statistics.median(samples), spreadSeconds=max(samples)-min(samples), samples=samples)
        result['summary'] = summary
        result['inventory'] = reference
        result['status'] = 'measured-not-promoted'
    finally:
        checkpoint_evidence(evidence, result)
    return result


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--plan', type=Path, required=True)
    parser.add_argument('--java', type=Path, required=True)
    parser.add_argument('--classpath', required=True)
    parser.add_argument('--work-root', type=Path, required=True)
    parser.add_argument('--evidence', type=Path, required=True)
    parser.add_argument('--transaction-bytes', type=int, default=64*1024*1024)
    parser.add_argument('--minimum-free-bytes', type=int, default=8*1024**3)
    arguments = parser.parse_args()
    if not 1 <= arguments.transaction_bytes <= 128*1024*1024 or arguments.minimum_free_bytes < 0:
        parser.error('transaction byte bound must be 1..128 MiB and reserve nonnegative')
    run(arguments)
