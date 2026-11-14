"""Prepare six global administrative layers using pinned RBT policy SQL.

Only three SQL dialect adapters are applied: SQL function -> DuckDB macro,
PostgreSQL regexp_match -> nullable list macro, and a streamed equivalent of
the country polygon's float32 Web Mercator area. FieldMaps/LSIB selection,
whitelists, abbreviations, names, joins and exclusions remain the pinned rules.
"""
import argparse
from collections import OrderedDict
from datetime import datetime, timezone
from decimal import Decimal, ROUND_HALF_UP
import hashlib
import json
from pathlib import Path
import tempfile
import duckdb
from osgeo import gdal, ogr, osr
from lib.geodesy import lines, segmentize, within_segment, self_test as geodesy_test

ROOT = Path(__file__).resolve().parents[1]
RULE = ROOT / 'vendor/rbt-schema/carto_sql/027_admin.sql'
LAYERS = ('adm0_line','adm0_label','adm1_line','adm1_label','adm2_line','adm2_label')
gdal.UseExceptions(); ogr.UseExceptions()


def read(path):
    return json.loads(path.read_text(encoding='utf-8-sig'))


def sha(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream,'sha256').hexdigest()


def literal(value):
    return "'" + str(value).replace("'","''") + "'"


def selection(sql, layer):
    marker = f'CREATE MATERIALIZED VIEW export.{layer} AS'
    start = sql.index(marker)+len(marker)
    end = sql.index('\nCREATE INDEX',start)
    result = sql[start:end].strip().removesuffix(';')
    if layer == 'adm0_label':
        original = 'ST_Area(ST_Transform(poly.geometry, 3857))::real'
        if result.count(original) != 1:
            raise ValueError('Country area SQL changed; review dialect adapter')
        result = result.replace(original,'poly.projected_area')
    return result


def install_policy(con, sql):
    con.execute('CREATE SCHEMA aux_data; CREATE SCHEMA export')
    for table in ('adm0_line_supplements','nga_country_abbrev'):
        start = sql.index(f'CREATE TABLE aux_data.{table}')
        end = sql.index('COMMIT;',start)
        con.execute(sql[start:end])
    marker = 'RETURNS text LANGUAGE sql IMMUTABLE AS $$'
    start = sql.index(marker)+len(marker)
    end = sql.index('$$;',start)
    body = sql[start:end].strip()
    con.execute(f'CREATE MACRO export.fmt_country_abbrev(txt) AS ({body})')
    # PostgreSQL returns NULL on no match. DuckDB regexp_extract returns an empty string.
    con.execute("CREATE MACRO regexp_match(txt,pattern) AS CASE WHEN regexp_matches(txt,pattern) THEN [regexp_extract(txt,pattern)] END")


def polygon_areas(con, path):
    con.execute('CREATE TABLE aux_data.fieldmaps_adm0_polygon(adm0_id VARCHAR,projected_area REAL)')
    source = ogr.Open(str(path)); layer = source.GetLayer(0)
    before = osr.SpatialReference(); before.ImportFromEPSG(4326); before.SetAxisMappingStrategy(osr.OAMS_TRADITIONAL_GIS_ORDER)
    after = osr.SpatialReference(); after.ImportFromEPSG(3857); after.SetAxisMappingStrategy(osr.OAMS_TRADITIONAL_GIS_ORDER)
    transform = osr.CoordinateTransformation(before,after)
    batch = []
    for feature in layer:
        geometry = feature.GetGeometryRef()
        if geometry is None:
            area = None
        else:
            geometry = geometry.Clone(); geometry.Transform(transform); area = geometry.GetArea()
        batch.append((feature.GetField('adm0_id'),area))
        if len(batch) == 16:
            con.executemany('INSERT INTO aux_data.fieldmaps_adm0_polygon VALUES(?,?)',batch); batch.clear()
    if batch:
        con.executemany('INSERT INTO aux_data.fieldmaps_adm0_polygon VALUES(?,?)',batch)
    source = None


