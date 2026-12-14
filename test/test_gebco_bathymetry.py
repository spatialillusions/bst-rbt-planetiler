"""Bounded real-GDAL regression tests; no production inputs or Temp dependency."""
import sys
from pathlib import Path
import tempfile
import importlib
import unittest
import numpy as np
import shapely
from osgeo import gdal, ogr
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'scripts'))
from lib import gebco_bathymetry as gb
from lib import gebco_portrayal as portrayal
producer=importlib.import_module('prepare-gebco-bathymetry')
derivative=importlib.import_module('derive-gebco-portrayal')
composition=importlib.import_module('assemble-gebco-tiers')
overview=importlib.import_module('derive-gebco-overview')
gdal.UseExceptions(); ogr.UseExceptions()

def tiny_weighted_checkpoint(job):
    """Exercise the shared uncached worker/checkpoint protocol, not GEBCO numerics."""
    def build(target):
        ds=gdal.Translate(str(target),job['source'],format='GTiff',creationOptions=['TILED=YES','COMPRESS=DEFLATE'])
        ds=None
        if job.get('fail'): raise RuntimeError('injected owned weighted writer failure')
    return producer.checkpoint(Path(job['target']),job['identity'],build)

class GebcoTests(unittest.TestCase):
    def test_tier_composition_preserves_high_bytes_and_rejects_mixed_mask_versions(self):
        import json
        with tempfile.TemporaryDirectory() as work:
            root=Path(work)
            def parent(label,zooms,coverage):
                directory=root/label;directory.mkdir();rows=[]
                for z in zooms:
                    path=directory/f'z{z}.gpkg';path.write_bytes(f'{label} synthetic identity fixture z{z}'.encode())
                    rows.append(dict(zoom=z,path=path.name,bytes=path.stat().st_size,sha256=producer.sha(path),shards=1))
                recipe=dict(source=dict(sha256='synthetic-shared-source'),masks=dict(low='shared-low',high='shared-high'),scalar='native weighted means',
                    schedule=[[512*2**z,.65] for z in range(9)],shardCells=1024,zooms=list(zooms),selectedMembers=None,selectedShards=None)
                state=dict(schema='bst.gebco-bathymetry/v1',status='candidate',coverage=coverage,fingerprint='synthetic-'+label,recipe=recipe,
                    outputs=rows,documentation=[],layer='bathymetry_polygon',thresholds=list(gb.DEPTHS),depthMax='next threshold',doi='synthetic')
                path=directory/'manifest.json';path.write_text(json.dumps(state));return path,state
            original,a=parent('original',range(9),'global');overview,b=parent('overview',range(4),'bounded')
            output=root/'combined'
            composition.main(['--base-manifest',str(original),'--overview-manifest',str(overview),'--output',str(output),'--reserve-gib','0'])
            result=json.loads((output/'manifest.json').read_text())
            self.assertEqual(len(result['recipe']['lineage']),9)
            for z,row in enumerate(result['outputs']):
                expected=b['outputs'][z] if z<4 else a['outputs'][z]
                self.assertEqual(row['sha256'],expected['sha256']);self.assertEqual(producer.sha(output/row['path']),expected['sha256'])
            b['recipe']['masks']['high']='different-high';overview.write_text(json.dumps(b))
            with self.assertRaises(ValueError):
                composition.main(['--base-manifest',str(original),'--overview-manifest',str(overview),'--output',str(root/'rejected'),'--reserve-gib','0'])
    def test_actual_world_dateline_clip_retries_only_failed_shared_gate(self):
        import gzip,json
        fixture=Path(__file__).resolve().parents[1]/'src/test/resources/fixtures/gebco-world-clip-z1-input.json.gz'
        data=json.load(gzip.open(fixture,'rt',encoding='utf-8'))
        rows=[(row['depth'],shapely.from_wkb(bytes.fromhex(row['wkb']))) for row in data['rows']]
        window=shapely.from_wkb(bytes.fromhex(data['diagnosticWindow']))
        domains={key:shapely.from_wkb(bytes.fromhex(value)) for key,value in data['domain'].items()}
        def clipped(domain):
            return [(depth,part) for depth,g in rows for part in gb.polygonal(shapely.intersection(shapely.intersection(g,domain),window))]
        invalid=clipped(domains['footprint']);valid=clipped(domains['superset'])
        self.assertFalse(shapely.coverage_is_valid(np.array([g for _,g in invalid],dtype=object)))
        self.assertTrue(shapely.coverage_is_valid(np.array([g for _,g in valid],dtype=object)))
        # Feed the exact independently captured invalid coverage through the
        # maintained retry gate; a validated alternate remains mandatory.
        called=[]
        def alternate(): called.append(True);return domains['superset']
        result,details=gb.validated_clip(rows,domains['footprint'],alternate)
        self.assertTrue(called);self.assertEqual(details['strategy'],'strict-outward-footprint-crop')
        self.assertTrue(shapely.coverage_is_valid(np.array([g for _,g in result],dtype=object)))
        def forbidden():raise AssertionError('Successful geometry must never be recomputed')
        normal,details=gb.validated_clip(rows,domains['superset'],forbidden)
        self.assertIsNone(details)
        self.assertEqual(len(normal),len(result))
    def test_shared_portrayal_preserves_footprint_hole_and_entire_fringe(self):
        edge=[(50+2*np.sin(y/4),y) for y in range(101)]
        shallow=shapely.Polygon([(0,0),*edge,(0,100),(0,0)])
        shallow=shapely.difference(shallow,shapely.box(10,40,20,50))
        deep=shapely.Polygon([*edge,(100,100),(100,0),edge[0]])
        rows=[(200,shallow),(1000,deep)]
        for tolerance in (3,5):
            output,stats=portrayal.simplify_coverage(rows,(0,0,100,100),tolerance,tolerance+10)
            self.assertLess(stats['verticesAfter'],stats['verticesBefore'])
            self.assertLess(stats['footprintXorArea3857'],1e-8)
            self.assertLess(stats['fringeClassXorArea3857'],1e-8)
            self.assertAlmostEqual(sum(g.area for _,g in output),9900)
            self.assertFalse(any(g.covers(shapely.Point(15,45)) for _,g in output))
            self.assertTrue(shapely.coverage_is_valid(np.array([g for _,g in output],dtype=object)))

    def test_portrayal_driver_uses_verified_indexed_parent_and_records_lineage(self):
        import json
        with tempfile.TemporaryDirectory() as work:
            root=Path(work);parent=root/'parent';parent.mkdir();tier=parent/'z6.gpkg'
            gb.write_shard(tier,[(1000,shapely.box(-gb.A,0,0,gb.A)),(1000,shapely.box(0,0,gb.A,gb.A))])
            schedule=[list(row) for row in gb.SCHEDULE];schedule[6]=[512,.65]
            state=dict(schema='bst.gebco-bathymetry/v1',status='candidate',coverage='bounded',fingerprint='synthetic-parent',
                recipe=dict(schedule=schedule,shardCells=32,selectedShards='6:0:0,6:1:0'),
                outputs=[dict(zoom=6,path=tier.name,bytes=tier.stat().st_size,sha256=producer.sha(tier),shards=2,features=2)],documentation=[])
            manifest=parent/'manifest.json';manifest.write_text(json.dumps(state),encoding='utf-8')
            output=root/'derived'
            derivative.main(['--parent-manifest',str(manifest),'--output',str(output),'--tolerance-css-pixels','3',
                '--allow-bounded','--workers','2','--reserve-gib','0'])
            result=json.loads((output/'manifest.json').read_text())
            self.assertEqual(result['sourceParent']['manifestSha256'],producer.sha(manifest))
            self.assertEqual(result['coverage'],'bounded');self.assertEqual(result['outputs'][0]['shards'],2)
            self.assertEqual(result['recipe']['fringeCssPixels'],13)
            self.assertEqual(producer.sha(output/result['outputs'][0]['path']),result['outputs'][0]['sha256'])
    def test_overview_driver_is_resumable_and_copies_unmodified_tiers(self):
        import json
        with tempfile.TemporaryDirectory() as work:
            root=Path(work);parent=root/'parent';parent.mkdir();outputs=[]
            for z in range(9):
                path=parent/f'z{z}.gpkg';stats=gb.write_shard(path,[(1000,shapely.box(-gb.A,-gb.A,gb.A,gb.A))])
                outputs.append(dict(zoom=z,path=path.name,bytes=path.stat().st_size,sha256=producer.sha(path),shards=1,features=stats['features']))
            state=dict(schema='bst.gebco-bathymetry/v1',status='candidate',coverage='global',fingerprint='synthetic-parent',
                recipe=dict(schedule=gb.SCHEDULE,shardCells=1024),outputs=outputs,documentation=[])
            manifest=parent/'manifest.json';manifest.write_text(json.dumps(state),encoding='utf-8');output=root/'derived'
            args=['--parent-manifest',str(manifest),'--output',str(output),'--reserve-gib','0']
            overview.main(args);first=json.loads((output/'manifest.json').read_text());overview.main(args)
            result=json.loads((output/'manifest.json').read_text());self.assertEqual(first,result)
            self.assertEqual(len(result['outputs']),9)
            self.assertEqual(result['recipe']['overviewZooms'],[0])
            self.assertEqual(result['outputs'][8]['sha256'],outputs[8]['sha256'])
            self.assertEqual(result['sourceParent']['manifestSha256'],producer.sha(manifest))

    def test_normalization_can_remove_only_exact_retraced_zero_area_wire(self):
        value=shapely.Polygon([(0,0),(4,0),(4,4),(2,4),(2,5),(2,4),(0,4),(0,0)])
        self.assertFalse(value.is_valid)
        repaired=derivative.remove_retraced_normalization_wires(value)
        self.assertEqual(shapely.symmetric_difference(repaired,shapely.box(0,0,4,4)).area,0)
        bowtie=shapely.MultiPolygon([shapely.box(0,0,4,4),shapely.box(2,0,6,4)])
        with self.assertRaises(ValueError):derivative.remove_retraced_normalization_wires(bowtie)

    def test_real_z3_normalization_wire_has_no_added_boundary(self):
        import gzip
        path=Path(__file__).parents[1]/'src/test/resources/fixtures/gebco-z3-normalization-wire.wkb.gz'
        value=shapely.from_wkb(gzip.decompress(path.read_bytes()))
        self.assertFalse(value.is_valid)
        repaired=derivative.remove_retraced_normalization_wires(value)
        self.assertTrue(repaired.is_valid)
        self.assertTrue(shapely.difference(repaired.boundary,value.boundary).is_empty)
        self.assertLess(shapely.difference(value.boundary,repaired.boundary).length,4e-9)

    def test_projected_cut_crossings_share_one_bounded_representative(self):
        y=np.nextafter(.5,np.inf)
        rows=[(200,shapely.box(-1,0,0,.5)),(1000,shapely.box(-1,.5,0,1)),
              (200,shapely.box(0,0,1,y)),(1000,shapely.box(0,y,1,1))]
        self.assertFalse(shapely.coverage_is_valid(np.array([g for _,g in rows],dtype=object)))
        report={};fixed=derivative.normalize_shared_cut_junctions(rows,(-1,0,1,1),[[0],[]],report)
        self.assertTrue(shapely.coverage_is_valid(np.array([g for _,g in fixed],dtype=object)))
        self.assertEqual(shapely.symmetric_difference(shapely.union_all([g for _,g in fixed]),shapely.box(-1,0,1,1)).area,0)
        self.assertLess(report['maximumProjectedJunctionMovementMetres'],1e-6)

    def test_native_header_roundoff_snaps_both_axes_and_origins(self):
        with tempfile.TemporaryDirectory() as work:
            path=Path(work)/'header-only.tif'
            def header(gt):
                ds=gdal.GetDriverByName('GTiff').Create(str(path),21600,21600,1,gdal.GDT_Int16,
                    options=['TILED=YES','BLOCKXSIZE=512','BLOCKYSIZE=512','SPARSE_OK=TRUE'])
                ds.SetGeoTransform(gt);ds.SetSpatialRef(gb.srs(4326));ds.SetMetadataItem('AREA_OR_POINT','Area')
                ds.GetRasterBand(1).SetNoDataValue(-32767);ds=None
            header((-1.8943180357666733e-15,0.004166666666666666,0,1.8947517166356675e-15,0,-0.004166666666666667))
            self.assertEqual(producer.verify_tiff(path),(0,1/240,0,0,0,-1/240))
            header((-90+1e-14,1/240,0,90-1e-14,0,-1/240+1e-16))
            self.assertEqual(producer.verify_tiff(path),(-90,1/240,0,90,0,-1/240))
            header((0,1/240,0,0,0,-1/240+1e-8))
            with self.assertRaises(ValueError): producer.verify_tiff(path)
    def test_inclusive_plateaus_do_not_depend_on_remote_extrema(self):
        for depth in gb.DEPTHS:
            for corner in (depth,depth-1,11000):
                values=np.full((50,50),depth,dtype='float32'); values[1,1]=corner
                rows=gb.contours(values,(0,0,50,50),shapely.box(0,0,50,50))
                matches=[d for d,g in rows if g.covers(shapely.Point(30,30))]
                self.assertEqual(matches,[depth],(depth,corner))

    def test_support_guard_preserves_unknown_and_constant_mean(self):
        weights=np.ones((32,32),dtype='float32'); weights[8:12,8:12]=0
        values=gb.surface(weights*2345,weights,.85)
        self.assertTrue(np.all(values[weights==0]==gb.NODATA))
        self.assertTrue(np.all(values[weights>0]==2345))

    def test_recursive_polygon_collection(self):
        a=shapely.box(0,0,1,1); b=shapely.box(2,0,3,1)
        nested=shapely.GeometryCollection([shapely.MultiPolygon([a,b]),shapely.LineString([(0,0),(1,1)])])
        self.assertEqual(sum(p.area for p in gb.polygonal(nested)),2)

    def test_periodic_warp_columns_match_world(self):
        n=64; ds=gdal.GetDriverByName('MEM').Create('',n,n,2,gdal.GDT_Float32)
        ds.SetSpatialRef(gb.srs(3857)); ds.SetGeoTransform((-gb.A,2*gb.A/n,0,gb.A,0,-2*gb.A/n))
        values=np.tile(np.arange(n,dtype='float32'),(n,1))
        for band in (1,2): ds.GetRasterBand(band).WriteArray(values)
        wrapped=gb.periodic_warp(ds,n,-3,20,8,4)
        np.testing.assert_array_equal(wrapped[0,0],[61,62,63,0,1,2,3,4])

    def test_full_halo_shard_scalar_and_contour_seam(self):
        n=96; sigma=.65; halo=6
        yy,xx=np.mgrid[:n,:n]
        weights=np.ones((n,n)); sums=600+1200*xx/n+100*yy/n
        whole=gb.surface(sums,weights,sigma)
        blocks=[]
        # Interior split far from outer unknown support; exactly the same world
        # coordinates and halo determine either side's interpolated edge.
        for x,width in ((16,32),(48,32)):
            values=gb.surface(sums[10:86,x-halo:x+width+halo],weights[10:86,x-halo:x+width+halo],sigma)
            np.testing.assert_array_equal(values[halo:-halo,halo:-halo],whole[16:80,x:x+width])
            extent=(x-halo,10,x+width+halo,86)
            rows=gb.contours(values,extent,shapely.box(x,16,x+width,80))
            blocks.extend(rows)
        geos=np.array([g for d,g in blocks],dtype=object)
        self.assertTrue(shapely.coverage_is_valid(geos))
        united=shapely.union_all(geos)
        self.assertAlmostEqual(united.area,64*64)

    def test_nodata_hole_and_terminal_field(self):
        values=np.full((32,32),11000,dtype='float32'); values[8:24,8:24]=gb.NODATA
        rows=gb.contours(values,(0,0,32,32),shapely.box(0,0,32,32))
        self.assertFalse(any(g.covers(shapely.Point(16,16)) for _,g in rows))
        with tempfile.TemporaryDirectory() as work:
            output=Path(work)/'tier.gpkg'; gb.write_shard(output,rows)
            ds=ogr.Open(str(output)); layer=ds.GetLayer(0)
            self.assertGreater(layer.GetFeatureCount(),0)
            for feature in layer:
                self.assertEqual(feature.GetField('depth'),10000)
                self.assertFalse(feature.IsFieldSetAndNotNull('depth_max'))
            feature=None; layer=None; ds=None

    def test_diagonal_unknown_cells_preserve_area_and_holes(self):
        values=np.full((10,10),1100,dtype='float32')
        values[3,3]=gb.NODATA; values[4,4]=gb.NODATA
        rows=gb.contours(values,(0,0,10,10),shapely.box(0,0,10,10))
        self.assertAlmostEqual(sum(g.area for _,g in rows),98)
        self.assertFalse(any(g.covers(shapely.Point(3.5,6.5)) for _,g in rows))
        self.assertFalse(any(g.covers(shapely.Point(4.5,5.5)) for _,g in rows))

    def test_spawned_shards_match_serial_and_drain_failure(self):
        with tempfile.TemporaryDirectory() as work:
            root=Path(work); mosaic=root/'weighted.tif'; ocean=root/'ocean.gpkg'; n=64
            ds=gdal.GetDriverByName('GTiff').Create(str(mosaic),n,n,2,gdal.GDT_Float32)
            ds.SetSpatialRef(gb.srs(3857)); ds.SetGeoTransform((-gb.A,2*gb.A/n,0,gb.A,0,-2*gb.A/n))
            weights=np.ones((n,n),dtype='float32')
            ds.GetRasterBand(1).WriteArray(weights*1100);ds.GetRasterBand(2).WriteArray(weights);ds=None
            gb.write_shard(ocean,[(1000,shapely.box(-gb.A,-gb.A,gb.A,gb.A))])
            def jobs(directory):
                directory.mkdir()
                return [dict(n=n,x=x,y=16,width=16,height=16,halo=6,sigma=.65,zoom=0,sx=i,sy=0,
                    target=str(directory/f'shard-{i}.gpkg'),mask=dict(path=str(ocean),layer='bathymetry_polygon'),
                    reserve=0,work=str(root),mosaic=str(mosaic),identity=dict(synthetic=True,shard=i)) for i,x in enumerate((16,32))]
            serial=producer.run_jobs(producer.shard_job,jobs(root/'serial'),1)
            parallel=producer.run_jobs(producer.shard_job,jobs(root/'parallel'),2)
            for a,b in zip(serial,parallel):
                self.assertEqual(a['features'],b['features']); self.assertEqual(a['classAreas3857'],b['classAreas3857'])
                layers=[]
                for row in (a,b):
                    ds=ogr.Open(row['path']); layer=ds.GetLayer(0)
                    layers.append(sorted((f.GetField('depth'),shapely.normalize(shapely.from_wkb(bytes(f.GetGeometryRef().ExportToWkb()))).wkb) for f in layer))
                    layer=None;ds=None
                self.assertEqual(*layers)
            failing=jobs(root/'failure'); failing[1]['mosaic']=str(root/'absent.tif')
            with self.assertRaises(Exception): producer.run_jobs(producer.shard_job,failing,2)
            self.assertTrue(Path(failing[0]['target']).exists())
            self.assertFalse(__import__('multiprocessing').active_children())

    def test_weighted_checkpoint_workers_create_equal_bytes_resume_and_drain(self):
        with tempfile.TemporaryDirectory() as work:
            root=Path(work); source=root/'source.tif'
            ds=gdal.GetDriverByName('GTiff').Create(str(source),32,24,2,gdal.GDT_Float32)
            ds.GetRasterBand(1).WriteArray(np.arange(768,dtype='float32').reshape(24,32))
            ds.GetRasterBand(2).WriteArray(np.ones((24,32),dtype='float32'));ds=None
            def jobs(label):
                return [dict(source=str(source),target=str(root/f'{label}-{i}.tif'),identity=dict(synthetic=True,i=i)) for i in range(2)]
            serial=producer.run_jobs(tiny_weighted_checkpoint,jobs('serial'),1)
            parallel=producer.run_jobs(tiny_weighted_checkpoint,jobs('parallel'),2)
            self.assertEqual([row['sha256'] for row in serial],[row['sha256'] for row in parallel])
            reused=producer.run_jobs(tiny_weighted_checkpoint,jobs('parallel'),2)
            self.assertEqual(parallel,reused)
            failing=jobs('failure');failing[1]['fail']=True
            with self.assertRaises(RuntimeError): producer.run_jobs(tiny_weighted_checkpoint,failing,2)
            self.assertTrue(Path(failing[0]['target']).exists())
            self.assertFalse(Path(failing[1]['target']).exists())
            self.assertFalse(__import__('multiprocessing').active_children())

    def test_support_footprint_mask_query_matches_full_mask_projection(self):
        with tempfile.TemporaryDirectory() as work:
            path=Path(work)/'ocean.gpkg'
            land=shapely.Polygon([(-gb.A/3,-gb.A/3),(gb.A/4,-gb.A/3),(gb.A/3,gb.A/3),(-gb.A/4,gb.A/3)])
            water=shapely.difference(shapely.box(-gb.A,-gb.A,gb.A,gb.A),land)
            gb.write_shard(path,[(1000,part) for part in gb.polygonal(water)])
            extent=(-gb.A/2,-gb.A/2,gb.A/2,gb.A/2)
            footprint=shapely.box(-gb.A*.4,-gb.A*.25,-gb.A*.1,gb.A*.15)
            full=gb.ocean_domain(path,'bathymetry_polygon',extent)
            bounded=gb.ocean_domain(path,'bathymetry_polygon',extent,footprint)
            expected=shapely.intersection(full,footprint)
            self.assertLess(shapely.symmetric_difference(expected,bounded).area,1e-5)
            self.assertTrue(gb.ocean_domain(Path(work)/'absent.gpkg','unused',extent,shapely.GeometryCollection()).is_empty)

    def test_conservative_overview_is_inward_periodic_and_preserves_unknown_hole(self):
        world=shapely.box(-gb.A,-gb.A,gb.A,gb.A)
        hole=shapely.box(-gb.A*.1,-gb.A*.1,gb.A*.1,gb.A*.1)
        support=shapely.difference(world,hole)
        guard=portrayal.conservative_guard(support,0)
        self.assertEqual(shapely.difference(guard,support).area,0)
        self.assertTrue(shapely.intersection(guard,hole).is_empty)
        left=shapely.intersection(guard,shapely.LineString([(-gb.A,-gb.A),(-gb.A,gb.A)]))
        right=shapely.intersection(guard,shapely.LineString([(gb.A,-gb.A),(gb.A,gb.A)]))
        self.assertEqual(shapely.symmetric_difference(left,shapely.affinity.translate(right,xoff=-2*gb.A)).length,0)
        self.assertGreater(guard.area,support.area*.98)
        rows=[(1000,g) for g in gb.polygonal(support)]
        output,stats=portrayal.conservative_overview(rows,0)
        result=shapely.union_all([g for _,g in output])
        self.assertTrue(shapely.coverage_is_valid(np.array([g for _,g in output],dtype=object)))
        self.assertEqual(shapely.difference(result,support).area,0)
        self.assertLess(stats['omittedSupportFraction'],.02)
        self.assertEqual(stats['canonicalCutsPerAxis'],4)

if __name__=='__main__': unittest.main()
