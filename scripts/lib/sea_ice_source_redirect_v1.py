"""Compatibility source bridge; scientific implementation lives in bst-sea-ice."""
import json
import os
import sys
from pathlib import Path


def load(namespace, relative):
    caller = Path(namespace['__file__']).absolute()
    root = next(p for p in caller.parents if (p / 'config/sea-ice-producer-v1.json').is_file())
    config = json.loads((root / 'config/sea-ice-producer-v1.json').read_text(encoding='utf-8-sig'))
    configured = os.environ.get('BST_SEA_ICE_REPO') or (config['windowsSourceRepository'] if os.name == 'nt' else str(root.parent / 'bst-sea-ice'))
    repository = Path(configured).resolve()
    target = repository / relative
    if not target.resolve().is_relative_to(repository) or not target.is_file():
        raise FileNotFoundError('Install the separated sea-ice source repository and set BST_SEA_ICE_REPO: ' + str(target))
    namespace['__file__'] = str(target)
    sys.path.insert(0, str(target.parent))
    exec(compile(target.read_bytes(), str(target), 'exec'), namespace)
