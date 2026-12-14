"""Optional bounded GEOS union/precision worker for a rejected JTS tile repair."""
import argparse
import gzip
import hashlib
import json
import os
from pathlib import Path
import sys
from osgeo import ogr,gdal

ROOT=Path(__file__).resolve().parents[1]
MEMORY_LIMIT=2*1024**3
_JOB=None
def memory_budget():
    global _JOB
    if os.name!='nt':
        import resource
        resource.setrlimit(resource.RLIMIT_AS,(MEMORY_LIMIT,MEMORY_LIMIT))
        return lambda:None
    import ctypes
    from ctypes import wintypes as w
    class Basic(ctypes.Structure):
        _fields_=[('processTime',ctypes.c_longlong),('jobTime',ctypes.c_longlong),('flags',w.DWORD),('minimumWorkingSet',ctypes.c_size_t),('maximumWorkingSet',ctypes.c_size_t),('activeProcesses',w.DWORD),('affinity',ctypes.c_size_t),('priority',w.DWORD),('scheduling',w.DWORD)]
    class Io(ctypes.Structure):
        _fields_=[(name,ctypes.c_ulonglong) for name in ['readOperations','writeOperations','otherOperations','readBytes','writeBytes','otherBytes']]
    class Extended(ctypes.Structure):
        _fields_=[('basic',Basic),('io',Io),('processLimit',ctypes.c_size_t),('jobLimit',ctypes.c_size_t),('peakProcessMemory',ctypes.c_size_t),('peakJobMemory',ctypes.c_size_t)]
    kernel=ctypes.WinDLL('kernel32',use_last_error=True)
    kernel.CreateJobObjectW.argtypes=[ctypes.c_void_p,w.LPCWSTR];kernel.CreateJobObjectW.restype=w.HANDLE
    kernel.GetCurrentProcess.argtypes=[];kernel.GetCurrentProcess.restype=w.HANDLE
    kernel.SetInformationJobObject.argtypes=[w.HANDLE,ctypes.c_int,ctypes.c_void_p,w.DWORD];kernel.SetInformationJobObject.restype=w.BOOL
    kernel.AssignProcessToJobObject.argtypes=[w.HANDLE,w.HANDLE];kernel.AssignProcessToJobObject.restype=w.BOOL
    kernel.QueryInformationJobObject.argtypes=[w.HANDLE,ctypes.c_int,ctypes.c_void_p,w.DWORD,ctypes.c_void_p];kernel.QueryInformationJobObject.restype=w.BOOL
    _JOB=kernel.CreateJobObjectW(None,None)
    if not _JOB:raise ctypes.WinError(ctypes.get_last_error())
    limits=Extended();limits.basic.flags=0x100;limits.processLimit=MEMORY_LIMIT
    if not kernel.SetInformationJobObject(_JOB,9,ctypes.byref(limits),ctypes.sizeof(limits)) or not kernel.AssignProcessToJobObject(_JOB,kernel.GetCurrentProcess()):raise ctypes.WinError(ctypes.get_last_error())
    def peak():
        result=Extended()
        if not kernel.QueryInformationJobObject(_JOB,9,ctypes.byref(result),ctypes.sizeof(result),None):raise ctypes.WinError(ctypes.get_last_error())
        return result.peakProcessMemory
    return peak

def main():
    parser=argparse.ArgumentParser();parser.add_argument('--input',type=Path,required=True);parser.add_argument('--output',type=Path,required=True);parser.add_argument('--grid-size',type=float,required=True);args=parser.parse_args()
    peak_memory=memory_budget()
    root=(ROOT/'test-output').resolve();source=args.input.resolve();output=args.output.resolve()
    if not source.is_relative_to(root) or not output.is_relative_to(root) or source==output:raise ValueError('Repair files must be distinct generated geometry-repair paths')
    if source.stat().st_size>64*1024**2 or output.exists():raise ValueError('Repair input exceeds its byte budget, or output already exists')
    if args.grid_size not in (1/16,1/64):raise ValueError('Unsupported RBT precision grid')
    ogr.UseExceptions();raw=gzip.decompress(source.read_bytes())
    if len(raw)>64*1024**2:raise ValueError('Decoded repair input exceeds the byte budget')
    geometry=ogr.CreateGeometryFromWkb(raw)
    if geometry.GetGeometryName() not in ('POLYGON','MULTIPOLYGON'):raise ValueError('Expected polygon area input')
    # Each component arrives from a validated tile renderer. If this invariant
    # fails, retain the evidence rather than inventing new source geometry.
    parts=[geometry] if geometry.GetGeometryName()=='POLYGON' else [geometry.GetGeometryRef(i) for i in range(geometry.GetGeometryCount())]
    if any(not p.IsValid() for p in parts):raise ValueError('Native union requires individually valid input components')
    collection=ogr.Geometry(ogr.wkbMultiPolygon)
    for part in parts:collection.AddGeometry(part)
    collection=collection.Normalize()
    united=collection.UnionCascaded();fixed=united.SetPrecision(args.grid_size)
    if not fixed.IsValid() or not fixed.IsEmpty() and fixed.GetDimension()!=2:raise ValueError('Native union/reduction did not produce a valid area')
    result=bytes(fixed.ExportToWkb())
    if len(result)>64*1024**2:
        print(json.dumps({'status':'size-limit','inputSha256':hashlib.sha256(raw).hexdigest(),'outputBytes':len(result)}))
        return
    output.write_bytes(gzip.compress(result,mtime=0))
    print(json.dumps({'status':'complete','inputSha256':hashlib.sha256(raw).hexdigest(),'outputSha256':hashlib.sha256(result).hexdigest(),'gridSize':args.grid_size,'inputParts':len(parts),'area':fixed.GetArea(),'outputParts':fixed.GetGeometryCount(),'gdalVersion':gdal.VersionInfo('RELEASE_NAME'),'geosVersion':'.'.join(map(str,[ogr.GetGEOSVersionMajor(),ogr.GetGEOSVersionMinor(),ogr.GetGEOSVersionMicro()])),'pythonVersion':sys.version.split()[0],'processMemoryLimitBytes':MEMORY_LIMIT,'peakCommittedMemoryBytes':peak_memory()}))

if __name__=='__main__':main()
