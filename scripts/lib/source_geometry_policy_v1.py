"""Verify complete typed source-outcome evidence, never a geometry-loss waiver."""
import hashlib
import json
from pathlib import Path

SDK_PREFIXES=('feature_point_','feature_line_','feature_partial_line_','feature_polygon_',
 'feature_centroid_','feature_centroid_if_convex_','feature_point_on_surface_',
 'feature_innermost_point_','feature_line_midpoint_','feature_point_along_line_',
 'min_zoom_for_size_failure','source_feature_pixel_size_at_zoom_failure',
 'slice_line_or_polygon_','write_tile_features_')

def regular(path):
    path=Path(path).absolute()
    if not path.is_file() or any(p.is_symlink() or p.is_junction() for p in (path,*path.parents)):
        raise ValueError('Regular source-outcome evidence without reparse traversal required')
    return path

def integer(value,minimum,maximum):
    if type(value)is not int or not minimum<=value<=maximum:
        raise ValueError('Finite integer source-outcome field required')
    return value

def verify(build,archive,input_sha256,profile_sha256):
    """Return independent journal/summary pins, preserving strict legacy behavior."""
    if build.get('failureExamples')!=[]:
        raise ValueError('Missing/nonempty unexpected processing diagnostics')
    policy=build.get('sourceGeometryPolicy',{})
    if policy.get('osmAuditRequired') is False:
        if (policy != {'policy': 'repair', 'osmAuditRequired': False}
                or build.get('osmPbfSourceRead') is not False
                or build.get('partialSourceGeometryAudit') != []):
            raise ValueError('Explicit clean non-OSM source policy required')
        return None
    if policy.get('policy')!='repair':
        if build.get('partialSourceGeometryAudit')!=[]:
            raise ValueError('Legacy source geometry has missing/nonempty partial diagnostics')
        return None
    if (policy.get('formatVersion')!=1 or policy.get('algorithm')!='complete-source-imposm-recovery-v1'
        or policy.get('sourceStageStatus')!='complete-source-stage' or policy.get('sourceStageSealed')is not True
        or policy.get('failure')is not None):
        raise ValueError('Qualified general source policy and complete source stage required')
    provenance=policy.get('provenance',{})
    if provenance.get('inputSha256')!=input_sha256 or provenance.get('profileIdentity')!=profile_sha256:
        raise ValueError('Source-outcome input/profile provenance differs')
    integer(provenance.get('inputBytes'),1,10**15)
    maximum_unusable=integer(policy.get('maximumUnusablePolygons'),1,100000)
    maximum_partial=integer(policy.get('maximumPartialPolygons'),1,100000)
    unusable_count=integer(policy.get('unusablePolygonCount'),0,maximum_unusable)
    partial_count=integer(policy.get('partialPolygonCount'),0,maximum_partial)
    maximum_bytes=integer(policy.get('maximumJournalBytes'),1024**2,1024**3)
    length=integer(policy.get('journalBytes'),0,maximum_bytes)
    journal=regular(str(Path(archive).absolute())+'.source-geometry.jsonl')
    summary=regular(str(Path(archive).absolute())+'.source-geometry.json')
    if (Path(policy.get('journal','')).absolute()!=journal or Path(policy.get('summary','')).absolute()!=summary
        or journal.stat().st_size!=length or summary.stat().st_size>1024**2):
        raise ValueError('Source-outcome evidence path/size differs')
    digest=hashlib.sha256();unusable=set();partial={}
    with journal.open('rb') as stream:
        while True:
            line=stream.readline(4097)
            if not line:break
            if len(line)>4096 or not line.endswith(b'\n'):
                raise ValueError('Truncated or oversized source-outcome record')
            digest.update(line);row=json.loads(line)
            identifier=integer(row.get('id'),1,2**63-1)
            if row.get('source')!='osm' or row.get('type')!='relation' or identifier in unusable or identifier in partial:
                raise ValueError('Duplicate/contradictory/non-relation source outcome')
            if row.get('kind')=='unusable-polygon':
                if set(row)!={'kind','source','type','id','reason','referencesComplete'} or row.get('reason')!='osm_source_polygon_unusable' or row.get('referencesComplete')is not True:
                    raise ValueError('Only typed complete-source unusable polygons may be omitted')
                unusable.add(identifier)
            elif row.get('kind')=='retained-partial':
                if set(row)!={'kind','source','type','id','unclosedRings','closedRings'}:
                    raise ValueError('Unexpected retained-partial evidence fields')
                partial[identifier]=(integer(row.get('unclosedRings'),1,2000000),integer(row.get('closedRings'),1,2000000))
            else:raise ValueError('Unknown source-outcome category')
            if len(unusable)>maximum_unusable or len(partial)>maximum_partial:
                raise ValueError('Source outcome budget exceeded')
    if len(unusable)!=unusable_count or len(partial)!=partial_count or digest.hexdigest()!=policy.get('journalSha256'):
        raise ValueError('Full source journal count/hash conservation differs')
    audit=json.loads(summary.read_text(encoding='utf-8'))
    if (audit.get('status')!='complete-source-stage' or audit.get('processingFailures')!=0
        or audit.get('unexpectedSdkLosses')!={} or audit.get('unclassifiedPartialCount')!=0
        or any(audit.get(key)!=value for key,value in policy.items())):
        raise ValueError('Source-stage summary differs from final producer metadata')
    rows=build.get('partialSourceGeometryAudit')
    if not isinstance(rows,list) or len(rows)!=partial_count:
        raise ValueError('Partial source metadata and full journal coverage differ')
    observed=set()
    for row in rows:
        identifier=row.get('id')
        if (row.get('source')!='osm' or row.get('type')!='relation' or identifier in observed
            or row.get('handledByPolicy')is not True or row.get('reviewed')is not False
            or partial.get(identifier)!=(row.get('unclosedRings'),row.get('closedRings'))):
            raise ValueError('Unclassified or inconsistent partial source geometry')
        observed.add(identifier)
    if observed!=set(partial) or build.get('diagnosedSourceGeometryFailures')!=[]:
        raise ValueError('General policy cannot depend on per-input relation-ID reviews')
    known=policy.get('classifiedSdkLosses');counters=build.get('geometryDiagnostics')
    if not isinstance(known,dict) or not isinstance(counters,dict):
        raise ValueError('Complete SDK source-counter reconciliation required')
    for count in counters.values():integer(count,0,2**63-1)
    for key,count in known.items():
        integer(count,1,10**9)
        if not key.endswith('_osm_source_polygon_unusable') or not unusable or type(counters.get(key))is not int or counters[key]<count:
            raise ValueError('Unbound/unknown classified SDK failure')
    unexpected={key:count-known.get(key,0) for key,count in counters.items()
        if key.startswith(SDK_PREFIXES) and count-known.get(key,0)>0}
    if unexpected or build.get('sdkGeometryFailures')!={} or build.get('sdkGeometryFailureCount')!=0:
        raise ValueError('Unexpected SDK geometry losses remain fatal')
    return dict(policy='repair',unusable_polygons=unusable_count,partial_polygons=partial_count,
        journal=dict(path=str(journal),bytes=length,sha256=digest.hexdigest()),
        summary=dict(path=str(summary),bytes=summary.stat().st_size,sha256=hashlib.sha256(summary.read_bytes()).hexdigest()))

