"""Fresh auxiliary ABT2.2 processing; run only inside an admitted managed stage.

Input request pins every extract/source sidecar and source receipt. No downloads,
network extension installation, implicit release selection or old scratch reuse.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import time
from osgeo import ogr, osr, gdal
import shapely
from shapely import from_wkb, to_wkb
from lib import abt220_geometry as geometry
from lib.prepared_urban_ingest_v1 import checkpoint, bindings, pin as ingest_pin, verify as verify_ingest_pin
import sqlite3

ogr.UseExceptions()
gdal.UseExceptions()


def sha(path):
    with Path(path).open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def pin(row):
    p = Path(row['path']).resolve(strict=True)
    if p.stat().st_size != row['bytes'] or sha(p) != row['sha256']:
        raise ValueError('Input identity differs: '+str(p))
    return p


def read_rows(path, layer=None):
    ds = ogr.Open(str(path), 0)
    if ds is None:
        raise ValueError('Cannot read geometry source')
    source = ds.GetLayerByName(layer) if layer else ds.GetLayer(0)
    expected = osr.SpatialReference(); expected.ImportFromEPSG(4326)
    expected.SetAxisMappingStrategy(osr.OAMS_TRADITIONAL_GIS_ORDER)
    actual = source.GetSpatialRef()
    if actual is None or not actual.IsSame(expected):
        raise ValueError('Explicit EPSG:4326 source required')
    for feature in source:
        g = feature.GetGeometryRef()
        row = feature.items()
        row['geometry'] = None if g is None else from_wkb(bytes(g.ExportToWkb()))
        yield row


def write_layer(path, name, rows, fields):
    ds = ogr.GetDriverByName('GPKG').CreateDataSource(str(path))
    crs = osr.SpatialReference(); crs.ImportFromEPSG(4326)
    crs.SetAxisMappingStrategy(osr.OAMS_TRADITIONAL_GIS_ORDER)
    layer = ds.CreateLayer(name, crs, ogr.wkbPolygon, options=['SPATIAL_INDEX=YES'])
    for field, kind in fields:
        layer.CreateField(ogr.FieldDefn(field, kind))
    count = 0
    layer.StartTransaction()
    for row in rows:
        shape = row.pop('geometry')
        if shape.is_empty or not shape.is_valid or shape.geom_type != 'Polygon':
            raise ValueError('Invalid prepared polygon')
        feature = ogr.Feature(layer.GetLayerDefn())
        for key, value in row.items():
            if value is not None:
                feature.SetField(key, value)
        feature.SetGeometry(ogr.CreateGeometryFromWkb(to_wkb(shape)))
        layer.CreateFeature(feature)
        count += 1
        if count % 1000 == 0:
            layer.CommitTransaction(); layer.StartTransaction()
    layer.CommitTransaction()
    layer = None; ds = None
    # Complete decode checks field/CRS/geometry readability before ready publication.
    decoded = sum(1 for row in read_rows(path) if row['geometry'] is not None and row['geometry'].is_valid)
    if decoded != count:
        raise ValueError('Prepared complete geometry readback differs')
    return count


def prepare(request):
    if request.get('schema') != 'bst.abt220.auxiliary-request/v1':
        raise ValueError('Versioned request required')
    root = Path(request['output']).resolve()
    root.mkdir(parents=True, exist_ok=False)
    maximum = request['max_component_vertices']
    if type(maximum) is not int or not 1024 <= maximum <= 2_000_000:
        raise ValueError('Explicit bounded component vertex admission required')
    pins = request['inputs']
    paths = {r['role']: pin(r) for r in pins}
    if len(paths) != len(pins) or not {'overture_extract', 'overture_extract_receipt', 'bathymetry_receipt'} <= set(paths):
        raise ValueError('Unique complete source and lineage pins required')
    extract_receipt = json.loads(paths['overture_extract_receipt'].read_text(encoding='utf-8-sig'))
    if (extract_receipt.get('status') != 'complete' or extract_receipt.get('schema') != 'abt.overture-landcover-extract/v1'
        or extract_receipt.get('source') != 'fresh-raw-parquet' or extract_receipt.get('product') != 'base/land_cover'
        or extract_receipt.get('sha256') != sha(paths['overture_extract']) or extract_receipt.get('bytes') != paths['overture_extract'].stat().st_size
        or extract_receipt.get('upstreamCommit') != geometry.UPSTREAM):
        raise ValueError('Complete freshly generated Overture extract required')
    bathy_receipt = json.loads(paths['bathymetry_receipt'].read_text(encoding='utf-8-sig'))
    if bathy_receipt.get('status') != 'complete':
        raise ValueError('Complete bathymetry acquisition required')
    bands = request['bathymetry']
    if {b['depth'] for b in bands} != set(geometry.DEPTHS) or len(bands) != 11:
        raise ValueError('Complete unique bathymetry bands required')
    for band in bands:
        source = paths[band['role']]
        if source.suffix.lower() == '.shp':
            for suffix in ('.shp', '.shx', '.dbf', '.prj'):
                sidecar = source.with_suffix(suffix)
                if sidecar not in paths.values():
                    raise ValueError('Every bathymetry sidecar must be pinned')
    start = time.monotonic(); outputs = []
    def emit(layer, rows, fields):
        partial = root/(layer+'.partial.gpkg')
        count = write_layer(partial, layer, rows, fields)
        final = root/(layer+'.gpkg'); os.replace(partial, final)
        outputs.append(dict(layer=layer, path=str(final), bytes=final.stat().st_size, sha256=sha(final), rows=count))
    workers = request.get('workers', 1)
    in_flight = request.get('max_in_flight_bytes', workers * 2 * 1024**3)
    commit_interval = request.get('component_commit_interval', 128)
    def progress(event):
        print('ABT builtup '+json.dumps(event, sort_keys=True), flush=True)
    source_binding = bindings(ingest_pin(paths['overture_extract']),ingest_pin(paths['overture_extract_receipt']))
    recovery = request.get('ingest_receipt')
    inherited = None
    if recovery is not None:
        verify_ingest_pin(recovery)
        inherited = json.loads(Path(recovery['path']).read_text(encoding='utf-8-sig'))
    def ingest_ready(store):
        producer = inherited['producer_code'] if inherited else ingest_pin(geometry.__file__)
        checkpoint(store.db,root/'urban-components.sqlite',root/'urban-ingest.json',source_binding,
                   producer,maximum,closed_evidence=([recovery] if recovery else []))
    emit('builtup_polygon', geometry.builtup(read_rows(paths['overture_extract']), root/'urban-components.sqlite', maximum,
         workers=workers, max_in_flight_bytes=in_flight, progress=progress,
         ingest_receipt=recovery['path'] if recovery else None,source_binding=source_binding,ingest_checkpoint=ingest_ready,
         component_commit_interval=commit_interval),
         [('class',ogr.OFTString),('subclass',ogr.OFTString),('area',ogr.OFTReal)])
    urban = geometry.DiskIndex(root/'urban-mask.sqlite'); cities = geometry.DiskIndex(root/'builtup-mask.sqlite')
    try:
        for row in read_rows(paths['overture_extract']):
            if row.get('max_zoom') is not None and row['max_zoom'] <= 7 and row.get('subtype') == 'urban':
                urban.add(row['geometry'])
        for row in read_rows(root/'builtup_polygon.gpkg'):
            cities.add(row['geometry'])
        emit('landcover_small_polygon', geometry.smallcover(read_rows(paths['overture_extract']), urban, cities, maximum),
             [('subclass',ogr.OFTString),('z_level',ogr.OFTInteger)])
    finally:
        urban.close(); cities.close()
    def band_rows(band):
        for row in read_rows(paths[band['role']], band.get('layer')):
            if int(row['depth']) != band['depth']:
                raise ValueError('Bathymetry depth field disagrees with band inventory')
            if row['geometry'] is not None:
                yield row['geometry']
    emit('bathymetry_polygon', geometry.bathymetry({b['depth']:band_rows(b) for b in bands}, maximum),
         [('depth',ogr.OFTInteger),('depth_max',ogr.OFTInteger)])
    for item in pins:
        pin(item)
    state = dict(schema='bst.abt220.prepared/v1', status='complete', upstream_commit=geometry.UPSTREAM,
                 inputs=pins, outputs=outputs, parameters=dict(max_component_vertices=maximum, partitioning='global-connected-components',
                     workers=workers, max_in_flight_bytes=in_flight, component_commit_interval=commit_interval),
                 implementation_sha256=sha(Path(geometry.__file__)), adapter_sha256=sha(__file__),
                 runtime=dict(gdal=gdal.VersionInfo('RELEASE_NAME'), shapely=shapely.__version__, geos=shapely.geos_version_string),
                 wall_seconds=time.monotonic()-start,
                 urban_ingest=ingest_pin(root/'urban-ingest.json'),ingest_recovery=recovery,
                 qualification='Semantic fixture candidate; regional oracle/render and global resource admission required')
    temporary = root/'prepared.partial.json'
    with temporary.open('w',encoding='utf-8') as stream:
        json.dump(state,stream,indent=2); stream.flush(); os.fsync(stream.fileno())
    os.replace(temporary,root/'prepared.json')
    return state


def attest_ingest(request):
    if request.get('schema') != 'bst.abt220.ingest-attestation-request/v1':
        raise ValueError('Versioned explicit ingest attestation request required')
    verify_ingest_pin(request['store'])
    maximum=request['max_component_vertices']
    if type(maximum) is not int or not 1024 <= maximum <= 2_000_000:
        raise ValueError('Explicit compatible component vertex admission required')
    db=sqlite3.connect(Path(request['store']['path']).resolve(strict=True).as_uri()+'?mode=ro',uri=True)
    try:
        db.execute('PRAGMA query_only=ON')
        db.execute('BEGIN')
        return checkpoint(db,request['store']['path'],request['output'],request['source'],
                          request['producer_code'],maximum,closed_evidence=request['closed_evidence'],legacy=True)
    finally:
        db.close()


def request_from_context(context, extract, maximum, workers=1, max_in_flight_bytes=None):
    """Bind freshly produced receipts when the admitted source stage reaches us."""
    context=Path(context).resolve(strict=True);extract=Path(extract).resolve(strict=True)
    receipt=context/'test-data/prepared/auxiliary/ne_bathymetry/prepared.json'
    state=json.loads(receipt.read_text(encoding='utf-8-sig'))
    inputs=[];seen=set();bands=[]
    def add(role,path):
        path=Path(path).resolve(strict=True)
        if not path.is_relative_to(context):raise ValueError('Derived input outside fresh source context')
        if path not in seen:
            inputs.append(dict(role=role,path=str(path),bytes=path.stat().st_size,sha256=sha(path)));seen.add(path)
    add('overture_extract',extract);add('overture_extract_receipt',str(extract)+'.source.json');add('bathymetry_receipt',receipt)
    for item in state['validations']:
        depth=int(item['logicalLayer'].rsplit('_',1)[1]);path=Path(item['path'])
        if not path.is_absolute():path=context/path
        role='band-'+str(depth);add(role,path);bands.append(dict(role=role,depth=depth,layer=item.get('sourceLayer')))
        for suffix in ('.shx','.dbf','.prj'):
            add(role+suffix,path.with_suffix(suffix))
    return dict(schema='bst.abt220.auxiliary-request/v1',output=str(context/'test-data/prepared/adapters/abt220'),
                inputs=inputs,bathymetry=bands,max_component_vertices=maximum,workers=workers,
                max_in_flight_bytes=max_in_flight_bytes if max_in_flight_bytes is not None else workers*2*1024**3)


if __name__ == '__main__':
    parser=argparse.ArgumentParser(); parser.add_argument('--request')
    parser.add_argument('--attest-ingest-request')
    parser.add_argument('--ingest-receipt')
    parser.add_argument('--output')
    parser.add_argument('--context');parser.add_argument('--extract');parser.add_argument('--max-component-vertices',type=int,default=2_000_000)
    parser.add_argument('--workers',type=int,choices=range(1,9),default=1,
                        help='Frozen geometry_native_workers selected by the hardware policy')
    parser.add_argument('--max-in-flight-bytes',type=int,
                        help='Geometry scheduling budget, default 2 GiB per admitted worker')
    parser.add_argument('--component-commit-interval',type=int,default=None,
                        help='SQLite component commit batch size, default 128; use 1 for comparison')
    args=parser.parse_args()
    if args.attest_ingest_request:
        print(json.dumps(attest_ingest(json.loads(Path(args.attest_ingest_request).read_text(encoding='utf-8-sig'))),indent=2))
        raise SystemExit(0)
    if args.request:
        request=json.loads(Path(args.request).read_text(encoding='utf-8-sig'))
    elif args.context and args.extract:
        request=request_from_context(args.context,args.extract,args.max_component_vertices,args.workers,args.max_in_flight_bytes)
    else:parser.error('Use --request or both --context and --extract')
    if args.ingest_receipt:request['ingest_receipt']=ingest_pin(args.ingest_receipt)
    if args.output:request['output']=str(Path(args.output).resolve())
    if args.component_commit_interval is not None:request['component_commit_interval']=args.component_commit_interval
    print(json.dumps(prepare(request),indent=2))
