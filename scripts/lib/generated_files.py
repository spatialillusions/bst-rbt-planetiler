"""Size accounting for active generated trees with atomic file replacements."""
from pathlib import Path
import stat


def apparent_bytes(path):
    total = 0
    for item in Path(path).rglob('*'):
        try:
            metadata = item.stat()
        except FileNotFoundError:
            # A worker renamed/deleted this enumerated temporary file. Count its
            # final name on the next scan; do not swallow permission/IO errors.
            continue
        if stat.S_ISREG(metadata.st_mode):
            total += metadata.st_size
    return total
