"""Capture unchanged original Tippecanoe boundary/DP kernels, independently of Java.

Run in WSL with an existing pinned export runtime and a fresh ext4 output
directory. Compilation/execution is bounded; no installed binaries are changed.
"""
import argparse
import gzip
import hashlib
import json
import math
from pathlib import Path
import random
import shutil
import subprocess
import sys


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def section(text, start, end):
    begin = text.index(start)
    return text[begin:text.index(end, begin)]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--runtime', type=Path, required=True)
    parser.add_argument('--output-directory', type=Path, required=True)
    parser.add_argument('--minimum-zoom', type=int, default=4)
    parser.add_argument('--maximum-zoom', type=int, default=12)
    args = parser.parse_args()
    if not 4 <= args.minimum_zoom <= args.maximum_zoom <= 13:
        raise ValueError('Original polygon kernel controls support zooms 4 through 13')
    root = Path(__file__).resolve().parents[2]
    lock = json.loads((root / 'config/abt-export-tools.json').read_text())
    source = args.runtime.resolve() / 'source'
    revision = subprocess.check_output(['git', '-C', source, 'rev-parse', 'HEAD'], text=True).strip()
    if sys.platform != 'linux' or revision != lock['tippecanoeCommit']:
        raise ValueError('Use the pinned original Linux export runtime')
    subprocess.run(['git', '-C', source, 'diff', '--exit-code'], check=True, timeout=30, capture_output=True)
    expected = {item['path']: item['sha256'] for item in json.loads((root / 'config/tiny-polygon-oracle.json').read_text())['sourceFiles']}
    expected['geometry.cpp'] = 'fa020b75565a4b15505c2ce08c3f6d5e4c5aba8ded7d2f9fa5588f53fd6eec64'
    for name, digest in expected.items():
        if sha(source / name) != digest:
            raise ValueError('Pinned source mismatch: ' + name)
    destination = args.output_directory.resolve()
    if (destination.exists() or str(destination).startswith('/mnt/') or
            not destination.is_relative_to(Path.home() / 'rbt-oracle') or
            shutil.disk_usage(destination.parent).free < 10 * 1024**3):
        raise ValueError('Use a fresh ext4 destination under ~/rbt-oracle with ten GiB free')
    destination.mkdir(mode=0o700)
    clip = (source / 'clip.cpp').read_text()
    geometry = (source / 'geometry.cpp').read_text()
    header = (source / 'geometry.hpp').read_text()
    blocks = {
        'draw': section(header, 'struct draw {', '\nstruct serial_feature;'),
        'clip': section(clip, '#define INSIDE 0', '\nstatic void decode_clipped('),
        'distanceAndDp': section(clip, 'double distance_from_line(', '\n// cut-down version of simplify_lines()'),
        'boundaries': section(geometry, 'drawvec impose_tile_boundaries(', '\ndrawvec simplify_lines('),
    }
    prefix = '#include <vector>\n#include <stack>\n#include <cmath>\n#include <cstdio>\n#include <cstdlib>\n#include <iostream>\n#include "errors.hpp"\n#define VT_MOVETO 1\n#define VT_LINETO 2\n'
    driver = r'''
int main() {
  int zoom;size_t count;double tolerance;
  while(std::cin>>zoom>>tolerance>>count) {
    if(zoom<4||zoom>13||count<4||count>10000||!std::isfinite(tolerance)||tolerance<0)return 2;
    drawvec input;
    for(size_t i=0;i<count;i++) {long long x,y;if(!(std::cin>>x>>y)||std::abs(x)>(1LL<<29)||std::abs(y)>(1LL<<29))return 2;input.emplace_back(i==0?VT_MOVETO:VT_LINETO,x,y);input.back().necessary=false;}
    input.front().necessary=input.back().necessary=true;
    auto output=impose_tile_boundaries(input,1LL<<(32-zoom));
    douglas_peucker(output,0,output.size(),tolerance,2,4,false);
    std::cout<<'[';bool first=true;
    for(auto point:output)if(point.necessary){if(!first)std::cout<<',';first=false;std::cout<<'['<<(long long)point.x<<','<<(long long)point.y<<']';}
    std::cout<<"]\n";
  }
  return std::cin.eof()?0:2;
}
'''
    generated = destination / 'original.cpp'
    generated.write_text(prefix + '\n'.join(blocks.values()) + driver)
    for name in ['errors.hpp', 'LICENSE.md']:
        shutil.copyfile(source / name, destination / name)
    binary = destination / 'original-polygon-simplifier'
    with (destination / 'compile.log').open('xb') as log:
        subprocess.run(['timeout', '60', 'bash', '-c', 'ulimit -v 2097152; exec g++ -std=c++17 -O2 -ffp-contract=off original.cpp -o original-polygon-simplifier'], cwd=destination, check=True, stdout=log, stderr=subprocess.STDOUT, timeout=65)
    rng = random.Random(90247)
    cases = []
    for zoom in range(args.minimum_zoom, args.maximum_zoom + 1):
        factor = 1 << (24 - zoom)
        for index in range(50):
            count = rng.randrange(5, 45)
            center = (rng.randrange(256), rng.randrange(256))
            radius = rng.randrange(10, 135)
            points = [(round((center[0] + math.cos(i*2*math.pi/count)*(radius+rng.randrange(-3, 4)))*factor),
                       round((center[1] + math.sin(i*2*math.pi/count)*(radius+rng.randrange(-3, 4)))*factor)) for i in range(count)]
            if index % 2:
                points.reverse()
            points.append(points[0])
            cases.append({'id': f'z{zoom}-{index}', 'zoom': zoom, 'factor': factor, 'tolerancePixels': 1/16, 'input': points})
    payload = ''.join(f"{case['zoom']} {case['factor']/16} {len(case['input'])}\n" + ''.join(f'{x} {y}\n' for x, y in case['input']) for case in cases)
    completed = subprocess.run([binary], input=payload, capture_output=True, text=True, timeout=30, check=True)
    lines = completed.stdout.splitlines()
    if len(lines) != len(cases):
        raise ValueError('Original kernel omitted a result')
    for case, line in zip(cases, lines):
        case['expected'] = json.loads(line)
    report = {'formatVersion': 1, 'scope': 'original-integer-boundary-and-dp-kernel-only', 'sourceRevision': revision,
              'sourceSha256': expected, 'extractedSha256': {name: hashlib.sha256(value.encode()).hexdigest() for name, value in blocks.items()},
              'captureSha256': sha(Path(__file__)), 'generatedSha256': sha(generated), 'binarySha256': sha(binary),
              'compiler': subprocess.check_output(['g++', '--version'], text=True), 'seed': 90247,
              'minimumZoom': args.minimum_zoom, 'maximumZoom': args.maximum_zoom, 'cases': cases}
    with gzip.GzipFile(filename=destination / 'polygon-simplification.json.gz', mode='wb', mtime=0) as compressed:
        compressed.write((json.dumps(report, separators=(',', ':'))+'\n').encode())
    print(json.dumps({'cases': len(cases), 'fixture': str(destination / 'polygon-simplification.json.gz')}))


if __name__ == '__main__':
    main()
