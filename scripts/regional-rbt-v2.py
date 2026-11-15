"""Explicit regional/planet planning and source/build qualification.

This is a leaf of an admitted integration controller, not a process controller.
It performs no acquisition, compilation, child launch, publication or deletion.
The caller must enforce resource ceilings and prove process/native closure.
"""
import argparse
from datetime import datetime, timezone
import hashlib
import json
import math
import os
from pathlib import Path
import re
import sqlite3
import stat
from urllib.parse import unquote, urlsplit
import zipfile

from lib.regional_rbt_recipe_v1 import create, layer_owners, FAMILIES, GIB
from lib.prepared_auxiliary_inputs_v1 import describe as describe_prepared, verify as verify_prepared
from lib.regional_native_support_v1 import publish as publish_native_support
from lib.rbt_scope_v1 import scope as recipe_scope,planet_bounds
from lib.source_geometry_policy_v1 import verify as verify_source_geometry,verify_dam as verify_dam_source_geometry
from lib.runtime_profile_transition import effective_state

MAIN = 'org/releasablebasemaptiles/rbt/RbtMain.class'
ENV_JAVA = ('JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS', 'CLASSPATH')


def read(path):
    path = Path(path)
    if path.stat().st_size > 16*1024**2:
        raise ValueError('Bounded metadata exceeded: ' + str(path))
    return json.loads(path.read_text(encoding='utf-8-sig'))


def write(path, value):
    path = Path(path)
    with path.open('x', encoding='utf-8', newline='\n') as stream:
        json.dump(value, stream, indent=2, ensure_ascii=False)
        stream.write('\n'); stream.flush(); os.fsync(stream.fileno())


def stamp(path):
    path = Path(path).resolve(strict=True); info = path.stat()
    if not stat.S_ISREG(info.st_mode):
        raise ValueError('Regular immutable file required')
    return dict(path=str(path), size=info.st_size, mtime_ns=info.st_mtime_ns,
                device=info.st_dev, file_id=info.st_ino)


def hashed(path):
    before = stamp(path)
    with Path(path).open('rb') as stream:
        digest = hashlib.file_digest(stream, 'sha256').hexdigest()
    if stamp(path) != before:
        raise ValueError('Input changed during hashing: ' + str(path))
    return dict(before, sha256=digest)


def verification_mode(state):
    mode=state.get('verification_mode','deep')
    if mode not in ('routine','deep'):raise ValueError('Unknown RBT verification mode')
    return mode


def archive_identity(path,state):
    return hashed(path) if verification_mode(state)=='deep' else stamp(path)


def verify_bound_file(expected,mode='deep'):
    """Verify either a content pin or a complete filesystem identity pin."""
    content = {'path', 'size', 'sha256'}
    identity = content | {'mtime_ns', 'device', 'file_id'}
    if not isinstance(expected, dict) or set(expected) not in (content, identity):
        raise ValueError('Unsupported bound-file pin schema')
    if (not isinstance(expected['path'], str) or not expected['path']
        or type(expected['size']) is not int or expected['size'] < 0
        or not isinstance(expected['sha256'], str)
        or re.fullmatch('[0-9a-f]{64}', expected['sha256']) is None):
        raise ValueError('Invalid bound-file content pin')
    if set(expected) == identity and any(type(expected[k]) is not int for k in ('mtime_ns', 'device', 'file_id')):
        raise ValueError('Invalid bound-file identity pin')
    if mode not in ('routine','deep'):raise ValueError('Unknown bound-file verification mode')
    if mode=='routine' and set(expected)==identity and os.name=='nt':
        from lib.windows_mapped_residency_v1 import ReadonlyFileLease
        with ReadonlyFileLease(expected['path']) as lease:
            actual=dict(stamp(expected['path']),sha256=expected['sha256'])
            if actual!=expected:raise ValueError('Bound file identity changed before finalization')
            lease.validate()
    else:actual = hashed(expected['path'])
    if any(actual[k] != v for k, v in expected.items()):
        raise ValueError('Bound file changed before finalization: ' + expected['path'])
    return actual


