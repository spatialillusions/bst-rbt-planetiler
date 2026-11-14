"""Producer-owned ocean/ice-sheet indexing and prepared-reader result inventory."""
import argparse
import json
from pathlib import Path
import re
from lib.prepared_source_receipts import evidence_pin,publish,read_json,stamp,utc


MANIFESTS={
    'natural_earth_10m':'test-data/prepared/adapters/natural_earth_10m/selected.source.json',
    'disdi':'test-data/prepared/adapters/disdi-raw-linear-v1/selected.source.json',
    'ne_physical_centerlines':'test-data/prepared/adapters/ne_physical_centerlines/selected.source.json',
    'admin':'test-data/prepared/adapters/admin/admin.source.json',
    'hydrographic_labels':'test-data/prepared/adapters/hydrographic-label/labels.source.json',
    'nga_geonames_populated_places':'test-data/auxiliary/nga-rest/global/populated_places/records.source.json',
    'nga_places_index':'test-data/prepared/indexes/nga-places-global.sqlite.source.json',
    **{name:'test-data/prepared/auxiliary/'+name+'/prepared.json' for name in ('osm_ocean','osm_icesheet','ourairports_airports','ourairports_runways')},
    'nga_geonames_hydrographic_context':'test-data/auxiliary/nga-rest/global/hydrographic/records.source.json',
    'nga_geonames_administrative_regions_context':'test-data/auxiliary/nga-rest/global/administrative_regions/records.source.json'}


def physical(path):
    path=Path(path).absolute()
    if path.resolve(strict=False)!=path:raise ValueError('Canonical physical path required')
    for parent in (path,*path.parents):
        if parent.exists() and (parent.is_symlink() or parent.is_junction()):raise ValueError('Physical fresh context required')
    return path


def contained(context,value):
    path=Path(value)
    if not path.is_absolute():path=context/path
    path=physical(path)
    if not path.is_relative_to(context) or not path.is_file():raise ValueError('Fresh reader must be inside this physical context')
    return path


def spatial_index(context,output,source_id,validation_mode='routine'):
    schemas={'osm_ocean':'bst.fresh-ocean-spatial-index/v1','osm_icesheet':'bst.fresh-ice-sheet-spatial-index/v1'}
    if source_id not in schemas or validation_mode not in ('routine','deep'):
        raise ValueError('Explicit supported spatial-index source and validation mode required')
    from osgeo import ogr
    ogr.UseExceptions();context=physical(context)
    manifest=contained(context,MANIFESTS[source_id]);state=read_json(manifest)
    if state.get('status')!='complete' or len(state.get('validations',[]))!=1:raise ValueError('Fresh validated shapefile input required')
    source=contained(context,state['validations'][0]['path']);qix=source.with_suffix('.qix')
    if source.suffix.lower()!='.shp' or qix.exists():raise ValueError('Fresh shapefile index required; no spatial-index cache reuse')
    members=[contained(context,source.with_suffix(suffix)) for suffix in ('.shp','.shx','.dbf','.prj','.cpg')]
    before=[evidence_pin(p) for p in members];identities=[stamp(p) for p in members]
    ds=ogr.Open(str(source),1)
    if ds is None:raise ValueError('Fresh shapefile dataset cannot be opened for index creation')
    try:
        layer=ds.GetLayer(0);name=layer.GetName();count=layer.GetFeatureCount(force=1)
        if not re.fullmatch('[A-Za-z0-9_]+',name) or count<=0:raise ValueError('Explicit nonempty shapefile layer required')
        result=ds.ExecuteSQL('CREATE SPATIAL INDEX ON '+name)
        if result is not None:ds.ReleaseResultSet(result)
        ds.FlushCache()
    finally:ds=None
    if not qix.is_file() or not 16<=qix.stat().st_size<=256*1024**2:raise ValueError('Fresh index missing or exceeds allocation')
    if identities!=[stamp(p) for p in members] or (validation_mode=='deep' and before!=[evidence_pin(p) for p in members]):raise ValueError('Shapefile feature/attribute/CRS bytes changed during index creation')
    ds=ogr.Open(str(source),0)
    if ds is None:raise ValueError('Indexed shapefile cannot reopen')
    try:
        layer=ds.GetLayer(0)
        if layer.GetFeatureCount(force=1)!=count or not layer.TestCapability(ogr.OLCFastSpatialFilter):raise ValueError('Spatial index is not usable or changed feature count')
    finally:ds=None
    value=dict(schema=schemas[source_id],status='fresh-index-created-original-shapefile-members-unchanged',context=str(context),
        validation_mode=validation_mode,source_manifest=evidence_pin(manifest),source_members=before,index=evidence_pin(qix),features=count,numerical_work_executed=True,completedUtc=utc())
    publish(Path(output),value,trailing_newline=False);return value


