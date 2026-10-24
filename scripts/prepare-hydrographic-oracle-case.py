"""Freeze raw US/NGA rows and complete shared NE context for original hydrographic comparisons."""
import argparse
from collections import Counter
import csv
import hashlib
import json
import os
from pathlib import Path
import shutil
from datetime import datetime, timezone

ROOT=Path(__file__).resolve().parents[1]
CLASSES={'Stream','Reservoir','Lake','Spring','Canal','Bay','Swamp','Basin','Channel','Gut','Bend','Falls','Rapids','Glacier','Arroyo','Sea'}

def sha(path):
    with Path(path).open('rb') as stream:return hashlib.file_digest(stream,'sha256').hexdigest()

def verify(path, expected):
    before=Path(path).stat()
    if sha(path)!=expected:raise ValueError('Frozen hydrographic source differs: '+str(path))
    after=Path(path).stat()
    if (before.st_size,before.st_mtime_ns)!=(after.st_size,after.st_mtime_ns):raise ValueError('Source changed during hashing')

def raw_records(path, delimiter):
    """Yield parsed fields alongside exact original record bytes, including quoted newlines."""
    with Path(path).open('rb') as stream:
        pending=[]
        def lines():
            for index,line in enumerate(stream):
                pending.append(line)
                if sum(map(len,pending))>1024**2:raise ValueError('Raw source record exceeds one MiB')
                yield line.decode('utf-8-sig' if index==0 else 'utf-8')
        reader=csv.reader(lines(),delimiter=delimiter,strict=True)
        fields=next(reader);header=b''.join(pending);pending.clear()
        if len(set(fields))!=len(fields):raise ValueError('Duplicate raw field names')
        yield fields,header
        for row in reader:
            raw=b''.join(pending);pending.clear()
            if len(row)!=len(fields):raise ValueError('Raw source schema/record differs')
            yield dict(zip(fields,row)),raw

def inside(row, longitude, latitude, areas):
    lon,lat=float(row[longitude]),float(row[latitude])
    if not -180<=lon<=180:lon=(lon+180)%360-180
    return [area['id'] for area in areas if area['comparisonBounds'][0]<=lon<=area['comparisonBounds'][2] and area['comparisonBounds'][1]<=lat<=area['comparisonBounds'][3]]

