"""Build the pinned original military cleanup DLL; run inside an 8-GiB job.

Source and compiler stay in the checkout; compile logs/caches are project outputs.
Use a fresh output directory. Existing installed binaries are never overwritten.
"""
import argparse
from concurrent.futures import ThreadPoolExecutor
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess

ROOT = Path(__file__).resolve().parents[1]


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def extract(source):
    clip = (source/'clip.cpp').read_text(encoding='utf-8')
    header = (source/'geometry.hpp').read_text(encoding='utf-8')
    def block(start, end):
        begin = clip.index(start)
        return clip[begin:clip.index(end, begin)]
    blocks = [header[header.index('struct draw {'):header.index('typedef std::vector<draw> drawvec;')+len('typedef std::vector<draw> drawvec;')],
              block('double get_area_scaled(', '\ndouble get_area('), block('double get_area(', '\ndouble get_mp_area('),
              block('drawvec remove_noop(', '\ndouble get_area_scaled('),
              block('static void decode_clipped(', '\ndrawvec clean_or_clip_poly('),
              block('drawvec clean_or_clip_poly(', '\ndrawvec clip_poly_poly('),
              clip[clip.index('void coalesce_polygon('):]]
    text = header[header.index('#define VT_POINT'):header.index('// The bitfield')]+'\n'+'\n'.join(blocks)
    # Error handling only: the upstream Linux fatal-error branch assumes /tmp
    # exists. Return the error through the C ABI; the worker records input SHA
    # and Java captures the complete failed WKB. No successful geometry changes.
    start = text.index('\t\t} catch (std::runtime_error &e) {')
    end = text.index('\n\t\tif (scale != 1)', start)
    text = text[:start]+'\t\t} catch (std::runtime_error &e) { throw; }\n'+text[end:]
    return text


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output-directory', type=Path, required=True)
    parser.add_argument('--install', action='store_true')
    args = parser.parse_args(); work = args.output_directory.resolve()
    config_path = ROOT/'config/wagyu-kernel.json'
    config = json.loads(config_path.read_text(encoding='utf-8'))
    provenance = ROOT/'vendor/wagyu-provenance.json'; source = ROOT/'vendor/wagyu'
    manifest = json.loads(provenance.read_text(encoding='utf-8'))
    if work.exists() or not work.is_relative_to((ROOT/'test-output').resolve()):
        raise ValueError('Use a fresh project output directory')
    if sha(provenance) != config['provenanceSha256'] or manifest['commit'] != config['sourceRevision']:
        raise ValueError('Wagyu provenance differs from lock')
    with ThreadPoolExecutor(max_workers=4) as pool:
        for row, digest in zip(manifest['files'], pool.map(lambda row: sha(source/row['path']), manifest['files'])):
            if digest != row['sha256']:
                raise ValueError('Wagyu source differs: '+row['path'])
    compiler_config = json.loads((ROOT/'config/tiny-polygon-oracle.json').read_text(encoding='utf-8'))['compiler']
    compiler = ROOT/compiler_config['executable']; driver = ROOT/'native/wagyu-kernel.cpp'
    if sha(compiler) != compiler_config['executableSha256'] or sha(driver) != config['driverSha256']:
        raise ValueError('Wagyu compiler or driver differs from lock')
    work.mkdir(parents=True)
    snapshot = work/'source-snapshot'; snapshot.mkdir()
    for path in [Path(__file__), config_path, provenance, driver, ROOT/'config/tiny-polygon-oracle.json']:
        shutil.copyfile(path, snapshot/path.name)
    generated = work/'upstream-cleaning.inc'; generated.write_text(extract(source), encoding='utf-8', newline='\n')
    if sha(generated) != config['extractedSha256']:
        raise ValueError('Extracted Wagyu functions differ from lock')
    command = [str(compiler), 'c++', '-target', compiler_config['target'], '-std=c++17', '-O2', '-ffp-contract=off',
               '-shared', '-s', '-I', str(source), '-I', str(work), str(driver), '-o', str(work/'wagyu.dll')]
    environment = os.environ.copy()
    environment.update(ZIG_GLOBAL_CACHE_DIR=str(work/'zig-global-cache'), ZIG_LOCAL_CACHE_DIR=str(work/'zig-local-cache'))
    (work/'compile.command.json').write_text(json.dumps(command, indent=2)+'\n', encoding='utf-8')
    with (work/'compile.log').open('xb') as log:
        subprocess.run(command, cwd=ROOT, env=environment, stdout=log, stderr=subprocess.STDOUT, timeout=600, check=True)
    binary_sha = sha(work/'wagyu.dll')
    if (work/'wagyu.dll').read_bytes()[:2] != b'MZ':
        raise ValueError('Compiler did not produce a Windows DLL')
    if config.get('binarySha256') and binary_sha != config['binarySha256']:
        raise ValueError('Compiled Wagyu binary differs from qualified lock')
    result = {'status': 'complete-pinned-wagyu-dll-build', 'sourceRevision': manifest['commit'],
              'configSha256': sha(config_path), 'provenanceSha256': sha(provenance), 'driverSha256': sha(driver),
              'extractedSha256': sha(generated), 'compilerSha256': sha(compiler), 'binarySha256': binary_sha,
              'errorHandlingOnlyAdaptation': 'Replace Linux /tmp fatal-log branch with rethrow through C ABI',
              'installed': False}
    if args.install:
        if not config.get('binarySha256'):
            raise ValueError('Qualify and pin binary before installation')
        installed = (ROOT/config['library']).resolve()
        if not installed.is_relative_to((ROOT/'.tools').resolve()) or installed.parent.exists():
            raise ValueError('Use fresh locked .tools library namespace')
        installed.parent.mkdir(parents=True)
        shutil.copyfile(work/'wagyu.dll', installed)
        for name in ['LICENSE.md', 'mapbox/LICENSE-wagyu', 'mapbox/LICENSE-geometry.hpp', 'mapbox/LICENSE-variant']:
            if (source/name).exists(): shutil.copyfile(source/name, installed.parent/Path(name).name)
        result['installed'] = True
    (work/'build.json').write_text(json.dumps(result, indent=2)+'\n', encoding='utf-8')
    print(result['status'], binary_sha, flush=True)


if __name__ == '__main__':
    main()
