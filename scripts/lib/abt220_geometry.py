"""ABT 2.2.0 auxiliary geometry, ported from pinned 007/009a/035 SQL.

Coordinates are longitude/latitude unless explicitly named metric. GEOS operations
follow the SQL order. The disk index owns whole connected urban components: no
tile/grid seam partitions are introduced to evade a component resource budget.
"""
import math
import sqlite3
import time
from collections import deque
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path
from geographiclib.geodesic import Geodesic
from shapely import make_valid, from_wkb, to_wkb, get_num_coordinates
from shapely.geometry import Polygon, box
from shapely.ops import transform, unary_union
from lib.prepared_urban_ingest_v1 import recover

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
        return next(self.intersecting(point), None) is not None

    def intersecting(self, geometry):
        for _, raw in self.overlaps(geometry):
            shape = from_wkb(raw)
            if shape.intersects(geometry):
                yield shape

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
    return checked(g.buffer(-150 * k, quad_segs=4).buffer(150 * k, quad_segs=4).buffer(200 * k, quad_segs=4), max_vertices)


def _open_job(job):
    raw, maximum = job
    shape = urban_open(dict(geometry=from_wkb(raw), subtype='urban', min_zoom=8), maximum)
    return None if shape is None else _bounded_wkb(shape, maximum)


def _bounded_wkb(shape, maximum):
    raw = to_wkb(shape)
    if len(raw) > maximum * 64:
        raise ValueError('Serialized geometry exceeds admitted byte budget')
    return raw


def _component_job(job):
    members, max_vertices = job
    dissolved = checked(unary_union([from_wkb(raw) for raw in members]), max_vertices)
    k = scale(lonlat(dissolved))
    result = []
    output_bytes = 0
    for part in polygons(dissolved.buffer(-200 * k, quad_segs=4)):
        if part.area / k**2 < 13.72e6:
            continue
        holes = [r for r in part.interiors if Polygon(r).area / k**2 >= 13.72e6]
        filled = Polygon(part.exterior, holes)
        # PostGIS default quad_segs=8 for smoothing.
        smooth = filled.buffer(150*k, quad_segs=8).buffer(-300*k, quad_segs=8).buffer(150*k, quad_segs=8).simplify(50*k, preserve_topology=True)
        for final in polygons(checked(smooth, max_vertices)):
            if final.area / k**2 >= 13.72e6:
                raw = _bounded_wkb(lonlat(final), max_vertices)
                output_bytes += len(raw)
                if output_bytes > max_vertices * 64:
                    raise ValueError('Component output exceeds admitted byte budget')
                result.append((raw, final.area))
    return result


def _ordered_jobs(executor, function, jobs, capacity):
    """Consume at most capacity jobs, including completed results awaiting output."""
    if executor is None:
        for job in jobs:
            yield function(job)
        return
    pending = deque()
    iterator = iter(jobs)
    exhausted = False
    try:
        while pending or not exhausted:
            while len(pending) < capacity and not exhausted:
                try:
                    job = next(iterator)
                except StopIteration:
                    exhausted = True
                else:
                    pending.append(executor.submit(function, job))
            if pending:
                yield pending.popleft().result()
    finally:
        for future in pending:
            future.cancel()
        close = getattr(iterator, 'close', None)
        if close is not None:
            close()


def _components(store, max_vertices, report, commit_interval=128):
    if type(commit_interval) is not int or not 1 <= commit_interval <= 4096:
        raise ValueError('Component commit interval must be an integer from 1 to 4096')
    store.db.execute('CREATE INDEX unseen_features ON features(id) WHERE seen=0')
    store.db.execute('CREATE TABLE queue(id INTEGER PRIMARY KEY,done INTEGER DEFAULT 0)')
    store.db.execute('CREATE INDEX unfinished_queue ON queue(id) WHERE done=0')
    discovered = visited = 0
    while seed := store.db.execute('SELECT id,g FROM features WHERE seen=0 ORDER BY id LIMIT 1').fetchone():
        store.db.execute('DELETE FROM queue')
        store.db.execute('INSERT INTO queue(id) VALUES(?)', (seed[0],))
        store.db.execute('UPDATE features SET seen=1 WHERE id=?', (seed[0],))
        members = []
        vertices = 0
        geometry_bytes = 0
        while current := store.db.execute('SELECT q.id,f.g FROM queue q JOIN features f USING(id) WHERE q.done=0 ORDER BY q.id LIMIT 1').fetchone():
            g = from_wkb(current[1]); vertices += get_num_coordinates(g)
            if vertices > max_vertices:
                raise ValueError('Whole urban cluster exceeds admitted vertex budget')
            geometry_bytes += len(current[1])
            if geometry_bytes > max_vertices * 64:
                raise ValueError('Whole urban cluster exceeds admitted byte budget')
            members.append(current[1])
            visited += 1
            report('discovery', visited=visited, components=discovered)
            for ident, raw in store.overlaps(g, unseen=True):
                if g.intersects(from_wkb(raw)):
                    store.db.execute('INSERT OR IGNORE INTO queue(id) VALUES(?)', (ident,))
                    store.db.execute('UPDATE features SET seen=1 WHERE id=?', (ident,))
            store.db.execute('UPDATE queue SET done=1 WHERE id=?', (current[0],))
        discovered += 1
        if discovered % commit_interval == 0:
            store.db.commit()
        report('discovery', visited=visited, components=discovered)
        yield members, max_vertices
    store.db.commit()
    report('discovery', force=True, visited=visited, components=discovered)