def owned_root(path, *, fresh=False):
    path = Path(path).absolute()
    expected = (Path.cwd()/'test-output/rbt').resolve()
    if os.path.normcase(str(path)) != os.path.normcase(str(expected)):
        raise ValueError('Use exactly the current owned context/test-output/rbt root')
    for ancestor in (path, *path.parents):
        if ancestor.exists():
            attributes = ancestor.lstat()
            if ancestor.is_symlink() or getattr(attributes, 'st_file_attributes', 0) & 0x400:
                raise ValueError('Owned output traverses a reparse point')
    if fresh and path.exists():
        raise ValueError('Fresh root required; no implicit resume or overwrite')
    if not fresh and not (path/'source-bindings.json').is_file():
        raise ValueError('Missing bound regional source state')
    namespace = read(path.parent/'namespace-binding.json')
    alias = Path.cwd()/'test-output'
    if (namespace['context'] != str(Path.cwd()) or alias.resolve() != path.parent
            or namespace['alias_file_id'] != alias.lstat().st_ino):
        raise ValueError('Declared owned context namespace changed')
    return path


def validate_helper_namespace(context, repository):
    selected=repository/'scripts';actual=context/'scripts'
    if actual.resolve()==selected.resolve():return
    if actual.is_symlink() or actual.is_junction():
        raise ValueError('Copied helper namespace must be physical')
    def inventory(root):
        result={}
        for path in root.rglob('*'):
            if '__pycache__' in path.parts or path.suffix=='.pyc':continue
            if path.is_symlink() or path.is_junction():raise ValueError('Helper source traverses a reparse point')
            if path.is_file():
                row=hashed(path);result[path.relative_to(root).as_posix()]=(row['size'],row['sha256'])
        return result
    expected=inventory(selected)
    if not expected or inventory(actual)!=expected:
        raise ValueError('Copied helper namespace differs from the bound source repository')


def context(args):
    context = Path(args.context).absolute()
    if context != Path.cwd() or context.resolve() != context:
        raise ValueError('Use the exact admitted isolated context as cwd')
    config = read(args.configuration)
    config['configuration_file'] = str(Path(args.configuration).absolute())
    recipe = create(config, read(context/'config/layer-contract.json'))
    repository = Path(config['repository'])
    validate_helper_namespace(context, repository)
    generated = Path(recipe['physical_generated_root']).absolute()
    published = Path(args.publication_root).absolute()
    if published != context.parent/'rbt':
        raise ValueError('Publication root must be the declared run_dir/rbt sibling')
    for root in (generated, published):
        for ancestor in (root, *root.parents):
            if ancestor.exists() and (ancestor.is_symlink() or getattr(ancestor.lstat(), 'st_file_attributes', 0) & 0x400):
                raise ValueError('Physical owned root traverses a reparse point')
        if root.exists():
            raise ValueError('Fresh physical/publication roots required')
    alias = context/'test-output'
    if alias.exists() or alias.is_symlink():
        raise ValueError('Context already has a generated namespace')
    generated.mkdir(parents=True)
    published.mkdir()
    if os.name == 'nt':
        import _winapi
        _winapi.CreateJunction(str(generated), str(alias))
    else:
        alias.symlink_to(generated, target_is_directory=True)
    state = dict(schema='bst.rbt.owned-generated-namespace/v1', context=str(context),
        alias=str(alias), alias_file_id=alias.lstat().st_ino,
        physical_generated_root=str(generated), publication_root=str(published),
        run_id=config['run_id'], configuration=hashed(args.configuration),
        cleanup='Only declared physical owned roots; remove this exact namespace link separately after terminal proof; never recurse through it')
    write(generated/'namespace-binding.json', state)
    write(published/'ownership.json', state)
    return dict(status='fresh-physical-generated-namespace-bound', **state)


def bounds(value):
    values = list(map(float, value.split(',')))
    if (len(values) != 4 or not all(map(math.isfinite, values))
            or not -180 <= values[0] < values[2] <= 180
            or not -85.0511287798066 <= values[1] < values[3] <= 85.0511287798066
            or values[2]-values[0] > 31 or values[3]-values[1] > 21):
        raise ValueError('Explicit bounded regional scope required; no world/dateline fallback')
    return values


