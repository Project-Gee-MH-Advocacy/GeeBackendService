#!/usr/bin/env bash
# Run with a private class directory for each invocation, including parallel browser checks.
set -euo pipefail
umask 077
here=$(cd "$(dirname "$0")" && pwd -P)
if [[ -n ${JAVA_HOME_21_X64:-} ]]; then export PATH="$JAVA_HOME_21_X64/bin:$PATH"; fi
mode=${1:-}
case "$mode" in
  unit) [[ $# == 1 ]] || exit 2; main=TestGateway; sources=(TestGateway Gateway Guards) ;;
  gateway) main=Gateway; sources=(Gateway) ;;
  adapter) main=Adapter; sources=(Adapter Guards Snapshot) ;;
  guide) [[ $# == 1 ]] || exit 2; main=GuideFixture; sources=(GuideFixture) ;;
  snapshot) main=Snapshot; sources=(Snapshot Guards) ;;
  *) echo 'Usage: contract.sh unit | gateway [--cloudwatch] | adapter mac|preset [--local] | guide | snapshot [--write]' >&2; exit 2 ;;
esac
shift
classes=$(mktemp -d "${TMPDIR:-/tmp}/gee-contract.XXXXXXXX")
child=
cleanup() {
  trap - EXIT HUP INT TERM
  if [[ -n $child ]]; then
    kill "$child" 2>/dev/null || :
    wait "$child" 2>/dev/null || :
  fi
  rm -rf -- "$classes"
}
trap cleanup EXIT
trap 'exit 143' HUP INT TERM
files=("$here/../../AWS/gee-com/ai/Json.java")
for source in "${sources[@]}"; do files+=("$here/$source.java"); done
java -XX:TieredStopAtLevel=1 -m jdk.compiler/com.sun.tools.javac.Main -source 21 -target 21 -encoding UTF-8 \
  -proc:none -Xlint:all -Werror -d "$classes" "${files[@]}"
java -ea -Dgee.tests="$here" -cp "$classes" "$main" "$@" &
child=$!
wait "$child"
child=
