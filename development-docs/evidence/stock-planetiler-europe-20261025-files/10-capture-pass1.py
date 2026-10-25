"""Read-only samples of the stock JVM identified in current observer state."""
import json
from pathlib import Path
import subprocess
import time

root = Path.cwd()
work = root / 'test-output/stock-planetiler-europe-v1'
destination = work / 'pass1-stacks'
destination.mkdir(exist_ok=False)
state = json.loads((work / 'state.json').read_text(encoding='utf-8'))
java = next(p for p in state['lastSample']['processes'] if p['name'] == 'java.exe')
assert 'planetiler-d88cf89.jar' in java['command'] and '--nodemap-type=array' in java['command']
assert '--output=' + str(work.resolve() / 'openmaptiles-europe.mbtiles') in java['command']
(destination / 'observed-identity.json').write_text(json.dumps(java, indent=2) + '\n', encoding='utf-8')
jcmd = Path(json.loads((work / 'request.json').read_text(encoding='utf-8'))['generationCommand'][0]).with_name('jcmd.exe')
for index in range(3):
    result = subprocess.run([str(jcmd), str(java['pid']), 'Thread.print', '-l'], capture_output=True, creationflags=subprocess.CREATE_NO_WINDOW, timeout=30)
    (destination / f'{index}.txt').write_bytes(result.stdout)
    (destination / f'{index}.stderr.txt').write_bytes(result.stderr)
    if result.returncode:
        raise RuntimeError('Read-only stock thread observation failed')
    if index < 2:
        time.sleep(5)
print('Three stock pass1 thread observations retained')
