"""Bounded GEBCO scalar/coverage operations. No production defaults are changed.

The lattice is anchored to the whole Mercator world. Shard cells are always
integer slices of that lattice, including the halo and the periodic x wrap.
"""
import math
import numpy as np
import shapely
from osgeo import gdal, ogr, osr

A = 20037508.342789244
NODATA = -32767.0
DEPTHS = (200, *range(1000, 10001, 1000))
# The first six tiers are the screened lighter-Gaussian arm. Higher tiers taper
# continuously; these remain candidate settings until full encoded qualification.
SCHEDULE = ((2.4,.65),(2.4,.65),(2.2,.62),(1.9,.60),(1.55,.58),
            (1.2,.55),(1.15,.52),(1.10,.49),(1.05,.46))

class CoverageError(ValueError):
    """A failed shared-boundary validator, never permission to skip geometry."""

def srs(epsg):
    value = osr.SpatialReference(); value.ImportFromEPSG(epsg)
    value.SetAxisMappingStrategy(osr.OAMS_TRADITIONAL_GIS_ORDER)
    return value

def lattice(zoom):
    if zoom not in range(9): raise ValueError('GEBCO zoom must be 0..8')
    pitch, sigma = SCHEDULE[zoom]
    n = math.ceil(512 * 2**zoom / pitch)
    return n, 2*A/n, sigma

def bounds(n, x, y, width, height):
    step = 2*A/n
    return (-A+x*step, A-(y+height)*step,
            -A+(x+width)*step, A-y*step)

def gaussian(array, sigma, wrap_x=False):
    if not sigma: return array.copy()
    radius = math.ceil(4*sigma)
    offsets = np.arange(-radius, radius+1)
    kernel = np.exp(-.5*(offsets/sigma)**2); kernel /= kernel.sum()
    result = array.astype('float64')
    for axis in (0,1):
        pads=[(0,0),(0,0)]; pads[axis]=(radius,radius)
        padded=np.pad(result,pads,mode='wrap' if axis==1 and wrap_x else 'constant')
        result=sum(weight*np.take(padded,range(i,i+array.shape[axis]),axis=axis)
                   for i,weight in enumerate(kernel))
    return result

def surface(sums, weights, sigma):
    """Unknown and dry cells remain unknown even if nearby water has support."""
    total=gaussian(sums,sigma); support=gaussian(weights,sigma)
    result=np.full(sums.shape,NODATA,dtype='float32')
    good=(weights>0)&(support>1e-10)
    result[good]=(total[good]/support[good]).astype('float32')
    return result

def periodic_warp(source, n, x, y, width, height):
    """Warp extensive numerator/support together; split x wrap without edge pads.

    Requested rows outside Mercator are intentionally not mirrored. They are
    real projected neighbours up to the source geographic poles, not a second
    copy of the last Mercator row. This is GDAL's ordinary geographic warp.
    """
    parts=[]; remaining=width; current=x
    while remaining:
        start=current % n; count=min(remaining,n-start)
        ds=gdal.Warp('',source,format='MEM',dstSRS='EPSG:3857',
                     outputBounds=bounds(n,start,y,count,height),width=count,height=height,
                     resampleAlg='average',errorThreshold=0,multithread=False,
                     warpOptions=['NUM_THREADS=1','INIT_DEST=0'],overviewLevel='NONE')
        if ds is None: raise RuntimeError('Weighted warp failed')
        parts.append(ds.ReadAsArray()); ds=None
        current+=count; remaining-=count
    return np.concatenate(parts,axis=2)

def polygonal(geometry):
    if geometry.is_empty: return []
    if geometry.geom_type=='Polygon': return [geometry]
    if geometry.geom_type in ('MultiPolygon','GeometryCollection'):
        return [p for child in geometry.geoms for p in polygonal(child)]
    return []

