"""Inventory the local vector runtime for offline, pinned sampler launches."""
from pathlib import Path
import numpy as np


def paths():
    root = Path(np.__file__).resolve().parent
    if np.__version__ not in ('2.3.5','2.5.4') or root.name != 'numpy':
        raise ValueError('Unqualified NumPy runtime for residency vectorization')
    selected = [p.resolve() for p in root.rglob('*') if p.is_file() and
                p.suffix in ('.py','.pyd','.dll','.so')]
    libraries = root.parent/'numpy.libs'
    if libraries.exists():
        selected += [p.resolve() for p in libraries.iterdir() if p.is_file()]
    metadata = root.parent/('numpy-'+np.__version__+'.dist-info')/'METADATA'
    if not metadata.is_file():raise ValueError('Missing NumPy installed version metadata')
    selected.append(metadata.resolve())
    selected = sorted(set(selected))
    if not selected or len(selected)>4096 or not any(p.suffix in ('.pyd','.so') for p in selected):
        raise ValueError('Missing or unbounded NumPy native runtime')
    return selected,{'version':np.__version__,'package':str(root),'files':len(selected),
                     'scope':'Local package code/native libraries and version metadata; no downloads.'}
