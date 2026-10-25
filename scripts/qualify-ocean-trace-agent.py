"""Build/verify a diagnostic-only ocean repair observer without changing profile JARs.

Uses the pinned JDK 25 Class-File API. Run under a 4-GiB aggregate job guard.
An instrumented runtime is a diagnostic, never an unchanged production program.
"""
import argparse
import gzip
import hashlib
import json
import os
import re
from pathlib import Path
import shutil
import subprocess
import zipfile
from lib.java_toolchain import java_executable

ROOT = Path(__file__).resolve().parents[1]


def sha(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def write(path, data):
    path.write_text(json.dumps(data, indent=2)+'\n', encoding='utf-8')


def read(path):
    return json.loads(path.read_text(encoding='utf-8-sig'))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--profile', type=Path, required=True)
    parser.add_argument('--output-directory', type=Path, required=True)
    parser.add_argument('--source-repair', action='store_true', help='Also observe SDK source repair WKB and branch markers')
    parser.add_argument('--layer', choices=['ocean_polygon','builtup_polygon'], default='ocean_polygon')
    parser.add_argument('--maximum-features',type=int,default=4096,help='Bound captured features; ocean remains capped at 4096, built-up at 65536')
    args = parser.parse_args(); work = args.output_directory.resolve(); profile = args.profile.resolve()
    if args.source_repair and args.layer!='ocean_polygon':raise ValueError('Source-repair observer is qualified for ocean only; use layer-boundary tracing for built-up polygons')
    if not 1<=args.maximum_features<=65536 or args.layer=='ocean_polygon' and args.maximum_features>4096:raise ValueError('Invalid layer capture feature budget')
    if work.exists() or work == (ROOT/'test-output').resolve() or not work.is_relative_to((ROOT/'test-output').resolve()):
        raise ValueError('Use fresh generated output')
    sdk = ROOT/'.tools/planetiler/planetiler-d88cf89.jar'; java = Path(java_executable(ROOT))
    if sha(sdk) != '356fcfb2add293c1f6da579b369006f93eeeac3e361dedd98c4f8660e657436e':
        raise ValueError('SDK differs from the qualified version')
    sources = sorted((ROOT/'scripts/diagnostics/java').rglob('*.java'))+[ROOT/'test/tooling/java/diagnostics/OceanTileTraceSmoke.java',ROOT/'test/tooling/java/diagnostics/TraceOutputPathsSmoke.java']
    files = [Path(__file__), ROOT/'scripts/lib/java_toolchain.py', profile, sdk, java, java.with_name('javac.exe'), java.parent.parent/'release',
             ROOT/'config/layer-contract.json', ROOT/'config/source-credits.json', ROOT/'vendor/rbt-schema/import/imposm_base.yml', *sources]
    files += sorted((ROOT/'vendor/rbt-schema/import/osm').glob('*.yml'))
    pins = {str(path): sha(path) for path in files}
    with zipfile.ZipFile(profile) as jar:
        expected = hashlib.sha256(jar.read('org/releasablebasemaptiles/rbt/RbtProfile.class')).hexdigest()
        renderer_sha = hashlib.sha256(jar.read('com/onthegomap/planetiler/render/FeatureRenderer.class')).hexdigest()
        geo_sha = hashlib.sha256(jar.read('com/onthegomap/planetiler/geo/GeoUtils.class')).hexdigest()
    work.mkdir(parents=True); snapshot = work/'source-snapshot'; classes = work/'classes'; classes.mkdir(); empty = work/'empty-source-path'; empty.mkdir()
    for source in [Path(__file__), ROOT/'scripts/lib/java_toolchain.py', *sources]:
        target = snapshot/source.relative_to(ROOT); target.parent.mkdir(parents=True, exist_ok=True); shutil.copyfile(source, target)
    command = [str(java.with_name('javac.exe')), '--source-path', str(empty), '-implicit:none', '-cp', str(profile)+os.pathsep+str(sdk),
               '-d', str(classes), *map(str, sources)]
    write(work/'compile.command.json', command)
    with (work/'compile.log').open('wb') as log:
        result = subprocess.run(command, cwd=ROOT, stdout=log, stderr=subprocess.STDOUT, timeout=180)
    if result.returncode: raise RuntimeError('Trace compilation failed; inspect compile.log')
    agent = work/'trace-agent.jar'
    with zipfile.ZipFile(agent, 'w') as archive:
        premain = 'OceanSourceRepairAgent' if args.source_repair else 'OceanTileTraceAgent'
        entries = {'META-INF/MANIFEST.MF': ('Manifest-Version: 1.0\nPremain-Class: org.releasablebasemaptiles.diagnostics.'+premain+'\n\n').encode()}
        entries.update({p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')})
        for name, value in sorted(entries.items()):
            info = zipfile.ZipInfo(name, (2026, 10, 24, 0, 0, 0)); info.compress_type = zipfile.ZIP_DEFLATED; archive.writestr(info, value)
    config = work/'smoke.config.json'
    configuration = dict(directory=str(work/'smoke-captures'), expectedProfileClassSha256=expected, tiles=[[5, 17, 9]],layer=args.layer,maximumFeatures=args.maximum_features)
    if args.source_repair:
        configuration.update(sourceDirectory=str(work/'smoke-source-captures'), expectedRendererClassSha256=renderer_sha, expectedGeoUtilsClassSha256=geo_sha)
    write(config, configuration)
    base = [str(java), '-Xmx1g', '-Xverify:all', '--enable-native-access=ALL-UNNAMED', '-cp', os.pathsep.join(map(str, [profile, sdk, agent]))]
    path_command=base+['org.releasablebasemaptiles.diagnostics.TraceOutputPathsSmoke',str(work)]
    write(work/'path-controls.command.json',path_command)
    result=subprocess.run(path_command,cwd=ROOT,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=60)
    (work/'path-controls.log').write_bytes(result.stdout)
    if result.returncode or b'PATH_CONTROLS aliases=2 rejected=5' not in result.stdout:raise ValueError('Agent output path controls failed')
    main_class = 'org.releasablebasemaptiles.diagnostics.OceanTileTraceSmoke'
    main_args = [main_class, '--renderer'] if args.source_repair else [main_class]
    main_args.append('--layer='+args.layer)
    commands = [base+main_args, base+['-javaagent:'+str(agent)+'='+str(config), *main_args]]; outputs = []
    for index, command in enumerate(commands):
        result = subprocess.run(command, cwd=ROOT, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=60)
        (work/f'smoke-{index}.log').write_bytes(result.stdout)
        if result.returncode: raise RuntimeError('Trace smoke failed; inspect smoke log')
        plain = re.sub(r'\x1b\[[0-?]*[ -/]*[@-~]', '', result.stdout.decode('utf-8', errors='replace'))
        outputs.append([line for line in plain.splitlines() if line.startswith(('SMOKE ', 'SOURCE_SMOKE '))])
        if len(outputs[-1]) != (2 if args.source_repair else 1): raise ValueError('Smoke output missing')
    if outputs[0] != outputs[1]: raise ValueError('Tracing changes smoke result IDs/commands/attributes')
    summary = read(work/'smoke-captures/summary.json')
    if summary['status'] != 'complete': raise ValueError('Instrumentation/capture incomplete')
    stages = [json.loads(gzip.decompress((work/f'smoke-captures/5-17-9-{stage}.json.gz').read_bytes())) for stage in ['pre', 'post']]
    if [len(item['features']) for item in stages] != [2, 1]: raise ValueError('Capture does not surround polygon repair')
    source_summary = read(work/'smoke-source-captures/summary.json') if args.source_repair else None
    if args.source_repair and source_summary['status'] != 'complete': raise ValueError('SDK renderer/repair observer incomplete')
    negative = work/'rejected.config.json'
    rejected_configuration = dict(configuration, directory=str(work/'rejected-captures'), expectedProfileClassSha256='0'*64)
    if args.source_repair: rejected_configuration['sourceDirectory'] = str(work/'rejected-source-captures')
    write(negative, rejected_configuration)
    command = base+['-javaagent:'+str(agent)+'='+str(negative), *main_args]; commands.append(command)
    result = subprocess.run(command, cwd=ROOT, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=60); (work/'negative.log').write_bytes(result.stdout)
    rejected = read(work/'rejected-captures/summary.json')
    if result.returncode or rejected['status'] != 'failed-or-incomplete' or rejected['instrumentationMatched'] or rejected['failures'] < 1:
        raise ValueError('Wrong profile class was not rejected by the diagnostic proof')
    rejected_sdk = {}
    if args.source_repair:
        for kind, field in [('renderer', 'expectedRendererClassSha256'), ('geo', 'expectedGeoUtilsClassSha256')]:
            sdk_negative = work/f'rejected-sdk-{kind}.config.json'
            sdk_configuration = dict(configuration, directory=str(work/f'rejected-sdk-{kind}-layer-captures'),
                                     sourceDirectory=str(work/f'rejected-sdk-{kind}-source-captures'))
            sdk_configuration[field] = '0'*64; write(sdk_negative, sdk_configuration)
            command = base+['-javaagent:'+str(agent)+'='+str(sdk_negative), *main_args]; commands.append(command)
            result = subprocess.run(command, cwd=ROOT, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=60)
            (work/f'negative-sdk-{kind}.log').write_bytes(result.stdout)
            rejected_sdk[kind] = read(work/f'rejected-sdk-{kind}-source-captures/summary.json')
            if result.returncode or rejected_sdk[kind]['status'] != 'failed-or-incomplete' or rejected_sdk[kind][kind+'Matched'] or rejected_sdk[kind]['failures'] < 1:
                raise ValueError('Wrong SDK class was not rejected by the source diagnostic proof')
    if any(sha(Path(path)) != value for path, value in pins.items()): raise ValueError('Qualification input changed')
    write(work/'qualification.json', dict(status='pinned-repair-boundary-observer-smoke-pass', productionProfileModified=False,
          profileSha256=sha(profile), expectedProfileClassSha256=expected, agentSha256=sha(agent), sourcePins=pins,
          commands=commands, output=outputs[0], featureCountsBeforeAfter=[2, 1], trace=summary, sourceRepairTrace=source_summary, wrongClassNegative=rejected,
          wrongSdkClassNegatives=rejected_sdk,observedLayer=args.layer,
          scope='Diagnostic runtime transformation only; verifier and exact repaired smoke IDs/commands/attributes pass. Real-data observer timing/allocation effects remain possible; no release/parity approval.'))
    print('Trace observer qualification passed', sha(agent), flush=True)


if __name__ == '__main__': main()
