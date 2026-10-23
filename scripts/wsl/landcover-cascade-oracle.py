"""Capture original PostGIS source simplification steps independently of dissolve.

Read-only component queries use the retained original preprocessed rows. The
actual original SQL/export/bundle remains a separately recorded result.
"""
import json
import math
import random


def algorithm_controls(cursor):
    cases=[('published-line','LINESTRING(5 2,3 8,6 20,7 25,10 10)',30),
           ('shell-floor','POLYGON((0 0,10 0,10 10,0 10,0 0))',1e6),
           ('hole-collapse','POLYGON((0 0,100 0,100 100,0 100,0 0),(10 10,10 20,20 20,20 10,10 10))',1000),
           ('collinear-shell','POLYGON((0 0,1 0,2 0,3 0,0 0))',1000),
           ('collection','GEOMETRYCOLLECTION(POINT(1 2),LINESTRING(0 0,1 0,2 1,3 0),POLYGON((0 0,10 0,10 10,0 10,0 0)))',30)]
    rng=random.Random(376051)
    for index in range(50):
        points=[(i,rng.randrange(-10,11)) for i in range(rng.randrange(5,35))]
        line='LINESTRING('+','.join(f'{x} {y}' for x,y in points)+')'
        count=rng.randrange(5,25)
        outer=[(round(math.cos(2*math.pi*i/count)*(100+rng.randrange(10)),6),round(math.sin(2*math.pi*i/count)*(100+rng.randrange(10)),6)) for i in range(count)]
        outer.append(outer[0]);ring=lambda points:','.join(f'{x} {y}' for x,y in points)
        polygon='POLYGON(('+ring(outer)+'),(-10 -10,-10 10,10 10,10 -10,-10 -10))'
        for tolerance in [0,1,30,1000]:
            cases.append((f'line-{index}-{tolerance}',line,tolerance))
            cases.append((f'polygon-{index}-{tolerance}',polygon,tolerance))
    result=[]
    for name,wkt,tolerance in cases:
        cursor.execute("WITH g AS (SELECT ST_GeomFromText(%s,3857) AS input),s AS (SELECT input,ST_SimplifyVW(input,%s) AS output FROM g) "
                       "SELECT encode(ST_AsEWKB(input),'hex'),encode(ST_AsEWKB(output),'hex'),encode(ST_AsEWKB(ST_MakeValid(output)),'hex') FROM s",(wkt,tolerance))
        source,raw,valid=cursor.fetchone()
        if raw is None or valid is None:
            raise ValueError('Unexpected null original simplification control: '+name)
        result.append({'id':name,'inputEwkbHex3857':source,'areaTolerance':tolerance,'simplifiedEwkbHex3857':raw,'madeValidEwkbHex3857':valid})
    return result


def capture(cursor):
    cursor.execute("SELECT osm_id,subclass,encode(ST_AsEWKB(geometry),'hex') FROM landcover.preprocessed ORDER BY osm_id LIMIT 1001")
    inputs = cursor.fetchall()
    if len(inputs) > 1000:
        raise ValueError('Cascade component supports at most 1,000 source geometries')
    results = []
    total_bytes = 0
    for identifier, subclass, source in inputs:
        cursor.execute("SELECT encode(ST_AsEWKB(ST_MakeValid(ST_GeomFromEWKB(decode(%s,'hex')))),'hex')", (source,))
        previous = cursor.fetchone()[0]
        levels = []
        for zoom in range(12, 3, -1):
            cursor.execute("SELECT ST_Area(ST_GeomFromEWKB(decode(%s,'hex'))) > power(zres(%s),2)", (previous, zoom - 1))
            if not cursor.fetchone()[0]:
                break
            cursor.execute("WITH g AS (SELECT ST_SimplifyVW(ST_GeomFromEWKB(decode(%s,'hex')),power(zres(%s),2)) AS shape) "
                           "SELECT encode(ST_AsEWKB(shape),'hex'),encode(ST_AsEWKB(ST_MakeValid(shape)),'hex'),power(zres(%s),2) FROM g", (previous, zoom, zoom))
            raw, valid, tolerance = cursor.fetchone()
            levels.append({'zoom': zoom, 'inputEwkbHex3857': previous, 'areaTolerance': tolerance,
                           'simplifiedEwkbHex3857': raw, 'madeValidEwkbHex3857': valid})
            previous = valid
        row = {'osmId': identifier, 'subclass': subclass, 'sourceEwkbHex3857': source, 'levels': levels}
        total_bytes += len(json.dumps(row).encode())
        if total_bytes > 64 * 1024**2:
            raise ValueError('Cascade component exceeds its 64-MiB result budget')
        results.append(row)
    return {'scope': 'original-postgis-unjoined-source-cascade-component', 'doesNotReplaceActualDissolveOrExport': True,
            'sources': results, 'algorithmControls': algorithm_controls(cursor)}