def leaf_scope(state):
    schemas={'bst.rbt.regional-source-bindings/v1':'regional','bst.rbt.planet-source-bindings/v1':'planet',
        'bst.rbt.planet-source-bindings/v2':'planet'}
    if state.get('schema') not in schemas:raise ValueError('Explicit geographic source binding required')
    return schemas[state['schema']]


def parent_planet(configuration,source,expected_sha256):
    """Bind the original fully parsed receipt and the same raw byte object."""
    selected=configuration['parent_planet_receipt'];receipt=read(selected['path']);pin=hashed(selected['path'])
    if pin['size']!=selected['size'] or pin['sha256']!=selected['sha256']:raise ValueError('Parent receipt changed')
    if (receipt.get('status')!='verified-planet-source' or receipt.get('validation',{}).get('full_parse') is not True
        or receipt.get('sha256')!=expected_sha256):raise ValueError('Actual fully verified parent planet receipt required')
    canonical=Path(receipt['path']);actual=canonical.stat();alias=source.stat()
    identity=dict(device=actual.st_dev,inode=actual.st_ino,size=actual.st_size,mtime_ns=actual.st_mtime_ns)
    if (receipt.get('source_stamp')!=identity or receipt.get('size')!=actual.st_size
        or not os.path.samefile(canonical,source) or (actual.st_dev,actual.st_ino,actual.st_size,actual.st_mtime_ns)!=(alias.st_dev,alias.st_ino,alias.st_size,alias.st_mtime_ns)):
        raise ValueError('Full parent raw identity changed or source is a regional extract')
    return pin


def fresh_preparation(configuration,prepared,parent_sha256):
    """Reject old prepared readers even when their deterministic bytes match."""
    selected=configuration['fresh_preparation'];pin=hashed(selected['path']);document=read(selected['path'])
    if pin['size']!=selected['size'] or pin['sha256']!=selected['sha256']:raise ValueError('Fresh preparation receipt changed')
    if (document.get('schema')!='bst.planet-fresh-source-preparation/v1' or document.get('status')!='complete-fresh-source-preparation'
        or document.get('run_id')!=configuration['run_id'] or document.get('parent_planet_sha256')!=parent_sha256
        or document.get('numerical_work_executed') is not True or not document.get('stage_receipts')):
        raise ValueError('Same-run actual fresh source-preparation completion required')
    root=Path(document['context']).absolute()
    for ancestor in (root,*root.parents):
        if ancestor.exists() and (ancestor.is_symlink() or getattr(ancestor.lstat(),'st_file_attributes',0)&0x400):raise ValueError('Fresh prepared context must be physical')
    if not root.is_dir():raise ValueError('Fresh prepared context missing')
    baseline=configuration['prepared_auxiliary_baseline'];reported=document['prepared_auxiliary_baseline']
    if any(reported.get(k)!=baseline[k] for k in ('path','size','sha256')):raise ValueError('Fresh prepared baseline differs')
    outputs=document['outputs'];by_path={str(Path(r['path']).resolve(strict=True)):r for r in outputs}
    if len(by_path)!=len(outputs):raise ValueError('Duplicate fresh prepared output')
    for row in prepared:
        path=Path(row['path']).resolve(strict=True);declared=by_path.get(str(path))
        if not path.is_relative_to(root) or not declared or declared.get('bytes')!=row['size'] or declared.get('sha256')!=row['sha256']:
            raise ValueError('Prepared reader is outside this run or lacks an exact fresh generation binding')
    proofs=[]
    for row in document['stage_receipts']:
        actual=hashed(row['path'])
        if actual['size']!=row['bytes'] or actual['sha256']!=row['sha256']:raise ValueError('Fresh preparation stage evidence changed')
        terminal=read(row['path'])
        if (terminal.get('schema')!='bst.managed-stage/v1' or terminal.get('status')!='complete'
            or type(terminal.get('exit_code')) is not int or terminal['exit_code']!=0
            or terminal.get('assigned_before_resume') is not True or terminal.get('owned_stop_requested') is not False
            or terminal.get('job',{}).get('active_processes')!=0):raise ValueError('Actual completed managed preparation stage required')
        proofs.append(actual)
    return [pin,*proofs]