def point_touch_coverage(geometry):
    """Node GDAL's corner-touch rings without introducing or removing any edge.

    The linework method may split a shell at a diagonal unknown pixel. It may
    never relocate a contour: equality of the complete noded boundary set is a
    hard gate, followed by validity of the complete multi-class coverage.
    """
    if shapely.is_valid(geometry): return geometry
    repaired=shapely.union_all(polygonal(shapely.make_valid(geometry,method='linework')))
    if not shapely.is_valid(repaired) or not shapely.equals(
        shapely.union_all(shapely.get_parts(shapely.boundary(geometry))),
        shapely.union_all(shapely.get_parts(shapely.boundary(repaired)))):
        raise ValueError('Contour repair changed the shared boundary set')
    return repaired

def clip_bands(rows,domain):
    output=[]
    for depth,geometry in rows:
        clipped=point_touch_coverage(shapely.intersection(geometry,domain))
        output.extend((depth,part) for part in polygonal(clipped))
    geometries=np.array([g for _,g in output],dtype=object)
    if len(geometries) and (not np.all(shapely.is_valid(geometries)) or not shapely.coverage_is_valid(geometries)):
        invalid=shapely.coverage_invalid_edges(geometries)
        bad=[dict(depth=output[i][0],bounds=list(g.bounds)) for i,g in enumerate(invalid) if not g.is_empty]
        raise CoverageError('Clipped shared coverage is invalid; '+str(dict(badEdges=len(bad),sample=bad[:20])))
    return output

def validated_clip(rows,domain,alternate_domain):
    """Only a failed shared gate may retry with a strict outward mask crop.

    Inputs and the native coast are unchanged. The alternate mask's artificial
    pruning boundary is outside every original band, removing coincident-cut
    floating roundoff; all original coverage validators still apply.
    """
    try: return clip_bands(rows,domain),None
    except CoverageError as failure:
        alternate=alternate_domain()
        result=clip_bands(rows,alternate)
        raw=shapely.union_all([g for _,g in rows])
        expected=shapely.intersection(raw,alternate)
        actual=shapely.union_all([g for _,g in result])
        difference=shapely.symmetric_difference(expected,actual).area
        numerical=max(1e-4,expected.area*1e-14)
        if difference>numerical: raise CoverageError('Retried clipping changed joint supported footprint')
        return result,dict(strategy='strict-outward-footprint-crop',outwardCropMetres=.01,
            initialFailure=str(failure),footprintResidualArea3857=difference,numericalAreaTolerance3857=numerical)

def contours(values, extent, domain):
    """One interpolated contour pass owns all thresholds; never repair separately.

    Invalid input or a broken shared graph rejects the shard. A make_valid per
    band would silently change ownership and is deliberately absent.
    """
    h,w=values.shape; west,south,east,north=extent
    ds=gdal.GetDriverByName('MEM').Create('',w,h,1,gdal.GDT_Float32)
    ds.SetGeoTransform((west,(east-west)/w,0,north,0,-(north-south)/h))
    ds.SetSpatialRef(srs(3857)); band=ds.GetRasterBand(1)
    band.SetNoDataValue(NODATA); band.WriteArray(values)
    store=ogr.GetDriverByName('Memory').CreateDataSource('')
    layer=store.CreateLayer('bands',srs(3857),ogr.wkbMultiPolygon)
    for key in ('low','high'): layer.CreateField(ogr.FieldDefn(key,ogr.OFTReal))
    # Float32 scalar values have no representable value between each threshold
    # and its predecessor. Use that open interval for inclusive lower bounds;
    # fixed levels never equal an input plateau/local extremum.
    levels=[(float(d)+float(np.nextafter(np.float32(d),np.float32(-np.inf))))/2 for d in DEPTHS]
    gdal.ContourGenerateEx(band,layer,options=['POLYGONIZE=YES','ELEV_FIELD_MIN=0',
        'ELEV_FIELD_MAX=1','NODATA=-32767','FIXED_LEVELS='+','.join(map(str,(0,*levels,20000)))])
    output=[]
    for feature in layer:
        low=feature.GetField('low')
        match=[depth for depth,level in zip(DEPTHS,levels) if abs(low-level)<1e-8]
        if not match: continue
        depth=match[0]
        raw=shapely.from_wkb(bytes(feature.GetGeometryRef().ExportToWkb()))
        raw=point_touch_coverage(raw)
        clipped=shapely.intersection(raw,domain)
        for geometry in polygonal(clipped): output.append((depth,geometry))
    geometries=np.array([g for _,g in output],dtype=object)
    if len(geometries) and (not np.all(shapely.is_valid(geometries)) or
                           not shapely.coverage_is_valid(geometries)):
        raise ValueError('Clipped shared coverage is invalid')
    return output

