#!/usr/bin/env bash
# Build original pinned export executables without global installation or WSL reconfiguration.
set -euo pipefail
repo=${1:?Repository path is required}
base=${2:?Fresh absolute Linux export-runtime base is required}
[[ "$repo" == /* && "$base" == /* && "$base" != /mnt/* && ! -e "$base" ]]
[[ $(id -u) != 0 ]]
parent=$(dirname "$base")
[[ -d "$parent" && $(stat -f -c %T "$parent") == ext2/ext3 ]]
[[ $(df -B1 --output=avail "$parent" | tail -1) -ge 21474836480 ]]
for tool in git g++ make ogr2ogr ogrinfo python3 timeout; do command -v "$tool" >/dev/null; done
mapfile -t identity < <(python3 - "$repo" <<'PY'
import json,re,sys
from pathlib import Path
root=Path(sys.argv[1]);lock=json.loads((root/'config/abt-export-tools.json').read_text())
if lock['formatVersion']!=1 or lock['tippecanoeRepository']!='https://github.com/felt/tippecanoe.git' or not re.fullmatch('[0-9a-f]{40}',lock['tippecanoeCommit']):raise ValueError('Invalid export tools lock')
tiny=json.loads((root/'config/tiny-polygon-oracle.json').read_text())
if tiny['tippecanoeCommit']!=lock['tippecanoeCommit']:raise ValueError('Deliberately reconcile export/kernel source revisions first')
for key in ['tippecanoeRepository','tippecanoeCommit','tippecanoeExpectedVersion']:print(lock[key])
PY
)
[[ ${#identity[@]} == 3 ]]
url=${identity[0]};revision=${identity[1]};expected_version=${identity[2]}
mkdir -m 700 "$base"
mkdir "$base/source" "$base/bin" "$base/build-logs"
git init -q "$base/source"
git -C "$base/source" remote add origin "$url"
timeout 300 git -C "$base/source" fetch --depth 1 origin "$revision" > "$base/build-logs/fetch.log" 2>&1
git -C "$base/source" checkout --detach -q FETCH_HEAD
[[ $(git -C "$base/source" rev-parse HEAD) == "$revision" ]]
cd "$base/source"
[[ -z $(git status --porcelain) ]]
# A compiler process has a 4-GiB virtual-address budget; only two run together.
# This is not a measured aggregate native-RAM guarantee.
ulimit -v 4194304
timeout 1200 make -j2 tippecanoe tile-join tippecanoe-decode unit > "$base/build-logs/build.log" 2>&1
timeout 120 ./unit > "$base/build-logs/unit-tests.log" 2>&1
git diff --exit-code
for tool in tippecanoe tile-join tippecanoe-decode; do cp "$tool" "$base/bin/$tool"; done
[[ $("$base/bin/tippecanoe" --version 2>&1) == *"$expected_version"* ]]
python3 - "$repo" "$base" <<'PY'
import hashlib,json,re,subprocess,sys
from pathlib import Path
from datetime import datetime,timezone
repo,base=map(Path,sys.argv[1:]);lock=repo/'config/abt-export-tools.json'
def sha(p):
 with Path(p).open('rb') as f:return hashlib.file_digest(f,'sha256').hexdigest()
def command(*args):return subprocess.check_output(args,text=True,stderr=subprocess.STDOUT).strip()
gdal=command('ogr2ogr','--version');version=re.search(r'GDAL (\d+\.\d+\.\d+)',gdal)
minimum=json.loads(lock.read_text())['minimumGdalVersion']
if not version or tuple(map(int,version[1].split('.')))<tuple(map(int,minimum.split('.'))):raise ValueError('GDAL is older than the original ABT minimum')
formats=command('ogrinfo','--formats')
if 'PostgreSQL' not in formats or 'FlatGeobuf' not in formats:raise ValueError('Original export needs PostgreSQL and FlatGeobuf drivers')
tools=[base/'bin'/name for name in ['tippecanoe','tile-join','tippecanoe-decode']]+[Path('/usr/bin/ogr2ogr'),Path('/usr/bin/ogrinfo')]
libraries=set()
for tool in tools:
 for line in command('ldd',str(tool)).splitlines():
  for field in line.split():
   if field.startswith('/') and Path(field).is_file():libraries.add(Path(field).resolve())
report={'status':'pinned-export-tools-built','completedUtc':datetime.now(timezone.utc).isoformat(),
 'lock':json.loads(lock.read_text()),'lockSha256':sha(lock),'builderSha256':sha(repo/'scripts/wsl/build-export-oracle.sh'),
 'sourceRevision':command('git','-C',str(base/'source'),'rev-parse','HEAD'),
 'sourceTrackedClean':True,'tippecanoeVersion':command(str(base/'bin/tippecanoe'),'--version'),
 'gdalVersion':gdal,'compilerVersion':command('g++','--version'),'unitTestsLogSha256':sha(base/'build-logs/unit-tests.log'),
 'tools':[{'path':str(p),'sha256':sha(p)} for p in tools],
 'linkedLibraries':[{'path':str(p),'sha256':sha(p)} for p in sorted(libraries)],
 'packages':command('dpkg-query','-W','build-essential','g++','libsqlite3-dev','libsqlite3-0','zlib1g-dev','gdal-bin','python3-gdal'),
 'parityAccepted':False,'originalReferenceExecutableIdentified':False}
(base/'build.json').write_text(json.dumps(report,indent=2)+'\n')
print(json.dumps({k:report[k] for k in ['status','sourceRevision','tippecanoeVersion','gdalVersion']}))
PY
