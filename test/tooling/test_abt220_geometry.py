import sys
import tempfile
import unittest
import sqlite3
import multiprocessing
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[2]/'scripts'))
from lib import abt220_geometry as g
from shapely.geometry import box, Polygon
from shapely.ops import unary_union


class GeometryTest(unittest.TestCase):
    def test_component_output_preserves_individual_geometry_vertex_admission(self):
        shapes=[g.mercator(box(i,-.03,i+.06,.03)) for i in (0,1)]
        result=g._component_job(([g.to_wkb(shape) for shape in shapes],10))
        counts=[g.get_num_coordinates(g.from_wkb(raw)) for raw,_ in result]
        self.assertEqual(2,len(result))
        self.assertTrue(all(count<=10 for count in counts))
        self.assertGreater(sum(counts),10)

    def test_parallel_global_clusters_match_serial_bytes_and_attributes(self):
        # Interleaved sources cross an arbitrary partition meridian and require
        # a transitive connection through the last feature in the input.
        rows = [dict(geometry=box(a,-.03,b,.03),subtype='urban',min_zoom=8)
                for a,b in [(-.06,-.02),(.02,.06),(1,1.06),(-.025,.025)]]
        rows.insert(1,dict(geometry=box(-2,-2,2,2),subtype='future-class',min_zoom=8))
        events = []
        with tempfile.TemporaryDirectory() as root:
            serial=list(g.builtup(iter(rows),Path(root)/'serial.sqlite'))
            parallel=list(g.builtup(iter(rows),Path(root)/'parallel.sqlite',workers=2,
                                   progress=events.append,progress_seconds=0))
            repeated=list(g.builtup(iter(rows),Path(root)/'repeat.sqlite',workers=2))
        def encoded(result):
            return [(g.to_wkb(r['geometry']),r['class'],r['subclass'],r['area']) for r in result]
        self.assertEqual(2,len(serial))
        self.assertEqual(encoded(serial),encoded(parallel))
        self.assertEqual(encoded(parallel),encoded(repeated))
        self.assertEqual(2,events[-1]['completed'])
        self.assertEqual(2,events[-1]['output_rows'])
        self.assertTrue(any(e['phase']=='discovery' and e['visited']==4 for e in events))

    def test_indexes_preserve_order_and_avoid_full_pending_scans(self):
        with tempfile.TemporaryDirectory() as root:
            store=g.DiskIndex(Path(root)/'index.sqlite')
            try:
                for i in range(5):store.add(box(i,0,i+1,1))
                store.db.execute('UPDATE features SET seen=1 WHERE id<5')
                list(g._components(store,1000,lambda *args,**kwargs:None))
                plan=str(store.db.execute('EXPLAIN QUERY PLAN SELECT id,g FROM features WHERE seen=0 ORDER BY id LIMIT 1').fetchall())
                self.assertIn('unseen_features',plan)
                plan=str(store.db.execute('EXPLAIN QUERY PLAN SELECT q.id,f.g FROM queue q JOIN features f USING(id) WHERE q.done=0 ORDER BY q.id LIMIT 1').fetchall())
                self.assertIn('unfinished_queue',plan)
            finally:store.close()

    def test_ordered_submission_is_bounded_and_closes_input(self):
        consumed=[]
        closed=[]
        def jobs():
            try:
                for i in range(20):
                    consumed.append(i)
                    yield i
            finally:closed.append(True)
        with ThreadPoolExecutor(max_workers=2) as executor:
            results=g._ordered_jobs(executor,abs,jobs(),2)
            self.assertEqual(0,next(results))
            self.assertEqual([0,1],consumed)
            results.close()
        self.assertEqual([True],closed)

    def test_budget_reduction_worker_failure_and_early_close_release_store(self):
        rows=[dict(geometry=box(i,-.03,i+.06,.03),subtype='urban',min_zoom=8) for i in range(4)]
        with tempfile.TemporaryDirectory() as root:
            events=[]
            results=g.builtup(rows,Path(root)/'bounded.sqlite',workers=2,max_vertices=1000,
                              max_in_flight_bytes=256000,progress=events.append)
            next(results)
            results.close()
            self.assertEqual(1,next(e['workers'] for e in events if e['phase']=='ingest-complete'))
            db=sqlite3.connect(Path(root)/'bounded.sqlite',timeout=0)
            db.execute('BEGIN EXCLUSIVE');db.close()
            # Five input vertices fit, buffered output exceeds the admission.
            with self.assertRaisesRegex(ValueError,'vertex budget'):
                list(g.builtup(rows,Path(root)/'failure.sqlite',max_vertices=5,workers=2))
            db=sqlite3.connect(Path(root)/'failure.sqlite',timeout=0)
            db.execute('BEGIN EXCLUSIVE');db.close()
            with self.assertRaisesRegex(ValueError,'cannot fit'):
                list(g.builtup(rows,Path(root)/'no.sqlite',max_in_flight_bytes=1))
            self.assertFalse((Path(root)/'no.sqlite').exists())

    def test_parallel_close_drains_workers_and_releases_sqlite(self):
        rows=[dict(geometry=box(i,-.03,i+.06,.03),subtype='urban',min_zoom=8) for i in range(5)]
        before={child.pid for child in multiprocessing.active_children()}
        with tempfile.TemporaryDirectory() as root:
            path=Path(root)/'cancel.sqlite'
            results=g.builtup(rows,path,workers=2)
            next(results)
            results.close()
            db=sqlite3.connect(path,timeout=0)
            db.execute('BEGIN EXCLUSIVE');db.close()
        self.assertLessEqual({child.pid for child in multiprocessing.active_children()},before)

    def test_bathymetry_deeper_protrusion_has_disjoint_interiors(self):
        bands={d:[box(0,0,1,1)] for d in g.DEPTHS}
        bands[200]=[box(0,0,10,10)]
        bands[1000]=[box(1,1,8,8)]
        bands[2000]=[box(7,7,9,9)]
        rows=list(g.bathymetry(bands)); shapes=[r['geometry'] for r in rows]
        for i,a in enumerate(shapes):
            for b in shapes[i+1:]:self.assertAlmostEqual(0,a.intersection(b).area)
        self.assertTrue(unary_union(shapes).equals(box(0,0,10,10)))
        self.assertIsNone(next(r for r in rows if r['depth']==10000)['depth_max'])
        with self.assertRaises(ValueError):list(g.bathymetry({200:[]}))

    def test_city_hole_uses_point_on_surface_not_any_intersection(self):
        with tempfile.TemporaryDirectory() as root:
            urban=g.DiskIndex(Path(root)/'urban.sqlite');built=g.DiskIndex(Path(root)/'built.sqlite')
            try:
                hole=box(.02,.02,.021,.021)
                source=Polygon(box(-2,-2,2,2).exterior,[hole.exterior])
                urban.add(box(.019,.019,.0201,.0201))
                rows=list(g.smallcover([dict(geometry=source,subtype='forest',max_zoom=7)],urban,built))
                self.assertTrue(all(len(r['geometry'].interiors)==0 for r in rows))
                urban.add(hole)
                rows=list(g.smallcover([dict(geometry=source,subtype='forest',max_zoom=7)],urban,built))
                self.assertEqual([4,5,6,7],[r['z_level'] for r in rows])
                self.assertTrue(all(len(r['geometry'].interiors)==1 for r in rows))
            finally:urban.close();built.close()

    def test_unknown_nonurban_and_snow_polar_area_are_retained(self):
        with tempfile.TemporaryDirectory() as root:
            urban=g.DiskIndex(Path(root)/'urban.sqlite');built=g.DiskIndex(Path(root)/'built.sqlite')
            try:
                rows=list(g.smallcover([dict(geometry=box(-10,80,10,90),subtype='snow',max_zoom=7),dict(geometry=box(-2,-2,2,2),subtype='future-class',max_zoom=7)],urban,built))
                self.assertEqual({'ice','future-class'},{r['subclass'] for r in rows})
                self.assertEqual(90,next(r for r in rows if r['subclass']=='ice')['geometry'].bounds[3])
            finally:urban.close();built.close()

    def test_builtup_global_connected_seam_and_order_independent(self):
        rows=[dict(geometry=box(-.03,-.03,.001,.03),subtype='urban',min_zoom=8),dict(geometry=box(-.001,-.03,.03,.03),subtype='urban',min_zoom=8)]
        with tempfile.TemporaryDirectory() as root:
            a=list(g.builtup(rows,Path(root)/'a.sqlite'))
            b=list(g.builtup(reversed(rows),Path(root)/'b.sqlite'))
        self.assertEqual(1,len(a));self.assertEqual('overture',a[0]['class'])
        self.assertAlmostEqual(0,a[0]['geometry'].symmetric_difference(b[0]['geometry']).area,places=10)
        self.assertGreater(a[0]['area'],13.72e6)

    def test_opening_eligibility_and_high_latitude(self):
        self.assertIsNone(g.urban_open(dict(geometry=box(0,84.9,1,85),subtype='urban',min_zoom=8),1000))
        self.assertIsNone(g.urban_open(dict(geometry=box(0,0,.0001,.0001),subtype='urban',min_zoom=8),1000))
        self.assertAlmostEqual(2,g.scale(box(-.01,59.99,.01,60.01)),places=5)
        self.assertIsNone(g.urban_open(dict(geometry=box(-1,-1,1,1),subtype='urban',min_zoom=7),1000))

    def test_shared_edges_remain_identical_and_subdivision_conserves(self):
        shape=box(-1,-1,1,1).buffer(.5,quad_segs=100)
        pieces=list(g.subdivide(shape,32))
        self.assertTrue(all(g.get_num_coordinates(p)<=32 for p in pieces))
        self.assertLess(shape.symmetric_difference(unary_union(pieces)).area,1e-10)


if __name__=='__main__':unittest.main()
