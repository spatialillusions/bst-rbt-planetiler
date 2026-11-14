"""Check for an Overture release or synchronize a saved, immutable download plan."""
import argparse
import json
import os
from pathlib import Path
from lib.overture_updates import check, synchronize, PRODUCTS


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    sub=parser.add_subparsers(dest='action',required=True)
    default_root=Path(os.environ.get('RBT_GEODATA_ROOT','D:/geodata' if os.name=='nt' else str(Path.home()/'geodata')))/'Overture'
    discovery=sub.add_parser('check',help='Fetch metadata only; write a fresh plan/catalog without changing build pins')
    discovery.add_argument('--store',type=Path,default=default_root)
    discovery.add_argument('--catalog',type=Path,default=Path(__file__).resolve().parents[1]/'config/auxiliary-sources.json')
    discovery.add_argument('--output',type=Path,required=True,help='Fresh directory for plan, catalog and metadata evidence')
    discovery.add_argument('--release',default='latest')
    discovery.add_argument('--products',action='append',choices=PRODUCTS,help='Repeat per product; defaults to both ABT 2.2 products')
    discovery.add_argument('--checksum-policy',choices=('full-object','listing'),default='full-object',help='Listing binds URL, ETag and length without per-object HEAD requests; full-object also discovers provider SHA256 for cross-key reuse')
    sync=sub.add_parser('sync',help='Reuse verified objects and download only missing or changed objects')
    sync.add_argument('--plan',type=Path,required=True)
    sync.add_argument('--store',type=Path,default=default_root)
    sync.add_argument('--workers',default='auto')
    sync.add_argument('--reserve-free-gib',type=int,default=700,help='Original D volume reserve; admission may require a higher floor')
    sync.add_argument('--validation-mode',choices=('routine','deep'),default='routine',help='Routine checks footer/schema/CRS and 64 rows; deep additionally decodes all rows/columns and rehashes cached objects')
    sync.add_argument('--offline',action='store_true',help='Forbid all network access; require completed local objects')
    sync.add_argument('--max-download-gib',type=float,default=0,help='Explicit transfer budget; default zero permits local reuse only')
    args=parser.parse_args()
    result=check(args.store,args.catalog,args.output,args.release,args.products or list(PRODUCTS),args.checksum_policy) if args.action=='check' else synchronize(
        args.plan,args.store,args.workers,args.offline,args.max_download_gib,args.reserve_free_gib*1024**3,args.validation_mode)
    print(json.dumps(result,indent=2))


if __name__=='__main__':main()
