"""Version-five core publication with explicit node/JVM policy and cache-launch receipts."""
import hashlib
import json
from pathlib import Path
import re
import zlib
from concurrent.futures import ThreadPoolExecutor
from lib.country_osm import bounds, contains, read, sha, verify_members

EXCLUDED = {'building_polygon', 'landcover_polygon', 'landcover_label', 'cemetery_polygon', 'cemetery_label'}


def auxiliary_inventory(root, disdi_override=None, threads=4):
    """Verify independent global auxiliary groups with bounded parallel I/O."""
    root=Path(root)
    specs=[('natural_earth_10m','test-data/prepared/adapters/natural_earth_10m/selected.source.json','selected'),
        ('disdi','test-data/prepared/adapters/disdi/selected.source.json','selected'),
        ('ne_physical_centerlines','test-data/prepared/adapters/ne_physical_centerlines/selected.source.json','selected'),
        ('admin','test-data/prepared/adapters/admin/admin.source.json','selected'),
        ('hydrographic_labels','test-data/prepared/adapters/hydrographic-label/labels.source.json','selected'),
        ('nga_geonames_populated_places','test-data/auxiliary/nga-rest/global/populated_places/records.source.json','selected'),
        ('nga_places_index','test-data/prepared/indexes/nga-places-global.sqlite.source.json','selected')]
    specs += [(name,f'test-data/prepared/auxiliary/{name}/prepared.json','prepared') for name in
        ('osm_ocean','osm_icesheet','ourairports_airports','ourairports_runways')]
    def verify(spec):
        name,manifest,mode=spec
        if name=='disdi' and disdi_override is not None:return disdi_override,read(disdi_override['manifest']['path'])
        manifest=root/manifest;state=read(manifest)
        if state.get('status')!='complete':raise ValueError('Incomplete core auxiliary: '+name)
        files=[]
        if mode=='prepared':
            if state.get('members'):
                for member in state['members']:
                    actual=identity(root/member['path'],crc=member['crc32'])
                    if actual['bytes']!=member['bytes']:raise ValueError('Extracted core member size differs')
                    files.append(actual)
            else:
                actual=identity(root/state['rawPath'])
                if actual['sha256']!=state['rawSha256']:raise ValueError('Raw core auxiliary SHA differs')
                files.append(actual)
            consumed=[str((root/v['path']).resolve()) for v in state['validations']]
            if not consumed or not set(consumed)<={f['path'] for f in files}:raise ValueError('Unverified prepared core consumer path')
        else:
            files=[identity(root/item['path'],item) for item in state.get('outputs',[state])]
        return {'id':name,'manifest':identity(manifest),'files':files},state
    with ThreadPoolExecutor(max_workers=threads) as pool:verified=list(pool.map(verify,specs))
    result=[group for group,state in verified];states={group['id']:state for group,state in verified}
    admin=states['admin'];hydro=states['hydrographic_labels'];nga=states['nga_geonames_populated_places'];index=states['nga_places_index']
    if {item['layer'] for item in admin['outputs']}!={f'adm{z}_{kind}' for z in range(3) for kind in ('line','label')}:
        raise ValueError('Core administrative ownership differs')
    if nga.get('scope')!='global' or index.get('sourceSha256')!=nga['sha256'] or index.get('rows')!=nga.get('rows'):
        raise ValueError('Core global populated-place context differs')
    def context(pair):
        state,family,kind=pair
        candidates=[r for r in state.get('signature',{}).get('sources',[]) if r.get('id')==family]
        if len(candidates)!=1:raise ValueError('Missing complete core name context')
        record=candidates[0];path=root/f'test-data/auxiliary/nga-rest/global/{kind}/records.source.json';original=read(path)
        if original.get('status')!='complete' or original.get('scope')!='global' or original.get('sha256')!=record.get('sha256') or sha(path)!=record.get('manifestSha256'):
            raise ValueError('Core name adapter lacks verified global context')
        return {'id':family+'_context','manifest':identity(path),'files':[identity(root/original['path'],original)]}
    with ThreadPoolExecutor(max_workers=min(threads,2)) as pool:
        result+=list(pool.map(context,[(hydro,'nga_geonames_hydrographic','hydrographic'),
                                     (admin,'nga_geonames_administrative_regions','administrative_regions')]))
    return result


