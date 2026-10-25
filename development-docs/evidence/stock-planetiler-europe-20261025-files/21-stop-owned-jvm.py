"""Stop only the captured Europe JVM handle; let wrappers publish failed metrics."""
from datetime import datetime,timezone
from pathlib import Path
import ctypes,json,os,re,sys,time
from ctypes import wintypes as w
root=Path.cwd();work=root/'test-output/europe-way-stall-v1'
state=json.loads((root/'test-output/europe-large-core-observer-v2/state.json').read_text())
target=next(p for p in state['lastSample']['processes'] if p['name']=='java.exe')
assert target['pid']==6472 and 'europe-core-v1.mbtiles' in target['command'] and '437b297d892f027ee3b0404b66fec3c1b20e3055ec1b153d205fe2ad5a1870a1' in target['command']
assert os.name=='nt'
kernel=ctypes.WinDLL('kernel32',use_last_error=True)
kernel.OpenProcess.argtypes=[w.DWORD,w.BOOL,w.DWORD];kernel.OpenProcess.restype=w.HANDLE
kernel.GetProcessTimes.argtypes=[w.HANDLE,ctypes.POINTER(w.FILETIME),ctypes.POINTER(w.FILETIME),ctypes.POINTER(w.FILETIME),ctypes.POINTER(w.FILETIME)]
kernel.GetExitCodeProcess.argtypes=[w.HANDLE,ctypes.POINTER(w.DWORD)]
kernel.TerminateProcess.argtypes=[w.HANDLE,w.UINT];kernel.WaitForSingleObject.argtypes=[w.HANDLE,w.DWORD];kernel.CloseHandle.argtypes=[w.HANDLE]
handle=kernel.OpenProcess(0x1000|0x0001|0x00100000,False,target['pid'])
if not handle:raise ctypes.WinError(ctypes.get_last_error())
try:
 created,ended,kernel_time,user_time=[w.FILETIME() for _ in range(4)]
 if not kernel.GetProcessTimes(handle,ctypes.byref(created),ctypes.byref(ended),ctypes.byref(kernel_time),ctypes.byref(user_time)):raise ctypes.WinError(ctypes.get_last_error())
 millis=((created.dwHighDateTime<<32)|created.dwLowDateTime)//10000-11644473600000
 assert millis==int(re.search(r'\d+',target['created'])[0]),'PID creation identity changed'
 code=w.DWORD();assert kernel.GetExitCodeProcess(handle,ctypes.byref(code)) and code.value==259,'Original JVM is not live'
 request={'kind':'controlled-stop-impractical-europe-way-trial-v1','requestedUtc':datetime.now(timezone.utc).isoformat(),
  'target':target,'verifiedCreationUnixMillis':millis,'reason':'User asked whether to cancel the slow Europe trial and continue performance/fidelity investigation. All way workers repeatedly sample in sorted node-map lookups, with low CPU and sustained physical I/O; current rate is unsuitable for the remaining source. Preserve baseline diagnostics/indexes for bounded replay; do not restart generation in these paths.',
  'action':'Terminate only this verified JVM handle with code 130; generating wrappers should report failure, not accepted publication. No sources, completed archives, or goal status are changed.'}
 with (work/'controlled-stop.request.json').open('x') as stream:json.dump(request,stream,indent=2);stream.write('\n')
 if not kernel.TerminateProcess(handle,130):raise ctypes.WinError(ctypes.get_last_error())
 assert kernel.WaitForSingleObject(handle,15000)==0,'Stopped JVM did not exit'
 kernel.GetExitCodeProcess(handle,ctypes.byref(code))
 with (work/'controlled-stop.result.json').open('x') as stream:json.dump({'status':'owned-jvm-stopped','completedUtc':datetime.now(timezone.utc).isoformat(),'exitCode':code.value,'sourceFilesChanged':False,'generatedEvidenceRetained':True},stream,indent=2);stream.write('\n')
 print('STOPPED exact Europe JVM handle; wrappers/evidence retained',code.value)
finally:kernel.CloseHandle(handle)
