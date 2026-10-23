"""Hold a new bounded service until its owner records the kernel identity."""
import json
import os
from pathlib import Path
import sys
import time

admission=Path(sys.argv[1]);deadline=time.monotonic()+20
while not admission.exists():
    if time.monotonic()>deadline:raise RuntimeError('No bounded supervisor admission')
    time.sleep(0.05)
proof=json.loads(admission.read_text())
if proof['invocationId']!=os.environ.get('INVOCATION_ID'):raise RuntimeError('Supervisor admission belongs to another service')
os.execvpe(sys.argv[2],sys.argv[2:],os.environ)
