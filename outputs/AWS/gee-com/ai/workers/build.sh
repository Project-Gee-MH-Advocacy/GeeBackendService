#!/usr/bin/env bash
# Test the exact private Lambda package. An optional argument persists a verified JAR.
set -euo pipefail
umask 077
gateway=false
replay=
case "${1:-}" in
  --gateway) gateway=true; shift ;;
  --replay)
    # The gateway build creates these private synthetic request records. Never mix the two classpaths.
    [[ $# == 3 && -s $2 && -f $2 && ! -L $2 ]] || { echo 'Missing gateway replay data.' >&2; exit 2; }
    replay=$2
    [[ $replay == /* ]] || replay="$PWD/$replay"
    shift 2 ;;
esac
[[ $# -le 1 ]] || { echo 'Usage: bash build.sh [--gateway] [NEW_JAR_PATH]' >&2; exit 2; }
destination=${1:-}
if [[ -n $destination ]]; then
  [[ $destination == /* ]] || destination="$PWD/$destination"
  [[ ! -e $destination && ! -L $destination ]] || { echo 'Choose a new output path.' >&2; exit 2; }
fi
cd "$(dirname "$0")"
work=$(mktemp -d "${TMPDIR:-/tmp}/gee-workers.XXXXXXXX")
work=$(cd "$work" && pwd -P)
trap 'rm -rf -- "$work"' EXIT
unset AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY AWS_SESSION_TOKEN AWS_PROFILE
if command -v sha256sum >/dev/null; then hash=(sha256sum); else hash=(shasum -a 256); fi
save_jar() {
  if [[ -n $destination ]]; then
    (set -C; cat "$1" > "$destination")
    "${hash[@]}" "$destination"
  fi
}
if $gateway; then
  # The parent first tests the gateway JAR and then invokes this script in --replay mode.
  bash ../../build.sh answer "$work/verified"
  save_jar "$work/verified/gee-workers.jar"
  exit 0
fi
mkdir "$work/classes" "$work/tests"
sources=(FindAnswerHandler.java FactCheckHandler.java ModelWorker.java AwsClient.java Json.java)
if [[ -n ${JAVA_HOME_21_X64:-} ]]; then export PATH="$JAVA_HOME_21_X64/bin:$PATH"; fi
compiler=(java -m jdk.compiler/com.sun.tools.javac.Main)
"${compiler[@]}" -version 2>&1 | grep -E '^javac 21([.]|$)' >/dev/null || { echo 'Use JDK 21.' >&2; exit 2; }
compiler+=(-encoding UTF-8 -source 21 -target 21 -Xlint:all -Werror -proc:none)
"${compiler[@]}" -d "$work/classes" "${sources[@]}"
{
  cat "${sources[0]}"
  for source in "${sources[@]:1}"; do printf '\0'; cat "$source"; done
} | "${hash[@]}" | cut -d' ' -f1 > "$work/classes/worker.sha256"
jar="$work/workers.jar"
java -m jdk.jartool/sun.tools.jar.Main --create --file "$jar" --date=2025-01-01T00:00:00Z -C "$work/classes" .
"${compiler[@]}" -cp "$jar" -d "$work/tests" TestAwsClient.java TestRoutes.java
export GEE_REVISION=${GEE_REVISION:-13579bdf02468ace}
GEE_WORKERS_SHA256=$(<"$work/classes/worker.sha256")
export GEE_WORKERS_SHA256
if [[ -n $replay && $GEE_WORKERS_SHA256 != "${GEE_EXPECTED_WORKER_SHA256:-}" ]]; then
  echo 'Worker source differs from the gateway template.' >&2
  exit 1
fi
java -ea -cp "$jar:$work/tests" TestAwsClient
java -ea -cp "$jar:$work/tests" TestRoutes
if [[ -n $replay ]]; then
  java -ea -cp "$jar:$work/tests" TestRoutes --replay < "$replay"
fi
save_jar "$jar"
