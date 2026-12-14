#!/usr/bin/env bash
set -euo pipefail

fail() {
  printf '%s\n' "$*" >&2
  exit 1
}

[[ $(uname -s) == Linux && $(uname -m) == x86_64 ]] ||
  fail 'The thin launcher is qualified on Linux x86-64.'

repo=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd -P)
java_bin=${RBT_JAVA:-${JAVA_HOME:+$JAVA_HOME/bin/java}}
java_bin=$(command -v "${java_bin:-java}") ||
  fail 'Set RBT_JAVA to a native Linux Java 25 executable.'
java_bin=$(realpath -e -- "$java_bin")
[[ $(head -c 4 -- "$java_bin") == $'\x7fELF' ]] ||
  fail 'RBT_JAVA must resolve to a native Linux executable.'

profile=$(realpath -e -- "${RBT_PROFILE_JAR:-$repo/target/planetiler-rbt-0.1.0-SNAPSHOT.jar}") ||
  fail 'Set RBT_PROFILE_JAR to the built thin profile JAR.'
sdk=$(realpath -e -- "${RBT_PLANETILER_JAR:-$repo/.tools/planetiler/planetiler-d88cf89.jar}") ||
  fail 'Set RBT_PLANETILER_JAR to the pinned Planetiler SDK JAR.'
duckdb=$(realpath -e -- "${RBT_DUCKDB_JAR:-$repo/.tools/maven-repository/org/duckdb/duckdb_jdbc/1.5.6.0/duckdb_jdbc-1.5.6.0.jar}") ||
  fail 'Set RBT_DUCKDB_JAR to the matching DuckDB JDBC JAR.'
for asset in "$profile" "$sdk" "$duckdb"; do
  [[ -f $asset && $asset != *:* ]] || fail "Invalid Linux classpath entry $asset"
done

[[ ${1:-} != init ]] || fail 'Prepare a source context from the published resources and set RBT_CONTEXT.'
for option in "$@"; do
  [[ $option != --working-directory && $option != --working-directory=* ]] ||
    fail 'Set RBT_CONTEXT to select the working directory for the thin profile.'
done
context=$(realpath -e -- "${RBT_CONTEXT:-$PWD}")
[[ -d $context ]] || fail 'RBT_CONTEXT must be an existing source context directory.'
heap=${RBT_HEAP_MIB:-1024}
[[ $heap =~ ^[1-9][0-9]*$ ]] || fail 'RBT_HEAP_MIB must be a positive integer.'
profile_sha=$(sha256sum < "$profile")
cd -- "$context"
exec "$java_bin" "-Xmx${heap}m" --enable-native-access=ALL-UNNAMED \
  "-Drbt.profile.path=$profile" "-Drbt.profile.sha256=${profile_sha%% *}" \
  -cp "$profile:$sdk:$duckdb" org.releasablebasemaptiles.rbt.RbtCli "$@"
