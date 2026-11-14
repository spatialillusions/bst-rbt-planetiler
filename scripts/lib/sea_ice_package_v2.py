"""Compatibility redirect to the separately maintained bst-sea-ice source."""
from pathlib import Path
import sys
sys.path.insert(0, str(Path(__file__).resolve().parent))
from sea_ice_source_redirect_v1 import load
load(globals(), 'scripts/lib/sea_ice_package_v2.py')