def verify_dam(receipt,index,profile_sha256):
    policy=receipt.get('sourceGeometryPolicy',{})
    if policy.get('policy')!='repair':raise ValueError('Prepared general-policy dam context required')
    audit=receipt.get('sourceGeometryAudit',{})
    if (audit.get('status')!='pass' or audit.get('targetFailureCount')!=0
        or audit.get('sourceGeometryPolicy')!=policy
        or audit.get('partialSourceGeometryAudit')!=receipt.get('partialSourceGeometryAudit')
        or audit.get('geometryDiagnostics')!=receipt.get('geometryDiagnostics')):
        raise ValueError('Dam source audit differs from its prepared receipt')
    view=dict(sourceGeometryPolicy=policy,failureExamples=audit.get('targetFailures'),
        partialSourceGeometryAudit=receipt.get('partialSourceGeometryAudit'),
        diagnosedSourceGeometryFailures=audit.get('diagnosedSourceGeometryFailures'),
        geometryDiagnostics=receipt.get('geometryDiagnostics'),sdkGeometryFailures=audit.get('sdkGeometryFailures'),
        sdkGeometryFailureCount=sum(audit.get('sdkGeometryFailures',{}).values()))
    return verify(view,index,receipt.get('targetInputSha256'),profile_sha256)
