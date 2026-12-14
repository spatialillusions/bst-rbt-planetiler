"""Optional, topology-shared GEBCO portrayal derivative; never a source default."""
import numpy as np
import shapely
import shapely.affinity
from . import gebco_bathymetry as gb

def simplify_coverage(rows,extent,tolerance,fringe):
    if tolerance<0 or fringe<tolerance: raise ValueError('Invalid shared simplification/fringe distance')
    before=[geometry for _,geometry in rows]
    stats=dict(verticesBefore=sum(int(shapely.get_num_coordinates(g)) for g in before))
    if not rows or not tolerance:
        return rows,dict(stats,verticesAfter=stats['verticesBefore'],footprintXorArea3857=0,fringeClassXorArea3857=0)
    if not shapely.coverage_is_valid(np.array(before,dtype=object)): raise ValueError('Source coverage invalid')
    west,south,east,north=extent
    inner=shapely.box(west+fringe,south+fringe,east-fringe,north-fringe)
    if 2*fringe>=min(east-west,north-south):
        return rows,dict(stats,verticesAfter=stats['verticesBefore'],footprintXorArea3857=0,fringeClassXorArea3857=0)
    edge=shapely.difference(shapely.box(*extent),inner)
    interior=gb.clip_bands(rows,inner); fixed=gb.clip_bands(rows,edge)
    values=np.array([geometry for _,geometry in interior],dtype=object)
    if len(values):
        simplified=shapely.coverage_simplify(values,tolerance,simplify_boundary=False)
        if not shapely.coverage_is_valid(simplified): raise ValueError('Simplified shared coverage invalid')
        for (depth,_),geometry in zip(interior,simplified):
            fixed.extend((depth,part) for part in gb.polygonal(geometry))
    output=[]
    for depth in gb.DEPTHS:
        united=gb.point_touch_coverage(shapely.union_all([g for d,g in fixed if d==depth]))
        output.extend((depth,part) for part in gb.polygonal(united))
    after=np.array([g for _,g in output],dtype=object)
    if len(after) and (not np.all(shapely.is_valid(after)) or not shapely.coverage_is_valid(after)):
        raise ValueError('Reunited simplified coverage invalid')
    original=shapely.union_all(before); result=shapely.union_all(after)
    xor=shapely.symmetric_difference(original,result).area
    numerical=max(1e-4,original.area*1e-12)
    if xor>numerical: raise ValueError('Simplification moved supported footprint/unknown holes')
    maximum=0
    for depth in gb.DEPTHS:
        old=shapely.intersection(shapely.union_all([g for d,g in rows if d==depth]),edge)
        new=shapely.intersection(shapely.union_all([g for d,g in output if d==depth]),edge)
        maximum=max(maximum,shapely.symmetric_difference(old,new).area)
    if maximum>numerical: raise ValueError('Simplification moved pinned shared shard fringe')
    return output,dict(stats,verticesAfter=sum(int(shapely.get_num_coordinates(g)) for g in after),
        footprintXorArea3857=xor,fringeClassXorArea3857=maximum,numericalAreaTolerance3857=numerical)


def _burn_geometry(geometry,origin,pitch,size,all_touched=False):
    from osgeo import gdal,ogr
    ds=gdal.GetDriverByName('MEM').Create('',size,size,1,gdal.GDT_Byte)
    ds.SetGeoTransform((origin,pitch,0,origin,0,pitch))
    store=ogr.GetDriverByName('Memory').CreateDataSource('')
    layer=store.CreateLayer('support')
    feature=ogr.Feature(layer.GetLayerDefn());feature.SetGeometry(ogr.CreateGeometryFromWkb(geometry.wkb));layer.CreateFeature(feature)
    gdal.RasterizeLayer(ds,[1],layer,burn_values=[1],options=['ALL_TOUCHED=TRUE'] if all_touched else [])
    return ds.ReadAsArray().astype(bool)