def dam_source_bindings(configuration, source_sha256):
    """Bind selective dependencies to the actual OSM input in either scope."""
    planet = recipe_scope(configuration) == 'planet'
    if not planet and 'dam-context' not in configuration['auxiliary']:
        return []
    dam = Path(configuration['auxiliary']['dam-context'])
    dam_pin = hashed(dam)
    receipt = read(str(dam) + '.source.json')
    if (receipt.get('status') != 'complete' or receipt.get('kind') != 'dam-target-envelopes-v1'
            or receipt.get('sha256') != dam_pin['sha256'] or receipt.get('bytes') != dam_pin['size']
            or receipt.get('identity', {}).get('sourceSha256') != source_sha256):
        raise ValueError('Fresh dam context differs from the actual OSM source')
    if planet:
        prepared = read(configuration['fresh_preparation']['path'])
        base = Path(prepared['context']).resolve(strict=True)
    else:
        base = Path.cwd().resolve(strict=True)
    if not dam.resolve(strict=True).is_relative_to(base):
        raise ValueError('Dam context is outside this fresh processing context')
    bindings = [dam_pin, hashed(str(dam) + '.source.json')]
    geometry = verify_dam_source_geometry(receipt, dam, configuration['profiles']['core']['sha256'])
    bindings.extend(hashed(row['path']) for row in (geometry['journal'], geometry['summary']))
    return bindings


def binding(args):
    if args.planet_pbf and args.verification_mode=='routine' and os.name=='nt':
        from lib.windows_mapped_residency_v1 import ReadonlyFileLease
        with ReadonlyFileLease(args.planet_pbf) as lease:
            result=_binding(args,inherit_parent=True)
            lease.validate()
            return result
    return _binding(args)


