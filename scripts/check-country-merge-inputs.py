"""Verify merge overlap and supplement scope under a supervised resource job."""
import argparse
import json
from pathlib import Path
from lib.country_completion import check_overlap
from lib.country_osm import sha

ROOT = Path(__file__).resolve().parents[1]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--base', type=Path, required=True); parser.add_argument('--base-sha256', required=True)
    parser.add_argument('--supplement', type=Path, required=True); parser.add_argument('--supplement-sha256', required=True)
    parser.add_argument('--ids', type=Path, required=True); parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    if args.output.exists() or not args.output.resolve().is_relative_to((ROOT/'test-output').resolve()):
        raise ValueError('Use a fresh generated merge-input report')
    ids = args.ids.read_text(encoding='utf-8').splitlines()
    if any(not row.startswith('w') or not row[1:].isdigit() for row in ids):
        raise ValueError('Expected explicit positive way IDs')
    expected = {int(row[1:]) for row in ids}
    if len(expected) != len(ids) or any(ref <= 0 for ref in expected):
        raise ValueError('Expected distinct positive requested ways')
    def verify():
        if sha(args.base) != args.base_sha256 or sha(args.supplement) != args.supplement_sha256:
            raise ValueError('Merge source bytes differ from original diagnosis')
    verify(); report = check_overlap(args.base, args.supplement, expected); verify()
    report.update(status='pass', baseSha256=args.base_sha256, supplementSha256=args.supplement_sha256)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with args.output.open('x', encoding='utf-8', newline='') as stream:
        json.dump(report, stream, indent=2); stream.write('\n')
    print('PASS identical-snapshot overlap and exact dependency inventory', flush=True)


if __name__ == '__main__': main()
