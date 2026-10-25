"""Qualify the opt-in mmap registry overlay in a fresh isolated profile (4 GiB job).

Does not replace target/ or historical frozen profiles. The base profile must
already contain the qualified precision/SDK overlay. A passing suite is not
real-data conservation, performance or planet-capacity acceptance.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import time
import zipfile
import shutil
from lib.java_toolchain_portable import java_executable

ROOT = Path(__file__).resolve().parents[1]


def sha(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output-directory', type=Path, required=True)
    parser.add_argument('--base-profile', type=Path, required=True)
    parser.add_argument('--minimum-tests', type=int, default=290)
    parser.add_argument('--refresh-renderer-overlay', action='store_true', help='Generate and compile the current pinned FeatureRenderer hook in this isolated profile')
    parser.add_argument('--refresh-vector-tile-overlay', action='store_true', help='Generate and compile the current pinned VectorTile overlay in this isolated profile')
    args = parser.parse_args(); output = args.output_directory.resolve(); base = args.base_profile.resolve()
    if output.exists() or not output.is_relative_to((ROOT/'test-output').resolve()) or args.minimum_tests < 200:
        raise ValueError('Use fresh test-output directory and at least 200 required tests')
    sdk = ROOT/'.tools/planetiler/planetiler-d88cf89.jar'; java = java_executable(ROOT)
    if sha(sdk) != '356fcfb2add293c1f6da579b369006f93eeeac3e361dedd98c4f8660e657436e':
        raise ValueError('SDK differs from the qualified version')
    main_sources = sorted((ROOT/'src/main/java').rglob('*.java'))
    preparation = None
    overlay_inputs = []
    if args.refresh_renderer_overlay or args.refresh_vector_tile_overlay:
        output.mkdir(parents=True)
        command = ['powershell.exe', '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', str(ROOT/'scripts/Prepare-PlanetilerPatch.ps1'), '-OutputDirectory', str(output/'renderer-overlay-sources')]
        with (output/'renderer-overlay-prepare.log').open('xb') as log:
            subprocess.run(command, cwd=ROOT, check=True, stdout=log, stderr=subprocess.STDOUT, timeout=60)
        selected=[]
        if args.refresh_renderer_overlay:selected.append('render/FeatureRenderer.java')
        if args.refresh_vector_tile_overlay:selected.append('VectorTile.java')
        main_sources.extend(output/'renderer-overlay-sources/com/onthegomap/planetiler'/name for name in selected)
        provenance = ROOT/'vendor/planetiler-provenance.json'
        overlay_inputs = [ROOT/'scripts/Prepare-PlanetilerPatch.ps1', provenance, *[ROOT/'vendor/planetiler'/item['path'] for item in json.loads(provenance.read_text(encoding='utf-8'))['files']]]
        preparation = {'command': command, 'selectedSources': selected, 'scope': 'Only selected pinned SDK overlays refreshed; remaining qualified SDK overlay retained from base artifact'}
    if not output.exists():output.mkdir(parents=True)
    mmap_source = output/'mmap-overlay-sources'
    mmap_command = [os.sys.executable, str(ROOT/'scripts/prepare-mmap-registry-overlay-v1.py'), '--output-directory', str(mmap_source)]
    with (output/'mmap-overlay-prepare.log').open('xb') as log:
        subprocess.run(mmap_command, cwd=ROOT, check=True, stdout=log, stderr=subprocess.STDOUT, timeout=60)
    main_sources.append(mmap_source/'com/onthegomap/planetiler/util/ByteBufferUtil.java')
    overlay_inputs.extend([ROOT/'scripts/prepare-mmap-registry-overlay-v1.py', mmap_source/'provenance.json'])
    test_sources = sorted((ROOT/'src/test/java').rglob('*.java'))+[ROOT/'test/tooling/java/ParallelStageSuite.java']
    junit = sorted(p for p in (ROOT/'.tools/maven-repository').rglob('*.jar')
                   if ('junit' in str(p) and '6.0.0' in str(p)) or 'opentest4j' in str(p) or 'apiguardian' in str(p))
    resources = [p for folder in ['src/main/resources', 'src/test/resources'] for p in (ROOT/folder).rglob('*') if p.is_file()]
    auxiliary = sorted(p for folder in ['config', 'vendor/rbt-schema/import/osm'] for p in (ROOT/folder).rglob('*') if p.is_file())
    auxiliary += sorted((ROOT/'scripts').rglob('*.py'))
    auxiliary += sorted(p for folder in ['native', 'vendor/wagyu'] for p in (ROOT/folder).rglob('*') if p.is_file())
    auxiliary += [ROOT/'vendor/wagyu-provenance.json', ROOT/'.tools/wagyu-kernel-v1/wagyu.dll']
    auxiliary += [p for name in ['python.exe', 'python3.dll', 'python312.dll', 'Library/bin/geos_c.dll', 'Library/bin/geos.dll'] if (p := ROOT/'.tools/geo'/name).is_file()]
    inputs = [Path(__file__), ROOT/'scripts/lib/java_toolchain_portable.py', base, sdk, java, java.with_name('javac.exe' if os.name=='nt' else 'javac'),
              ROOT/'scripts/geometry-kernel-worker.py', ROOT/'scripts/landcover-union-worker.py', ROOT/'scripts/lib/native_memory.py',
              *main_sources, *test_sources, *junit, *resources, *auxiliary, *overlay_inputs]
    pins = {str(p): sha(p) for p in inputs}
    if not output.exists():
        output.mkdir(parents=True)
    snapshot = {}
    for name, digest in pins.items():
        path = Path(name)
        if not path.is_relative_to(ROOT) or path.relative_to(ROOT).parts[0] in ['.tools', 'test-output']:
            continue
        target = output/'source-snapshot'/path.relative_to(ROOT); target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(path, target)
        if sha(target) != digest:
            raise ValueError('Source snapshot differs: '+str(path))
        snapshot[name] = {'path': str(target.relative_to(output)), 'sha256': digest}
    classes = output/'classes'; tests = output/'test-classes'; classes.mkdir(); tests.mkdir()
    compile_base = [str(java.with_name('javac.exe' if os.name=='nt' else 'javac')), '-J-Xmx512m', '-J-XX:ActiveProcessorCount=4', '--source-path', str(output/'empty-source-path'), '-implicit:none']
    main_cp = os.pathsep.join(map(str, [base, sdk])); cp = os.pathsep.join(map(str, [classes, base, sdk, *junit]))
    commands = [compile_base+['-cp', main_cp, '-d', str(classes), *map(str, main_sources)],
                compile_base+['-cp', cp, '-d', str(tests), *map(str, test_sources)],
                [str(java), '-Xmx2g', '-XX:ActiveProcessorCount=4', '--enable-native-access=ALL-UNNAMED', '-cp',
                 os.pathsep.join([str(tests), cp, str(ROOT/'src/main/resources'), str(ROOT/'src/test/resources')]),
                 'ParallelStageSuite', str(tests), str(args.minimum_tests)]]
    environment = {k:v for k,v in os.environ.items() if not k.startswith('RBT_MMAP_REGISTRY_V1_')}; environment['PATH'] = str(ROOT/'.tools/geo/Library/bin')+os.pathsep+environment['PATH']
    report = {'status': 'running', 'mmapOverlayPreparation': {'command': mmap_command, 'defaultEnabled': False}, 'sourcePins': pins, 'sourceSnapshot': snapshot, 'commands': commands, 'stages': [], 'rendererOverlayPreparation': preparation}
    record = output/'qualification.json'; record.write_text(json.dumps(report, indent=2)+'\n', encoding='utf-8')
    for name, command in zip(['main-compile', 'test-compile', 'junit'], commands):
        started = time.monotonic()
        with (output/(name+'.log')).open('wb') as log:
            result = subprocess.run(command, cwd=ROOT, env=environment, stdout=log, stderr=subprocess.STDOUT, timeout=600)
        report['stages'].append({'name': name, 'exitCode': result.returncode, 'seconds': time.monotonic()-started})
        if result.returncode:
            report['status'] = 'failed'; record.write_text(json.dumps(report, indent=2)+'\n', encoding='utf-8')
            raise RuntimeError(name+' failed; inspect '+str(output/(name+'.log')))
        print(name+' passed', flush=True)
    if any(sha(Path(path)) != digest for path, digest in pins.items()):
        raise ValueError('Qualification input changed')
    updates = {str(p.relative_to(classes)).replace('\\', '/'): p.read_bytes() for p in classes.rglob('*.class')}
    # Isolated overlays must carry their current notices/resources too. The
    # frozen base is not assumed to include newly added upstream license files.
    main_resources = ROOT/'src/main/resources'
    updates.update({str(p.relative_to(main_resources)).replace('\\', '/'): p.read_bytes()
                    for p in main_resources.rglob('*') if p.is_file()})
    with zipfile.ZipFile(base) as original:
        contents = {name: original.read(name) for name in original.namelist()}
    changed = sorted(name for name, value in updates.items() if contents.get(name) != value); contents.update(updates)
    artifact = output/'profile.jar'
    with zipfile.ZipFile(artifact, 'w', compression=zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
        for name, value in sorted(contents.items()):
            info = zipfile.ZipInfo(name, (2026, 10, 24, 0, 0, 0)); info.compress_type = zipfile.ZIP_DEFLATED
            archive.writestr(info, value)
    report.update(status='suite-pass-real-data-unqualified', profileSha256=sha(artifact), profileBytes=artifact.stat().st_size,
                  changedEntries=changed, baseProfileSha256=sha(base))
    record.write_text(json.dumps(report, indent=2)+'\n', encoding='utf-8'); print(report['profileSha256'], flush=True)


if __name__ == '__main__':
    main()