def _binding(args,inherit_parent=False):
    config = read(args.configuration)
    scope=recipe_scope(config);planet=scope=='planet'
    if planet:
        if not args.planet_pbf or not args.planet_sha256 or args.regional_pbf or args.regional_sha256:raise ValueError('Planet binding requires explicit full-planet arguments only')
    elif args.planet_pbf or args.planet_sha256 or not args.regional_pbf or not args.regional_sha256:raise ValueError('Regional binding requires explicit regional arguments only')
    root = owned_root(args.root, fresh=True)
    requested_bounds = planet_bounds(args.bounds) if planet else bounds(args.bounds)
    config['configuration_file'] = str(Path(args.configuration).absolute())
    contract = read('config/layer-contract.json')
    recipe = create(config, contract)
    if str(Path(args.node_root)) != str(Path(recipe['node_root'])):
        raise ValueError('Node root differs from frozen recipe')
    node = Path(args.node_root).absolute()
    if node.exists() or node == Path(node.anchor) or node.is_relative_to(root) or root.is_relative_to(node):
        raise ValueError('Fresh disjoint node root required')
    for ancestor in (node, *node.parents):
        if ancestor.exists() and (ancestor.is_symlink() or getattr(ancestor.lstat(), 'st_file_attributes', 0) & 0x400):
            raise ValueError('Node scratch traverses a reparse point')
    if any(os.environ.get(key) for key in ENV_JAVA):
        raise ValueError('Remove inherited JVM option/classpath injection before admission')
    source = Path(args.planet_pbf if planet else args.regional_pbf).resolve(strict=True)
    if not 0 < source.stat().st_size <= (128 if planet else 16)*GIB:
        raise ValueError('Input exceeds declared '+('128-GiB planet' if planet else '16-GiB regional')+' ceiling')
    source_sha256=args.planet_sha256 if planet else args.regional_sha256
    if not all(re.fullmatch('[0-9a-f]{64}', value) for value in (source_sha256, args.parent_sha256)):
        raise ValueError('Frozen source and full-parent SHA required')
    if planet and source_sha256!=args.parent_sha256:raise ValueError('Planet binding must read the whole verified parent')
    parent_binding=parent_planet(config,source,args.parent_sha256) if planet else None
    raw = read(args.overture_manifest)
    if (raw.get('status') != 'complete' or raw.get('id') != 'overture-raw-inputs'
            or raw.get('formatVersion') != 1 or not raw.get('files')):
        raise ValueError('Complete verified raw Overture input manifest required')
    dependencies = [*recipe['pins'], dict(path=str(Path(args.configuration).absolute()),
        size=Path(args.configuration).stat().st_size, sha256=hashed(args.configuration)['sha256'])]
    actual = []
    for pin in dependencies:
        row = hashed(pin['path'])
        if row['size'] != pin['size'] or row['sha256'] != pin['sha256']:
            raise ValueError('Producer dependency changed: ' + pin['path'])
        actual.append(row)
    profiles = {}
    for name in FAMILIES:
        path = config['profiles'][name]['path']
        with zipfile.ZipFile(path) as archive:
            if len(archive.namelist()) != len(set(archive.namelist())):
                raise ValueError('Duplicate class/resource names in selected profile')
            profiles[name] = dict(config['profiles'][name],
                main_class_sha256=hashlib.sha256(archive.read(MAIN)).hexdigest())
    # parent_planet above has checked the fully parsed receipt, exact raw FileID,
    # size and timestamp. The routine Windows caller holds write exclusion.
    source_identity = dict(stamp(source),sha256=source_sha256) if inherit_parent and planet else hashed(source)
    if source_identity['sha256'] != source_sha256:
        raise ValueError('Actual source differs from frozen source/parent receipt')
    catalog = hashed('config/auxiliary-sources.json')
    if raw.get('pins', {}).get('catalogSha256') != catalog['sha256']:
        raise ValueError('Raw building manifest belongs to a different catalog context')
    prepared_inventory = describe_prepared(Path.cwd(), config)
    prepared_bindings = verify_prepared(prepared_inventory)
    fresh_bindings=fresh_preparation(config,prepared_bindings,args.parent_sha256) if planet else []
    dam_bindings = dam_source_bindings(config, source_sha256)
    state = dict(schema='bst.rbt.'+scope+'-source-bindings/v1',
        verification_mode=args.verification_mode,
        source=source_identity, full_parent_sha256=args.parent_sha256,
        scope='Full verified planet and complete global ranks; no geographic crop' if planet else 'Reference-complete buffered regional context; not global ranks', bounds=requested_bounds,
        overture_manifest=hashed(args.overture_manifest), catalog=catalog,
        contract=hashed('config/layer-contract.json'), credits=hashed('config/source-credits.json'),
        profiles=profiles, dependencies=actual, family_layers=recipe['family_layers'],
        prepared_inputs=prepared_bindings,
        namespace_binding=hashed(root.parent/'namespace-binding.json'),
        limits=recipe['limits'], node_root=str(node),
        external_requirements=recipe['integration_requirements'],
        created_at_utc=datetime.now(timezone.utc).isoformat())
    if planet:
        source_policy=hashed('scripts/lib/source_geometry_policy_v1.py')
        state.update(schema='bst.rbt.planet-source-bindings/v2',source_geometry_policy='repair',source_policy=source_policy)
        state['source_verification']='qualified-parent-receipt-and-held-readonly-lease' if inherit_parent else 'full-sha256'
        state.update(regional_selection=False,parent_planet_receipt=parent_binding)
        state['dependencies'].extend([source_policy,parent_binding,*fresh_bindings])
    state['dependencies'].extend(dam_bindings)
    root.mkdir(parents=True)
    node.mkdir(parents=True)
    for name in FAMILIES:
        (root/name).mkdir(); (node/name/'runtime').mkdir(parents=True)
        (root/name/'native-receipts').mkdir()
        (root/name/'tile-failures').mkdir()
    support = recipe['native_support']
    state['native_support'] = publish_native_support(support['directory'], support['sources'])
    state['dependencies'].extend(hashed(row['path']) for row in state['native_support'])
    write(root/'source-bindings.json', state)
    write(root/'prepared-input-inventory.json', prepared_inventory)
    return dict(status=scope+'-inputs-bound-no-producer-launched', root=str(root))


