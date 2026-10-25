"""Check for an Overture release or synchronize a saved, immutable download plan."""
import argparse
import json
import os
from pathlib import Path
from lib.overture_updates import check, synchronize


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    sub=parser.add_subparsers(dest='action',required=True)
    default_root=Path(os.environ.get('RBT_GEODATA_ROOT','D:/geodata' if os.name=='nt' else str(Path.home()/'geodata')))/'Overture'
    discovery=sub.add_parser('check',help='Fetch metadata only; write a fresh plan/catalog without changing build pins')
    discovery.add_argument('--store',type=Path,default=default_root)
    discovery.add_argument('--catalog',type=Path,default=Path(__file__).resolve().parents[1]/'config/auxiliary-sources.json')
    discovery.add_argument('--output',type=Path,required=True,help='Fresh directory for plan, catalog and metadata evidence')
    discovery.add_argument('--release',default='latest')
    sync=sub.add_parser('sync',help='Reuse verified objects and download only missing or changed objects')
    sync.add_argument('--plan',type=Path,required=True)
    sync.add_argument('--store',type=Path,default=default_root)
    sync.add_argument('--workers',default='auto')
    sync.add_argument('--offline',action='store_true',help='Forbid all network access; require completed local objects')
    sync.add_argument('--max-download-gib',type=float,default=0,help='Explicit transfer budget; default zero permits local reuse only')
    args=parser.parse_args()
    result=check(args.store,args.catalog,args.output,args.release) if args.action=='check' else synchronize(
        args.plan,args.store,args.workers,args.offline,args.max_download_gib)
    print(json.dumps(result,indent=2))


if __name__=='__main__':main()
