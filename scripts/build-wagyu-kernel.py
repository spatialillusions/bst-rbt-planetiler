"""Build the pinned original military cleanup kernel; run inside an 8-GiB job.

Source and compiler stay in the checkout; compile logs/caches are project outputs.
Use a fresh output directory. Existing installed binaries are never overwritten.
"""
import argparse
from concurrent.futures import ThreadPoolExecutor
import hashlib
import json
import os
from pathlib import Path
import platform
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


def build_linux(work, compiler, compiler_sha, driver, source, config, generated):
    if platform.system() != 'Linux' or platform.machine() != 'x86_64' or sha(compiler) != compiler_sha:
        raise ValueError('Linux x64 and a SHA-256 pinned GCC C++ compiler are required')
    binary = work/'libwagyu.so'
    command = [str(compiler), '-std=c++17', '-O2', '-ffp-contract=off', '-fPIC', '-shared',
               '-fvisibility=hidden', '-Wl,--build-id=none', '-s',
               '-D__declspec(x)=__attribute__((visibility("default")))',
               '-I', str(source), '-I', str(work), str(driver), '-o', str(binary)]
    (work/'compile.command.json').write_text(json.dumps(command, indent=2)+'\n', encoding='utf-8')
    with (work/'compile.log').open('xb') as log:
        subprocess.run(command, cwd=ROOT, stdout=log, stderr=subprocess.STDOUT, timeout=600, check=True)
    header = binary.read_bytes()[:20]
    if header[:6] != b'\x7fELF\x02\x01' or header[18:20] != b'\x3e\x00':
        raise ValueError('Compiler did not produce a Linux x64 shared library')
    lock = {**config, 'platform': 'linux-x86_64', 'library': binary.name,
            'compilerSha256': compiler_sha, 'binarySha256': sha(binary)}
    for certificate in ['LICENSE.md', 'mapbox/LICENSE-wagyu', 'mapbox/LICENSE-geometry.hpp', 'mapbox/LICENSE-variant']:
        shutil.copyfile(source/certificate, work/Path(certificate).name)
    (work/'wagyu.json').write_text(json.dumps(lock, indent=2)+'\n', encoding='utf-8')
    result = {'status': 'complete-pinned-wagyu-linux-build', 'sourceRevision': lock['sourceRevision'],
              'provenanceSha256': lock['provenanceSha256'], 'driverSha256': sha(driver),
              'extractedSha256': sha(generated), 'compilerSha256': compiler_sha, 'binarySha256': lock['binarySha256']}
    (work/'build.json').write_text(json.dumps(result, indent=2)+'\n', encoding='utf-8')
    print(result['status'], lock['binarySha256'], flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output-directory', type=Path, required=True)
    parser.add_argument('--install', action='store_true')
    parser.add_argument('--linux-compiler', type=Path)
    parser.add_argument('--linux-compiler-sha256')
    args = parser.parse_args(); work = args.output_directory.resolve()
    config_path = ROOT/'config/wagyu-kernel.json'
    config = json.loads(config_path.read_text(encoding='utf-8'))
    provenance = ROOT/'vendor/wagyu-provenance.json'; source = ROOT/'vendor/wagyu'
    manifest = json.loads(provenance.read_text(encoding='utf-8'))
    linux = args.linux_compiler is not None
    if linux != (args.linux_compiler_sha256 is not None) or linux and args.install:
        parser.error('Linux builds require both compiler arguments and a fresh output directory')
    work_allowed = work.is_relative_to((ROOT/'test-output').resolve()) or linux and work.is_relative_to(Path('/var/tmp')) and work != Path('/var/tmp')
    if work.exists() or not work_allowed:
        raise ValueError('Use a fresh project output directory')
    if sha(provenance) != config['provenanceSha256'] or manifest['commit'] != config['sourceRevision']:
        raise ValueError('Wagyu provenance differs from lock')
    with ThreadPoolExecutor(max_workers=4) as pool:
        for row, digest in zip(manifest['files'], pool.map(lambda row: sha(source/row['path']), manifest['files'])):
            if digest != row['sha256']:
                raise ValueError('Wagyu source differs: '+row['path'])
    compiler_config = json.loads((ROOT/'config/tiny-polygon-oracle.json').read_text(encoding='utf-8'))['compiler']
    compiler = args.linux_compiler.resolve(strict=True) if linux else ROOT/compiler_config['executable']
    driver = ROOT/'native/wagyu-kernel.cpp'
    if not linux and sha(compiler) != compiler_config['executableSha256'] or sha(driver) != config['driverSha256']:
        raise ValueError('Wagyu compiler or driver differs from lock')
    work.mkdir(parents=True)
    snapshot = work/'source-snapshot'; snapshot.mkdir()
    for path in [Path(__file__), config_path, provenance, driver, ROOT/'config/tiny-polygon-oracle.json']:
        shutil.copyfile(path, snapshot/path.name)
    generated = work/'upstream-cleaning.inc'; generated.write_text(extract(source), encoding='utf-8', newline='\n')
    if sha(generated) != config['extractedSha256']:
        raise ValueError('Extracted Wagyu functions differ from lock')
    if linux:
        build_linux(work, compiler, args.linux_compiler_sha256, driver, source, config, generated)
        return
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