def ocean_index(context,output,validation_mode='routine'):
    return spatial_index(context,output,'osm_ocean',validation_mode)


def baseline(context,output,abt220=False,require_ice_sheet_index=False):
    context=physical(context);groups=[]
    manifests=dict(MANIFESTS)
    if abt220:manifests['abt220_auxiliary']='test-data/prepared/adapters/abt220/prepared.json'
    for identifier,relative in manifests.items():
        manifest=contained(context,relative);state=read_json(manifest)
        if state.get('status')!='complete':raise ValueError('Every prepared source must be complete: '+identifier)
        expected=[]
        if identifier=='abt220_auxiliary':
            expected=state['outputs']
            if {r['layer'] for r in expected}!={'builtup_polygon','landcover_small_polygon','bathymetry_polygon'} or len(expected)!=3:raise ValueError('All ABT2.2 auxiliary outputs required')
        elif identifier=='admin':
            expected=state['outputs']
            if {r['layer'] for r in expected}!={'adm0_line','adm0_label','adm1_line','adm1_label','adm2_line','adm2_label'} or len(expected)!=6:raise ValueError('All six administrative outputs required')
        elif state.get('members'):expected=state['members']
        elif 'path' in state:expected=[state]
        elif 'rawPath' in state:expected=[dict(path=state['rawPath'],sha256=state['rawSha256'])]
        else:raise ValueError('Explicit prepared member inventory required: '+identifier)
        files={};ice_sheet_indexed=False
        for row in expected:
            path=contained(context,row['path']);pin=evidence_pin(path)
            if ('bytes' in row and pin['bytes']!=row['bytes']) or ('sha256' in row and pin['sha256']!=row['sha256']):raise ValueError('Prepared payload differs from its completed source manifest')
            files[pin['path']]=pin
            if path.suffix.lower()=='.shp':
                for suffix in ('.qix','.sbn','.sbx','.qpj'):
                    sidecar=path.with_suffix(suffix)
                    if sidecar.exists():
                        item=evidence_pin(contained(context,sidecar));files[item['path']]=item
                if identifier=='osm_ocean' and not path.with_suffix('.qix').is_file():raise ValueError('Fresh ocean spatial index must precede inventory')
                if identifier=='osm_icesheet':
                    ice_sheet_indexed=path.with_suffix('.qix').is_file()
                    if require_ice_sheet_index and not ice_sheet_indexed:raise ValueError('Fresh ice-sheet spatial index must precede inventory')
        if identifier=='osm_icesheet' and require_ice_sheet_index and not ice_sheet_indexed:
            raise ValueError('Ice-sheet reader must contain an indexed shapefile')
        groups.append(dict(id=identifier,manifest=evidence_pin(manifest),files=list(files.values())))
    value=dict(schema='bst.rbt.prepared-auxiliary-baseline/v2' if abt220 else 'bst.rbt.prepared-auxiliary-baseline/v1',context=str(context),groups=groups,
        scope='Full readers/provenance in this fresh source context; generation and native lifecycle require separate enclosing stage evidence',createdUtc=utc())
    publish(Path(output),value,trailing_newline=False);return value


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=['ocean-index', 'ice-sheet-index', 'baseline'])
    parser.add_argument('context', type=Path)
    parser.add_argument('--output', required=True, type=Path)
    parser.add_argument('--validation-mode', choices=['routine', 'deep'], default='routine')
    parser.add_argument('--abt-release', choices=['2.2.0'])
    parser.add_argument('--require-ice-sheet-index',action='store_true')
    args = parser.parse_args()
    if args.action in ('ocean-index','ice-sheet-index'):
        source_id='osm_ocean' if args.action=='ocean-index' else 'osm_icesheet'
        result = spatial_index(args.context,args.output,source_id,args.validation_mode)
    else:
        result = baseline(args.context,args.output,args.abt_release=='2.2.0',args.require_ice_sheet_index)
    print(json.dumps(dict(status=result.get('status', 'reader-inventory-created'), scope=result.get('scope'))))


if __name__ == '__main__':
    main()