def verify_resources(state):
    """Independent consumer for V10 generation plus ordinary bounded full QA."""
    from . import receipt_publication_v1 as publication
    from . import jvm_policy_v1 as jvm
    from . import residency_workers_v1 as residency_workers
    signature=state['signature'];work=Path(signature['workDirectory'])
    generation=read(work/'generate.memory.json');validation=read(work/'validate.memory.json')
    manager=read(work/'manager.memory.json')
    controller=read(work/'manager-state.json')
    for name,record in (('generate.memory.json',generation),('manager.memory.json',manager),('manager-state.json',controller)):
        publication.verify(work/name,record)
    if controller.get('status')!='complete':raise ValueError('Core controller publication did not complete')
    for record,maximum in ((generation,signature['memoryMiB']), (validation,4096)):
        kernel=record.get('kernel',{})
        if record.get('status')!='complete' or record.get('exitCode')!=0 or kernel.get('limitFlags')!=0x2200 or kernel.get('processCommitLimitBytes')!=0 or kernel.get('aggregateCommitLimitBytes')!=maximum*1024**2:
            raise ValueError('Core generation/QA aggregate resource proof differs')
    if (generation.get('tier')!='rbt-cache-aware-launch-v10' or generation.get('policy')!='windows-readonly-cache-candidate-v1'
            or generation.get('actualChildExitCode')!=0 or generation.get('remainingNestedJobProcesses')!=0
            or generation.get('remainingParentJobProcesses')!=1 or generation.get('cleanupErrors')!=[]
            or generation.get('cacheManagerClosed') is not True or generation.get('launchPinsVerifiedAtEnd') is not True
            or generation.get('reservedHostBytes')!=16*1024**3 or generation.get('reservedOtherBytes')!=10*1024**3
            or generation.get('minimumHostAvailableBytes')!=8*1024**3 or generation.get('absoluteHostAvailableBytes')!=2*1024**3):
        raise ValueError('Core cache-launch policy/lifecycle proof differs')
    refresh = generation.get('cacheRefreshPolicy', {})
    if (not isinstance(refresh, dict) or type(refresh.get('refreshSeconds')) not in (int, float)
            or refresh != {'kind':'start-to-start-v1','managerVersion':8,'refreshSeconds':.25,'selectedViewValidation':True}):
        raise ValueError('Core cache refresh/selected-view policy differs')
    expected_workers=residency_workers.select(signature['hardwarePlan']['hardware'])
    if signature.get('residencyWorkerPlan')!=expected_workers or generation.get('residencyWorkerPlan')!=expected_workers:
        raise ValueError('Core residency hardware worker plan differs')
    metrics=generation.get('cacheManagerMetrics',{})
    if any(metrics.get(key)!=expected_workers[key] for key in ('queryWorkers','validationWorkers')):
        raise ValueError('Core residency execution workers differ')
    if (type(metrics.get('refreshSeconds')) not in (int,float) or metrics.get('refreshSeconds')!=.25
            or metrics.get('refreshScheduling')!='start-to-start-v1'
            or metrics.get('observerSource')!='owned-readonly-residency-observation-v6'
            or metrics.get('selectedViewValidation') is not True or metrics.get('queryBatchPages')!=65536):
        raise ValueError('Core actual cache refresh execution differs')
    numpy=signature.get('numpyRuntime',{})
    if (generation.get('numpyRuntime')!=numpy or numpy.get('version') not in ('2.3.5','2.5.4')
            or type(numpy.get('files')) is not int or not 1<=numpy['files']<=4096):
        raise ValueError('Core vector runtime proof differs')
    if type(numpy.get('package')) is not str or not numpy['package']:
        raise ValueError('Core vector package identity missing')
    package=Path(numpy['package']).resolve()
    metadata=package.parent/('numpy-'+numpy['version']+'.dist-info')/'METADATA'
    def vector_pins(pins):
        selected={}
        for path,digest in pins.items():
            p=Path(path).resolve()
            if ((p.is_relative_to(package) and p.suffix in ('.py','.pyd','.dll','.so'))
                    or p.parent==package.parent/'numpy.libs' or p==metadata):
                if not re.fullmatch('[0-9a-f]{64}',digest):raise ValueError('Invalid vector runtime pin')
                selected[str(p)]=digest
        return selected
    signed=vector_pins(signature.get('pins',{}))
    actual=vector_pins(generation.get('launchPins',{}))
    if (package.name!='numpy' or len(signed)!=numpy['files'] or signed!=actual
            or str(metadata) not in signed or not any(Path(p).suffix in ('.pyd','.so') for p in signed)):
        raise ValueError('Core vector runtime files are not bound to actual launch pins')
    recipe=read(work/'launch.request.json')
    if generation.get('request')!=recipe or recipe['schema']!='rbt-cache-launch-v10':raise ValueError('Actual core launch recipe differs')
    if (recipe['input']['sha256']!=signature['sourceSha256'] or Path(recipe['input']['path']).resolve()!=Path(signature['input']).resolve()
            or recipe['nodeMap']!=signature['nodemapType'] or recipe['jvmPolicy']!=signature['jvmPolicy']
            or recipe['heapMiB']!=int(signature['heap'][:-1])*1024 or recipe['memoryMiB']!=signature['memoryMiB']
            or Path(recipe['workRoot']).resolve()!=(work/'generation').resolve()):
        raise ValueError('Core input/node/JVM recipe identity differs')
    if generation.get('jvmPolicy')!=jvm.verify_startup(signature['jvmPolicy'],work/'generation/java.stdout.log'):
        raise ValueError('Actual core JVM startup flags differ')
    if validation.get('minimumHostFreeBytes')!=8*1024**3:raise ValueError('QA host floor differs')
    kernel=manager.get('kernel',{})
    if manager.get('status')!='complete' or kernel.get('aggregateCommitLimitBytes')!=signature['memoryMiB']*1024**2 or kernel.get('limitFlags')!=0x2200:
        raise ValueError('Core manager/tree aggregate cap differs')
    return generation


