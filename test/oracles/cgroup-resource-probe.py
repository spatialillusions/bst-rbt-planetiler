"""Real Linux aggregate-limit fixtures; output only below the owned probe path."""
import argparse
import json
from pathlib import Path
import subprocess
import sys
import time

parser=argparse.ArgumentParser();parser.add_argument('mode',choices=['normal','oom','timeout','child']);parser.add_argument('work',type=Path);parser.add_argument('--mib',type=int,default=0);args=parser.parse_args()
args.work.mkdir(parents=True,exist_ok=True)
if args.mode=='child':
    import os
    (args.work/(str(os.getpid())+'.json')).write_text(json.dumps({'pid':os.getpid(),'allocationBytes':args.mib*1024**2,'cgroup':Path('/proc/self/cgroup').read_text()}))
    allocation=bytearray(args.mib*1024**2)
    time.sleep(1 if args.mib==32 else 120)
else:
    size=32 if args.mode=='normal' else 128
    children=[subprocess.Popen([sys.executable,__file__,'child',str(args.work),'--mib',str(size)]) for _ in range(2)]
    for child in children:
        if child.wait()!=0:raise RuntimeError('Probe child failed')
    (args.work/'completed.txt').write_text('both children complete\n')
