"""Map central data paths to stable repository-relative evidence names.

Physical containment still uses resolved paths at each writer's own boundary.
This helper neither grants write access nor rewrites historical manifests.
"""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


def repository_relative(path, root=ROOT):
    root = Path(root).resolve()
    path = Path(path).resolve()
    try:
        return path.relative_to(root)
    except ValueError:
        actual = path.resolve()
        for name in ['test-data', 'test-output']:
            try:
                return Path(name)/actual.relative_to((root/name).resolve())
            except ValueError:
                pass
    raise ValueError('Path is outside repository code and configured data roots: '+str(path))