def builtup(rows, scratch, max_vertices=2_000_000, *, workers=1,
            max_in_flight_bytes=None, progress=None, progress_seconds=30,
            ingest_receipt=None, source_binding=None, ingest_checkpoint=None,
            component_commit_interval=128):
    """Single-writer global connectivity, ordered bounded geometry workers.

    Each admitted task reserves 256 bytes per allowed coordinate for geometry
    inputs, outputs and working copies. This is a scheduling estimate, not a
    process RSS cap. The enclosing managed stage retains memory supervision.
    """
    if type(workers) is not int or not 1 <= workers <= 8:
        raise ValueError('Use one through eight admitted geometry workers')
    if type(max_vertices) is not int or max_vertices <= 0:
        raise ValueError('Positive component vertex budget required')
    if type(component_commit_interval) is not int or not 1 <= component_commit_interval <= 4096:
        raise ValueError('Component commit interval must be an integer from 1 to 4096')
    reservation = max_vertices * 256
    if max_in_flight_bytes is None:
        max_in_flight_bytes = workers * 2 * 1024**3
    if type(max_in_flight_bytes) is not int or max_in_flight_bytes < reservation:
        raise ValueError('In-flight geometry budget cannot fit one component reservation')
    capacity = min(workers, max_in_flight_bytes // reservation)
    start = time.monotonic()
    last_report = {}
    def report(phase, force=False, **counts):
        now = time.monotonic()
        if progress is not None and (force or now - last_report.get(phase, -float('inf')) >= progress_seconds):
            progress(dict(phase=phase, elapsed_seconds=round(now-start, 3), **counts))
            last_report[phase] = now
    def ingest_jobs():
        total = eligible = 0
        for row in rows:
            total += 1
            shape = row['geometry']
            if row.get('subtype') == 'urban' and row.get('min_zoom') == 8 and shape is not None and not shape.is_empty:
                checked(shape, max_vertices)
                eligible += 1
                yield _bounded_wkb(shape, max_vertices), max_vertices
            report('ingest', rows=total, eligible=eligible)
        report('ingest', force=True, rows=total, eligible=eligible)
    if ingest_receipt is None:
        store = DiskIndex(scratch)
    else:
        store = DiskIndex.__new__(DiskIndex)
        store.db = recover(ingest_receipt,scratch,source_binding,max_vertices)
    executor = None
    try:
        if capacity > 1:
            executor = ProcessPoolExecutor(max_workers=capacity)
        if ingest_receipt is None:
            admitted = 0
            for raw in _ordered_jobs(executor, _open_job, ingest_jobs(), capacity):
                if raw is not None:
                    store.add(from_wkb(raw))
                    admitted += 1
            store.db.commit()
        else:
            admitted = store.db.execute('SELECT count(*) FROM features').fetchone()[0]
        if ingest_checkpoint is not None:
            ingest_checkpoint(store)
        report('ingest-complete', force=True, admitted=admitted, workers=capacity,
               reserved_geometry_bytes=capacity*reservation, component_commit_interval=component_commit_interval)
        completed = output_rows = 0
        components = _components(store, max_vertices, report, component_commit_interval)
        for result in _ordered_jobs(executor, _component_job, components, capacity):
            completed += 1
            output_rows += len(result)
            for raw, area in result:
                yield dict(geometry=from_wkb(raw), **{'class': 'overture', 'subclass': 'urban', 'area': area})
            result.clear()
            report('components', completed=completed, output_rows=output_rows)
        report('components', force=True, completed=completed, output_rows=output_rows)
    finally:
        if executor is not None:
            executor.shutdown(wait=True, cancel_futures=True)
        store.close()


def screen_area(g):
    return mercator(g.intersection(box(-180, -LAT_LIMIT, 180, LAT_LIMIT))).area


def smallcover(rows, urban_index, builtup_index, max_vertices=2_000_000):
    thresholds = [(zoom, (3 * CIRCUMFERENCE / (256 * 2**zoom))**2) for zoom in range(4, 8)]
    for row in rows:
        if row.get('max_zoom') is None or row['max_zoom'] > 7 or row.get('subtype') == 'urban':
            continue
        # No six-class whitelist: upstream preserves every nonurban class.
        subclass = 'ice' if row['subtype'] == 'snow' else row['subtype']
        for band in polygons(make_valid(checked(row['geometry'], max_vertices))):
            cut = bounded_union(builtup_index.intersecting(band), max_vertices)
            for part in polygons(band if cut.is_empty else band.difference(cut)):
                area = screen_area(part)
                visible = [(zoom, minimum) for zoom, minimum in thresholds if area >= minimum]
                if not visible:
                    continue
                hole_details = []
                for ring in part.interiors:
                    hole = Polygon(ring)
                    masked = urban_index.intersects_point(hole) or builtup_index.intersects_point(hole)
                    hole_details.append((ring, masked, 0 if masked else screen_area(hole)))
                for zoom, minimum in visible:
                    holes = [ring for ring, masked, hole_area in hole_details if masked or hole_area >= minimum]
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
