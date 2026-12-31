#!/usr/bin/env bash
# --test uses local synthetic fixtures only. The scheduled job retrieves three fixed public files.
set -euo pipefail
umask 077
if [[ $# == 1 && $1 == --test ]]; then
  main=TestProductionPreview
elif [[ $# == 0 ]]; then
  : "${RUNNER_TEMP:?Missing preview directory}" "${GITHUB_STEP_SUMMARY:?Missing summary path}"
  main=ProductionPreview
else
  echo "Usage: bash ci/production-preview.sh [--test]" >&2
  exit 2
fi
if [[ -n ${JAVA_HOME_21_X64:-} ]]; then export PATH="$JAVA_HOME_21_X64/bin:$PATH"; fi
cd "$(dirname "$0")/.."
classes=$(mktemp -d "${TMPDIR:-/tmp}/gee-preview-classes.XXXXXXXX")
trap 'rm -rf -- "$classes"' EXIT
java -XX:TieredStopAtLevel=1 -m jdk.compiler/com.sun.tools.javac.Main -source 21 -target 21 -encoding UTF-8 -proc:none -Xlint:all -Werror \
  -d "$classes" outputs/AWS/gee-com/ai/Json.java ci/ProductionPreview.java ci/TestProductionPreview.java
java -cp "$classes" "$main"