def core_layers(contract):
    rows = read(contract)['layers']
    names = {row['id'] for row in rows}
    if len(rows) != 59 or len(names) != 59 or not EXCLUDED <= names:
        raise ValueError('Core ownership requires the reviewed disjoint 59-layer contract')
    return sorted(names-EXCLUDED)


def identity(path, expected=None, crc=None):
    path = Path(path).resolve(); before = path.stat()
    digest = hashlib.sha256(); checksum = 0
    with path.open('rb') as stream:
        while chunk := stream.read(4*1024**2):
            digest.update(chunk)
            if crc is not None: checksum = zlib.crc32(chunk, checksum)
    after = path.stat()
    if (before.st_size, before.st_mtime_ns) != (after.st_size, after.st_mtime_ns):
        raise ValueError('Core source changed during hashing: '+str(path))
    result = {'path': str(path), 'bytes': after.st_size, 'sha256': digest.hexdigest()}
    if expected is not None and any(result[k] != expected[k] for k in ['bytes', 'sha256']):
        raise ValueError('Core source identity differs: '+str(path))
    if crc is not None and f'{checksum:08x}' != crc:
        raise ValueError('Core extracted source CRC differs: '+str(path))
    return result


def verify_country(source, state, parent, area_rules_sha):
    if state.get('status') != 'complete' or state.get('kind') not in ['country-validation-osm-v1', 'country-member-completed-osm-v1']:
        raise ValueError('Core generation requires a verified complete country input')
    actual = identity(source, state)
    signature = state.get('signature', {})
    if hashlib.sha256(json.dumps(signature, sort_keys=True).encode()).hexdigest() != state.get('signatureSha256'):
        raise ValueError('Country source signature differs')
    recipe = signature.get('recipe', {})
    if state.get('parentSourceSha256') != parent or recipe.get('inputSha256') != parent or state.get('nodeReferences') != 'complete':
        raise ValueError('Country source parent/node proof differs')
    if bounds(state['processingBounds']) != recipe.get('processingBounds') or bounds(state['comparisonBounds']) != recipe.get('comparisonBounds'):
        raise ValueError('Country bounds differ from the frozen recipe')
    if not contains(state['processingBounds'], state['comparisonBounds']) or state.get('spatialContext', {}).get('scope') != 'processing-bounds-not-global-closure':
        raise ValueError('Country source has undeclared spatial context')
    area = state['mappedAreaRelationReferences']; river = state['waterwayRelationReferences']
    verify_members(area, river, actual['sha256'])
    if any(r.get('areaRulesSha256') != area_rules_sha or r.get('inputBytes') != actual['bytes'] for r in [area, river]):
        raise ValueError('Country member rule/byte proof differs')
    proofs = state.get('artifacts', [])
    if not proofs: raise ValueError('Country source has no durable preparation evidence')
    for item in proofs:
        if sha(item['path']) != item['sha256']: raise ValueError('Country preparation evidence changed')
    return actual


