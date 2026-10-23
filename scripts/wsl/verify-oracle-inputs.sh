#!/usr/bin/env bash
# Tiny, read-only input verification after copying into a fresh Linux directory.
set -euo pipefail
repo=${1:?Windows repository mounted in WSL is required}
destination=${2:?Fresh absolute Linux destination is required}
case_id=landcover-duplicate-edges
[[ "$repo" == /* && "$destination" == /* && "$destination" != /mnt/* && ! -e "$destination" ]]
[[ $(stat -f -c %T "$(dirname "$destination")") == ext2/ext3 ]]
[[ $(df -B1 --output=avail "$(dirname "$destination")" | tail -1) -ge 10737418240 ]]
source="$repo/test-output/abt-oracle/staging/landcover-duplicate-edges-v1"
cp -a -- "$source" "$destination"
python3 "$repo/scripts/stage-abt-oracle.py" --manifest "$repo/config/abt-oracle-fixtures.json" \
  --case "$case_id" --verify-staged "$destination"
