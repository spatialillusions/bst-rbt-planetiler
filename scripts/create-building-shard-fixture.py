"""Synthetic seams/dateline building inputs for the explicit shard integration gate."""
import argparse
import hashlib
import json
import math
from pathlib import Path
import duckdb

ROOT=Path(__file__).resolve().parents[1]


def lon(x):return x*360-180
def lat(y):return math.degrees(math.atan(math.sinh(math.pi*(1-2*y))))
def ring(x0,y0,x1,y1):
    return ','.join(f'{lon(x):.17g} {lat(y):.17g}' for x,y in [(x0,y0),(x1,y0),(x1,y1),(x0,y1),(x0,y0)])
def rectangle(x0,y0,x1,y1):return 'POLYGON(('+ring(x0,y0,x1,y1)+'))'


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--case',choices=['seams','dateline','bad-geometry'],required=True)
    parser.add_argument('--output-directory',type=Path,required=True)
    args=parser.parse_args();directory=args.output_directory.resolve()
    if not directory.is_relative_to((ROOT/'test-output').resolve()):raise ValueError('Fixture outputs must be under test-output')
    directory.mkdir(parents=True,exist_ok=True);output=directory/'overture-buildings.parquet'
    if output.exists() or (directory/'overture-buildings.source.json').exists():raise ValueError('Choose a fresh fixture directory')
    rows=[]
    def add(name,wkt,height=10,kind='house'):rows.append((name,wkt,height,kind))
    if args.case=='seams':
        x=1049/2048;y=677/2048;px=1/256/2048
        bounds=[lon(x-.0001),lat(y+.0001),lon(x+.0001),lat(y-.0001)]
        add('outside-owner-inside-z11-buffer',rectangle(x+3.4*px,y-.000055,x+4.2*px,y+.000055),101,'commercial')
        add('crosses-x-boundary',rectangle(x-.000004,y-.000015,x+.000004,y+.000015),102)
        add('crosses-xy-corner',rectangle(x-.000003,y-.000003,x+.000003,y+.000003),103)
        add('overlapping-different-attributes',rectangle(x-.000002,y-.000002,x+.000006,y+.000006),104,'industrial')
        add('hole-at-boundary','POLYGON(('+ring(x-.000008,y-.000008,x+.000008,y+.000008)+'),('+ring(x-.000001,y-.000001,x+.000001,y+.000001)+'))',105)
        add('tiny-ineligible-footprint',rectangle(x+.00005,y+.00005,x+.000050001,y+.000050001),106)
        # Far from the shared boundary, so neighbouring owners may omit this
        # source while retaining every buffered feature of their own tiles.
        add('outer-owner-only',rectangle(x-.00008,y-.00008,x-.00007,y-.00007),107)
        ownership=11
    elif args.case=='dateline':
        bounds=[-180,-90,180,90];ownership=2
        for sign,y in [('north',.44),('south',.56)]:
            add(sign+'-west',rectangle(.0000006,y-.00005,.0000020,y+.00005),201)
            add(sign+'-east',rectangle(.9999980,y-.00005,.9999994,y+.00005),202)
            add(sign+'-split-parts','MULTIPOLYGON((('+ring(.0000001,y+.00001,.0000010,y+.00002)+')),(('+ring(.9999990,y+.00001,.9999999,y+.00002)+')))',203)
    else:
        bounds=[4.4,51.8,4.6,52.0];ownership=11
        add('intentional-point-with-prepared-area','POINT(4.48 51.92)',999)
    connection=duckdb.connect();connection.execute('LOAD spatial');connection.execute('SET geometry_always_xy=true');connection.execute("SET memory_limit='1GB';SET threads=2")
    connection.execute('CREATE TABLE fixture(id VARCHAR,wkt VARCHAR,height INTEGER,class VARCHAR)')
    connection.executemany('INSERT INTO fixture VALUES(?,?,?,?)',rows)
    def literal(value):return "'"+str(value).replace("'","''")+"'"
    area_expression='100000.0' if args.case=='bad-geometry' else 'ST_Area_Spheroid(ST_GeomFromText(wkt))'
    connection.execute('COPY (SELECT id,height,class,\'residential\' AS subtype,false AS has_parts, '+area_expression+' AS area,ST_GeomFromText(wkt) AS geometry FROM fixture) TO '+literal(output)+' (FORMAT PARQUET)')
    areas=connection.execute('SELECT id,ST_Area_Spheroid(ST_GeomFromText(wkt)) FROM fixture ORDER BY id').fetchall()
    with output.open('rb') as stream:digest=hashlib.file_digest(stream,'sha256').hexdigest()
    manifest={'status':'complete','synthetic':True,'scope':'Synthetic integration fixture; bounds are not evidence of real-world data coverage','case':args.case,'processingBounds':bounds,'rows':len(rows),'bytes':output.stat().st_size,'sha256':digest,'duckdbVersion':duckdb.__version__,'generatorSha256':hashlib.sha256(Path(__file__).read_bytes()).hexdigest(),'areas':areas,'ownershipZoom':ownership,'fixtureCases':[row[0] for row in rows]}
    (directory/'overture-buildings.source.json').write_text(json.dumps(manifest,indent=2)+'\n',encoding='utf-8',newline='\n')
    print(json.dumps({'fixture':str(output),'bounds':bounds,'ownershipZoom':ownership,'rows':len(rows),'areas':areas}),flush=True)


if __name__=='__main__':main()
