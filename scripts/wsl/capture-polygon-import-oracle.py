"""Capture original integer polygon import rotation and Hilbert index kernels.

Use the pinned export runtime, an ordinary Linux user and a fresh ext4 directory.
This is an independent component oracle, not a replacement for original exports.
"""
import argparse
import gzip
import hashlib
import importlib.util
import json
import math
import os
from pathlib import Path
import random
import shutil
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location('polygon_kernel', ROOT / 'scripts/wsl/capture-polygon-simplification-oracle.py')
helper = importlib.util.module_from_spec(spec)
spec.loader.exec_module(helper)
sha, section = helper.sha, helper.section


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--runtime', type=Path, required=True)
    parser.add_argument('--output-directory', type=Path, required=True)
    args = parser.parse_args()
    source = args.runtime.resolve() / 'source'
    revision = subprocess.check_output(['git', '-C', source, 'rev-parse', 'HEAD'], text=True).strip()
    lock = json.loads((ROOT / 'config/abt-export-tools.json').read_text())
    if sys.platform != 'linux' or os.getuid() == 0 or revision != lock['tippecanoeCommit']:
        raise ValueError('Use the pinned original Linux runtime as an ordinary user')
    subprocess.run(['git', '-C', source, 'diff', '--exit-code'], check=True, capture_output=True, timeout=30)
    expected = {item['path']: item['sha256'] for item in json.loads((ROOT / 'config/tiny-polygon-oracle.json').read_text())['sourceFiles']}
    expected.update({'projection.cpp': 'dc96fe1e617f489cb013cfbd2d6070941e5d5ee54b4e1c9717ff89ce1298193a',
                     'serial.cpp': '85da07960e22346d2f3def7787dbb891a0f21de4d029bfaaf217c47f078e2faf'})
    for name, digest in expected.items():
        if sha(source / name) != digest:
            raise ValueError('Pinned original source differs: ' + name)
    destination = args.output_directory.resolve()
    if (destination.exists() or not destination.is_relative_to(Path.home() / 'rbt-oracle') or str(destination).startswith('/mnt/') or
            subprocess.check_output(['stat', '-f', '-c', '%T', destination.parent], text=True).strip() != 'ext2/ext3' or
            shutil.disk_usage(destination.parent).free < 10*1024**3):
        raise ValueError('Use a fresh ext4 path under ~/rbt-oracle, with ten GiB free')
    destination.mkdir(mode=0o700)
    clip = (source / 'clip.cpp').read_text()
    header = (source / 'geometry.hpp').read_text()
    projection = (source / 'projection.cpp').read_text()
    blocks = {'draw': section(header, 'struct draw {', '\nstruct serial_feature;'),
              'areaScaled': section(clip, 'double get_area_scaled(', '\ndouble get_area('),
              'area': section(clip, 'double get_area(', '\ndouble get_mp_area('),
              'fixPolygon': section(clip, 'drawvec fix_polygon(', '\nbool line_is_too_small('),
              'hilbert': section(projection, 'void hilbert_rot(', '\nvoid decode_hilbert(')}
    prefix = '#include <vector>\n#include <cmath>\n#include <cstdio>\n#include <cstdlib>\n#include <iostream>\n#include "errors.hpp"\n#define VT_MOVETO 1\n#define VT_LINETO 2\n#define VT_CLOSEPATH 7\n'
    driver = r'''
int main() {
  size_t count;
  while(std::cin>>count) {
    if(count>10000)return 2;drawvec input;
    for(size_t i=0;i<count;i++){int operation;long long x,y;if(!(std::cin>>operation>>x>>y)||std::abs(x)>(1LL<<33)||std::abs(y)>(1LL<<33)||(operation!=1&&operation!=2&&operation!=7))return 2;input.emplace_back(operation,x,y);}
    auto output=fix_polygon(input,false,false);
    // The original serial.cpp geometry_scale=0 hash includes the repeated closing vertex.
    size_t selected=0;for(auto point:output)selected+=point.x+point.y;
    if(!output.empty())selected%=output.size();
    unsigned long long index=output.empty()?0:encode_hilbert((unsigned)output[selected].x,(unsigned)output[selected].y);
    std::cout<<"{\"index\":\""<<index<<"\",\"commands\":[";bool first=true;
    for(auto point:output){if(!first)std::cout<<',';first=false;std::cout<<'['<<(int)point.op<<','<<(long long)point.x<<','<<(long long)point.y<<']';}
    std::cout<<"]}\n";
  }
  return std::cin.eof()?0:2;
}
'''
    generated = destination / 'original.cpp'
    generated.write_text(prefix+'\n'.join(blocks.values())+driver)
    for name in ['errors.hpp', 'LICENSE.md']:
        shutil.copyfile(source / name, destination / name)
    with (destination / 'compile.log').open('xb') as log:
        subprocess.run(['timeout', '60', 'bash', '-c', 'ulimit -v 2097152; exec g++ -std=c++17 -O2 -ffp-contract=off original.cpp -o original-polygon-import'], cwd=destination, stdout=log, stderr=subprocess.STDOUT, check=True, timeout=65)
    rng = random.Random(14793)
    cases = [{'id': 'empty', 'input': []}]
    for index in range(50):
        center = (rng.randrange(-1 << 31, 5 << 30), rng.randrange(-1 << 31, 5 << 30))
        count = rng.randrange(5, 45)
        radius = rng.randrange(100, 1 << 23)
        ring = [(round(center[0]+math.cos(i*2*math.pi/count)*(radius+rng.randrange(-20, 21))),
                 round(center[1]+math.sin(i*2*math.pi/count)*(radius+rng.randrange(-20, 21)))) for i in range(count)]
        hole = [(center[0]+x, center[1]+y) for x, y in [(-10, -10), (-10, 10), (10, 10), (10, -10)]]
        other = [(center[0]+radius*2+x, center[1]+y) for x, y in [(0, 0), (10, 0), (10, 10), (0, 10)]]
        for variant in range(4):
            rotated = ring[variant:]+ring[:variant]
            if variant % 2:
                rotated.reverse()
            shifted = hole[variant:]+hole[:variant]
            if variant % 2:
                shifted.reverse()
            cases.append({'id': f'feature-{index}-rotation-{variant}', 'input': [[rotated+[rotated[0]], shifted+[shifted[0]]], [other+[other[0]]]]})
    cases += [{'id': 'symmetric-ties', 'input': [[[[0, 0], [100, 0], [100, 100], [0, 100], [0, 0]]]]},
              {'id': 'collapsed', 'input': [[[[1, 1], [1, 1], [1, 1], [1, 1]]]]}]
    payload = ''
    for case in cases:
        commands = []
        for polygon in case['input']:
            for ring in polygon:
                commands.extend((1 if i == 0 else 2, x, y) for i, (x, y) in enumerate(ring))
            commands.append((7, 0, 0))
        payload += str(len(commands))+'\n'+''.join(f'{op} {x} {y}\n' for op, x, y in commands)
    completed = subprocess.run([destination / 'original-polygon-import'], input=payload, capture_output=True, text=True, check=True, timeout=30)
    lines = completed.stdout.splitlines()
    if len(lines) != len(cases):
        raise ValueError('Original import kernel omitted a case')
    for case, line in zip(cases, lines):
        case['expected'] = json.loads(line)
    for name, digest in expected.items():
        if sha(source / name) != digest:
            raise ValueError('Native source changed during capture')
    report = {'formatVersion': 1, 'scope': 'original-fix-polygon-and-hilbert-component', 'sourceRevision': revision,
              'sourceSha256': expected, 'extractedSha256': {name: hashlib.sha256(value.encode()).hexdigest() for name, value in blocks.items()},
              'captureSha256': sha(Path(__file__)), 'dependencySha256': sha(ROOT / 'scripts/wsl/capture-polygon-simplification-oracle.py'),
              'generatedSha256': sha(generated), 'binarySha256': sha(destination / 'original-polygon-import'),
              'compiler': subprocess.check_output(['g++', '--version'], text=True), 'seed': 14793, 'cases': cases}
    with gzip.GzipFile(filename=destination / 'polygon-import.json.gz', mode='wb', mtime=0) as compressed:
        compressed.write((json.dumps(report, separators=(',', ':'))+'\n').encode())
    print(json.dumps({'cases': len(cases), 'fixture': str(destination / 'polygon-import.json.gz')}))


if __name__ == '__main__':
    main()