def loaded_from(log, classname, expected):
    matches = re.findall(r'\[class,load\]\s+' + re.escape(classname) + r'\s+source:\s+(\S+)',
                         Path(log).read_text(encoding='utf-8', errors='strict'))
    if len(matches) != 1 or not matches[0].startswith('file:'):
        raise ValueError('Missing/ambiguous actual JVM class origin: ' + classname)
    parsed = urlsplit(matches[0])
    if parsed.netloc not in ('', 'localhost'):
        raise ValueError('Unexpected remote class origin')
    actual = unquote(parsed.path)
    if re.match(r'^/[A-Za-z]:/', actual):
        actual = actual[1:]
    if os.path.normcase(str(Path(actual).resolve())) != os.path.normcase(str(Path(expected).resolve())):
        raise ValueError('Actual first-JAR class origin differs: ' + classname)


def qa(path, archive, allowed, mode='deep'):
    result = read(path)
    if (result.get('status') != 'pass' or type(result.get('errors')) is not int
            or result['errors'] != 0 or result.get('archiveBytes') != Path(archive).stat().st_size
            or not set(result.get('layers', {})) <= set(allowed)):
        raise ValueError('Archive QA failed or belongs to a different archive/layer set')
    if result.get('verificationMode','deep')!=mode:
        raise ValueError('Archive QA verification mode differs')
    coverage=result.get('coverage',{})
    if mode=='routine' and (coverage.get('fullTileDecode') is not False or coverage.get('producerCompletion') is not True or
                            type(result.get('sampledTiles')) is not int or not 0<=result['sampledTiles']<=28):
        raise ValueError('Bounded routine archive coverage required')
    if any(Path(str(archive)+tail).exists() for tail in ('-wal', '-journal')):
        raise ValueError('Archive still has a live/recovery journal')
    return result


def audit(args):
    root = owned_root(args.root); state = read(root/'source-bindings.json')
    state = effective_state(root, state, __file__)
    name = args.family; selected = state['profiles'][name]
    if selected['path'] != args.profile or selected['sha256'] != args.profile_sha256:
        raise ValueError('Selected production profile differs from source binding')
    if hashed(args.profile)['sha256'] != args.profile_sha256:
        raise ValueError('Actual selected profile changed')
    work = root/name; archive = work/'output.mbtiles'
    build = read(str(archive)+'.build.json')
    if (build.get('status') != 'partial-development' or build.get('processingFailures') != 0
            or build.get('sdkGeometryFailureCount') != 0
            or build.get('profileArtifactSha256') != args.profile_sha256
            or build.get('contractSha256') != state['contract']['sha256']
            or set(build.get('enabledLayers', [])) != set(state['family_layers'][name])):
        raise ValueError('Missing/nonzero source-loss evidence or different family/profile/contract')
    source_geometry=verify_source_geometry(build,archive,state['source']['sha256'],args.profile_sha256)
    if name!='buildings' and source_geometry is None:raise ValueError('Qualified source-repair mode must be active for every OSM family')
    if bool(build.get('osmPbfSourceRead')) != (name != 'buildings'):
        raise ValueError('Actual OSM/raw building source mode differs')
    loaded_from(work/'class-load.log', 'org.releasablebasemaptiles.rbt.RbtMain', args.profile)
    loaded_from(work/'class-load.log', 'org.releasablebasemaptiles.rbt.RbtProfile', args.profile)
    loaded_from(work/'qa-class-load.log', 'org.releasablebasemaptiles.rbt.ValidateArchive', args.profile)
    mode=verification_mode(state)
    report = qa(work/'archive.validation.json', archive, state['family_layers'][name],mode)
    result = dict(status='family-source-and-'+('full-archive' if mode=='deep' else 'routine-archive')+'-checks-pass', family=name,
        verification_mode=mode,verification_coverage=report.get('coverage',{'fullTileDecode':True}),
        archive=archive_identity(archive,state), build=hashed(str(archive)+'.build.json'),
        qa=hashed(work/'archive.validation.json'), layers=state['family_layers'][name],
        tiles=report['tiles'], profile=selected,
        native_and_process_closure='Required separately from actual enclosing controller; receipt text alone is insufficient')
    if source_geometry is not None:result['source_geometry']=source_geometry
    write(work/'result.json', result)
    return result


