"""Reject generated datasets and oversized staged blobs without reading blob payloads."""
from pathlib import Path
import argparse
import os
import subprocess
import sys

MAXIMUM_BYTES = 10 * 1024**2
FIXTURE_MAXIMUM_BYTES = 1024**2
GENERATED_DIRECTORIES = {'test-data', 'test-output', '.tools', 'target',
                         'node_modules', 'artifacts', '__pycache__'}
PAYLOAD_SUFFIXES = ('.osm.pbf', '.mbtiles', '.pmtiles', '.mapbundle', '.fgb',
                    '.gpkg', '.parquet', '.jfr', '.sqlite', '.sqlite-wal',
                    '.sqlite-shm', '.db', '.db-wal', '.db-shm', '.bin',
                    '.wkb', '.pgcopy', '.raw', '.class')


def git(repository, *args, data=None):
    result = subprocess.run(['git', '--no-optional-locks', '-C', str(repository), *args],
                            input=data, capture_output=True)
    if result.returncode:
        raise ValueError(result.stderr.decode('utf-8', 'replace').strip())
    return result.stdout


def rejection(path, size, maximum=MAXIMUM_BYTES):
    parts = path.replace('\\', '/').split('/')
    if any(part in GENERATED_DIRECTORIES or (part.startswith('.') and '-owned-' in part)
           for part in parts[:-1]):
        return 'generated work directory'
    if size > maximum:
        return f'staged blob exceeds {maximum:,} bytes'
    fixture = path.startswith(('test/fixtures/', 'src/test/resources/'))
    if path.lower().endswith(PAYLOAD_SUFFIXES) and not (fixture and size <= FIXTURE_MAXIMUM_BYTES):
        return 'generated dataset; keep it in geodata, not Git'
    return None


def inspect_staged(repository, maximum=MAXIMUM_BYTES):
    staged = set(git(repository, 'diff', '--cached', '--name-only',
                     '--diff-filter=ACMRT', '-z').split(b'\0')) - {b''}
    if not staged:
        return []
    indexed = {}
    for record in git(repository, 'ls-files', '--stage', '-z').split(b'\0'):
        if not record:
            continue
        metadata, path = record.split(b'\t', 1)
        mode, oid, stage = metadata.split()
        if path in staged and stage == b'0' and mode != b'160000':
            indexed[path] = oid
    unique = sorted(set(indexed.values()))
    headers = git(repository, 'cat-file', '--batch-check=%(objectname) %(objecttype) %(objectsize)',
                  data=b'\n'.join(unique) + b'\n').splitlines()
    sizes = {}
    for header in headers:
        oid, kind, size = header.split()
        if kind != b'blob':
            raise ValueError('Expected a staged blob, not ' + kind.decode())
        sizes[oid] = int(size)
    errors = []
    for raw_path, oid in indexed.items():
        path = os.fsdecode(raw_path)
        reason = rejection(path, sizes[oid], maximum)
        if reason:
            errors.append(dict(path=path, bytes=sizes[oid], reason=reason))
    return errors


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--repository', type=Path, default=Path.cwd())
    parser.add_argument('--max-bytes', type=int, default=MAXIMUM_BYTES)
    args = parser.parse_args()
    if args.max_bytes <= 0:
        parser.error('--max-bytes must be positive')
    try:
        errors = inspect_staged(args.repository, args.max_bytes)
    except (OSError, ValueError) as error:
        print('Staged-payload check failed: ' + str(error), file=sys.stderr)
        return 1
    if errors:
        for row in errors:
            print(f'{row["path"]!r}: {row["bytes"]:,} bytes; {row["reason"]}', file=sys.stderr)
        print('Unstage these paths and keep generated payloads under geodata. '
              'No index or working file was changed.', file=sys.stderr)
        return 1
    print('Staged-payload check passed (blob headers only).')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
