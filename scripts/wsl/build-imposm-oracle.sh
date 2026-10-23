#!/usr/bin/env bash
# Build pristine pinned Imposm and a separate component adapter on Linux ext4.
# Dependencies are installed separately and their resolved versions are recorded.
set -euo pipefail
repo=${1:?Repository path is required}
base=${2:?Fresh absolute Linux runtime base is required}
[[ "$repo" == /* && "$base" == /* && "$base" != /mnt/* && ! -e "$base" ]]
[[ $(id -u) != 0 ]]
parent=$(dirname "$base")
[[ -d "$parent" && $(stat -f -c %T "$parent") == ext2/ext3 ]]
[[ $(df -B1 --output=avail "$parent" | tail -1) -ge 21474836480 ]]
for tool in git go gcc geos-config python3 timeout; do command -v "$tool" >/dev/null; done
mkdir -m 700 "$base"
mkdir "$base/runtime" "$base/bin" "$base/build-logs"
export GOMAXPROCS=2 GOMEMLIMIT=512MiB GOTOOLCHAIN=local
export GOCACHE="$base/runtime/go-build-cache" GOPATH="$base/runtime/gopath"
mapfile -t identities < <(python3 - "$repo" <<'PY'
import importlib.util,sys
from pathlib import Path
root=Path(sys.argv[1]);spec=importlib.util.spec_from_file_location('staging',root/'scripts/stage-abt-oracle.py')
staging=importlib.util.module_from_spec(spec);spec.loader.exec_module(staging)
_,manifest,_=staging.load_case(root/'config/abt-oracle-fixtures.json','landcover-duplicate-edges')
for key in ['abtCommit','imposmCommit']:print(manifest['upstream'][key])
PY
)
[[ ${#identities[@]} == 2 ]]
abt_revision=${identities[0]}
imposm_revision=${identities[1]}
for project in abt imposm3; do
  if [[ "$project" == abt ]]; then revision=$abt_revision; url=https://github.com/ReleasableBasemapTiles/abt.git
  else revision=$imposm_revision; url=https://github.com/omniscale/imposm3.git; fi
  checkout="$base/runtime/$project-$revision"
  git init -q "$checkout"
  git -C "$checkout" remote add origin "$url"
  timeout 300 git -C "$checkout" fetch --depth 1 origin "$revision" > "$base/build-logs/$project-fetch.log" 2>&1
  git -C "$checkout" checkout --detach -q FETCH_HEAD
  [[ $(git -C "$checkout" rev-parse HEAD) == "$revision" ]]
  [[ -z $(git -C "$checkout" status --porcelain) ]]
done
checkout="$base/runtime/imposm3-$imposm_revision"
cd "$checkout"
# Compile the unmodified executable before adding our component adapter.
timeout 600 go build -p 2 -mod=vendor -trimpath -o "$base/bin/imposm" ./cmd/imposm > "$base/build-logs/imposm-build.log" 2>&1
mkdir cmd/rbt-relation-oracle
cp "$repo/scripts/wsl/imposm-relation-oracle.go" cmd/rbt-relation-oracle/main.go
timeout 300 go build -p 2 -mod=vendor -trimpath -o "$base/bin/imposm-relation-oracle" ./cmd/rbt-relation-oracle > "$base/build-logs/adapter-build.log" 2>&1
timeout 120 go test -p 2 -mod=vendor ./geom ./geom/geos ./proj > "$base/build-logs/upstream-geometry-tests.log" 2>&1
git diff --exit-code
python3 - "$repo" "$base" <<'PY'
import hashlib,json,subprocess,sys
from pathlib import Path
from datetime import datetime,timezone
repo,base=map(Path,sys.argv[1:])
def sha(p):
 with p.open('rb') as f:return hashlib.file_digest(f,'sha256').hexdigest()
def command(*args):return subprocess.check_output(args,text=True).strip()
libraries=[]
for line in command('ldd',str(base/'bin/imposm')).splitlines():
 fields=line.split()
 for field in fields:
  if field.startswith('/') and Path(field).is_file():libraries.append({'path':field,'sha256':sha(Path(field))})
report={'status':'pinned-native-tools-built','completedUtc':datetime.now(timezone.utc).isoformat(),
 'goVersion':command('go','version'),'geosVersion':command('geos-config','--version'),
 'nativeBinarySha256':sha(base/'bin/imposm'),'componentBinarySha256':sha(base/'bin/imposm-relation-oracle'),
 'adapterSha256':sha(repo/'scripts/wsl/imposm-relation-oracle.go'),
 'nativeBuildMetadata':command('go','version','-m',str(base/'bin/imposm')),'linkedLibraries':libraries,
 'packages':command('dpkg-query','-W','golang-go','golang-1.26-go','libgeos-dev','libgeos-c1t64','libleveldb-dev'),
 'parityAccepted':False,'pipelineExecuted':False}
(base/'build.json').write_text(json.dumps(report,indent=2)+'\n')
print(json.dumps({k:v for k,v in report.items() if k in ['status','nativeBinarySha256','componentBinarySha256','goVersion','geosVersion']}))
PY