def audit_supplements(con, lsib_path):
    candidates = con.execute("""
      SELECT f.fid,f.cc1,f.cc2,f.country2,f.label,ST_AsWKB(f.geometry),
        EXISTS(SELECT 1 FROM aux_data.adm0_line_supplements s WHERE s.cc1=f.cc1 AND s.cc2=f.cc2 AND s.country2=f.country2 AND s.label=f.label)
      FROM aux_data.fieldmaps_adm0_lines f
      WHERE (f.cc1='Q2' OR f.cc2='Q2') AND NOT EXISTS(
        SELECT 1 FROM aux_data.dos_lsib l WHERE LEAST(f.cc1,f.cc2)=LEAST(l.cc1,l.cc2) AND GREATEST(f.cc1,f.cc2)=GREATEST(l.cc1,l.cc2))
      ORDER BY f.fid
    """).fetchall()
    orphans = con.execute("""SELECT s.cc1,s.cc2,s.country2,s.label FROM aux_data.adm0_line_supplements s WHERE NOT EXISTS(
      SELECT 1 FROM aux_data.fieldmaps_adm0_lines f WHERE f.cc1=s.cc1 AND f.cc2=s.cc2 AND f.country2=s.country2 AND f.label=s.label)""").fetchall()
    source = ogr.Open(str(lsib_path)); layer = source.GetLayer(0)
    cache = OrderedDict(); cached_vertices = 0
    rows = []; warnings = [f'Supplement row matches no current FieldMaps feature: {row}' for row in orphans]
    for fid,cc1,cc2,country,label,wkb,whitelisted in candidates:
        geometry = ogr.CreateGeometryFromWkb(bytes(wkb)); total = good = 0
        for component in lines(geometry):
            for point in segmentize(component,500):
                total += 1; matched = False
                layer.SetSpatialFilterRect(point[0]-.02,point[1]-.02,point[0]+.02,point[1]+.02)
                for nearby in layer:
                    key = nearby.GetFID()
                    if key not in cache:
                        components = list(lines(nearby.GetGeometryRef())); vertices = sum(map(len,components))
                        while cache and (len(cache)>=128 or cached_vertices+vertices>1_000_000):
                            _,(_,removed) = cache.popitem(last=False); cached_vertices -= removed
                        if vertices > 1_000_000:
                            raise ValueError('LSIB audit geometry exceeds cache budget; partition it')
                        cache[key] = (components,vertices); cached_vertices += vertices
                    else:
                        cache.move_to_end(key)
                    if any(within_segment(point,a,b,100) for part in cache[key][0] for a,b in zip(part,part[1:])):
                        matched = True; break
                if matched:
                    good += 1
        if total == 0:
            raise ValueError(f'Empty FieldMaps audit line {fid}')
        percent = float((Decimal(good)*100/Decimal(total)).quantize(Decimal('0.1'),rounding=ROUND_HALF_UP))
        row = {'fid':fid,'cc1':cc1,'cc2':cc2,'country2':country,'label':label,'whitelisted':whitelisted,'samples':total,'within100m':good,'percent100m':percent}
        rows.append(row)
        if whitelisted and percent<99:
            warnings.append(f'Whitelisted line no longer traces LSIB: {row}')
        if not whitelisted and percent>=99:
            warnings.append(f'Non-whitelisted line now traces LSIB and needs policy review: {row}')
        print(f'LSIB audit {cc1}/{cc2} {country}: {percent:.1f}% of {total:,} points',flush=True)
    source = None
    return {'status':'measured-development','sampleSpacingMetres':500,'maximumDistanceMetres':100,'method':'spherical great-circle binary subdivision; GeographicLib WGS84 closest-segment distance, 1 cm search interval; original 0.02 degree bbox prefilter','rows':rows,'orphanSupplements':orphans,'warnings':warnings,'acceptance':'Compare numerical audit against the pinned PostGIS implementation before final policy acceptance. Upstream warnings do not change the fixed export whitelist.'}


