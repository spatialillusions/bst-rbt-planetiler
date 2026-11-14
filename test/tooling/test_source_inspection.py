"""Ordinary source catalog rows can explicitly omit a logical layer name."""
import importlib.util
from pathlib import Path
import tempfile
import sys
import unittest
from unittest.mock import patch
from osgeo import ogr,osr,gdal

ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/'scripts'))
SPEC=importlib.util.spec_from_file_location('prepare_sources',ROOT/'scripts/prepare-sources.py')
module=importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(module)


class SourceInspectionTests(unittest.TestCase):
    def test_explicit_null_layer_name_uses_only_dataset_layer(self):
        gdal.UseExceptions()
        with tempfile.TemporaryDirectory(dir='D:/geodata/Temp') as temporary:
            path=Path(temporary)/'ordinary.gpkg'
            dataset=ogr.GetDriverByName('GPKG').CreateDataSource(str(path))
            srs=osr.SpatialReference();srs.ImportFromEPSG(4326)
            layer=dataset.CreateLayer('ordinary',srs,ogr.wkbPoint)
            feature=ogr.Feature(layer.GetLayerDefn())
            feature.SetGeometry(ogr.CreateGeometryFromWkt('POINT (18 59)'))
            layer.CreateFeature(feature)
            feature=None;layer=None;dataset=None
            with patch.object(module,'repository_relative',side_effect=lambda value:Path(value)):
                result=module.inspect_vector(path,{'aux_layer_name':None,'aux_file_name':'ordinary.gpkg'},False)
            self.assertEqual(result['sourceLayer'],'ordinary')
            self.assertEqual(result['sampleGeometriesDecoded'],1)


if __name__=='__main__':
    unittest.main()
