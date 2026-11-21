"""Construct explicitly regional or planet family commands without execution.

The integration controller owns admission, immutable bindings, actual process
receipts and terminal cleanup. A recipe is not runtime or release acceptance.
"""
import re
import zipfile
from pathlib import Path
from lib.rbt_scope_v1 import scope as recipe_scope,REGIONAL_LIMITS,PLANET_LIMITS,WORLD_ARGUMENT

GIB = 1024 ** 3
FAMILIES = ('core', 'cemeteries', 'landcover', 'buildings')
OWNERS = {
    'cemeteries': {'cemetery_polygon', 'cemetery_label'},
    'landcover': {'landcover_polygon', 'landcover_label', 'landcover_small_polygon'},
    'buildings': {'building_polygon'},
}
SDK_SHA = '356fcfb2add293c1f6da579b369006f93eeeac3e361dedd98c4f8660e657436e'
OBSERVER_SHA = 'f43a1c2ab31f2f86438e7b4ffc07fe4da2368b696a75da03a1b6a07266b1bf68'
RECEIPT_POLICY_SHA = 'c7e53429926e9905178624f11ee255e1156632717ca3c52a851abcea753b65a9'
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
    if len(layers) != 63 or len(set(layers)) != 63:
        raise ValueError('Complete unique 63-layer contract required')
    excluded = set().union(*OWNERS.values())
    if not excluded <= set(layers):
        raise ValueError('Independent family layers absent from contract')
    return {'core': set(layers) - excluded, **OWNERS}


def landcover_qualification(configuration, work):
    """Explicit replay controls; ordinary recipes keep the qualified defaults."""
    option = configuration.get('landcover_adjacency_qualification')
    if option is None:
        return []
    if (not isinstance(option, dict) or set(option) - {'source_mode', 'capture_zoom', 'join_timing'}
            or option.get('source_mode', 'eager') not in ('eager', 'lazy')
            or type(option.get('join_timing', False)) is not bool):
        raise ValueError('Explicit eager/lazy landcover adjacency qualification required')
    result = ['-Drbt.landcover_adjacency_source_mode=' + option.get('source_mode', 'eager'),
              '-Drbt.landcover_adjacency_qualification=true']
    if option.get('join_timing', False):
        result.append('-Drbt.landcover_join_qualification=true')
    if 'capture_zoom' in option:
        zoom = option['capture_zoom']
        if type(zoom) is not int or not 4 <= zoom <= 13:
            raise ValueError('Landcover qualification capture zoom must be 4..13')
        result.extend(['-Drbt.landcover_adjacency_snapshot_zoom=' + str(zoom),
                       '-Drbt.landcover_adjacency_snapshot_path=' + work + '/adjacency-snapshot.sqlite'])
    return result


