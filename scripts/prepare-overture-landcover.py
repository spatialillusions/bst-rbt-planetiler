"""Generate a fresh ABT 2.2 extract from verified raw base/land_cover partitions."""
import argparse
import json
from pathlib import Path
from lib.overture_landcover import extract

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    for name in ('plan','store','sync-receipt','output','runtime-lock'):p.add_argument('--'+name,type=Path,required=True)
    p.add_argument('--memory-mb',type=int,default=512)
    p.add_argument('--scratch-gib',type=int,required=True)
    p.add_argument('--reserve-free-gib',type=int,default=700)
    p.add_argument('--execute',action='store_true')
    a=p.parse_args()
    result=extract(a.plan,a.store,a.sync_receipt,a.output,a.runtime_lock,a.memory_mb,a.scratch_gib*1024**3,a.reserve_free_gib*1024**3) if a.execute else {'status':'execution-disabled'}
    print(json.dumps(result,indent=2))
