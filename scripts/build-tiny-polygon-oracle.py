"""Compile the pinned original Tippecanoe reduction functions, not a translated oracle."""
import argparse
import ctypes
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import urllib.request
import zipfile
from lib.owned_process import run

ROOT = Path(__file__).resolve().parents[1]


def sha(path):
    digest = hashlib.sha256()
    with path.open('rb') as stream:
        for block in iter(lambda: stream.read(1024**2), b''):
            digest.update(block)
    return digest.hexdigest()


def extract_blocks(source, geometry):
    # Boundaries and resulting bytes are separately pinned, so an upstream
    # refactor cannot silently select a different function with the same name.
    def block(start, end):
        offset = source.index(start)
        return source[offset:source.index(end, offset)]
    return {
        'get_area_scaled': block('double get_area_scaled(', '\ndouble get_area('),
        'get_area': block('double get_area(', '\ndouble get_mp_area('),
        'reduce_tiny_poly': block('drawvec reduce_tiny_poly(', '\n/* pnpoly:'),
        'draw': geometry[geometry.index('struct draw {'):geometry.index('typedef std::vector<draw> drawvec;') + len('typedef std::vector<draw> drawvec;')],
    }


def download(url, destination, expected, maximum):
    if destination.exists():
        if sha(destination) != expected:
            raise ValueError('Cached oracle source/tool identity differs: ' + str(destination))
        return
    destination.parent.mkdir(parents=True, exist_ok=True)
    partial = destination.with_suffix(destination.suffix + '.partial')
    with urllib.request.urlopen(url, timeout=60) as source, partial.open('xb') as output:
        size = 0
        while block := source.read(1024**2):
            size += len(block)
            if size > maximum:
                raise ValueError('Oracle download exceeds its size limit')
            output.write(block)
    if sha(partial) != expected:
        raise ValueError('Downloaded oracle source/tool checksum mismatch')
    partial.rename(destination)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output-directory', type=Path, default=Path('test-output/oracles/tiny-polygon-v1'))
    parser.add_argument('--download', action='store_true', help='Fetch missing checksum-pinned sources/compiler')
    args = parser.parse_args()
    if os.name != 'nt':
        raise ValueError('This compiler lock currently targets Windows x86_64')
    config_path = ROOT / 'config/tiny-polygon-oracle.json'
    config = json.loads(config_path.read_text(encoding='utf-8'))
    base = ROOT / config['oracleDirectory']
    source_directory = base / 'source'
    for entry in config['sourceFiles']:
        path = source_directory / entry['path']
        if args.download:
            download(entry['url'], path, entry['sha256'], 2 * 1024**2)
        if not path.is_file() or sha(path) != entry['sha256']:
            raise ValueError('Initialize checksum-pinned sources with --download: ' + str(path))
    compiler = ROOT / config['compiler']['executable']
    if not compiler.is_file() and args.download:
        archive = ROOT / '.tools/downloads' / ('zig-' + config['compiler']['version'] + '-windows.zip')
        download(config['compiler']['archiveUrl'], archive, config['compiler']['archiveSha256'], 200 * 1024**2)
        target = compiler.parent.parent
        if target.exists():
            raise ValueError('Compiler destination is partial/existing; preserve it and investigate')
        target.mkdir(parents=True)
        with zipfile.ZipFile(archive) as compressed:
            for entry in compressed.infolist():
                if not (target / entry.filename).resolve().is_relative_to(target.resolve()):
                    raise ValueError('Compiler archive member escapes its tool directory')
            compressed.extractall(target)
    if not compiler.is_file() or sha(compiler) != config['compiler']['executableSha256']:
        raise ValueError('Pinned standalone compiler is absent or changed; use --download')
    version = subprocess.check_output([compiler, 'version'], text=True).strip()
    if version != config['compiler']['version']:
        raise ValueError('Unexpected oracle compiler version')
    output = args.output_directory.resolve()
    if not output.is_relative_to((ROOT / 'test-output').resolve()) or output.exists():
        raise ValueError('Oracle output directory must be fresh under test-output')
    output.mkdir(parents=True)
    source = (source_directory / 'clip.cpp').read_text(encoding='utf-8')
    geometry = (source_directory / 'geometry.hpp').read_text(encoding='utf-8')
    blocks = extract_blocks(source, geometry)
    if {key: hashlib.sha256(value.encode()).hexdigest() for key, value in blocks.items()} != config['extractedSha256']:
        raise ValueError('Original oracle extraction boundaries/bytes changed')
    definitions = geometry[geometry.index('#define VT_POINT'):geometry.index('// The bitfield')]
    (output / 'upstream-reduction.inc').write_text(definitions + blocks['draw'] + '\n' + blocks['get_area_scaled'] + '\n' + blocks['get_area'] + '\n' + blocks['reduce_tiny_poly'], encoding='utf-8')
    driver = ROOT / 'test/oracles/tippecanoe/reduction-driver.cpp'
    for name in ('errors.hpp', 'LICENSE.md'):
        shutil.copyfile(source_directory / name, output / name)
    shutil.copyfile(driver, output / 'reduction-driver.cpp')
    # Bound only this builder and its children to two logical CPUs. Existing
    # native/global processes keep their original affinity and configuration.
    kernel = ctypes.WinDLL('kernel32', use_last_error=True)
    kernel.GetCurrentProcess.restype = ctypes.c_void_p
    kernel.SetProcessAffinityMask.argtypes = [ctypes.c_void_p, ctypes.c_size_t]
    kernel.SetProcessAffinityMask.restype = ctypes.c_int
    affinity = (1 << min(2, os.cpu_count() or 1)) - 1
    if not kernel.SetProcessAffinityMask(kernel.GetCurrentProcess(), affinity):
        raise ctypes.WinError(ctypes.get_last_error())
    environment = os.environ.copy()
    environment['ZIG_GLOBAL_CACHE_DIR'] = str(output / 'zig-global-cache')
    environment['ZIG_LOCAL_CACHE_DIR'] = str(output / 'zig-local-cache')
    executable = output / 'tiny-polygon-oracle.exe'
    command = [compiler, 'c++', '-target', config['compiler']['target'], '-std=c++17', '-O2', '-ffp-contract=off', '-I', output, output / 'reduction-driver.cpp', '-o', executable]
    initial = {str(path): sha(path) for path in [Path(__file__), config_path, driver, compiler] + [source_directory / entry['path'] for entry in config['sourceFiles']]}

    def guard():
        if shutil.disk_usage(output).free < 64 * 1024**3:
            raise RuntimeError('Oracle compiler exhausted free-space reserve')
        size = 0
        for path in output.rglob('*'):
            try:
                if path.is_file():
                    size += path.stat().st_size
            except FileNotFoundError:
                pass  # Compiler cache temporary files can disappear during a sample.
        if size > 2 * 1024**3:
            raise RuntimeError('Oracle compiler scratch exceeds two GiB')

    run(command, output, 'compile', environment, guard, ROOT)
    if any(sha(Path(path)) != digest for path, digest in initial.items()):
        raise ValueError('Oracle code/source/compiler changed during build')
    receipt = {'status': 'complete', 'scope': config['scope'], 'tippecanoeCommit': config['tippecanoeCommit'],
               'pins': initial, 'extractedSha256': config['extractedSha256'], 'compilerVersion': version,
               'compilerAffinityMask': affinity, 'command': [str(part) for part in command],
               'executable': str(executable), 'executableSha256': sha(executable),
               'generatedSourceSha256': sha(output / 'upstream-reduction.inc')}
    (output / 'oracle.json').write_text(json.dumps(receipt, indent=2) + '\n', encoding='utf-8')
    print(json.dumps(receipt, indent=2), flush=True)


if __name__ == '__main__':
    main()
