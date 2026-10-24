"""Run the production hydrographic SELECT over identical raw oracle-case inputs."""
import argparse
import hashlib
import importlib.util
import json
from pathlib import Path
from datetime import datetime,timezone

ROOT=Path(__file__).resolve().parents[1]
def sha(path):
    with Path(path).open('rb') as stream:return hashlib.file_digest(stream,'sha256').hexdigest()

def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--case',type=Path,required=True);p.add_argument('--case-sha256',required=True);p.add_argument('--output-directory',type=Path,required=True);args=p.parse_args()
    source=args.case.resolve();out=args.output_directory.resolve();manifest=source/'case.json'
    if out.exists() or not out.is_relative_to((ROOT/'test-output').resolve()) or sha(manifest)!=args.case_sha256:raise ValueError('Use identical verified case and fresh generated adapter output')
    case=json.loads(manifest.read_text());inputs={}
    if case.get('status')!='complete' or case.get('kind')!='original-abt-hydrographic-case-v1':raise ValueError('Unverified case')
    for row in case['files']:
        if Path(row['filename']).name!=row['filename']:raise ValueError('Source path escapes case')
        path=source/row['filename']
        if path.stat().st_size!=row['bytes'] or sha(path)!=row['sha256']:raise ValueError('Shared raw input changed')
        inputs[row['id']]=path
    if set(inputs)!={'usgs','nga','natural_earth'}:raise ValueError('Incomplete raw context')
    helper=ROOT/'scripts/prepare-hydrographic.py';spec=importlib.util.spec_from_file_location('production_hydro',helper);production=importlib.util.module_from_spec(spec);spec.loader.exec_module(production)
    import duckdb
    out.mkdir();(out/'scratch').mkdir();con=duckdb.connect();con.execute("LOAD spatial;SET threads=2;SET memory_limit='512MB';SET geometry_always_xy=true;CREATE SCHEMA aux_data")
    literal=production.literal;con.execute('SET temp_directory='+literal(out/'scratch'))
    try:
        for family,name,delimiter,lon,lat in [('usgs','usgs_domestic_names','|','prim_long_dec','prim_lat_dec'),('nga','nga_geonames_hydrographic','\t','long_dd','lat_dd')]:
            longitude=production.source_longitude_sql(lon,name)
            con.execute(f"CREATE VIEW aux_data.{name} AS SELECT *,ST_Point({longitude},{lat}::DOUBLE) AS geometry FROM read_csv({literal(inputs[family])},delim={literal(delimiter)},header=true,all_varchar=true,nullstr='',strict_mode=true)")
        for layer in ['ne_10m_geography_marine_polys','ne_10m_lakes']:
            con.execute(f"CREATE VIEW aux_data.{layer} AS SELECT * EXCLUDE(geom),geom AS geometry FROM ST_Read({literal(inputs['natural_earth'])},layer={literal(layer)})")
        sql=production.query();con.execute('CREATE TEMP TABLE selected AS '+sql);output=out/'labels.parquet'
        con.execute(f"COPY selected TO {literal(output)} (FORMAT PARQUET,COMPRESSION ZSTD)")
        rows=con.execute('SELECT name,desig_cd,class,name_rank,display,scalerank,min_label,ST_X(geometry),ST_Y(geometry) FROM selected ORDER BY name NULLS FIRST,ST_X(geometry),ST_Y(geometry),desig_cd NULLS FIRST').fetchall()
        count,invalid=con.execute('SELECT count(*),count(*) FILTER(WHERE geometry IS NULL OR NOT ST_IsValid(geometry) OR ST_X(geometry) NOT BETWEEN -180 AND 180 OR ST_Y(geometry) NOT BETWEEN -90 AND 90) FROM selected').fetchone()
        if not count or invalid:raise ValueError('Candidate adapter has invalid/missing output')
        (out/'rows.json').write_text(json.dumps({'columns':['name','desig_cd','class','name_rank','display','scalerank','min_label','longitude','latitude'],'rows':rows},ensure_ascii=False)+'\n',encoding='utf-8',newline='')
    finally:con.close()
    for row in case['files']:
        if sha(inputs[row['id']])!=row['sha256']:raise ValueError('Shared input changed during query')
    result={'kind':'same-input-hydrographic-oracle-candidate-v1','status':'complete','scope':case['scope'],'path':str(output),'bytes':output.stat().st_size,'sha256':sha(output),'rows':count,'caseSha256':sha(manifest),'productionAdapterSha256':sha(helper),'productionSqlSha256':sha(production.RULE),'selectSha256':hashlib.sha256(sql.encode()).hexdigest(),'producerSha256':sha(Path(__file__)),'duckdbVersion':duckdb.__version__,'geometryAxisOrder':'xy','completedUtc':datetime.now(timezone.utc).isoformat(),'sources':case['files']}
    (out/'labels.source.json').write_text(json.dumps(result,indent=2)+'\n',encoding='utf-8',newline='');print('READY identical-input hydrographic candidate rows '+str(count),flush=True)

if __name__=='__main__':main()
