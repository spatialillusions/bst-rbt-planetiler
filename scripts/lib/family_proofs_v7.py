"""Read-only provenance gates for supported disjoint family publications."""
import json
from pathlib import Path
import re
import sqlite3


def read(path):return json.loads(Path(path).read_text(encoding='utf-8-sig'))

def verified(path,expected,sha):
    path=Path(path)
    if not isinstance(expected,str) or len(expected)!=64 or sha(path)!=expected:raise ValueError('Evidence SHA mismatch: '+str(path))
    return path

def build_gate(build,profile,contract,layers):
    if build.get('status')!='partial-development' or build.get('processingFailures')!=0 or build.get('sdkGeometryFailureCount')!=0 or build.get('profileArtifactSha256')!=profile or build.get('contractSha256')!=contract or set(build.get('enabledLayers',[]))!=set(layers):raise ValueError('Family build has incompatible layers/contract/profile or missing/nonzero loss counters')

def inspect_family(archive,sha,contract,credits):
    archive=Path(archive).resolve();size=archive.stat().st_size;digest=sha(archive)
    if any(Path(str(archive)+suffix).exists() for suffix in ['-wal','-journal']):raise ValueError('Source archive has a live/recovery journal')
    connection=sqlite3.connect(archive.as_uri()+'?mode=ro',uri=True)
    try:
        connection.execute('PRAGMA query_only=ON');connection.execute('PRAGMA cache_size=-2048')
        if connection.execute('PRAGMA quick_check').fetchone()[0]!='ok':raise ValueError('Family SQLite quick_check failed')
        metadata=dict(connection.execute('SELECT name,value FROM metadata'))
        vectors=json.loads(metadata['json'])['vector_layers'];layers=[row['id'] for row in vectors]
        if not layers or len(set(layers))!=len(layers) or 'contours' in layers or metadata.get('format')!='pbf':raise ValueError('Invalid family vector metadata')
        family=Path(str(archive)+'.family.json');owned=Path(str(archive)+'.build.json');core=Path(str(archive)+'.core.json')
        if core.exists():
            from lib.core_family import publication_context as legacy_context
            from lib.core_family_v2 import publication_context as v2_context
            from lib.core_family_v3 import publication_context as v3_context
            from lib.core_family_v4 import publication_context as v4_context
            from lib.core_family_v5 import publication_context as v5_context
            from lib.core_family_v6 import publication_context as v6_context
            if family.exists():raise ValueError('Archive has ambiguous family receipts')
            receipt=core;state=read(receipt)
            evidence={str(Path(item['path']).resolve()):item['sha256'] for item in state['artifacts']}
            for path,value in evidence.items():verified(path,value,sha)
            if str(owned.resolve()) not in evidence:raise ValueError('Missing core build proof')
            build=read(owned);profile=build['profileArtifactSha256']
            if not any(Path(p).suffix=='.jar' and value==profile for p,value in evidence.items()):raise ValueError('Durable core profile evidence missing')
            declared=state.get('signature',{}).get('layers',[])
            if not set(layers)<=set(declared):raise ValueError('Core vector metadata exceeds declared ownership')
            build_gate(build,profile,contract,declared)
            version=state.get('signature',{}).get('kind')
            modern=version in ('country-core-family-v2','country-core-family-v3','country-core-family-v4','country-core-family-v5','country-core-family-v6')
            publication_context={'country-core-family-v2':v2_context,'country-core-family-v3':v3_context,'country-core-family-v4':v4_context,'country-core-family-v5':v5_context,'country-core-family-v6':v6_context}.get(version,legacy_context)
            context=publication_context(state,build,declared,contract,credits)
            # Country core owns all 54 layers even where some have no eligible
            # features. Keep emitted vector metadata separate from ownership.
            layers=declared
            source_path=Path(str(state['signature']['input'])+'.source.json').resolve()
            if str(source_path) not in evidence:raise ValueError('Missing durable core source receipt')
            source=read(source_path)
            if source.get('status')!='complete' or source.get('sha256')!=state['signature']['sourceSha256'] or source.get('parentSourceSha256')!=state['signature']['parentSourceSha256'] or source.get('processingBounds')!=state['signature']['processingBounds'] or source.get('spatialContext')!=state['sourceContext']:raise ValueError('Core country source context differs')
            reports=[read(p) for p in map(Path,evidence) if p.name=='archive.validation.json']
            metrics=[read(p) for p in map(Path,evidence) if p.name=='metrics.json']
            resources=[p for p in map(Path,evidence) if p.name in ['generate.memory.json','validate.memory.json']]
            if len(reports)!=1 or len(metrics)!=1 or metrics[0].get('exitCode')!=0 or len(resources)!=2:raise ValueError('Core QA/metrics/resource evidence missing')
            if not modern:
                for resource_path in resources:
                    resource=read(resource_path);kernel=resource.get('kernel',{})
                    expected_limit=(state['signature']['memoryMiB'] if resource_path.name=='generate.memory.json' else 4096)*1024**2
                    if resource.get('status')!='complete' or resource.get('exitCode')!=0 or kernel.get('limitFlags')!=0x2200 or kernel.get('processCommitLimitBytes')!=0 or kernel.get('aggregateCommitLimitBytes')!=expected_limit or resource.get('minimumHostFreeBytes')!=state['signature']['minimumHostFreeMiB']*1024**2:raise ValueError('Core resource proof failed')
            report=reports[0];kind='country-core-family'
        elif family.exists():
            receipt=family;state=read(receipt)
            supported={'cemeteries':{'cemetery_label','cemetery_polygon'},'landcover':{'landcover_label','landcover_polygon'}}
            if state.get('status')!='validated-family-development' or state.get('family') not in supported or set(layers)!=supported[state['family']] or set(state.get('sourceSelection',{}).get('completeLayers',[]))!=set(layers) or state['sourceSelection'].get('contextScope')!='complete-parent-input':raise ValueError('Unsupported/incomplete independent family receipt')
            evidence={str(Path(item['path']).resolve()):item['sha256'] for item in state['artifacts']}
            for path,value in evidence.items():verified(path,value,sha)
            def artifact(path):
                resolved=str(Path(path).resolve())
                if resolved not in evidence:raise ValueError('Missing durable family artifact: '+resolved)
                return Path(resolved)
            build=read(artifact(owned));profile=build['profileArtifactSha256']
            if not any(Path(p).suffix=='.jar' and value==profile for p,value in evidence.items()):raise ValueError('Durable family profile evidence missing')
            build_gate(build,profile,contract,layers)
            signature=state.get('signature',{})
            if not all(isinstance(value,str) and re.fullmatch('[0-9a-f]{64}',value) for value in [state.get('parentSourceSha256'),signature.get('sourceSha256')]):raise ValueError('Independent source identity is missing')
            source=read(artifact(str(signature['input'])+'.source.json'))
            if source.get('status')!='complete' or source.get('sha256')!=signature['sourceSha256'] or source.get('parentSourceSha256')!=state['parentSourceSha256'] or source.get('sourceSelection')!=state['sourceSelection']:raise ValueError('Independent source context proof differs')
            if build.get('sourceCreditsSha256')!=credits or build.get('osmParentSourceSha256')!=state.get('parentSourceSha256') or build.get('osmSourceSha256')!=state.get('signature',{}).get('sourceSha256'):raise ValueError('Family source/credit provenance differs')
            reports=[read(p) for p in map(Path,evidence) if p.name=='archive.validation.json']
            metrics=[read(p) for p in map(Path,evidence) if p.name=='metrics.json']
            if len(reports)!=1 or len(metrics)!=1 or metrics[0].get('exitCode')!=0:raise ValueError('Family QA/metrics proof missing')
            report=reports[0];kind='independent-osm-family';context=state['sourceSelection']
        elif owned.exists():
            receipt=owned;state=read(receipt);profile=state.get('profileArtifactSha256')
            if state.get('status')!='partial-development' or state.get('processingFailures')!=0 or state.get('ownership',{}).get('owners',0)<1:raise ValueError('Source is not a complete owned building assembly')
            if layers!=['building_polygon'] or metadata.get('rbt:assembly')!='unique-tile-ownership':raise ValueError('Unsupported building assembly scope')
            pins=state['signature']['pins']
            def pinned_suffix(suffix,expected):
                matches=[(p,h) for p,h in pins.items() if p.replace('\\','/').endswith(suffix)]
                if len(matches)!=1 or matches[0][1]!=expected:raise ValueError('Assembly compatibility pin differs: '+suffix)
                return verified(*matches[0],sha)
            pinned_suffix('/config/layer-contract.json',contract);pinned_suffix('/config/source-credits.json',credits)
            pinned_suffix('/frozen-profile.jar',profile)
            report=read(verified(state['validationReport'],state['validationReportSha256'],sha))
            verified(state['sourceManifest'],state['sourceManifestSha256'],sha)
            owners=0;tile_sum=0
            for count,encoded in connection.execute('SELECT tiles,evidence FROM _rbt_shards'):
                proof=json.loads(encoded);owners+=1;tile_sum+=count
                if proof.get('profileArtifactSha256')!=profile:raise ValueError('Owner profile differs')
                builds=[];validations=[];metrics=[]
                for item in proof['artifacts']:
                    p=verified(item['path'],item['sha256'],sha)
                    if p.name.endswith('.mbtiles.build.json'):builds.append(read(p))
                    elif p.name.endswith('.validation.json'):validations.append(read(p))
                    elif p.name=='metrics.json':metrics.append(read(p))
                if len(builds)!=1 or len(validations)!=1 or len(metrics)!=1 or metrics[0].get('exitCode')!=0:raise ValueError('Owner generation/QA evidence missing')
                build_gate(builds[0],profile,contract,layers)
                # A shard includes its source halo/output neighbours; assembly
                # retains only owned coordinates, so QA can cover more tiles.
                if validations[0].get('tiles',-1)<count or validations[0].get('errors')!=0 or validations[0].get('status') not in ('pass','pass-empty-owned-building-shard'):raise ValueError('Owner tile count/validation differs')
            if owners!=state['ownership']['owners'] or tile_sum!=state['ownership']['tiles']:raise ValueError('Building owner totals differ')
            if report.get('tiles')!=tile_sum:raise ValueError('Whole building QA tile count differs')
            kind='owned-building-family';context={'scope':'complete ownership plan','owners':owners}
            if state['ownership'].get('scope')=='complete-selected-owner-plan':
                from lib.building_owner_export import verify_subset_context
                context=verify_subset_context(connection,state,metadata,sha)
                kind='verified-selected-building-owners'
            elif 'sourceExport' in state or 'rbt:ownership_scope' in metadata:
                raise ValueError('Selected building owner receipt has undeclared scope')
        else:raise ValueError('Archive lacks a supported complete family receipt')
        if state.get('outputBytes')!=size or state.get('outputSha256')!=digest:raise ValueError('Published family archive identity differs')
        if report.get('status')!='pass' or report.get('errors')!=0 or report.get('archiveBytes')!=size or not set(report.get('layers',{}))<=set(layers):raise ValueError('Whole-family QA identity/scope failed')
        return {'archive':str(archive),'sha256':digest,'bytes':size,'receipt':str(receipt),'receiptSha256':sha(receipt),'kind':kind,'profileArtifactSha256':profile,
                'layers':layers,'vectors':vectors,'metadata':metadata,'context':context,'expectedTiles':report['tiles'],'expectedFeaturesByLayer':report['layers']}
    finally:connection.close()
