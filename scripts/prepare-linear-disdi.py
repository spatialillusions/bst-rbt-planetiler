"""Preserve complete DISDI records while matching GDAL curve linearization.

Uses fresh versioned output, leaving the frozen curved adapter used by active
jobs untouched. Original ABT's OGR MULTIPOLYGON import linearizes these curves;
the SDK GeoTools reader otherwise uses a different arc approximation.
"""
import argparse
import hashlib
import json
from pathlib import Path
from osgeo import gdal, ogr

ROOT = Path(__file__).resolve().parents[1]


def sha(path):
    with Path(path).open('rb') as stream: return hashlib.file_digest(stream,'sha256').hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output-directory',type=Path,required=True)
    args = parser.parse_args(); output = args.output_directory.resolve(); allowed = (ROOT/'test-data/prepared/adapters').resolve()
    if output.exists() or output == allowed or not output.is_relative_to(allowed): raise ValueError('Use a fresh versioned adapter directory')
    source = ROOT/'test-data/prepared/adapters/disdi/selected.gpkg'; manifest = Path(str(source.parent/'selected.source.json'))
    source_state = json.loads(manifest.read_text(encoding='utf-8-sig')); expected = '1b6431806972b7186f6ae5bea099cc1bcb6f095a03f1afb1d625f14362ca832d'
    if source_state.get('status') != 'complete' or source_state.get('sha256') != expected or sha(source) != expected: raise ValueError('Frozen shared DISDI input differs')
    gdal.UseExceptions(); ogr.UseExceptions(); output.mkdir(parents=True); temporary = output/'selected.partial.gpkg'; final = output/'selected.gpkg'
    settings={'OGR_ARC_STEPSIZE':'4','GDAL_DATA':str(ROOT/'.tools/geo/Library/share/gdal'),'PROJ_DATA':str(ROOT/'.tools/geo/Library/share/proj')}
    old_settings={key:gdal.GetConfigOption(key) for key in settings}
    for key,value in settings.items():gdal.SetConfigOption(key,value)
    layers = []; before = ogr.Open(str(source),0); vector_source = gdal.OpenEx(str(source),gdal.OF_VECTOR)
    try:
        for name in ['MirtaLocations','MirtaLocations_A']:
            options = ['-preserve_fid','-nlt','CONVERT_TO_LINEAR','-nln',name,'-lco','SPATIAL_INDEX=YES']
            if temporary.exists(): options += ['-update']
            converted = gdal.VectorTranslate(str(temporary),vector_source,format='GPKG',layers=[name],options=options); converted = None
            check = ogr.Open(str(temporary),0); actual = check.GetLayerByName(name); original = before.GetLayerByName(name)
            if original.GetFeatureCount() != actual.GetFeatureCount(): raise ValueError('Linearization lost DISDI rows')
            def fields(layer):
                definition=layer.GetLayerDefn()
                return [(f.GetName(),f.GetType(),f.GetSubType(),f.GetWidth(),f.GetPrecision()) for f in [definition.GetFieldDefn(i) for i in range(definition.GetFieldCount())]]
            if fields(original) != fields(actual): raise ValueError('Linearization changed DISDI field schema')
            curves = 0; geometry_hash = hashlib.sha256(); values_hash = hashlib.sha256()
            for feature in original:
                candidate = actual.GetFeature(feature.GetFID()); geometry = feature.GetGeometryRef()
                if candidate is None or list(feature) != list(candidate): raise ValueError('Linearization changed DISDI IDs/values')
                if geometry is None or candidate.GetGeometryRef() is None: raise ValueError('Unexpected empty DISDI source geometry')
                curves += bool(geometry.HasCurveGeometry())
                expected_geometry = geometry.GetLinearGeometry(4)
                if candidate.GetGeometryRef().HasCurveGeometry() or bytes(expected_geometry.ExportToWkb()) != bytes(candidate.GetGeometryRef().ExportToWkb()): raise ValueError('Output differs from the requested GDAL linearization')
                geometry_hash.update(feature.GetFID().to_bytes(8,'big')); geometry_hash.update(bytes(candidate.GetGeometryRef().ExportToWkb()))
                values_hash.update(json.dumps([feature.GetFID(),list(feature)],ensure_ascii=False,separators=(',',':')).encode())
            layers.append({'layer':name,'features':actual.GetFeatureCount(),'curvedSourceFeatures':curves,'geometryStreamSha256':geometry_hash.hexdigest(),'idValueStreamSha256':values_hash.hexdigest()})
            original = None; actual = None; check = None
    finally:
        before = None; vector_source = None
        for key,value in old_settings.items():gdal.SetConfigOption(key,value)
    if sha(source) != expected: raise ValueError('Frozen DISDI source changed')
    temporary.rename(final)
    state = {'status':'complete','kind':'gdal-linearized-disdi-v1','path':str(final),'bytes':final.stat().st_size,'sha256':sha(final),
             'sourceSha256':expected,'sourceManifestSha256':sha(manifest),'adapterSha256':sha(Path(__file__)),
             'gdalVersion':gdal.VersionInfo('RELEASE_NAME'),'arcStepDegrees':4,'layers':layers,
             'scope':'Complete unchanged IDs/fields/values with explicit GDAL curve approximation; original native row/tile comparison still required'}
    (output/'selected.source.json').write_text(json.dumps(state,indent=2)+'\n',encoding='utf-8',newline='')
    print(json.dumps(state))


if __name__ == '__main__': main()
