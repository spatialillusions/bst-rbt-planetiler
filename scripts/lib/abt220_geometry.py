"""ABT 2.2.0 auxiliary geometry, ported from pinned 007/009a/035 SQL.

Coordinates are longitude/latitude unless explicitly named metric. GEOS operations
follow the SQL order. The disk index owns whole connected urban components: no
tile/grid seam partitions are introduced to evade a component resource budget.
"""
import math
import sqlite3
from pathlib import Path
from geographiclib.geodesic import Geodesic
from shapely import make_valid, from_wkb, to_wkb, get_num_coordinates
from shapely.geometry import Polygon, box
from shapely.ops import transform, unary_union

UPSTREAM = '9f1f2a3e90176be19f5b8acc398a1123bb140654'
RADIUS = 6378137.0
CIRCUMFERENCE = 2 * math.pi * RADIUS
LAT_LIMIT = 85.0511
DEPTHS = (200, 1000, 2000, 3000, 4000, 5000, 6000, 7000, 8000, 9000, 10000)


def polygons(g):
    if g is None or g.is_empty:
        return
    if g.geom_type == 'Polygon':
        yield g
    elif hasattr(g, 'geoms'):
        for part in g.geoms:
            yield from polygons(part)


def mercator(g):
    def project(x, y, z=None):
        return RADIUS * math.radians(x), RADIUS * math.log(math.tan(math.pi / 4 + math.radians(y) / 2))
    return transform(project, g)


def lonlat(g):
    return transform(lambda x, y, z=None: (math.degrees(x / RADIUS), math.degrees(2 * math.atan(math.exp(y / RADIUS)) - math.pi / 2)), g)


def ground_area(g):
    def ring_area(ring):
        accumulator = Geodesic.WGS84.Polygon()
        for x, y, *_ in ring.coords:
            accumulator.AddPoint(y, x)
        return abs(accumulator.Compute()[2])
    return sum(ring_area(p.exterior) - sum(ring_area(r) for r in p.interiors) for p in polygons(g))


def scale(g):
    return 1 / math.cos(math.radians(g.representative_point().y))


def checked(g, max_vertices):
    if get_num_coordinates(g) > max_vertices:
        raise ValueError('Connected geometry exceeds admitted vertex budget; no seam partition permitted')
    return g


def bounded_union(shapes, max_vertices):
    members=[]; vertices=0
    for shape in shapes:
        vertices += get_num_coordinates(shape)
        if vertices > max_vertices:
            raise ValueError('Union input exceeds admitted vertex budget')
        members.append(shape)
    return checked(unary_union(members), max_vertices)


class DiskIndex:
    """Explicit fresh SQLite+Rtree store, bounded pages, no implicit old store reuse."""
    def __init__(self, path):
        path = Path(path)
        if path.exists():
            raise ValueError('Fresh owned geometry store required')
        self.db = sqlite3.connect(path)
        self.db.execute('PRAGMA cache_size=-32768')
        self.db.execute('PRAGMA temp_store=FILE')
        self.db.execute('CREATE TABLE features(id INTEGER PRIMARY KEY,g BLOB,seen INTEGER DEFAULT 0)')
        self.db.execute('CREATE VIRTUAL TABLE bounds USING rtree(id,xmin,xmax,ymin,ymax)')

    def add(self, g):
        if g.is_empty:
            return
        cursor = self.db.execute('INSERT INTO features(g) VALUES(?)', (to_wkb(g),))
        a, b, c, d = g.bounds
        self.db.execute('INSERT INTO bounds VALUES(?,?,?,?,?)', (cursor.lastrowid, a, c, b, d))

    def overlaps(self, g, unseen=False):
        a, b, c, d = g.bounds
        sql = ('SELECT f.id,f.g FROM bounds b JOIN features f ON b.id=f.id '
               'WHERE b.xmin<=? AND b.xmax>=? AND b.ymin<=? AND b.ymax>=?')
        if unseen:
            sql += ' AND f.seen=0'
        return self.db.execute(sql + ' ORDER BY f.id', (c, a, d, b))

    def intersects_point(self, polygon):
        point = polygon.representative_point()
        return any(from_wkb(raw).intersects(point) for _, raw in self.overlaps(polygon))

    def close(self):
        self.db.commit()
        self.db.close()


def urban_open(row, max_vertices):
    g = row['geometry']
    if row.get('subtype') != 'urban' or row.get('min_zoom') != 8 or g is None or g.is_empty:
        return None
    if abs(g.bounds[1]) >= 85 or abs(g.bounds[3]) >= 85 or ground_area(g) < 70686:
        return None
    k = scale(g)
    g = checked(mercator(g), max_vertices)
    return g.buffer(-150 * k, quad_segs=4).buffer(150 * k, quad_segs=4).buffer(200 * k, quad_segs=4)