def create(configuration, contract):
    """Return a complete command graph; do not read/hash source payloads."""
    scope=recipe_scope(configuration);planet=scope=='planet'
    java_mode=configuration.get('processing_backend')=='java'
    mode=configuration.get('verification_mode','routine')
    if mode not in ('routine','deep'):raise ValueError('Unknown RBT verification mode')
    run_id = configuration['run_id']
    if not re.fullmatch('[A-Za-z0-9][A-Za-z0-9_-]{0,95}', run_id):
        raise ValueError('Portable fresh run ID required')
    tools = {name: pin(configuration['tools'][name]) for name in (('java','sdk') if java_mode else ('python', 'java', 'node', 'sdk'))}
    if tools['sdk']['sha256'] != SDK_SHA:
        raise ValueError('Selected SDK differs from qualified profile ABI')
    profiles = {name: pin(configuration['profiles'][name]) for name in FAMILIES}
    qualified=configuration.get('qualified_profiles', {})
    if (set(qualified)!=set(FAMILIES) or any(profiles[name]['sha256'] != qualified[name] for name in FAMILIES)):
        raise ValueError('Family profile selection requires explicit new qualification')
    observer = None if java_mode else pin(configuration['native_boundary_observer'])
    policy = None if java_mode else pin(configuration['native_receipt_policy'])
    if not java_mode and (observer['sha256'] != OBSERVER_SHA or policy['sha256'] != RECEIPT_POLICY_SHA):
        raise ValueError('Qualified unchanged native receipt implementation required')
    auxiliary_baseline = pin(configuration['prepared_auxiliary_baseline'])
    parent_receipt=pin(configuration['parent_planet_receipt']) if planet else None
    preparation=pin(configuration['fresh_preparation']) if planet else None
    archive_format = configuration.get('archive_format', 'mbtiles')
    if archive_format not in ('mbtiles', 'pmtiles') or (archive_format == 'pmtiles' and not java_mode):
        raise ValueError('Direct PMTiles requires the Java producer')
    if archive_format == 'pmtiles':
        reserve = configuration.get('direct_pmtiles_minimum_free_bytes')
        if type(reserve) is not int or reserve < 0:
            raise ValueError('Direct PMTiles requires the staging-volume reserve in bytes')
    limits = configuration['limits']
    expected_limits = PLANET_LIMITS if planet else REGIONAL_LIMITS
    if set(limits)!=set(expected_limits) or any(type(v) is not int or v<=0 for v in limits.values()):
        raise ValueError('Complete finite explicit family ceilings required')
    if configuration.get('abt_release')!='2.2.0' or contract.get('formatVersion')!=2:
        raise ValueError('Explicit ABT2.2/schema2.1 family admission required')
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
    script = str(repository / 'scripts/regional-rbt-v2.py')
    source_guard = ([tools['java']['path'], '-Xmx2g', '--enable-native-access=ALL-UNNAMED',
        '-cp', profiles['core']['path']+';'+tools['sdk']['path'],
        'org.releasablebasemaptiles.rbt.RegionalRbtControl']
        if java_mode else [tools['python']['path'], '-X', 'utf8', '-B', script])
    workers=configuration.get('worker_threads',20 if planet else 8)
    if type(workers)is not int or not 1<=workers<=20:raise ValueError('Finite producer worker count required')
    connectivity = configuration.get('water_connectivity_threads')
    if 'water_connectivity_threads' in configuration:
        if type(connectivity) is not int or not 1 <= connectivity <= min(workers, 64):
            raise ValueError('Water connectivity threads must be an integer in 1..min(worker_threads,64)')
        # Legacy distributions silently ignore unknown Planetiler options. Check the
        # selected, already pinned core entrypoint before composing the override.
        try:
            with zipfile.ZipFile(profiles['core']['path']) as jar:
                supported = b'water_connectivity_threads' in jar.read('org/releasablebasemaptiles/rbt/RbtMain.class')
        except (OSError, KeyError, zipfile.BadZipFile) as error:
            raise ValueError('Core profile does not support water_connectivity_threads') from error
        if not supported:
            raise ValueError('Core profile does not support water_connectivity_threads')
    heap_mib=configuration.get('heap_mib',28672 if planet else 8192)
    native_workers=configuration.get('geometry_native_workers',2)
    if type(heap_mib)is not int or not 512<=heap_mib<limits['memory_mib']:
        raise ValueError('Finite heap below aggregate memory ceiling required')
    if type(native_workers)is not int or not 1<=native_workers<=8:
        raise ValueError('Native geometry workers must be 1..8')
    join_threads = min(workers, 8 if planet else 4)
    landcover_join_cap = configuration.get('landcover_join_threads', join_threads)
    landcover_native_workers = configuration.get('landcover_native_workers', native_workers)
    if type(landcover_join_cap) is not int or not 1 <= landcover_join_cap <= 64:
        raise ValueError('Landcover join threads must be 1..64')
    if type(landcover_native_workers) is not int or not 1 <= landcover_native_workers <= 8:
        raise ValueError('Landcover native geometry workers must be 1..8')
    if 'landcover_native_workers' in configuration:
        native_memory_mib = max(2, landcover_native_workers) * 2048
        if heap_mib + native_memory_mib + 2048 > limits['memory_mib']:
            raise ValueError('Landcover heap, native workers and overhead exceed the geometry job budget')

    def family_options(family):
        family_join_threads = min(workers, landcover_join_cap) if family == 'landcover' else join_threads
        family_native_workers = landcover_native_workers if family == 'landcover' else native_workers
        return [
            '--osm-path={planet_pbf}' if planet else '--osm-path={regional_pbf}',
            '--bounds='+WORLD_ARGUMENT if planet else '--bounds={region_bounds}', '--maxzoom=13',
            '--threads='+str(workers), '--join-threads='+str(family_join_threads),
            '--finish-render-threads='+str(join_threads),
            '--geometry-native-workers='+str(family_native_workers), '--geometry-job-memory-mib='+str(limits['memory_mib']),
            '--nodemap-type=sparsearray', '--nodemap-storage=mmap',
            '--free-osm-after-read=false', '--node-coordinates=imposm',
            '--jts-graph-keys=uniform', '--line-order=tippecanoe', '--point-order=tippecanoe',
            *([] if java_mode else ['--geometry-python=' + configuration['geometry_python']]),
        ]
    native_options = {
        'core': ['--minzoom=0', '--tag-compatibility=upstream',
                 '--multipolygon-segments=imposm-recovery', '--water-union=geos-oversized',
                 '--water-union-threads='+str(min(workers,4)),
                 *([] if connectivity is None else ['--water-connectivity-threads='+str(connectivity)]), '--max-cluster-vertices=10000000',
                 '--geometry-native-max-vertices=2000000', '--max-join-records=500000000' if planet else '--max-join-records=100000000',
                 '--max-dam-dependency-records=20000000' if planet else '--max-dam-dependency-records=5000000', '--military-grid=tippecanoe',
                 '--military-labels=tippecanoe', '--military-cleaner=wagyu',
                 '--tiny-polygon-reduction=military'],
        'cemeteries': ['--minzoom=9', '--tag-compatibility=upstream',
                       '--multipolygon-segments=planetiler', '--landcover-union=jts',
                       '--landcover-simplifier=jts', '--polygon-grid=planetiler',
                       '--point-grid=planetiler', '--tiny-polygon-reduction=off'],
        'landcover': ['--minzoom=0', '--tag-compatibility=upstream',
                      '--multipolygon-segments=imposm', '--landcover-simplifier=postgis',
                      '--landcover-union=geos', '--polygon-grid=tippecanoe',
                      '--point-grid=tippecanoe', '--point-placement=imposm',
                      '--tiny-polygon-reduction=landcover', '--max-cluster-vertices=3000000'],
        'buildings': ['--minzoom=11', '--buildings-mode=raw', '--building-area=proj',
                      '--buildings-manifest={overture_manifest}',
                      *([] if planet else ['--building-selection-file={run_dir}/overture-region-selection.json'])],
    }
    for family in ('core','cemeteries','landcover'):
        native_options[family].extend(['--source-geometry-policy=repair',
            '--maximum-unusable-source-polygons=10000','--maximum-partial-source-polygons=10000',
            '--maximum-source-geometry-journal-bytes=67108864'])
    steps = []
    def step(name, argv):
        if java_mode and 'org.releasablebasemaptiles.rbt.RegionalRbtControl' in argv:
            argv=[*argv,'--recipe',configuration['recipe_file']]
        steps.append(dict(id=name, argv=argv, cwd='{planetiler_context}'))
    step('rbt-context-bind', source_guard + ['context', '--configuration',
        configuration['configuration_file'], '--context', '{planetiler_context}',
        '--publication-root', '{run_dir}/rbt'])
    step('rbt-source-bind', source_guard + ['bind', '--root', root,
        '--configuration', configuration['configuration_file'],
        '--planet-pbf' if planet else '--regional-pbf', '{planet_pbf}' if planet else '{regional_pbf}',
        '--planet-sha256' if planet else '--regional-sha256', '{planet_sha256}' if planet else '{regional_pbf_sha256}',
        '--parent-sha256', '{planet_sha256}',*(['--bounds='+WORLD_ARGUMENT] if planet else ['--bounds={region_bounds}']),
        '--overture-manifest', '{overture_manifest}', '--node-root', node_root,
        '--verification-mode', mode])
    for family in FAMILIES:
        work = root + '/' + family
        profile = profiles[family]
        jvm = [tools['java']['path'], '-Xmx'+str(heap_mib)+'m', '-XX:+UseG1GC',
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
        if 'worker_threads' in configuration:jvm.insert(1,'-XX:ActiveProcessorCount='+str(workers))
        if planet:jvm[1:1]=['-XX:MinHeapFreeRatio=20','-XX:MaxHeapFreeRatio=40','-XX:G1PeriodicGCInterval=30000',
            '-XX:+G1PeriodicGCInvokesConcurrent','-XX:G1PeriodicGCSystemLoadThreshold=0','-Xlog:gc=info']
        if family == 'landcover' and java_mode:
            jvm[1:1]=['-Drbt.lc_omit_source_rtree_v1=true','-Drbt.lc_reuse_mutation_statements_v1=true',
                '-Drbt.lc_mutation_timing_v1=false','-Drbt.lc_cost_attribution_v1=false',
                '-Drbt.native_boundary_accounting_v1=false','-Drbt.tile_failure_directory='+work+'/tile-failures',
                '-Drbt.tile_failure_overlay_sha256='+profile['sha256'],'-Drbt.geometry_native_timeout_seconds=86400']
            jvm[1:1] = landcover_qualification(configuration, work)
        if family == 'landcover' and not java_mode:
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
                '-Drbt.geometry_native_timeout_seconds=86400',
            ]
        args = family_options(family) + native_options[family] + [
            '--layers=' + ','.join(sorted(owners[family])), '--region=' + run_id,
            '--output=' + work + '/output.mbtiles', '--tmpdir=' + work + '/sdk',
            '--geometry-repair-directory=' + work + '/native',
            '--temp-nodes=' + node_root + '/' + family + '/node.db',
        ]
        if family in ('core','landcover'):
            args.append('--abt220-auxiliary-manifest='+configuration['auxiliary']['abt220-auxiliary-manifest'])
        if family == 'core':
            for key in ('disdi-path', 'disdi-manifest', 'nga-places-path',
                        'nga-places-manifest', 'nga-places-index', 'hydrographic-path',
                        *(('dam-context',) if planet or 'dam-context' in configuration['auxiliary'] else ())):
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
            work + '/archive.validation.json','--mode',mode,'--scope',scope,
            '--layers',','.join(sorted(owners[family])),'--producer-build',work+'/output.mbtiles.build.json']+([] if planet else ['--threads', '4']))
        step('rbt-' + family + '-audit', source_guard + ['audit', '--root', root,
            '--family', family, '--profile', profile['path'], '--profile-sha256', profile['sha256']])
    step('rbt-prepare-merge', source_guard + ['merge-plan', '--root', root])
    step('rbt-merge', [tools['java']['path'],'-Xmx2g','--enable-native-access=ALL-UNNAMED',
        '-cp',profiles['core']['path']+';'+tools['sdk']['path'],
        'org.releasablebasemaptiles.rbt.MergeOwnedArchives','--request',root+'/merge-plan.json'] if java_mode else
        [tools['node']['path'], str(repository/'scripts/merge-owned-layer-archives-v2.mjs'), root + '/merge-plan.json'])
    core = profiles['core']
    step('rbt-all63-qa', [tools['java']['path'], '-Xmx2g',
        '--enable-native-access=ALL-UNNAMED', '--sun-misc-unsafe-memory-access=allow',
        '-cp', core['path'] + ';' + tools['sdk']['path'],
        'org.releasablebasemaptiles.rbt.ValidateArchive', root + '/output.' + archive_format,
        root + '/archive.validation.json','--mode',mode,'--scope',scope,
        '--layers',','.join(sorted(set().union(*owners.values()))),'--merge-report',root+'/merge-report.json']+([] if planet else ['--threads', '4']))
    step('rbt-finish', source_guard + ['finish', '--root', root])
    step('rbt-publish', source_guard + ['publish', '--root', root,
        '--publication-root', '{run_dir}/rbt'])
    pins = [*tools.values(), *profiles.values(), *([] if java_mode else [observer,policy]), auxiliary_baseline,
            *([parent_receipt,preparation] if planet else []),*map(pin, configuration['source_pins'])]
    unique = {}
    for item in pins:
        if item['path'] in unique and unique[item['path']] != item:
            raise ValueError('Contradictory dependency pins')
        unique[item['path']] = item
    return dict(schema_version=1, steps=steps, pins=list(unique.values()),processing_backend='java' if java_mode else 'legacy',
        archive_format=archive_format,
        outputs=(['{run_dir}/rbt/output.' + archive_format] if mode=='deep' else [])+['{run_dir}/rbt/result.json'],
        verification_mode=mode,
        scope=scope,source_scope='Full verified planet input and full global auxiliary/ranking context; no regional selection' if planet else 'Reference-complete buffered regional input; regional ranks are not global ranks',
        family_layers={name: sorted(value) for name, value in owners.items()},
        limits=limits, node_root=node_root, physical_generated_root=str(generated_scope),
        native_support=dict(directory=root + '/landcover/native-support',
                            sources=[] if java_mode else [observer, policy], observer_path=observer_copy),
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
