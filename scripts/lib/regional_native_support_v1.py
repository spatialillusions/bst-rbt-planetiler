"""Publish exact legacy observer resources inside one fresh generated namespace."""
import hashlib
import os
from pathlib import Path


NAMES = ('native_receipt_publication_worker.py', 'native_receipt_policy.py')


def physical(path):
    path = Path(path).absolute()
    for member in (path, *path.parents):
        if member.is_symlink() or member.is_junction():
            raise ValueError('Native support path traverses a reparse point')
    if path.resolve() != path:
        raise ValueError('Physical native support path required')
    return path


def publish(root, sources):
    """No launch or reuse; caller supplies admission and immutable source bindings."""
    root = physical(root)
    if root.exists() or not root.parent.is_dir():
        raise ValueError('Fresh owned native support directory required')
    if len(sources) != 2:
        raise ValueError('Exact observer and adjacent policy sources required')
    prepared = []
    for expected_name, pin in zip(NAMES, sources):
        source = physical(pin['path'])
        if source.name != expected_name or not source.is_file():
            raise ValueError('Exact legacy observer/policy source names required')
        before = source.stat()
        raw = source.read_bytes()
        after = source.stat()
        fields = ('st_dev', 'st_ino', 'st_size', 'st_mtime_ns', 'st_nlink')
        if (any(getattr(before, field) != getattr(after, field) for field in fields)
                or len(raw) != pin['size']
                or hashlib.sha256(raw).hexdigest() != pin['sha256']):
            raise ValueError('Legacy native support source identity/content changed')
        prepared.append((source, pin, raw))
    root.mkdir()
    result = []
    for source, pin, raw in prepared:
        target = root / source.name
        with target.open('xb') as stream:
            stream.write(raw)
            stream.flush()
            os.fsync(stream.fileno())
        if target.read_bytes() != raw:
            raise ValueError('Published legacy native support bytes differ')
        info = target.stat()
        result.append(dict(path=str(target), size=info.st_size, sha256=pin['sha256'],
                           device=info.st_dev, file_id=info.st_ino, source=dict(pin)))
    return result
