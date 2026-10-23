"""Generate immutable function controls by executing the original C++ oracle.

Writes fresh ignored artifacts, never updates committed regression fixtures.
The harness does not invoke Tippecanoe clipping/simplification or its maxzoom gate.
"""
import argparse
import gzip
import hashlib
import json
import os
from pathlib import Path
import random
import subprocess

ROOT = Path(__file__).resolve().parents[1]


def rectangle(x, y, width, height, negative=False):
    points = [(x, y), (x + width, y), (x + width, y + height), (x, y + height), (x, y)]
    if negative:
        points.reverse()
    return [[1 if i == 0 else 2, a, b] for i, (a, b) in enumerate(points)]


def cases():
    result = []

    def add(name, features, *, z=20, detail=12, size=2, initial=0, kind='literal-boundary'):
        result.append({'id': name, 'kind': kind, 'zoom': z, 'detail': detail, 'tinySize': size,
                       'initialArea': initial, 'features': features})

    add('empty-stream', [])
    add('empty-feature', [[]])
    add('below-threshold', [rectangle(0, 0, 1, 1)])
    add('threshold-equality-does-not-emit', [rectangle(0, 0, 2, 2)])
    add('next-feature-crosses-threshold', [rectangle(0, 0, 2, 2), rectangle(10, 10, 1, 1)])
    add('initial-threshold-plus-small-ring', [rectangle(10, 10, 1, 1)], initial=4)
    add('large-outer', [rectangle(0, 0, 3, 3)])
    add('large-outer-keeps-tiny-hole', [rectangle(0, 0, 4, 4) + rectangle(1, 1, 1, 1, True)])
    add('reduced-outer-deaccumulates-hole', [rectangle(0, 0, 2, 2) + rectangle(0, 0, 1, 1, True)])
    add('emitted-square-keeps-no-hole', [rectangle(0, 0, 2, 2) + rectangle(0, 0, 1, 1, True)], initial=1)
    add('large-then-zero-ring-keeps-outer-state', [rectangle(0, 0, 4, 4) + rectangle(0, 0, 0, 2) + rectangle(1, 1, 1, 1, True)])
    add('zero-outer-followed-by-orphan-hole', [rectangle(0, 0, 0, 2) + rectangle(0, 0, 1, 1, True)], initial=3)
    add('outer-state-resets-between-features', [rectangle(0, 0, 4, 4), rectangle(0, 0, 1, 1, True)])
    five = [rectangle(10 * i, 0, 1, 1) for i in range(5)]
    add('feature-order-forward', five)
    add('feature-order-reversed', list(reversed(five)))
    add('orphan-hole-delays-next-square', [rectangle(0, 0, 1, 1, True)] + five)
    add('fractional-pixel-negative-truncation', [[[1, -5, -5], [2, -4, -5], [2, -5, -4], [2, -5, -5]]], size=.75, initial=.5)
    add('odd-pixel-at-origin', [rectangle(0, 0, 1, 1)], size=1, initial=1)
    add('odd-pixel-negative-location', [rectangle(-10, -10, 1, 1)], size=1, initial=1)
    add('large-translated-coordinate', [rectangle(1 << 38, -(1 << 38), 2, 2), rectangle(1 << 38, -(1 << 38), 1, 1)])
    add('native-40-bit-output-narrowing', [rectangle((1 << 39) - 2, 0, 1, 1)], z=13, detail=14, initial=4096)
    add('signed-area-scaling-stress', [[[1, -(1 << 38), -(1 << 38)], [2, 1 << 38, -(1 << 38)], [2, 0, 1 << 38], [2, -(1 << 38), -(1 << 38)]]], z=0)
    add('cancellation-near-zero', [[[1, 0, 0], [2, (1 << 34) + 1, 1 << 34], [2, 0, 1 << 34], [2, 1 << 34, 0], [2, 0, 0]]], z=0)
    add('maxzoom-kernel-is-not-maxzoom-policy', [rectangle(0, 0, 64, 64), rectangle(100, 100, 1, 1)], z=13, detail=14)
    rng = random.Random(0x524254)
    for number in range(256):
        zoom = rng.choice([0, 4, 9, 12, 13, 20])
        detail = rng.choice([12] if zoom == 20 else [12, 14])
        size = rng.choice([1, 2, 3, .75])
        pixel = 2**(32 - zoom - detail) * size
        features = []
        for _ in range(rng.randint(1, 8)):
            commands = []
            for _ in range(rng.randint(1, 3)):
                base = rng.choice([0, 1 << 32, -(1 << 34), 1 << 38])
                x, y = base + rng.randint(-100000, 100000), base + rng.randint(-100000, 100000)
                if rng.random() < .12:
                    points = [(rng.randint(-(1 << 38), 1 << 38), rng.randint(-(1 << 38), 1 << 38)) for _ in range(rng.randint(3, 15))]
                    points.append(points[0])
                    commands += [[1 if i == 0 else 2, a, b] for i, (a, b) in enumerate(points)]
                else:
                    choices = [0, 1, max(1, int(pixel / 4)), max(1, int(pixel) - 1), max(1, int(pixel)), max(1, int(pixel) + 1), max(1, int(pixel * 2))]
                    commands += rectangle(x, y, rng.choice(choices), rng.choice(choices), rng.random() < .3)
            features.append(commands)
        add('seeded-stress-' + str(number), features, z=zoom, detail=detail, size=size,
            initial=rng.choice([0, -pixel * pixel, pixel * pixel, pixel * pixel - .5, pixel * pixel + .5]), kind='signed-command-arithmetic-stress')
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--oracle-directory', type=Path, default=Path('test-output/oracles/tiny-polygon-v2'))
    parser.add_argument('--output', type=Path, default=Path('test-output/oracles/tiny-polygon-controls-v1.json.gz'))
    args = parser.parse_args()
    output = args.output.resolve()
    if not output.is_relative_to((ROOT / 'test-output').resolve()) or output.exists():
        raise ValueError('Control output must be fresh under test-output; committed fixtures are never overwritten')
    receipt = json.loads((args.oracle_directory / 'oracle.json').read_text(encoding='utf-8'))
    config = json.loads((ROOT / 'config/tiny-polygon-oracle.json').read_text(encoding='utf-8'))
    executable = Path(receipt['executable'])
    if hashlib.sha256(executable.read_bytes()).hexdigest() != receipt['executableSha256'] or receipt['extractedSha256'] != config['extractedSha256'] or receipt['tippecanoeCommit'] != config['tippecanoeCommit']:
        raise ValueError('Original function oracle identity differs from the pinned source')
    inputs = cases()
    lines = []
    for case in inputs:
        lines.append(f"{case['zoom']} {case['detail']} {case['tinySize']} {case['initialArea']} {len(case['features'])}")
        for feature in case['features']:
            lines.append(str(len(feature)))
            lines.extend(' '.join(map(str, point)) for point in feature)
    payload = ('\n'.join(lines) + '\n').encode('ascii')
    process = subprocess.run([executable], input=payload, stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=30,
                             creationflags=subprocess.CREATE_NO_WINDOW if os.name == 'nt' else 0)
    if process.returncode or process.stderr:
        raise RuntimeError('Original oracle failed: ' + process.stderr.decode(errors='replace'))
    expected = [json.loads(line) for line in process.stdout.splitlines()]
    if len(expected) != len(inputs):
        raise ValueError('Original oracle did not produce every expected case')
    for case, result in zip(inputs, expected):
        case['expected'] = result
    named = {case['id']: case for case in inputs}
    assert named['threshold-equality-does-not-emit']['expected']['features'][0]['commands'] == []
    crossed = named['next-feature-crosses-threshold']['expected']['features'][1]
    assert crossed['commands'] == [[1, 9, 9], [2, 11, 9], [2, 11, 11], [2, 9, 11], [2, 9, 9]]
    assert crossed['accumulatedArea'] == 1 and crossed['stillNeedsSimplification'] is False
    assert named['large-outer-keeps-tiny-hole']['expected']['features'][0]['reducedAway'] is False
    if hashlib.sha256(executable.read_bytes()).hexdigest() != receipt['executableSha256']:
        raise ValueError('Oracle executable changed during generation')
    document = {'formatVersion': 1, 'scope': 'Original reduction functions only: no clipping, simplification, output quantization, maxzoom policy or full Tippecanoe pipeline.',
                'upstreamCommit': receipt['tippecanoeCommit'], 'oracleExecutableSha256': receipt['executableSha256'],
                'originalExtractedSha256': receipt['extractedSha256'], 'seed': '0x524254', 'cases': inputs}
    raw = json.dumps(document, indent=2).encode('utf-8') + b'\n'
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_bytes(gzip.compress(raw, mtime=0))
    metadata = {'scope': document['scope'], 'upstreamCommit': receipt['tippecanoeCommit'], 'oracleExecutableSha256': receipt['executableSha256'],
                'originalExtractedSha256': receipt['extractedSha256'], 'caseCount': len(inputs), 'literalBoundaryCases': 24,
                'stressCases': 256, 'seed': '0x524254', 'fixtureSha256': hashlib.sha256(output.read_bytes()).hexdigest(),
                'inputProtocolSha256': hashlib.sha256(payload).hexdigest(), 'originalStdoutSha256': hashlib.sha256(process.stdout).hexdigest()}
    output.with_suffix('.metadata.json').write_text(json.dumps(metadata, indent=2) + '\n', encoding='utf-8')
    print(json.dumps(metadata, indent=2))


if __name__ == '__main__':
    main()
