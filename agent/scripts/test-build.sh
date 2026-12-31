#!/usr/bin/env bash
set -euo pipefail
[[ $# == 0 ]] || exit 2
cd "$(dirname "$0")/.."
test_root=$(mktemp -d "${TMPDIR:-/tmp}/gee build.XXXXXXXX")
trap 'rm -rf -- "$test_root"' EXIT
for file in build.sh scripts/*.sh; do bash -n "$file"; done
bash scripts/test-lock.sh
if bash scripts/prompts.sh "$test_root/missing" "$test_root/output" 2>/dev/null; then exit 1; fi
printf 'GeeAgentTelemetry invalid\n' > "$test_root/untrusted.lock"
if bash scripts/resolve.sh "$test_root/untrusted.lock" "$test_root" 2>/dev/null; then exit 1; fi
[[ ! -e "$test_root/GeeAgentTelemetry" ]]
bash build.sh
cp build/agent.jar "$test_root/first.jar"
logic=GeeAgentBusinessLogicImpl
cp "build/$logic.jar" "$test_root/logic.jar"
for artifact in first logic; do
  jar tf "$test_root/$artifact.jar" > "$test_root/$artifact.entries"
  if grep -Eq '(^|/)(dev|development|preview|fixtures|test|testing|v1)/|Test.class$|\.(java|sh|py)$' "$test_root/$artifact.entries"; then
    echo "Unexpected development resources in $artifact JAR" >&2
    exit 1
  fi
  [[ $(grep -c '^prompts/.*\.txt$' "$test_root/$artifact.entries") == 11 ]]
  grep -Fxq "com/projectgee/businesslogic/$logic.class" "$test_root/$artifact.entries"
done
if grep -Eq '^com/projectgee/(backend|telemetry)/' "$test_root/logic.entries"; then
  echo 'Backend classes leaked into the business package' >&2
  exit 1
fi
grep -Fxq 'com/projectgee/backend/DevHandler.class' "$test_root/first.entries"
agent_root=$PWD
mkdir "$test_root/second copy"
cp -R .java-version build.sh "$logic" scripts sources.lock prompts.sha256 "$test_root/second copy/"
(
  cd "$test_root/second copy"
  # The business package must also build without a backend source tree.
  bash build.sh --logic-only
  cmp "build/$logic.jar" "$test_root/logic.jar"
  [[ ! -e build/agent.jar ]]
  cp -R "$agent_root/src" .
  bash build.sh
  cmp build/agent.jar "$test_root/first.jar"
  cmp "build/$logic.jar" "$test_root/logic.jar"
  printf '0000000000000000000000000000000000000000000000000000000000000000  audit.txt\n' >> prompts.sha256
  if bash build.sh > "$test_root/refusal.log" 2>&1; then exit 1; fi
  grep -q 'audit.txt: FAILED' "$test_root/refusal.log"
  cmp build/agent.jar "$test_root/first.jar"
  cmp "build/$logic.jar" "$test_root/logic.jar"
)
echo 'Identical rebuild and failed-upgrade recovery passed.'
