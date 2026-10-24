"""Validate country selection and source identity independently of running tools."""
import hashlib
import json
import math
from pathlib import Path
import re
from .storage_paths import repository_relative


def read(path):return json.loads(Path(path).read_text(encoding='utf-8-sig'))
def sha(path):
    with Path(path).open('rb') as stream:return hashlib.file_digest(stream,'sha256').hexdigest()


def bounds(value):
    if not isinstance(value,list) or len(value)!=4 or any(isinstance(x,bool) or not isinstance(x,(int,float)) or not math.isfinite(x) for x in value):raise ValueError('Expected four finite geographic coordinates')
    w,s,e,n=value
    if not -180<=w<e<=180 or not -85.05<=s<n<=85.05:raise ValueError('Invalid country bounds')
    return value


def contains(outer,inner):return outer[0]<=inner[0] and outer[1]<=inner[1] and outer[2]>=inner[2] and outer[3]>=inner[3]


def outline_bounds(path):
    path=Path(path)
    if path.stat().st_size>1024**2:raise ValueError('Country selection outline exceeds one MiB')
    points=[]
    if path.suffix=='.poly':
        for line in path.read_text(encoding='utf-8').splitlines():
            fields=line.split()
            if len(fields)==2:
                try:points.append(tuple(map(float,fields)))
                except ValueError:pass
    elif path.suffix=='.geojson':
        value=read(path);value=value['geometry'] if value.get('type')=='Feature' else value
        if value.get('type') not in ['Polygon','MultiPolygon']:raise ValueError('Country outline must be polygonal')
        def visit(coords,depth=0):
            if depth>5:raise ValueError('Invalid outline coordinate nesting')
            if len(coords)==2 and all(isinstance(x,(int,float)) and not isinstance(x,bool) for x in coords):points.append(tuple(coords))
            else:
                for item in coords:visit(item,depth+1)
        visit(value['coordinates'])
    else:raise ValueError('Use a frozen .poly or polygon .geojson selection outline')
    if len(points)<3 or any(not math.isfinite(x) or not math.isfinite(y) or not -180<=x<=180 or not -85.05<=y<=85.05 for x,y in points):raise ValueError('Invalid outline points')
    return [min(x for x,y in points),min(y for x,y in points),max(x for x,y in points),max(y for x,y in points)]


def load_spec(path,root):
    spec=read(path)
    if spec.get('formatVersion')!=1 or spec.get('kind')!='country-validation-osm-v1' or not re.fullmatch('[a-z][a-z0-9-]{2,63}',spec.get('id','')):raise ValueError('Invalid country recipe')
    if spec.get('strategy')!='smart' or spec.get('strategyOptions')!=['types=multipolygon,boundary,waterway']:raise ValueError('Country extraction requires complete mapped area/boundary/waterway members')
    if not re.fullmatch('[0-9a-f]{64}',spec.get('inputSha256','')) or type(spec.get('inputBytes')) is not int or spec['inputBytes']<=0:raise ValueError('Pin the original parent SHA and byte count')
    processing=bounds(spec['processingBounds']);comparison=bounds(spec['comparisonBounds']);outline=bounds(spec['outline']['bounds'])
    if not contains(processing,comparison) or not contains(comparison,outline):raise ValueError('Processing and comparison bounds must contain the frozen outline')
    for key in ['input','outline']:
        value=spec[key]['path'] if key=='outline' else spec[key]
        target=(root/value).resolve()
        repository_relative(target, root)
        if not target.is_file():raise ValueError('Country input/outline must exist within the configured repository/data roots')
    if sha(root/spec['outline']['path'])!=spec['outline']['sha256']:raise ValueError('Frozen country outline changed')
    if outline_bounds(root/spec['outline']['path'])!=outline:raise ValueError('Country outline envelope differs from declared coordinates')
    if spec.get('spatialContext')!='processing-bounds-not-global-closure':raise ValueError('Declare the finite country context honestly')
    return spec


def input_identity(source,expected_sha,expected_bytes,rehash=False):
    source=source.resolve();before=source.stat();cache_path=Path(str(source)+'.sha256.json');cache=read(cache_path) if cache_path.exists() else {}
    usable=(not rehash and cache.get('status')=='complete' and cache.get('bytes')==before.st_size and cache.get('mtimeNs')==before.st_mtime_ns and Path(cache.get('path','')).resolve()==source and re.fullmatch('[0-9a-f]{64}',cache.get('sha256','')))
    digest=cache['sha256'] if usable else sha(source)
    after=source.stat()
    if (before.st_size,before.st_mtime_ns)!=(after.st_size,after.st_mtime_ns):raise RuntimeError('Parent changed while verifying identity')
    if digest!=expected_sha or before.st_size!=expected_bytes:raise ValueError('Country parent differs from the pinned planet snapshot')
    return {'path':str(source),'bytes':before.st_size,'mtimeNs':before.st_mtime_ns,'sha256':digest,'verification':'matching-verified-checksum-cache' if usable else 'full-sha256','cacheSha256':sha(cache_path) if usable else None}


def verify_members(area,river,digest):
    if any(r.get('status')!='complete' or r.get('inputSha256')!=digest or r.get('missingRequiredWayMembers')!=0 for r in [area,river]):raise ValueError('Country input has incomplete or differently hashed required members')
