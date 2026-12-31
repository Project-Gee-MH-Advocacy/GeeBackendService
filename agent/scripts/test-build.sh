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
jar tf "$test_root/first.jar" > "$test_root/entries"
if grep -Eq '(^|/)(dev|development|preview|fixtures|test|testing|v1)/|Test.class$|\.(java|sh|py)$' "$test_root/entries"; then
  echo 'Unexpected development resources in JAR' >&2
  exit 1
fi
[[ $(grep -c '^prompts/.*\.txt$' "$test_root/entries") == 11 ]]
mkdir "$test_root/second copy"
cp -R build.sh src scripts sources.lock prompts.sha256 "$test_root/second copy/"
(
  cd "$test_root/second copy"
  bash build.sh
  cmp build/agent.jar "$test_root/first.jar"
  printf '0000000000000000000000000000000000000000000000000000000000000000  audit.txt\n' >> prompts.sha256
  if bash build.sh > "$test_root/refusal.log" 2>&1; then exit 1; fi
  grep -q 'audit.txt: FAILED' "$test_root/refusal.log"
  cmp build/agent.jar "$test_root/first.jar"
)
echo 'Identical rebuild and failed-upgrade recovery passed.'