def ocean_domain(path, layer_name, extent, footprint=None):
    """Read spatially indexed water pieces; project before clipping in Mercator."""
    west,south,east,north=extent
    if footprint is not None:
        if footprint.is_empty: return shapely.GeometryCollection()
        footprint=shapely.intersection(footprint,shapely.box(*extent))
        if footprint.is_empty: return shapely.GeometryCollection()
        west,south,east,north=footprint.bounds
    if west < -A-1e-6 or east>A+1e-6:
        raise ValueError('Ocean core extent must be cut at the canonical world edge')
    transform=osr.CoordinateTransformation(srs(3857),srs(4326))
    lo=transform.TransformPoint(west,south); hi=transform.TransformPoint(east,north)
    # Keep one full canonical densification segment outside the projected ROI.
    # Otherwise clipping a geographic diagonal would add a new interpolation
    # endpoint before projection and slightly move the projected coast.
    pad=.0200000001
    roi=shapely.box(max(-180,lo[0]-pad),max(-90,lo[1]-pad),min(180,hi[0]+pad),min(90,hi[1]+pad))
    source=ogr.Open(str(path)); layer=source.GetLayerByName(layer_name) if layer_name else source.GetLayer(0)
    if layer is None: raise ValueError('Ocean layer absent')
    layer.SetSpatialFilterRect(*roi.bounds)
    project=osr.CoordinateTransformation(srs(4326),srs(3857)); pieces=[]
    for feature in layer:
        original=shapely.from_wkb(bytes(feature.GetGeometryRef().ExportToWkb()))
        # Densify canonical original edges, before ROI clipping, so different
        # shards cannot select different interpolation points along one coast.
        cropped=shapely.intersection(shapely.segmentize(original,.02),roi)
        if cropped.is_empty: continue
        geo=ogr.CreateGeometryFromWkb(cropped.wkb)
        geo.Transform(project)
        projected=shapely.from_wkb(bytes(geo.ExportToWkb()))
        # Distribute intersection before union, avoiding a giant global mask
        # union when the scalar has only a tiny supported corner in this shard.
        if footprint is not None: projected=shapely.intersection(projected,footprint)
        if not projected.is_empty: pieces.append(projected)
    source=None
    result=shapely.intersection(shapely.union_all(pieces),shapely.box(*extent))
    if not shapely.is_valid(result): raise ValueError('Invalid ocean support')
    return result

def write_shard(path, rows):
    ds=ogr.GetDriverByName('GPKG').CreateDataSource(str(path))
    layer=ds.CreateLayer('bathymetry_polygon',srs(4326),ogr.wkbPolygon,
                         options=['SPATIAL_INDEX=YES'])
    for name in ('depth','depth_max'): layer.CreateField(ogr.FieldDefn(name,ogr.OFTInteger))
    transform=osr.CoordinateTransformation(srs(3857),srs(4326))
    layer.StartTransaction(); vertices=0
    for depth,geometry in rows:
        feature=ogr.Feature(layer.GetLayerDefn()); feature.SetField('depth',depth)
        index=DEPTHS.index(depth)
        if index+1<len(DEPTHS): feature.SetField('depth_max',DEPTHS[index+1])
        geo=ogr.CreateGeometryFromWkb(geometry.wkb); geo.Transform(transform)
        feature.SetGeometry(geo)
        if layer.CreateFeature(feature)!=0: raise RuntimeError('Cannot write bathymetry')
        vertices+=shapely.get_num_coordinates(geometry)
    layer.CommitTransaction(); ds=None
    return dict(features=len(rows),vertices=int(vertices))