def dam_identity(root, source_sha, profile, compatibility, graph_keys='legacy'):
    from .graph_keys import context_identity
    root = Path(root); mapping = root/'vendor/rbt-schema/import/osm'
    files = {p.name: sha(p) for p in mapping.glob('*.yml')}
    files['../imposm_base.yml'] = sha(mapping.parent/'imposm_base.yml')
    mapping_sha = hashlib.sha256(json.dumps(files, sort_keys=True, separators=(',', ':')).encode()).hexdigest()
    return context_identity({'version': 'dam-target-envelopes-v1', 'sourceSha256': source_sha,
            'mappingSha256': mapping_sha, 'tagCompatibility': compatibility, 'nodeCoordinates': 'imposm',
            'profileSha256': sha(profile), 'sdkSha256': sha(root/'.tools/planetiler/planetiler-d88cf89.jar'),
            'sourceReviewConfigSha256': sha(root/'config/source-geometry-exceptions.json')}, graph_keys)


def verify_dam(path, expected):
    state = read(str(path)+'.source.json')
    if state.get('status') != 'complete' or state.get('identity') != expected:
        raise ValueError('Core dam context has different source/profile/rules')
    audit = state.get('sourceGeometryAudit', {})
    if audit.get('status') != 'pass' or audit.get('identity') != expected or audit.get('targetFailureCount') != 0 or state.get('sdkGeometryFailures') != {} or state.get('partialSourceGeometryAudit') != []:
        raise ValueError('Core dam context has failed/incomplete geometry audit')
    return identity(path, state)


