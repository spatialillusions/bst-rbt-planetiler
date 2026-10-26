"""Run an approved RBT recipe with opt-in cache-aware Windows supervision."""
import argparse
import json
import os
from pathlib import Path
import sys
from lib.rbt_cache_launch_v10 import ROOT, parse_request, run


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--request',type=Path,required=True)
    parser.add_argument('--receipt',type=Path,required=True)
    args=parser.parse_args()
    request=args.request.resolve();receipt=args.receipt.resolve()
    if (os.name!='nt' or receipt.exists() or receipt.with_name(receipt.name+'.tmp').exists()
            or not receipt.is_relative_to((ROOT/'test-output').resolve())):
        raise ValueError('Use Windows and a fresh generated resource receipt beneath test-output')
    receipt.parent.mkdir(parents=True,exist_ok=True)
    recipe=parse_request(json.loads(request.read_text(encoding='utf-8')))
    return run(recipe,receipt,request)


if __name__=='__main__':sys.exit(main())
