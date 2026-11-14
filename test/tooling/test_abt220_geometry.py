import sys
import tempfile
import unittest
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[2]/'scripts'))
from lib import abt220_geometry as g
from shapely.geometry import box, Polygon
from shapely.ops import unary_union


class GeometryTest(unittest.TestCase):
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