def self_test():
    geodesy_test()
    con = duckdb.connect(); con.execute('LOAD spatial')
    sql = RULE.read_text(encoding='utf-8'); install_policy(con,sql)
    assert con.execute("SELECT export.fmt_country_abbrev('Island (Fr.)'),export.fmt_country_abbrev('Islands (Malvinas)'),regexp_match('ISLAND (FR.)','\\([A-Z][A-Z. ]+\\)$')[1],regexp_match('No suffix','\\([A-Z][A-Z. ]+\\)$')").fetchone() == ('Island (FR.)','Islands (Malvinas)','(FR.)',None)
    con.execute("""
      CREATE TABLE aux_data.fieldmaps_adm0_lines(cc1 VARCHAR,cc2 VARCHAR,country1 VARCHAR,country2 VARCHAR,label VARCHAR,notes VARCHAR,rank INTEGER,status VARCHAR,geometry GEOMETRY);
      INSERT INTO aux_data.fieldmaps_adm0_lines VALUES
        ('AA','BB','A','B','International Boundary','',1,'',ST_GeomFromText('LINESTRING(0 0,1 1)')),
        ('CC','DD','C','D','Unknown','',1,'',ST_GeomFromText('LINESTRING(2 2,3 3)')),
        ('KE','Q2','Kenya','Ilemi Triangle 1','Provisional Boundary','',1,'',ST_GeomFromText('LINESTRING(4 4,5 5)'));
      CREATE TABLE aux_data.dos_lsib(cc1 VARCHAR,cc2 VARCHAR,geometry GEOMETRY);
      INSERT INTO aux_data.dos_lsib VALUES('BB','AA',ST_GeomFromText('LINESTRING(0 0,1 1)'));
    """)
    con.execute('CREATE TABLE export.adm0_line AS '+selection(sql,'adm0_line'))
    assert con.execute('SELECT cc1,cc2,notes,status FROM export.adm0_line ORDER BY cc1').fetchall() == [('AA','BB',None,None),('KE','Q2',None,None)]
    con.execute("""CREATE TABLE aux_data.fieldmaps_adm1_lines(iso_2 VARCHAR,iso_3 VARCHAR,adm0_name VARCHAR,status_cd INTEGER,geometry GEOMETRY);
      INSERT INTO aux_data.fieldmaps_adm1_lines VALUES('AA','AAA','A',1,ST_GeomFromText('LINESTRING(0 0,1 1)')),('CC','CCC','C',1,ST_GeomFromText('LINESTRING(2 2,3 3)')),(NULL,'XXX','Empty',1,ST_GeomFromText('LINESTRING(4 4,5 5)'));""")
    assert con.execute('SELECT iso_2 FROM ('+selection(sql,'adm1_line')+')').fetchall() == [('AA',)]
    print('PASS administrative SQL fixtures: reversed country pairs, whitelist-only admission, excluded entity propagation, nulls, abbreviations and nullable regex',flush=True)
    con.close()


