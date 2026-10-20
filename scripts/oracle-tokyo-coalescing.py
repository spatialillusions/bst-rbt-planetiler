"""Independent MVT-command decoder and GEOS oracle for the captured Tokyo case.

Run with the pinned GIS Python. Outputs are evidence under test-output; this
command never replaces the checked-in golden fixture.
"""
import argparse
import gzip
import hashlib
import json
from pathlib import Path
from osgeo import gdal, ogr

ROOT = Path(__file__).resolve().parents[1]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output-directory', type=Path,
                        default=ROOT / 'test-output/oracles/tokyo-coalescing')
    args = parser.parse_args()
    output = args.output_directory.resolve()
    if not output.is_relative_to((ROOT / 'test-output').resolve()):
        raise ValueError('Oracle outputs must be under test-output')
    output.mkdir(parents=True, exist_ok=True)
    result = output / 'expected.wkb.gz'
    report = output / 'oracle.json'
    if result.exists() or report.exists():
        raise ValueError('Choose a fresh output directory; previous evidence is preserved')
    ogr.UseExceptions()
    source = ROOT / 'src/test/resources/fixtures/tokyo-coalescing-topology.json.gz'
    data = json.loads(gzip.decompress(source.read_bytes()))
    polygons = []
    for feature in data['features']:
        commands = feature['commands']
        index = x = y = 0
        rings = []
        current = None
        scale = 16 * (1 << feature['scale'])
        while index < len(commands):
            command = commands[index]
            index += 1
            operation, count = command & 7, command >> 3
            if operation == 7:
                if count != 1 or current is None:
                    raise ValueError('Invalid polygon ClosePath')
                current.append(current[0])
                continue
            if operation not in (1, 2) or not count:
                raise ValueError('Invalid polygon command')
            for _ in range(count):
                dx, dy = commands[index:index + 2]
                index += 2
                x += (dx >> 1) ^ -(dx & 1)
                y += (dy >> 1) ^ -(dy & 1)
                if operation == 1:
                    current = []
                    rings.append(current)
                current.append([x / scale, y / scale])
        for ring in rings:
            signed_area = sum(a[0] * b[1] - b[0] * a[1]
                              for a, b in zip(ring, ring[1:]))
            if signed_area > 0:
                polygons.append([ring])
            else:
                if not polygons:
                    raise ValueError('Hole before exterior ring')
                polygons[-1].append(ring)
    geometry = ogr.CreateGeometryFromJson(json.dumps({
        'type': 'MultiPolygon', 'coordinates': polygons}))
    united = geometry.Normalize().UnionCascaded()
    fixed = united.SetPrecision(0.0625)
    if not fixed.IsValid() or fixed.GetDimension() != 2:
        raise ValueError('Oracle did not produce a valid area')
    raw = bytes(fixed.ExportToWkb())
    golden = ROOT / 'src/test/resources/fixtures/tokyo-coalescing-expected.wkb.gz'
    result.write_bytes(gzip.compress(raw, mtime=0))
    evidence = {
        'gdalVersion': gdal.VersionInfo('RELEASE_NAME'),
        'geosVersion': '.'.join(map(str, [ogr.GetGEOSVersionMajor(),
                                       ogr.GetGEOSVersionMinor(), ogr.GetGEOSVersionMicro()])),
        'fixtureSha256': hashlib.sha256(source.read_bytes()).hexdigest(),
        'oracleScriptSha256': hashlib.sha256(Path(__file__).read_bytes()).hexdigest(),
        'inputFeatures': len(data['features']), 'inputPolygons': len(polygons),
        'unionArea': united.GetArea(), 'gridArea': fixed.GetArea(),
        'gridParts': fixed.GetGeometryCount(), 'valid': True,
        'expectedWkbSha256': hashlib.sha256(raw).hexdigest(),
        'matchesCheckedInWkb': raw == gzip.decompress(golden.read_bytes()),
        'method': 'Independent command decoding, normalized GEOS union, 1/16 screen-pixel precision grid; no reference-archive equivalence claim'
    }
    report.write_text(json.dumps(evidence, indent=2) + '\n', encoding='utf-8', newline='\n')
    print(json.dumps(evidence), flush=True)
    if not evidence['matchesCheckedInWkb']:
        raise ValueError('Oracle differs from checked-in golden; investigate before updating it')


if __name__ == '__main__':
    main()