def verify_build(build, signature, inventory, profile_sha, contract_sha, credits_sha):
    if signature.get('kind') != 'country-core-family-v5' or signature.get('nodemapType') not in ('array','sparsearray','sortedtable'):
        raise ValueError('Unsupported version-five core request')
    if build.get('status') != 'partial-development' or build.get('processingFailures') != 0 or build.get('sdkGeometryFailureCount') != 0:
        raise ValueError('Core generation has missing/nonzero processing/SDK loss counters')
    for key, value in {'profileArtifactSha256': profile_sha, 'contractSha256': contract_sha, 'sourceCreditsSha256': credits_sha,
                       'osmSourceSha256': signature['sourceSha256'], 'osmParentSourceSha256': signature['parentSourceSha256'],
                       'osmPbfSourceRead': True, 'nodeCoordinates': 'imposm', 'nativePolygonRepair': False, 'landcoverCellPartition': False}.items():
        if build.get(key) != value: raise ValueError('Core build provenance differs: '+key)
    if set(build.get('enabledLayers', [])) != set(signature['layers']): raise ValueError('Core emitted layer ownership differs')
    if any(build.get(k) != v for k, v in signature['profileOptions'].items()): raise ValueError('Core profile options were ignored/differ')
    if build.get('maximumHeapBytes') != int(signature['heap'][:-1])*1024**3:
        raise ValueError('Core Java heap was ignored/differs')
    arguments = set(build.get('commandArguments', []))
    required_arguments = {'--dam-context='+signature['damContext']['path'], '--nodemap-type='+signature['nodemapType'], '--nodemap-storage=mmap',
                          '--threads='+str(signature['threads']), '--bounds='+','.join(map(str, signature['bounds']))}
    if 'jtsGraphKeys' in signature['profileOptions']:
        required_arguments.add('--jts-graph-keys='+signature['profileOptions']['jtsGraphKeys'])
    if not required_arguments <= arguments: raise ValueError('Core command settings were ignored/differ')
    if any(row.get('reviewed') is not True for row in build.get('partialSourceGeometryAudit', [])):
        raise ValueError('Core source geometry has unreviewed partial assembly')
    expected = {}
    for group in inventory:
        if group['id'].endswith('_context') or group['id'] == 'nga_places_index': continue
        for item in group['files']: expected[item['path']] = (item, group['manifest'])
    seen_ids = set()
    for item in build.get('auxiliaryInputs', []):
        path = str(Path(item['path']).resolve())
        if path not in expected: raise ValueError('Core consumed an uninventoried auxiliary')
        file, manifest = expected[path]
        if item.get('bytes') != file['bytes'] or item.get('provenanceSha256') != manifest['sha256'] or Path(item['provenanceFile']).resolve() != Path(manifest['path']):
            raise ValueError('Core consumed different auxiliary bytes/provenance')
        if 'sha256' in item and item['sha256'] != file['sha256']: raise ValueError('Core consumer source hash differs')
        seen_ids.add(item['id'])
    required = {'disdi', 'ne_physical_centerlines', 'natural_earth_10m', 'osm_ocean', 'osm_icesheet',
                'nga_geonames_populated_places', 'ourairports_airports', 'ourairports_runways', 'hydrographic_labels'}
    required |= {f'adm{z}_{kind}' for z in range(3) for kind in ['line', 'label']}
    if seen_ids != required: raise ValueError('Core auxiliary consumer inventory is incomplete')
    index = next(group for group in inventory if group['id'] == 'nga_places_index')['files'][0]
    if build.get('ngaPlaceIndex', {}).get('sha256') != index['sha256']: raise ValueError('Core used a different/missing NGA place index')


def publication_context(state, build, layers, contract, credits):
    """Validate the supported core receipt independently during final assembly."""
    signature = state.get('signature', {})
    if state.get('status') != 'validated-core-family-development' or set(signature.get('layers', [])) != set(layers) or len(layers) != 54 or EXCLUDED & set(layers):
        raise ValueError('Unsupported/incomplete core family receipt')
    if hashlib.sha256(json.dumps(signature, sort_keys=True).encode()).hexdigest() != state.get('signatureSha256'):
        raise ValueError('Core family signature differs')
    verify_resources(state)
    pins = signature.get('pins', {})
    for group in state['auxiliaryInventory']:
        for item in [group['manifest'], *group['files']]:
            if pins.get(item['path']) != item['sha256']: raise ValueError('Core inventory is not signed by its run')
    for name in ['sourceSha256', 'parentSourceSha256']:
        if not re.fullmatch('[0-9a-f]{64}', signature.get(name, '')): raise ValueError('Core source identity missing')
    verify_build(build, signature, state['auxiliaryInventory'], build['profileArtifactSha256'], contract, credits)
    if 'military' in signature:
        from . import military_core
        selected = next(group for group in state['auxiliaryInventory'] if group['id'] == 'disdi')
        if signature['military'].get('source') != selected: raise ValueError('Signed military source differs from consumed inventory')
        parent = selected.get('rawPreparation', {})
        if pins.get(parent.get('path')) != parent.get('sha256') or not parent:
            raise ValueError('Raw military preparation is not signed by its run')
        required = military_core.verify_native(build, signature, expected_root=Path(signature['workDirectory'])/'generation/native/shared-native-pool')
        required += [Path(row['snapshot']) for row in signature['military']['runtime']['files'].values()]
        evidence = {str(Path(item['path']).resolve()): item['sha256'] for item in state['artifacts']}
        if any(evidence.get(str(path.resolve())) != sha(path) for path in required):
            raise ValueError('Military publication lacks durable native/runtime evidence')
    return {'scope': 'complete-country-parent-input', 'sourceSha256': signature['sourceSha256'],
            'parentSourceSha256': signature['parentSourceSha256'], 'processingBounds': signature['processingBounds'],
            'emissionBounds': signature['bounds'], 'globalClosureProven': False, 'globalAuxiliaryContextVerified': True}
