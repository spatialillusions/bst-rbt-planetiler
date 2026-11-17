"""Configure installed GDAL native libraries for the producer's Windows geodesic ABI."""
import argparse
import ctypes
import hashlib
import json
import math
import os
from pathlib import Path
import sys
import urllib.request
from osgeo import gdal,osr
import osgeo
import shapely

HEADER_SHA256={'9.9.0':'a964a747bc4f388fb3a93cc9bc379aebe4cdd78b3ee909c071be711b82db4b10'}


def sha(path):return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def configure(output,header=None,download_header=False):
    if os.name!='nt' or ctypes.sizeof(ctypes.c_void_p)!=8:raise ValueError('Windows x86_64 installed GIS is required')
    native=Path(osgeo.__file__).resolve().parent
    version='.'.join(str(value) for value in (osr.GetPROJVersionMajor(),osr.GetPROJVersionMinor(),osr.GetPROJVersionMicro()))
    expected=HEADER_SHA256.get(version)
    if expected is None:raise ValueError('Installed PROJ version needs a qualified geodesic header: '+version)
    output=Path(output).resolve();output.mkdir(parents=True,exist_ok=True);target=output/'geodesic.h'
    if header is not None:data=Path(header).read_bytes()
    elif target.is_file():data=target.read_bytes()
    elif download_header:
        with urllib.request.urlopen('https://raw.githubusercontent.com/OSGeo/PROJ/'+version+'/src/geodesic.h',timeout=60) as response:data=response.read(128*1024+1)
    else:raise ValueError('Supply --header or --download-header for first installed GIS setup')
    if len(data)>128*1024 or hashlib.sha256(data).hexdigest()!=expected:raise ValueError('Official geodesic header checksum mismatch')
    library=native/'proj_9.dll';proj=native/'data/proj';gdal_data=native/'data/gdal'
    if not library.is_file() or not (proj/'proj.db').is_file() or not gdal_data.is_dir():raise ValueError('Installed osgeo native stack/data is incomplete')
    with os.add_dll_directory(str(native)):
        dll=ctypes.CDLL(str(library));dll.geod_init.argtypes=[ctypes.c_void_p,ctypes.c_double,ctypes.c_double]
        dll.geod_polygonarea.argtypes=[ctypes.c_void_p,ctypes.POINTER(ctypes.c_double),ctypes.POINTER(ctypes.c_double),ctypes.c_int,ctypes.POINTER(ctypes.c_double),ctypes.POINTER(ctypes.c_double)]
        state=(ctypes.c_ubyte*424)(*[165]*424);dll.geod_init(state,6378137,1/298.257223563)
        latitude=(ctypes.c_double*4)(0,0,1,1);longitude=(ctypes.c_double*4)(0,1,1,0);area=ctypes.c_double()
        dll.geod_polygonarea(state,latitude,longitude,4,ctypes.byref(area),None)
        if bytes(state)[408:]!=bytes([165]*16) or not math.isclose(area.value,12308778361.469452,rel_tol=0,abs_tol=0.001):raise ValueError('Installed geodesic ABI fixture failed')
    if not target.exists():target.write_bytes(data)
    elif target.read_bytes()!=data:raise ValueError('Existing producer geodesic header differs')
    config=dict(schema='bst.installed-gis-layout/v2',platform='windows-x86_64',projVersion=version,geodesicVersion='2.2.0',geodGeodesicBytes=408,
        library=str(library),librarySha256=sha(library),header=str(target),headerSha256=expected,projData=str(proj),gdalData=str(gdal_data),nativeDirectories=[str(native)],
        source='https://github.com/OSGeo/PROJ/blob/'+version+'/src/geodesic.h')
    if shapely.geos_version_string!='3.14.1':raise ValueError('ABT preparation requires the qualified GEOS 3.14.1 kernel')
    preparation_root=Path(shapely.__file__).resolve().parent.parent/'shapely.libs'
    preparation_library=list(preparation_root.glob('geos_c-*.dll'))
    preparation_core=list(preparation_root.glob('geos-*.dll'))
    if len(preparation_library)!=1 or len(preparation_core)!=1:raise ValueError('Installed preparation GEOS libraries are ambiguous or missing')
    preparation=dict(library=str(preparation_library[0]),coreLibrary=str(preparation_core[0]),version=shapely.geos_version_string,
        librarySha256=sha(preparation_library[0]),coreLibrarySha256=sha(preparation_core[0]))
    for name,value in [('native-geodesic-windows.json',config),('abt-geos.json',preparation),('installed-gis-qualification.json',dict(status='installed-gdal-proj-geodesic-abi-qualified',python=sys.executable,gdal=gdal.VersionInfo('--version'),proj=version,geodesic_bytes=408,canary_bytes=16,area=area.value,config_sha256=hashlib.sha256(json.dumps(config,indent=2).encode()).hexdigest()))]:
        partial=output/(name+'.partial');partial.write_text(json.dumps(value,indent=2),encoding='utf-8');os.replace(partial,output/name)
    return config


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--output',type=Path,default=Path(__file__).resolve().parents[1]/'dist/native');parser.add_argument('--header',type=Path);parser.add_argument('--download-header',action='store_true');args=parser.parse_args()
    print(json.dumps(configure(args.output,args.header,args.download_header),indent=2))