def conservative_guard(support,zoom,spacing_css=.5):
    """Globally aligned chamfered support wholly inside original known water.

    Boundary-touching cells are excluded. A contour corner is wet only when
    all four incident cells are wholly wet, making every interpolated square
    a subset of known water. Longitude halo is periodic; latitude is not.
    """
    from osgeo import gdal,ogr
    if zoom not in range(4) or spacing_css!=.5: raise ValueError('Bounded overview recipe requires z0–3 and 0.5 CSS spacing')
    count=1024*(2**zoom);pitch=2*gb.A/count;halo=8;origin=-gb.A-halo*pitch;size=count+2*halo
    periodic=shapely.union_all([support,shapely.affinity.translate(support,xoff=-2*gb.A),shapely.affinity.translate(support,xoff=2*gb.A)])
    wet=_burn_geometry(periodic,origin,pitch,size)
    boundary=_burn_geometry(periodic.boundary,origin,pitch,size,True)
    cells=wet&~boundary
    corners=np.zeros((size+1,size+1),dtype=np.uint8)
    corners[1:-1,1:-1]=cells[:-1,:-1]&cells[1:,:-1]&cells[:-1,1:]&cells[1:,1:]
    del cells,wet,boundary
    src=gdal.GetDriverByName('MEM').Create('',size+1,size+1,1,gdal.GDT_Byte)
    src.SetGeoTransform((origin-pitch/2,pitch,0,origin-pitch/2,0,pitch));src.GetRasterBand(1).WriteArray(corners)
    del corners
    store=ogr.GetDriverByName('Memory').CreateDataSource('');layer=store.CreateLayer('guard',geom_type=ogr.wkbMultiPolygon)
    for key in ('low','high'):layer.CreateField(ogr.FieldDefn(key,ogr.OFTReal))
    gdal.ContourGenerateEx(src.GetRasterBand(1),layer,options=['POLYGONIZE=YES','ELEV_FIELD_MIN=0','ELEV_FIELD_MAX=1','FIXED_LEVELS=0,0.5,2'])
    parts=[]
    for feature in layer:
        if feature.GetField('low')==.5:
            value=gb.point_touch_coverage(shapely.from_wkb(bytes(feature.GetGeometryRef().ExportToWkb())))
            parts.extend(gb.polygonal(value))
    guard=shapely.intersection(shapely.union_all(parts),shapely.box(-gb.A,-gb.A,gb.A,gb.A))
    # Final intersection is conservative even at floating overlay roundoff.
    guard=shapely.intersection(guard,support)
    if not guard.is_valid:raise ValueError('Conservative support invalid')
    if shapely.difference(guard,support).area>max(1e-4,support.area*1e-14):raise ValueError('Conservative support escaped known water')
    return guard


def conservative_overview(rows,zoom,guard_epsilon_css=.25,tolerance_css=3.):
    """Whole-tier candidate transform with canonical tile-buffer cut collars.

    Input and output are projected metres; output remains a vector artifact,
    never final MVT. The unchanged encoder and independent actual-byte,
    whole-buffer, containment and renderer gates still apply.
    """
    import math
    if guard_epsilon_css!=.25 or tolerance_css!=3.:raise ValueError('Unscreened conservative overview recipe')
    before=shapely.union_all([g for _,g in rows]);guard=conservative_guard(before,zoom)
    css=2*gb.A/(512*2**zoom);collar=css
    reduced=shapely.intersection(shapely.simplify(guard,guard_epsilon_css*css,preserve_topology=True),before)
    # Both sides of every tile-buffer cut retain the same original guard.
    # Global, half-open grid origins are independent of shard/worker order.
    tile=2*gb.A/(2**zoom);cuts={-gb.A,gb.A}
    for k in range(2**zoom+1):
        for offset in (-10*css,10*css):
            point=-gb.A+k*tile+offset
            if -gb.A<point<gb.A:cuts.add(point)
    cuts=sorted(cuts);tree=shapely.STRtree([g for _,g in rows]);fixed=[]
    for west,east in zip(cuts,cuts[1:]):
        for south,north in zip(cuts,cuts[1:]):
            region=shapely.box(west,south,east,north)
            window=shapely.intersection(guard,region)
            if window.is_empty:continue
            if east-west>2*collar and north-south>2*collar:
                inner=shapely.box(west+collar,south+collar,east-collar,north-collar)
                window=shapely.union(shapely.difference(window,inner),shapely.intersection(reduced,inner))
            candidates=[rows[int(i)] for i in tree.query(region,predicate='intersects')]
            clipped=gb.clip_bands(candidates,window)
            if not clipped:continue
            values=np.array([g for _,g in clipped],dtype=object)
            simple=shapely.coverage_simplify(values,tolerance_css*css,simplify_boundary=False)
            if not shapely.coverage_is_valid(simple):raise ValueError('Conservative internal coverage invalid')
            fixed.extend((depth,g) for (depth,_),value in zip(clipped,simple) for g in gb.polygonal(value))
    output=[]
    for depth in gb.DEPTHS:
        value=gb.point_touch_coverage(shapely.union_all([g for d,g in fixed if d==depth]))
        output.extend((depth,g) for g in gb.polygonal(value))
    values=np.array([g for _,g in output],dtype=object)
    if len(values) and (not np.all(shapely.is_valid(values)) or not shapely.coverage_is_valid(values)):
        raise ValueError('Conservative reunited coverage invalid')
    after=shapely.union_all(values);added=shapely.difference(after,before).area;lost=shapely.difference(before,after).area
    if added>max(1e-4,before.area*1e-14):raise ValueError('Conservative portrayal added known-dry or unknown area')
    return output,dict(verticesBefore=sum(int(shapely.get_num_coordinates(g)) for _,g in rows),
        verticesAfter=sum(int(shapely.get_num_coordinates(g)) for _,g in output),
        originalSupportArea3857=before.area,omittedSupportArea3857=lost,addedSupportArea3857=added,
        supportSpacingCss=.5,guardEpsilonCss=guard_epsilon_css,internalToleranceCss=tolerance_css,
        collarCss=1,canonicalCutsPerAxis=len(cuts),omittedSupportFraction=lost/before.area if before.area else 0)
