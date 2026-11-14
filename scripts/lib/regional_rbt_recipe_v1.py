"""Construct explicitly regional or planet family commands without execution.

The integration controller owns admission, immutable bindings, actual process
receipts and terminal cleanup. A recipe is not runtime or release acceptance.
"""
import re
from pathlib import Path
from lib.rbt_scope_v1 import scope as recipe_scope,REGIONAL_LIMITS,PLANET_LIMITS,WORLD_ARGUMENT

GIB = 1024 ** 3
FAMILIES = ('core', 'cemeteries', 'landcover', 'buildings')
OWNERS = {
    'cemeteries': {'cemetery_polygon', 'cemetery_label'},
    'landcover': {'landcover_polygon', 'landcover_label'},
    'buildings': {'building_polygon'},
}
SDK_SHA = '356fcfb2add293c1f6da579b369006f93eeeac3e361dedd98c4f8660e657436e'
OBSERVER_SHA = 'f43a1c2ab31f2f86438e7b4ffc07fe4da2368b696a75da03a1b6a07266b1bf68'
RECEIPT_POLICY_SHA = 'c7e53429926e9905178624f11ee255e1156632717ca3c52a851abcea753b65a9'
SELECTED = {
    'core': '3d63bad9968df7dbeb8001009b32d450fca64dac2f364ced422b450c1905453d',
    'cemeteries': '3d63bad9968df7dbeb8001009b32d450fca64dac2f364ced422b450c1905453d',
    'landcover': '3d63bad9968df7dbeb8001009b32d450fca64dac2f364ced422b450c1905453d',
    # Qualified legacy-59 regional GeoJSON source selection and raw-store registration.
    'buildings': '11122a07a12f52c1673c1e3ec08da0488896334e7a471f012b9f595edf73993c',
}
TOKENS = {'regional_pbf', 'regional_pbf_sha256', 'planet_sha256',
          'region_bounds', 'overture_manifest', 'planetiler_context', 'run_dir'}


def pin(row):
    if (not isinstance(row, dict) or not isinstance(row.get('path'), str)
            or not row['path'] or '{' in row['path'] or '}' in row['path']
            or type(row.get('size')) is not int or row['size'] <= 0
            or not re.fullmatch('[0-9a-f]{64}', row.get('sha256', ''))):
        raise ValueError('Exact fixed path/positive size/SHA pin required')
    if not Path(row['path']).is_absolute():
        raise ValueError('Executable/resource pins must be absolute')
    return {key: row[key] for key in ('path', 'size', 'sha256')}


def layer_owners(contract):
    layers = [row['id'] for row in contract['layers']]
    if len(layers) != 59 or len(set(layers)) != 59:
        raise ValueError('Complete unique 59-layer contract required')
    excluded = set().union(*OWNERS.values())
    if not excluded <= set(layers):
        raise ValueError('Independent family layers absent from contract')
    return {'core': set(layers) - excluded, **OWNERS}


