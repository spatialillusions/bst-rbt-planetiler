"""Print a Windows/Linux worker plan without downloads, builds or data mutation."""
import argparse
import json
from lib.hardware_policy import detect_hardware,select_workers,worker_argument,FIELDS,VERSION

parser=argparse.ArgumentParser(description=__doc__)
parser.add_argument('--detect-only',action='store_true')
parser.add_argument('--heap',default='8g');parser.add_argument('--job-memory-mib',type=int,default=16384)
parser.add_argument('--preset',choices=['core','landcover'],default='core')
for field in FIELDS:parser.add_argument('--'+field.replace('_','-'),type=worker_argument,default='auto')
args=parser.parse_args();hardware=detect_hardware();report={'kind':VERSION,'hardware':hardware}
if not args.detect_only:report['selected']=select_workers(hardware,args.heap,args.job_memory_mib,{field:getattr(args,field) for field in FIELDS},args.preset)
print(json.dumps(report,indent=2,sort_keys=True))