def builtup(rows, scratch, max_vertices=2_000_000):
    """Global connected clustering, retaining original component IDs in disk FIFO."""
    store = DiskIndex(scratch)
    try:
        for row in rows:
            g = urban_open(row, max_vertices)
            if g is not None:
                store.add(g)
        store.db.commit()
        store.db.execute('CREATE TABLE queue(id INTEGER PRIMARY KEY,done INTEGER DEFAULT 0)')
        while seed := store.db.execute('SELECT id,g FROM features WHERE seen=0 ORDER BY id LIMIT 1').fetchone():
            store.db.execute('DELETE FROM queue')
            store.db.execute('INSERT INTO queue(id) VALUES(?)', (seed[0],))
            store.db.execute('UPDATE features SET seen=1 WHERE id=?', (seed[0],))
            members = []
            vertices = 0
            while current := store.db.execute('SELECT q.id,f.g FROM queue q JOIN features f USING(id) WHERE q.done=0 ORDER BY q.id LIMIT 1').fetchone():
                g = from_wkb(current[1]); vertices += get_num_coordinates(g)
                if vertices > max_vertices:
                    raise ValueError('Whole urban cluster exceeds admitted vertex budget')
                members.append(g)
                for ident, raw in store.overlaps(g, unseen=True):
                    if g.intersects(from_wkb(raw)):
                        store.db.execute('INSERT OR IGNORE INTO queue(id) VALUES(?)', (ident,))
                        store.db.execute('UPDATE features SET seen=1 WHERE id=?', (ident,))
                store.db.execute('UPDATE queue SET done=1 WHERE id=?', (current[0],))
            dissolved = checked(unary_union(members), max_vertices)
            k = scale(lonlat(dissolved))
            for part in polygons(dissolved.buffer(-200 * k, quad_segs=4)):
                if part.area / k**2 < 13.72e6:
                    continue
                holes = [r for r in part.interiors if Polygon(r).area / k**2 >= 13.72e6]
                filled = Polygon(part.exterior, holes)
                # PostGIS default quad_segs=8 for smoothing (not Shapely's 16).
                smooth = filled.buffer(150*k, quad_segs=8).buffer(-300*k, quad_segs=8).buffer(150*k, quad_segs=8).simplify(50*k, preserve_topology=True)
                for final in polygons(checked(smooth, max_vertices)):
                    if final.area / k**2 >= 13.72e6:
                        yield dict(geometry=lonlat(final), **{'class': 'overture', 'subclass': 'urban', 'area': final.area})
            store.db.commit()
    finally:
        store.close()


def screen_area(g):
    return mercator(g.intersection(box(-180, -LAT_LIMIT, 180, LAT_LIMIT))).area


def smallcover(rows, urban_index, builtup_index, max_vertices=2_000_000):
    for row in rows:
        if row.get('max_zoom') is None or row['max_zoom'] > 7 or row.get('subtype') == 'urban':
            continue
        # No six-class whitelist: upstream preserves every nonurban class.
        subclass = 'ice' if row['subtype'] == 'snow' else row['subtype']
        for band in polygons(make_valid(checked(row['geometry'], max_vertices))):
            cut = bounded_union((from_wkb(raw) for _, raw in builtup_index.overlaps(band) if from_wkb(raw).intersects(band)), max_vertices)
            for part in polygons(band if cut.is_empty else band.difference(cut)):
                area = screen_area(part)
                for zoom in range(4, 8):
                    minimum = (3 * CIRCUMFERENCE / (256 * 2**zoom))**2
                    if area < minimum:
                        continue
                    holes = [r for r in part.interiors if urban_index.intersects_point(Polygon(r)) or builtup_index.intersects_point(Polygon(r)) or screen_area(Polygon(r)) >= minimum]
                    yield dict(geometry=Polygon(part.exterior, holes), subclass=subclass, z_level=zoom)


def subdivide(g, limit=1024):
    for part in polygons(g):
        if get_num_coordinates(part) <= limit:
            yield part
            continue
        a, b, c, d = part.bounds
        if c-a >= d-b:
            mid = (a+c)/2
            boxes = (box(a,b,mid,d), box(mid,b,c,d))
        else:
            mid = (b+d)/2
            boxes = (box(a,b,c,mid), box(a,mid,c,d))
        for clip in boxes:
            child = part.intersection(clip)
            if child.equals(part):
                raise ValueError('Subdivision cannot make progress')
            yield from subdivide(child, limit)


def bathymetry(bands, max_vertices=2_000_000):
    if set(bands) != set(DEPTHS):
        raise ValueError('All eleven pinned Natural Earth depths required')
    cumulative = None
    previous = None
    for depth in reversed(DEPTHS):
        source = bounded_union((make_valid(g) for g in bands[depth]), max_vertices)
        new = source if cumulative is None else checked(unary_union([source, cumulative]), max_vertices)
        band = new if cumulative is None else new.difference(cumulative)
        for geom in subdivide(make_valid(band)):
            yield dict(geometry=geom, depth=depth, depth_max=previous)
        cumulative, previous = new, depth
