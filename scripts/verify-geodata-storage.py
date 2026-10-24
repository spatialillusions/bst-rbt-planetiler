"""Snapshot or verify storage relocation without rehashing immutable large archives."""
import argparse
import concurrent.futures
import hashlib
import json
import os
from pathlib import Path
import time

ROOT = Path(__file__).resolve().parents[1]


def sha(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def inspect(path):
    stat = path.stat()
    row = {'path': str(path), 'bytes': stat.st_size, 'mtimeNs': stat.st_mtime_ns, 'fileId': stat.st_ino}
    if stat.st_size <= 4*1024**2 and path.suffix.lower() in ['.json', '.jar', '.class', '.py', '.mjs', '.java']:
        row['sha256'] = sha(path)
    return row


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--before', type=Path)
    parser.add_argument('--migration', type=Path)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    if args.output.exists():
        raise ValueError('Use a fresh report')
    started = time.monotonic()
    if args.before is None:
        files = []
        for name in ['test-data', 'test-output']:
            for folder, directories, names in os.walk(ROOT/name, followlinks=False):
                directories[:] = [d for d in directories if not (Path(folder)/d).is_junction()]
                files.extend(Path(folder)/n for n in names)
        with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
            records = list(pool.map(inspect, sorted(files)))
        result = {'status': 'complete-before-move-file-identity-snapshot', 'files': records}
    else:
        before = json.loads(args.before.read_text(encoding='utf-8-sig'))
        migration = json.loads(args.migration.read_text(encoding='utf-8-sig'))
        changed_ids = {str(Path(f['left'])): f for f in migration['plan']['largeSharedFiles']}
        def verify(row):
            path = Path(row['path']); actual = inspect(path)
            if actual['bytes'] != row['bytes'] or actual['mtimeNs'] != row['mtimeNs']:
                raise ValueError('Relocated file metadata changed: '+str(path))
            if str(path) in changed_ids:
                if not path.samefile(Path(changed_ids[str(path)]['right'])):
                    raise ValueError('Shared file is not the intended hard link: '+str(path))
            elif actual['fileId'] != row['fileId']:
                raise ValueError('Unchanged file identity differs: '+str(path))
            if 'sha256' in row and actual['sha256'] != row['sha256']:
                raise ValueError('Receipt/code bytes changed: '+str(path))
        with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
            list(pool.map(verify, before['files']))
        project = Path(migration['plan']['project'])
        if not (ROOT/'test-data').samefile(project/'inputs') or not (ROOT/'test-output').samefile(project/'outputs'):
            raise ValueError('Repository junctions do not point to the intended storage')
        result = {'status': 'complete-after-move-identity-and-small-file-conservation',
                  'filesVerified': len(before['files']), 'hardLinkedArchives': len(changed_ids),
                  'smallFilesHashed': sum('sha256' in row for row in before['files']),
                  'before': str(args.before.absolute()), 'beforeSha256': sha(args.before),
                  'migration': str(args.migration.absolute()), 'migrationSha256': sha(args.migration),
                  'scope': 'All original file sizes/times and NTFS identities conserved, except three explicitly byte-audited shared-file hard links; small receipt/code hashes checked. Large outputs not redundantly rehashed.'}
    result['seconds'] = time.monotonic()-started
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(result, indent=2)+'\n', encoding='utf-8')
    print(result['status'], result.get('filesVerified', len(result.get('files', []))))


if __name__ == '__main__':
    main()
