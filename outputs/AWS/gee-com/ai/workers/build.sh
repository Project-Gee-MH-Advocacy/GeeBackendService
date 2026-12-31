#!/usr/bin/env bash
# Test the exact private Lambda package. An optional argument persists a verified JAR.
set -euo pipefail
umask 077
gateway=false
if [[ ${1:-} == --gateway ]]; then gateway=true; shift; fi
[[ $# -le 1 ]] || { echo 'Usage: bash build.sh [--gateway] [NEW_JAR_PATH]' >&2; exit 2; }
destination=${1:-}
if [[ -n $destination ]]; then
  [[ $destination == /* ]] || destination="$PWD/$destination"
  [[ ! -e $destination && ! -L $destination ]] || { echo 'Choose a new output path.' >&2; exit 2; }
fi
cd "$(dirname "$0")"
work=$(mktemp -d "${TMPDIR:-/tmp}/gee-workers.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
mkdir "$work/classes" "$work/tests"
sources=(FindAnswerHandler.java FactCheckHandler.java ModelWorker.java AwsClient.java Json.java)
compiler=(java -m jdk.compiler/com.sun.tools.javac.Main)
[[ $("${compiler[@]}" -version 2>&1) == 'javac 21.'* ]] || { echo 'Use JDK 21.' >&2; exit 2; }
compiler+=(-encoding UTF-8 -source 21 -target 21 -Xlint:all -Werror -proc:none)
"${compiler[@]}" -d "$work/classes" "${sources[@]}"
if command -v sha256sum >/dev/null; then hash=(sha256sum); else hash=(shasum -a 256); fi
{
  cat "${sources[0]}"
  for source in "${sources[@]:1}"; do printf '\0'; cat "$source"; done
} | "${hash[@]}" | cut -d' ' -f1 > "$work/classes/worker.sha256"
jar="$work/workers.jar"
java -m jdk.jartool/sun.tools.jar.Main --create --file "$jar" --date=2025-01-01T00:00:00Z -C "$work/classes" .
"${compiler[@]}" -cp "$jar" -d "$work/tests" TestAwsClient.java TestRoutes.java
export GEE_REVISION=13579bdf02468ace
GEE_WORKERS_SHA256=$(<"$work/classes/worker.sha256")
export GEE_WORKERS_SHA256
java -ea -cp "$jar:$work/tests" TestAwsClient
java -ea -cp "$jar:$work/tests" TestRoutes
if $gateway; then
  # Only FD 3 carries wire data. Keep the normal suite output out of the replay stream.
  "${TEST_PYTHON:-python3}" -B ../test_ai.py --worker-replay 3>&1 >&2 |
    java -ea -cp "$jar:$work/tests" TestRoutes --replay
fi
if [[ -n $destination ]]; then
  (set -C; cat "$jar" > "$destination")
  "${hash[@]}" "$destination"
fi