def create(configuration, contract):
    """Return a complete command graph; do not read/hash source payloads."""
    scope=recipe_scope(configuration);planet=scope=='planet'
    run_id = configuration['run_id']
    if not re.fullmatch('[A-Za-z0-9][A-Za-z0-9_-]{0,95}', run_id):
        raise ValueError('Portable fresh run ID required')
    tools = {name: pin(configuration['tools'][name]) for name in ('python', 'java', 'node', 'sdk')}
    if tools['sdk']['sha256'] != SDK_SHA:
        raise ValueError('Selected SDK differs from qualified profile ABI')
    profiles = {name: pin(configuration['profiles'][name]) for name in FAMILIES}
    if any(profiles[name]['sha256'] != SELECTED[name] for name in FAMILIES):
        raise ValueError('Family profile selection requires explicit new qualification')
    observer = pin(configuration['native_boundary_observer'])
    policy = pin(configuration['native_receipt_policy'])
    if observer['sha256'] != OBSERVER_SHA or policy['sha256'] != RECEIPT_POLICY_SHA:
        raise ValueError('Qualified unchanged native receipt implementation required')
    auxiliary_baseline = pin(configuration['prepared_auxiliary_baseline'])
    parent_receipt=pin(configuration['parent_planet_receipt']) if planet else None
    preparation=pin(configuration['fresh_preparation']) if planet else None
    limits = configuration['limits']
    expected_limits = PLANET_LIMITS if planet else REGIONAL_LIMITS
    if limits != expected_limits:
        raise ValueError('Reconcile changed ceilings with complete pipeline resource plan')
    node_base = Path(configuration['node_root_base'])
    if not node_base.is_absolute() or str(node_base) == node_base.anchor:
        raise ValueError('Explicit owned node-scratch parent required')
    repository = Path(configuration['repository'])
    if not repository.is_absolute():
        raise ValueError('Absolute maintained source repository required')
    generated_owner=Path(configuration.get('generated_owner_directory',repository/'test-output')).resolve()
    if not generated_owner.is_absolute() or generated_owner==Path(generated_owner.anchor):
        raise ValueError('Explicit non-volume generated owner required')
    generated_base = Path(configuration['generated_root_base'])
    if (not generated_base.is_absolute()
            or not generated_base.resolve().is_relative_to(generated_owner)):
        raise ValueError('Legacy native ABI requires a declared physical generated root under repository test-output')
    owners = layer_owners(contract)
    generated_scope = generated_base / run_id
    root = str(generated_scope/'rbt').replace('\\', '/')
    observer_copy = root + '/landcover/native-support/native_receipt_publication_worker.py'
    node_root = str(node_base / run_id).replace('\\', '/')
    script = str(repository / 'scripts/regional-rbt-v1.py')
    source_guard = [tools['python']['path'], '-X', 'utf8', '-B', script]
    common = [
        '--osm-path={planet_pbf}' if planet else '--osm-path={regional_pbf}',
        '--bounds='+WORLD_ARGUMENT if planet else '--bounds={region_bounds}', '--maxzoom=13',
        '--threads=20' if planet else '--threads=8', '--join-threads=8' if planet else '--join-threads=4',
        '--finish-render-threads=8' if planet else '--finish-render-threads=4',
        '--geometry-native-workers=2', '--geometry-job-memory-mib='+str(limits['memory_mib']),
        '--nodemap-type=sparsearray', '--nodemap-storage=mmap',
        '--free-osm-after-read=false', '--node-coordinates=imposm',
        '--jts-graph-keys=uniform', '--line-order=tippecanoe', '--point-order=tippecanoe',
        '--geometry-python=' + configuration['geometry_python'],
    ]
    native_options = {
        'core': ['--minzoom=0', '--tag-compatibility=reference-2026-09',
                 '--multipolygon-segments=imposm-recovery', '--water-union=geos-oversized',
                 '--water-union-threads=4', '--max-cluster-vertices=10000000',
                 '--geometry-native-max-vertices=2000000', '--max-join-records=500000000' if planet else '--max-join-records=100000000',
                 '--max-dam-dependency-records=20000000' if planet else '--max-dam-dependency-records=5000000', '--military-grid=tippecanoe',
                 '--military-labels=tippecanoe', '--military-cleaner=wagyu',
                 '--tiny-polygon-reduction=military'],
        'cemeteries': ['--minzoom=9', '--tag-compatibility=reference-2026-09',
                       '--multipolygon-segments=planetiler', '--landcover-union=jts',
                       '--landcover-simplifier=jts', '--polygon-grid=planetiler',
                       '--point-grid=planetiler', '--tiny-polygon-reduction=off'],
        'landcover': ['--minzoom=4', '--tag-compatibility=upstream',
                      '--multipolygon-segments=imposm', '--landcover-simplifier=postgis',
                      '--landcover-union=geos', '--polygon-grid=tippecanoe',
                      '--point-grid=tippecanoe', '--point-placement=imposm',
                      '--tiny-polygon-reduction=landcover', '--max-cluster-vertices=3000000'],
        'buildings': ['--minzoom=13', '--buildings-mode=raw', '--building-area=proj',
                      '--buildings-manifest={overture_manifest}'],
    }
    if not planet:
        native_options['buildings'].append('--building-selection-file={run_dir}/overture-region-selection.json')
    for family in ('core','cemeteries','landcover'):
        native_options[family].extend(['--source-geometry-policy=repair',
            '--maximum-unusable-source-polygons=10000','--maximum-partial-source-polygons=10000',
            '--maximum-source-geometry-journal-bytes=67108864'])
    steps = []
    def step(name, argv):
        steps.append(dict(id=name, argv=argv, cwd='{planetiler_context}'))
    step('rbt-context-bind', source_guard + ['context', '--configuration',
        configuration['configuration_file'], '--context', '{planetiler_context}',
        '--publication-root', '{run_dir}/rbt'])
    step('rbt-source-bind', source_guard + ['bind', '--root', root,
        '--configuration', configuration['configuration_file'],
        '--planet-pbf' if planet else '--regional-pbf', '{planet_pbf}' if planet else '{regional_pbf}',
        '--planet-sha256' if planet else '--regional-sha256', '{planet_sha256}' if planet else '{regional_pbf_sha256}',
        '--parent-sha256', '{planet_sha256}',*(['--bounds='+WORLD_ARGUMENT] if planet else ['--bounds','{region_bounds}']),
        '--overture-manifest', '{overture_manifest}', '--node-root', node_root])
    for family in FAMILIES:
        work = root + '/' + family
        profile = profiles[family]
        jvm = [tools['java']['path'], '-Xmx28g' if planet else '-Xmx8g', '-XX:+UseG1GC',
               '-XX:-CreateCoredumpOnCrash', '-XX:ErrorFile=' + work + '/hs_err_pid%p.log',
               '-XX:ReplayDataFile=' + work + '/replay_pid%p.log',
               '-Djava.io.tmpdir=' + node_root + '/' + family + '/runtime',
               '--enable-native-access=ALL-UNNAMED', '--sun-misc-unsafe-memory-access=allow',
               '-Drbt.finish_render_memory_mib=64', '-Drbt.profile.sha256=' + profile['sha256'],
               '-Drbt.profile.path=' + profile['path'],
               '-Drbt.native_identity_root=' + work + '/native-receipts',
               '-Drbt.native_identity_binding_sha256=' + profile['sha256'],
               '-Drbt.performance_trace=' + work + '/stages.jsonl',
               '-Xlog:class+load=info:file=test-output/rbt/' + family + '/class-load.log',
               '-cp', profile['path'] + ';' + tools['sdk']['path'],
               'org.releasablebasemaptiles.rbt.RbtMain']
        if planet:jvm[1:1]=['-XX:MinHeapFreeRatio=20','-XX:MaxHeapFreeRatio=40','-XX:G1PeriodicGCInterval=30000',
            '-XX:+G1PeriodicGCInvokesConcurrent','-XX:G1PeriodicGCSystemLoadThreshold=0','-Xlog:gc=info']
        if family == 'landcover':
            jvm[1:1] = [
                '-Drbt.lc_omit_source_rtree_v1=true',
                '-Drbt.lc_reuse_mutation_statements_v1=true',
                '-Drbt.lc_mutation_timing_v1=false',
                '-Drbt.lc_cost_attribution_v1=false',
                '-Drbt.native_boundary_accounting_v1=false',
                '-Drbt.native_boundary_observer_path=' + observer_copy,
                '-Drbt.native_boundary_observer_sha256=' + observer['sha256'],
                '-Drbt.native_receipt_publication_batch_v1=true',
                '-Drbt.tile_failure_directory=' + work + '/tile-failures',
                '-Drbt.tile_failure_overlay_sha256=' + profile['sha256'],
                '-Drbt.geometry_native_timeout_seconds=600',
            ]
        args = common + native_options[family] + [
            '--layers=' + ','.join(sorted(owners[family])), '--region=' + run_id,
            '--output=' + work + '/output.mbtiles', '--tmpdir=' + work + '/sdk',
            '--geometry-repair-directory=' + work + '/native',
            '--temp-nodes=' + node_root + '/' + family + '/node.db',
        ]
        if family == 'core':
            for key in ('disdi-path', 'disdi-manifest', 'nga-places-path',
                        'nga-places-manifest', 'nga-places-index', 'hydrographic-path',*(('dam-context',) if planet else ())):
                value = configuration['auxiliary'][key]
                if not isinstance(value, str) or not value or '{' in value or (planet and not Path(value).is_absolute()):
                    raise ValueError('Explicit existing auxiliary paths required')
                args.append('--' + key + '=' + value)
        step('rbt-' + family + '-generate', jvm + args)
        step('rbt-' + family + '-qa', [tools['java']['path'], '-Xmx2g',
            '--enable-native-access=ALL-UNNAMED', '--sun-misc-unsafe-memory-access=allow',
            '-Drbt.profile.sha256=' + profile['sha256'],
            '-Djava.io.tmpdir=' + node_root + '/' + family + '/runtime',
            '-Xlog:class+load=info:file=test-output/rbt/' + family + '/qa-class-load.log', '-cp',
            profile['path'] + ';' + tools['sdk']['path'],
            'org.releasablebasemaptiles.rbt.ValidateArchive', work + '/output.mbtiles',
            work + '/archive.validation.json']+([] if planet else ['--threads', '4']))
        step('rbt-' + family + '-audit', source_guard + ['audit', '--root', root,
            '--family', family, '--profile', profile['path'], '--profile-sha256', profile['sha256']])
    step('rbt-prepare-merge', source_guard + ['merge-plan', '--root', root])
    step('rbt-merge', [tools['node']['path'], str(repository/'scripts/merge-owned-layer-archives-v1.mjs'), root + '/merge-plan.json'])
    core = profiles['core']
    step('rbt-all59-qa', [tools['java']['path'], '-Xmx2g',
        '--enable-native-access=ALL-UNNAMED', '--sun-misc-unsafe-memory-access=allow',
        '-cp', core['path'] + ';' + tools['sdk']['path'],
        'org.releasablebasemaptiles.rbt.ValidateArchive', root + '/output.mbtiles',
        root + '/archive.validation.json']+([] if planet else ['--threads', '4']))
    step('rbt-finish', source_guard + ['finish', '--root', root])
    step('rbt-publish', source_guard + ['publish', '--root', root,
        '--publication-root', '{run_dir}/rbt'])
    pins = [*tools.values(), *profiles.values(), observer, policy, auxiliary_baseline,
            *([parent_receipt,preparation] if planet else []),*map(pin, configuration['source_pins'])]
    unique = {}
    for item in pins:
        if item['path'] in unique and unique[item['path']] != item:
            raise ValueError('Contradictory dependency pins')
        unique[item['path']] = item
    return dict(schema_version=1, steps=steps, pins=list(unique.values()),
        outputs=['{run_dir}/rbt/output.mbtiles', '{run_dir}/rbt/result.json'],
        scope=scope,source_scope='Full verified planet input and full global auxiliary/ranking context; no regional selection' if planet else 'Reference-complete buffered regional input; regional ranks are not global ranks',
        family_layers={name: sorted(value) for name, value in owners.items()},
        limits=limits, node_root=node_root, physical_generated_root=str(generated_scope),
        native_support=dict(directory=root + '/landcover/native-support',
                            sources=[observer, policy], observer_path=observer_copy),
        native_environment_contract='Controller owns process-local cooperative child hook; no shared runtime/site changes',
        status='constructed-needs-admitted-first-'+scope+'-execution',
        integration_requirements=[
            'Own and hold original physical heavy slot and scoped awake across all steps',
            'Before payload reads enforce complete pipeline resources, source/runtime pins and C/D ceilings',
            'Remove Java option injection from environment and bind actual JVM/runtime/helper/DLL resources',
            'Capture actual per-child kernel births, exits, cumulative CPU and full descendant closure',
            'Keep failure roots until authoritative terminal and compact proof; no implicit retry or reuse',
            'Count the explicit physical generated root and ordinary publication root together; never recursively follow namespace junctions',
            'Fresh region run and source/native/lifecycle evidence are required before release admission',
        ])
