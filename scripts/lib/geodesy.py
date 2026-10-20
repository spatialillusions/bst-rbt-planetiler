"""Small NGA/LSIB audit helpers. Spherical densification and WGS84 line-distance tests.

Geography segmentize follows great-circle binary subdivision (PostGIS), while
the 100 m distance test minimizes GeographicLib's ellipsoidal geodesic distance.
The numeric search stops at a 1 cm along-segment interval; it never changes export policy.
"""
from math import atan2, ceil, cos, degrees, hypot, log2, radians, sin, sqrt
from geographiclib.geodesic import Geodesic

RADIUS = 6371008.77141506
GEOD = Geodesic.WGS84


def vector(lon, lat):
    x, y = radians(lon), radians(lat)
    return (cos(y)*cos(x), cos(y)*sin(x), sin(y))


def segmentize(points, maximum=500):
    if not points:
        return
    yield points[0]
    for a, b in zip(points, points[1:]):
        av, bv = vector(*a), vector(*b)
        cross = (av[1]*bv[2]-av[2]*bv[1],av[2]*bv[0]-av[0]*bv[2],av[0]*bv[1]-av[1]*bv[0])
        angle = atan2(sqrt(sum(x*x for x in cross)),sum(x*y for x,y in zip(av,bv)))
        steps = 2 ** max(0,ceil(log2(angle*RADIUS/maximum))) if angle else 1
        if steps > 1_000_000:
            raise ValueError('Audit densification budget exceeded')
        for index in range(1,steps):
            t = index/steps
            xyz = tuple((sin((1-t)*angle)*x + sin(t*angle)*y)/sin(angle) for x,y in zip(av,bv))
            yield (degrees(atan2(xyz[1],xyz[0])),degrees(atan2(xyz[2],hypot(xyz[0],xyz[1]))))
        yield b


def within_segment(point, a, b, maximum=100):
    if abs(a[0]-b[0]) < 180:
        broad = 2*(abs(a[0]-b[0])+abs(a[1]-b[1]))+0.02
        if not min(a[0],b[0])-broad <= point[0] <= max(a[0],b[0])+broad or not min(a[1],b[1])-broad <= point[1] <= max(a[1],b[1])+broad:
            return False
    inverse = GEOD.Inverse(a[1],a[0],b[1],b[0])
    length = inverse['s12']
    # An arc cannot travel farther than its entire length from either endpoint.
    pad = degrees((length+maximum)/6335000)
    if abs(a[0]-b[0]) < 180 and not min(a[0],b[0])-pad <= point[0] <= max(a[0],b[0])+pad:
        return False
    if not min(a[1],b[1])-pad <= point[1] <= max(a[1],b[1])+pad:
        return False
    def distance(position):
        return GEOD.Inverse(point[1],point[0],position['lat2'],position['lon2'])['s12']
    if min(GEOD.Inverse(point[1],point[0],a[1],a[0])['s12'],GEOD.Inverse(point[1],point[0],b[1],b[0])['s12']) <= maximum:
        return True
    if length == 0:
        return False
    line = GEOD.Line(a[1],a[0],inverse['azi1'])
    low, high = 0, length
    ratio = (sqrt(5)-1)/2
    left, right = high-ratio*(high-low), low+ratio*(high-low)
    dl, dr = distance(line.Position(left)), distance(line.Position(right))
    for _ in range(60):
        if min(dl,dr) <= maximum:
            return True
        if high-low <= 0.01:
            return False
        if dl < dr:
            high, right, dr = right, left, dl
            left = high-ratio*(high-low); dl = distance(line.Position(left))
        else:
            low, left, dl = left, right, dr
            right = low+ratio*(high-low); dr = distance(line.Position(right))
    raise ValueError('Geodesic closest-point search did not converge')


def lines(geometry):
    if geometry.GetGeometryCount():
        for index in range(geometry.GetGeometryCount()):
            yield from lines(geometry.GetGeometryRef(index))
    elif geometry.GetPointCount():
        yield [(geometry.GetX(index),geometry.GetY(index)) for index in range(geometry.GetPointCount())]


def self_test():
    points = list(segmentize([(0,0),(0.01,0)],500))
    assert len(points) == 5
    assert max(GEOD.Inverse(a[1],a[0],b[1],b[0])['s12'] for a,b in zip(points,points[1:])) < 500
    for metres, expected in [(99,True),(101,False)]:
        p = GEOD.Direct(0,0,0,metres)
        assert within_segment((p['lon2'],p['lat2']),(-0.01,0),(0.01,0)) == expected
    assert within_segment((10,10),(10,10),(10,10))
    assert not within_segment((11,10),(10,10),(10,10))
    print('PASS LSIB geodesy fixtures: spherical densification, spheroidal 99/101 m thresholds, zero-length segments',flush=True)
