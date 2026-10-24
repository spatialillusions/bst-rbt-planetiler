"""Benchmark a full read-only QA scan against a retained successful audit.

Run inside run-windows-large-job.py with a 4-GiB cap. No tile sampling or source
modification; complete counts, errors, categories and example order must agree.
The existing serial/parallel damaged-input regression is a separate requirement.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import time
from lib.java_toolchain import java_executable

ROOT = Path(__file__).resolve().parents[1]


def sha(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def read(path):
    return json.loads(path.read_text(encoding='utf-8-sig'))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ['archive', 'baseline-report', 'profile', 'output-directory']:
        parser.add_argument('--'+name, type=Path, required=True)
    parser.add_argument('--threads', type=int, default=8)
    parser.add_argument('--publication-receipt', type=Path)
    args = parser.parse_args(); output = args.output_directory.resolve(); archive = args.archive.resolve()
    if output.exists() or not output.is_relative_to((ROOT/'test-output').resolve()) or not 1 <= args.threads <= 32:
        raise ValueError('Use fresh generated output and 1..32 workers')
    baseline = read(args.baseline_report); identity = (archive.stat().st_size, archive.stat().st_mtime_ns)
    if baseline.get('status') != 'pass' or baseline.get('errors') != 0 or baseline.get('archiveBytes') != identity[0]:
        raise ValueError('Baseline is not a successful audit for this size')
    publication = None
    if Path(baseline['archive']).resolve() != archive:
        if args.publication_receipt is None:
            raise ValueError('Renamed baseline archive requires its publication receipt')
        publication = read(args.publication_receipt)
        if (Path(baseline['archive']).resolve() != Path(str(archive)+'.partial.mbtiles') or
                publication.get('status') != 'partial-development' or args.publication_receipt.resolve() != Path(str(archive)+'.build.json') or
                publication.get('processingFailures') != 0 or publication.get('ownership', {}).get('owners', 0) < 1 or
                publication.get('outputBytes') != identity[0] or Path(publication['validationReport']).resolve() != args.baseline_report.resolve() or
                publication.get('validationReportSha256') != sha(args.baseline_report)):
            raise ValueError('Renamed baseline publication proof differs')
    if any(Path(str(archive)+suffix).exists() for suffix in ['-wal', '-journal']):
        raise ValueError('Archive has an active journal')
    java = java_executable(ROOT); sdk = ROOT/'.tools/planetiler/planetiler-d88cf89.jar'
    driver = ROOT/'test/tooling/java/ArchiveValidationBenchmark.java'
    paths = [Path(__file__), ROOT/'scripts/lib/java_toolchain.py', args.baseline_report.resolve(), args.profile.resolve(),
             sdk, java, java.with_name('javac.exe'), driver, ROOT/'config/layer-contract.json']
    if args.publication_receipt is not None:
        paths.append(args.publication_receipt.resolve())
    pins = {str(p): sha(p) for p in paths}; output.mkdir(parents=True); classes = output/'classes'; classes.mkdir()
    cp = str(args.profile.resolve())+os.pathsep+str(sdk)
    commands = [[str(java.with_name('javac.exe')), '--source-path', str(output/'empty-source-path'), '-implicit:none', '-cp', cp, '-d', str(classes), str(driver)],
                [str(java), '-Xmx2g', '--enable-native-access=ALL-UNNAMED', '-cp', str(classes)+os.pathsep+cp,
                 'ArchiveValidationBenchmark', str(archive), str(output/'archive.validation.json'), str(args.threads)]]
    request = {'status': 'running', 'sourcePins': pins, 'archive': str(archive), 'archiveBytes': identity[0], 'archiveMtimeNs': identity[1], 'commands': commands}
    if publication is not None:
        request['publishedArchiveSha256'] = publication.get('outputSha256')
        request['archiveIdentityScope'] = 'Published SHA is retained from the pinned terminal publication; this read-only re-audit checks size/mtime before and after, without a redundant whole-file rehash.'
    record = output/'verification.json'; record.write_text(json.dumps(request, indent=2)+'\n', encoding='utf-8')
    started = time.monotonic()
    for name, command in zip(['compile', 'validate'], commands):
        with (output/(name+'.log')).open('wb') as log:
            subprocess.run(command, cwd=ROOT, stdout=log, stderr=subprocess.STDOUT, check=True)
    candidate = read(output/'archive.validation.json')
    for key in ['status', 'tiles', 'features', 'errors', 'layers', 'categories', 'errorsByLayer', 'examples']:
        if candidate.get(key) != baseline.get(key):
            raise AssertionError('Parallel archive audit differs: '+key)
    if identity != (archive.stat().st_size, archive.stat().st_mtime_ns) or any(sha(Path(p)) != value for p, value in pins.items()):
        raise ValueError('Archive or qualification input changed')
    request.update(status='full-audit-match', elapsedSeconds=time.monotonic()-started, benchmark=candidate['benchmark'],
                   workers=candidate['workers'], tiles=candidate['tiles'], features=candidate['features'], errors=candidate['errors'],
                   scope='Complete audit equality against the retained terminal scan; no source/visual/release parity claim')
    record.write_text(json.dumps(request, indent=2)+'\n', encoding='utf-8'); print(json.dumps({k: request[k] for k in ['status', 'benchmark', 'tiles', 'features', 'errors']}), flush=True)


if __name__ == '__main__':
    main()