def main():
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--output-directory',type=Path,required=True);args=parser.parse_args()
    out=args.output_directory.resolve()
    if out.exists() or not out.is_relative_to((ROOT/'test-output').resolve()):raise ValueError('Use a fresh generated case directory')
    recipe_path=ROOT/'config/us-validation-areas.json';recipe=json.loads(recipe_path.read_text());inputs={};parents=[]
    for name in ['usgs','nga','natural_earth']:
        if name=='usgs':
            p=ROOT/recipe['sources']['usgs']['path'];expected=recipe['sources']['usgs']['sha256']
        elif name=='nga':
            p=ROOT/'test-data/auxiliary/nga-rest/global/hydrographic/records.tsv';state=json.loads((p.parent/'records.source.json').read_text());expected=state['sha256']
        else:
            state=json.loads((ROOT/'test-data/prepared/adapters/natural_earth_10m/selected.source.json').read_text());p=ROOT/state['path'];expected=state['sha256']
        verify(p,expected);inputs[name]=p;parents.append({'id':name,'path':str(p),'bytes':p.stat().st_size,'sha256':expected})
    os.environ['GDAL_DATA']=str(ROOT/'.tools/geo/Library/share/gdal');os.environ['PROJ_DATA']=str(ROOT/'.tools/geo/Library/share/proj')
    from osgeo import gdal
    dataset=gdal.OpenEx(str(inputs['natural_earth']),gdal.OF_VECTOR)
    if dataset is None:raise ValueError('Cannot inspect shared Natural Earth context')
    ne_names=set();ne_counts={}
    for name in ['ne_10m_geography_marine_polys','ne_10m_lakes']:
        layer=dataset.GetLayerByName(name);ne_counts[name]=layer.GetFeatureCount()
        for feature in layer:
            value=feature.GetField('name')
            if value:ne_names.add(value.lower())
    dataset=None
    out.mkdir();reports={};files=[]
    for name,delimiter,lon,lat in [('usgs','|','prim_long_dec','prim_lat_dec'),('nga','\t','long_dd','lat_dd')]:
        target=out/('DomesticNames_National.txt' if name=='usgs' else 'Hydrographic.txt');records=raw_records(inputs[name],delimiter);fields,header=next(records)
        counts=Counter();coverage={a['id']:Counter() for a in recipe['areas']};picked=0;examined=0;matched=0;unwrapped=[];row_ids=[]
        with target.open('xb') as sink:
            sink.write(header)
            for row,raw in records:
                examined+=1;areas=inside(row,lon,lat,recipe['areas']);eligible=name=='usgs' and row['feature_class'] in CLASSES and row['bgn_type']=='Official' and bool(row['feature_name'])
                sample=eligible and counts[row['feature_class']]<2
                collision=name=='usgs' and row['feature_name'].lower() in ne_names
                wrapped=name=='usgs' and not -180<=float(row[lon])<=180
                if not (areas or sample or collision or wrapped):continue
                picked+=1
                if picked>20000 or sink.tell()+len(raw)>8*1024**2:raise ValueError('Selected raw case exceeds 20,000 rows / 8 MiB')
                sink.write(raw)
                if eligible:counts[row['feature_class']]+=1
                if collision:matched+=1
                if wrapped:unwrapped.append({k:row[k] for k in ['feature_id','feature_name','feature_class','bgn_type',lon,lat]})
                for area in areas:
                    coverage[area][row['feature_class'] if eligible else 'excluded-or-NGA']+=1
                row_ids.append(row['feature_id'] if name=='usgs' else row['objectid'])
        if name=='usgs' and CLASSES-set(counts):raise ValueError('Source has no selected real positives for classes: '+str(sorted(CLASSES-set(counts))))
        reports[name]={'sourceRowsExamined':examined,'selectedRows':picked,'columns':fields,'officialClasses':dict(counts),'namedCuratedContextMatches':matched,'comparisonAreaRows':{k:dict(v) for k,v in coverage.items()},'unwrappedRows':unwrapped,'sourceRowIds':row_ids,'selection':'USGS: all geographic rows, two real official samples per hydro class, all globally NE-named rows and all longitude exceptions; NGA: every raw row in selected coordinate rectangles, before DISTINCT/eligibility'}
        files.append({'id':name,'filename':target.name,'bytes':target.stat().st_size,'sha256':sha(target),'rows':picked})
    ne=out/'natural-earth.gpkg';shutil.copyfile(inputs['natural_earth'],ne);files.append({'id':'natural_earth','filename':ne.name,'bytes':ne.stat().st_size,'sha256':sha(ne),'layers':ne_counts})
    for parent in parents:verify(parent['path'],parent['sha256'])
    if sum(f['bytes'] for f in files)>128*1024**2:raise ValueError('Shared input exceeds 128 MiB')
    result={'kind':'original-abt-hydrographic-case-v1','status':'complete','createdUtc':datetime.now(timezone.utc).isoformat(),'targetAbtCommit':recipe['targetAbtCommit'],'parents':parents,'files':files,'selection':reports,'areas':recipe['areas'],'recipeSha256':sha(recipe_path),'preparerSha256':sha(Path(__file__)),'scope':'Raw USGS/NGA selected rows retain exact bytes and full columns; NGA coordinate groups selected before deduplication, complete shared prepared Natural Earth marine/lake name/geometry context. No raw NE download-import parity or complete global hydrographic coverage claim.'}
    (out/'case.json').write_text(json.dumps(result,indent=2,ensure_ascii=False)+'\n',encoding='utf-8',newline='');print('READY raw hydrographic original case '+str(out),flush=True)

if __name__=='__main__':main()