def main():
    parser = argparse.ArgumentParser(); parser.add_argument('--self-test',action='store_true'); args = parser.parse_args()
    if args.self_test:
        self_test(); return
    expected = next(item['sha256'] for item in read(ROOT/'vendor/rbt-schema-provenance.json')['files'] if item['path']=='carto_sql/027_admin.sql')
    if sha(RULE) != expected:
        raise ValueError('Pinned administrative policy checksum changed')
    started = datetime.now(timezone.utc).isoformat(); sources = []; paths = {}
    ids = ['dos_lsib','fieldmaps_adm0_lines','fieldmaps_adm0_points','fieldmaps_adm0_polygons','fieldmaps_adm1_lines','fieldmaps_adm1_points','fieldmaps_adm2_lines','fieldmaps_adm2_points']
    for source_id in ids:
        manifest = ROOT/'test-data/prepared/auxiliary'/source_id/'prepared.json'; state = read(manifest)
        if state.get('status')!='complete' or not state.get('validations'):
            raise ValueError(f'Prepare complete {source_id} source metadata first')
        item = state['validations'][0]; data = ROOT/item['path']; paths[source_id] = data
        sources.append({'id':source_id,'path':str(data),'sha256':sha(data),'manifestSha256':sha(manifest),'logicalLayer':item['logicalLayer'],
            'rawValidationMode':'deep' if state.get('deep') else 'routine'})
    nga_manifest = ROOT/'test-data/auxiliary/nga-rest/global/administrative_regions/records.source.json'; nga = read(nga_manifest); nga_path = Path(nga['path'])
    if nga.get('status')!='complete' or sha(nga_path)!=nga['sha256']:
        raise ValueError('Complete global NGA administrative REST acquisition first')
    sources.append({'id':'nga_geonames_administrative_regions','path':str(nga_path),'sha256':sha(nga_path),'manifestSha256':sha(nga_manifest)})
    ne_manifest = ROOT/'test-data/prepared/adapters/natural_earth_10m/selected.source.json'; ne = read(ne_manifest); ne_path = Path(ne['path'])
    if ne.get('status')!='complete' or sha(ne_path)!=ne['sha256']:
        raise ValueError('Prepare selected Natural Earth source first')
    sources.append({'id':'natural_earth_10m','path':str(ne_path),'sha256':sha(ne_path),'manifestSha256':sha(ne_manifest)})
    signature = {'ruleSha256':sha(RULE),'adapterSha256':sha(Path(__file__)),'geodesySha256':sha(ROOT/'scripts/lib/geodesy.py'),'sources':sources,'duckdbVersion':duckdb.__version__,'gdalVersion':gdal.VersionInfo('RELEASE_NAME')}
    output = ROOT/'test-data/prepared/adapters/admin'; output.mkdir(parents=True,exist_ok=True); manifest = output/'admin.source.json'
    if manifest.exists():
        previous = read(manifest)
        if previous.get('status')=='complete' and previous.get('signature')==signature and all(sha(Path(item['path']))==item['sha256'] for item in previous['outputs']):
            print(f'CACHED {output}',flush=True); return
        raise ValueError('Existing administrative output has different inputs; archive it before rebuilding')
    sql = RULE.read_text(encoding='utf-8'); temporary_root = ROOT/'test-output/tmp'; temporary_root.mkdir(parents=True,exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='admin-',dir=temporary_root) as temporary:
        con = duckdb.connect(str(Path(temporary)/'admin.duckdb'))
        con.execute("LOAD spatial; SET threads=4; SET memory_limit='4GB'; SET geometry_always_xy=true")
        con.execute(f'SET temp_directory={literal(Path(temporary)/"spill")}')
        install_policy(con,sql)
        for source_id in ids:
            table = source_id if source_id!='fieldmaps_adm0_polygons' else 'fieldmaps_adm0_polygon'
            print(f'Reading {source_id}',flush=True)
            if source_id=='fieldmaps_adm0_polygons':
                polygon_areas(con,paths[source_id])
            else:
                con.execute(f'CREATE TABLE aux_data.{table} AS SELECT * EXCLUDE(geom),geom AS geometry FROM ST_Read({literal(paths[source_id])})')
        con.execute(f"CREATE VIEW aux_data.nga_geonames_administrative_regions AS SELECT * FROM read_csv({literal(nga_path)},delim='\t',header=true,all_varchar=true,nullstr='',strict_mode=true)")
        con.execute(f"CREATE TABLE aux_data.ne_10m_admin_0_countries AS SELECT * EXCLUDE(geom) FROM ST_Read({literal(ne_path)},layer='ne_10m_admin_0_countries')")
        qa = audit_supplements(con,paths['dos_lsib']); (output/'lsib-audit.json').write_text(json.dumps(qa,indent=2)+'\n',encoding='utf-8')
        outputs = []
        for layer in LAYERS:
            print(f'Preparing {layer}',flush=True)
            con.execute(f'CREATE TABLE export.{layer} AS '+selection(sql,layer))
            count = con.execute(f'SELECT count(*) FROM export.{layer}').fetchone()[0]
            if not count:
                raise ValueError(f'Empty administrative layer: {layer}')
            target = output/(layer+'.parquet'); partial = output/(layer+'.part.parquet')
            if partial.exists():
                partial.rename(output/f'abandoned-{partial.stat().st_mtime_ns}.parquet')
            con.execute(f'COPY export.{layer} TO {literal(partial)} (FORMAT PARQUET,COMPRESSION ZSTD)')
            partial.replace(target); outputs.append({'layer':layer,'path':str(target),'rows':count,'bytes':target.stat().st_size,'sha256':sha(target)})
            print(f'READY {layer}: {count:,} rows',flush=True)
        con.close()
    result = {'status':'complete','signature':signature,'outputs':outputs,'lsibAuditSha256':sha(output/'lsib-audit.json'),'qa':qa,'startedUtc':started,'completedUtc':datetime.now(timezone.utc).isoformat(),'knownLimitations':['Numerical LSIB audit parity against PostGIS remains open.','Historical input snapshots differ from the supplied reference.']}
    manifest.write_text(json.dumps(result,indent=2)+'\n',encoding='utf-8')


if __name__=='__main__':
    main()
