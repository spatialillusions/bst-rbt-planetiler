"""Recompute the small near-half-area oracle using independent DuckDB SQL."""
import argparse
import gzip
import hashlib
import json
from pathlib import Path
import duckdb

ROOT = Path(__file__).resolve().parents[1]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path, default=ROOT / 'test-output/oracles/building-areas.json')
    args = parser.parse_args()
    output = args.output.resolve()
    if not output.is_relative_to((ROOT / 'test-output').resolve()) or output.exists():
        raise ValueError('Choose a fresh oracle output under test-output')
    source = ROOT / 'src/test/resources/fixtures/overture-near-half-areas.json.gz'
    fixture = json.loads(gzip.decompress(source.read_bytes()))
    connection = duckdb.connect()
    connection.execute('LOAD spatial')
    connection.execute('SET geometry_always_xy=true')
    rows = []
    for row in fixture['rows']:
        actual = connection.execute('SELECT ST_Area_Spheroid(ST_GeomFromText(?))', [row['wkt']]).fetchone()[0]
        rows.append({'id': row['id'], 'expected': row['duckdbArea'], 'actual': actual,
                     'exact': actual == row['duckdbArea']})
    report = {'duckdbVersion': duckdb.__version__, 'axisOrder': 'xy',
              'fixtureSha256': hashlib.sha256(source.read_bytes()).hexdigest(),
              'scriptSha256': hashlib.sha256(Path(__file__).read_bytes()).hexdigest(),
              'extensions': connection.execute('SELECT extension_name,extension_version FROM duckdb_extensions() WHERE loaded').fetchall(),
              'allExact': all(r['exact'] for r in rows), 'rows': rows}
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8', newline='\n')
    print(json.dumps({'allExact': report['allExact'], 'rows': len(rows), 'output': str(output)}), flush=True)
    if not report['allExact']:
        raise ValueError('Area oracle changed; investigate before changing the golden fixture')


if __name__ == '__main__':
    main()