def merge_plan(args):
    root = owned_root(args.root); state = read(root/'source-bindings.json')
    state = effective_state(root, state, __file__)
    sources = []
    for name in FAMILIES:
        result = read(root/name/'result.json')
        if result.get('verification_mode','deep')!=verification_mode(state) or result['archive'] != archive_identity(root/name/'output.mbtiles',state):
            raise ValueError('Family archive changed after its complete QA')
        source=dict(archive=str(root/name/'output.mbtiles'),layers=state['family_layers'][name])
        if verification_mode(state)=='deep':source['expectedTiles']=result['tiles']
        sources.append(source)
    with sqlite3.connect('file:' + (root/'core/output.mbtiles').as_posix() + '?mode=ro', uri=True) as connection:
        metadata = dict(connection.execute('SELECT name,value FROM metadata'))
    metadata.update(name='Fresh '+leaf_scope(state)+' RBT candidate',
        bounds=','.join(map(str, state['bounds'])),
        **{'rbt:implemented_layers': ','.join(sorted(sum(state['family_layers'].values(), []))),
           'rbt:source_scope': state['scope']})
    plan = dict(schema='bst.rbt.owned-layer-merge/v1', ownedRoot=str(root),
        verificationMode=verification_mode(state),
        output=str(root/'output.mbtiles'), report=str(root/'merge-report.json'),
        sources=sources, metadata=metadata,
        maximumOutputBytes=state['limits']['maximum_output_bytes'])
    write(root/'merge-plan.json', plan)
    return dict(status='merge-plan-prepared', sources=len(sources))


def finish(args):
    root = owned_root(args.root); state = read(root/'source-bindings.json')
    state = effective_state(root, state, __file__)
    mode=verification_mode(state)
    for row in [state['source'], state['overture_manifest'], state['catalog'],
                state['contract'], state['credits'],
                state['namespace_binding'], *state['dependencies'],
                *[{k: v for k, v in row.items() if k not in ('role', 'historical_digest_verified')}
                  for row in state['prepared_inputs']]]:
        verify_bound_file(row,mode)
    configuration = read(read(root.parent/'namespace-binding.json')['configuration']['path'])
    if describe_prepared(Path.cwd(), configuration) != read(root/'prepared-input-inventory.json'):
        raise ValueError('Prepared input/default/sidecar inventory changed during production')
    report = qa(root/'archive.validation.json', root/'output.mbtiles',
                sum(state['family_layers'].values(), []),mode)
    merged = read(root/'merge-report.json')
    if (merged.get('status') != 'pass' or merged['tiles'] != report['tiles'] or
        merged.get('verificationMode','deep')!=mode):
        raise ValueError('Merge completion or selected verification accounting differs')
    if mode=='routine' and (merged.get('sourceCount')!=len(FAMILIES) or merged.get('completedSources')!=len(FAMILIES)):
        raise ValueError('All declared family streams must complete before publication')
    result = dict(status='fresh-'+leaf_scope(state)+'-rbt-candidate-complete',
        verification_mode=mode,verification_coverage=report.get('coverage',{'fullTileDecode':True}),
        source=state['source'], full_parent_sha256=state['full_parent_sha256'],
        family_layers=state['family_layers'], archive=archive_identity(root/'output.mbtiles',state),
        qa=hashed(root/'archive.validation.json'), conservation=hashed(root/'merge-report.json'),
        tiles=report['tiles'], feature_instances=report.get('features'),
        process_native_resource_lifecycle_accepted=False, release_accepted=False,
        pending='Actual enclosing process/native/resource/CPU/closure evidence, compact proof and guarded terminal cleanup')
    if 'runtime_profile_transition' in state:
        result['runtime_profile_transition'] = state['runtime_profile_transition']
    write(root/'result.json', result)
    return result


def publish(args):
    root = owned_root(args.root); state = read(root/'source-bindings.json')
    state = effective_state(root, state, __file__)
    namespace = read(root.parent/'namespace-binding.json')
    destination = Path(args.publication_root).absolute()
    if str(destination) != namespace['publication_root'] or read(destination/'ownership.json') != namespace:
        raise ValueError('Publication ownership differs from admitted namespace')
    original = read(root/'result.json'); source = root/'output.mbtiles'
    expected = original['archive']; before = stamp(source)
    if original['status'] != 'fresh-'+leaf_scope(state)+'-rbt-candidate-complete' or {k: v for k, v in expected.items() if k != 'sha256'} != before:
        raise ValueError('Original closed candidate changed before publication')
    if before['size'] > state['limits']['maximum_output_bytes']:
        raise ValueError('Publication copy exceeds finite output allowance')
    output = destination/'output.mbtiles'; digest = hashlib.sha256()
    with source.open('rb') as incoming, output.open('xb') as outgoing:
        while block := incoming.read(8*1024**2):
            digest.update(block); outgoing.write(block)
        outgoing.flush(); os.fsync(outgoing.fileno())
    mode=verification_mode(state)
    copied = hashed(output) if mode=='deep' else dict(stamp(output),sha256=digest.hexdigest())
    if stamp(source) != before or (mode=='deep' and (digest.hexdigest() != expected['sha256'] or copied['sha256'] != expected['sha256'])):
        raise ValueError('Whole source/copy/readback conservation failed; retain diagnosed variant')
    result = dict(status='published-fresh-'+leaf_scope(state)+'-rbt-candidate', archive=copied,
        verification_mode=mode,verification_coverage=dict(inlinePublicationSha256=True,publicationReadback=mode=='deep',**original.get('verification_coverage',{})),
        original_result=hashed(root/'result.json'), original_archive=dict(expected,sha256=digest.hexdigest()),
        family_layers=original['family_layers'], tiles=original['tiles'],
        process_native_resource_lifecycle_accepted=False, release_accepted=False,
        temporary_duplicate_retention='Original physical generated archive retained until enclosing closure/payload/proof permits guarded duplicate retirement')
    write(destination/'result.json', result)
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest='action', required=True)
    item = sub.add_parser('plan'); item.add_argument('--configuration', type=Path, required=True)
    item.add_argument('--output', type=Path, required=True)
    item = sub.add_parser('context')
    for key in ('configuration', 'context', 'publication-root'):
        item.add_argument('--'+key, required=True)
    for name in ('bind', 'audit', 'merge-plan', 'finish', 'publish'):
        item = sub.add_parser(name); item.add_argument('--root', type=Path, required=True)
        if name == 'bind':
            item.add_argument('--verification-mode',choices=('routine','deep'),default='deep',help='Absent on frozen legacy commands, which retain deep checks')
            for key in ('configuration', 'parent-sha256',
                        'bounds', 'overture-manifest', 'node-root'):
                item.add_argument('--'+key, required=True)
            for key in ('regional-pbf','regional-sha256','planet-pbf','planet-sha256'):item.add_argument('--'+key)
        if name == 'audit':
            item.add_argument('--family', choices=FAMILIES, required=True)
            item.add_argument('--profile', required=True); item.add_argument('--profile-sha256', required=True)
        if name == 'publish':
            item.add_argument('--publication-root', required=True)
    args = parser.parse_args()
    if args.action == 'plan':
        config = read(args.configuration)
        config['configuration_file'] = str(args.configuration.absolute())
        result = create(config, read(Path(__file__).resolve().parents[1]/'config/layer-contract.json'))
        config_pin = hashed(args.configuration)
        result['pins'].append({key: config_pin[key] for key in ('path', 'size', 'sha256')})
        write(args.output, result)
    else:
        result = {'context': context, 'bind': binding, 'audit': audit,
                  'merge-plan': merge_plan, 'finish': finish, 'publish': publish}[args.action](args)
    print(json.dumps(result, indent=2))


if __name__ == '__main__':
    main()
