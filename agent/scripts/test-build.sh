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
rpc=GeeRpcFormat
cp "build/$rpc.jar" "$test_root/rpc.jar"
jq -ers -f "$rpc/src/test/fixtures.jq" ../outputs/tests/fictional/results.json ../outputs/AWS/evidence.json \
  > "$test_root/Fixtures.java"
java -cp "$test_root/rpc.jar" "$test_root/Fixtures.java"
cp build/agent.jar "$test_root/first.jar"
logic=GeeAgentBusinessLogicImpl
cp "build/$logic.jar" "$test_root/logic.jar"
grep "^$logic " sources.lock > "$test_root/expected-pin"
for artifact in first logic rpc; do
  jar tf "$test_root/$artifact.jar" > "$test_root/$artifact.entries"
  if sed -E 's@^(com/projectgee/)?rpc/v1/@@' "$test_root/$artifact.entries" |
     grep -E '(^|/)(dev|development|preview|fixtures|test|testing|v1)/|Test.class$|\.(java|sh|py|jq)$' >/dev/null; then
    echo "Unexpected development resources in $artifact JAR" >&2
    exit 1
  fi
  grep -Fxq 'com/projectgee/rpc/v1/RpcFormat.class' "$test_root/$artifact.entries"
  grep -Fxq 'rpc/VERSION' "$test_root/$artifact.entries"
  for schema in "$rpc"/rpc/v1/*.schema.json; do
    grep -Fxq "${schema#*/}" "$test_root/$artifact.entries"
  done
  if [[ $artifact == rpc ]]; then
    if grep -Ev '^(META-INF/|com/$|com/projectgee/$|com/projectgee/rpc/|rpc/)' "$test_root/$artifact.entries"; then
      echo 'Unexpected dependency in RPC package' >&2
      exit 1
    fi
    continue
  fi
  [[ $(grep -c '^prompts/.*\.md$' "$test_root/$artifact.entries") == 11 ]]
  grep -Fxq "com/projectgee/businesslogic/$logic.class" "$test_root/$artifact.entries"
  grep -Fxq 'sources.lock' "$test_root/$artifact.entries"
  (cd "$test_root" && jar xf "$artifact.jar" sources.lock)
  grep "^$logic " "$test_root/sources.lock" | cmp - "$test_root/expected-pin"
done
if grep -Eq '^com/projectgee/(backend|telemetry)/' "$test_root/logic.entries"; then
  echo 'Backend classes leaked into the business package' >&2
  exit 1
fi
grep -Fxq 'com/projectgee/backend/DevHandler.class' "$test_root/first.entries"
agent_root=$PWD
mkdir "$test_root/second copy"
cp -R .java-version build.sh "$rpc" scripts "$test_root/second copy/"
(
  cd "$test_root/second copy"
  # The format package has no source pins, prompt inputs or business logic dependencies.
  bash build.sh --rpc-only
  cmp "build/$rpc.jar" "$test_root/rpc.jar"
  [[ ! -e build/agent.jar && ! -e build/$logic.jar ]]
  schema="$rpc/rpc/v1/output.schema.json"
  cp "$schema" "$test_root/original.json"
  for bad in '{"$ref":"text.schema.json","unsupported":true}' '{"$ref":"missing.schema.json"}' '{"$ref":"output.schema.json"}'; do
    jq --argjson bad "$bad" '.oneOf[0] = $bad' "$test_root/original.json" > "$schema"
    if bash build.sh --rpc-only > "$test_root/invalid.log" 2>&1; then exit 1; fi
    grep -q 'Unsupported RPC schema' "$test_root/invalid.log"
    cmp "build/$rpc.jar" "$test_root/rpc.jar"
  done
  cp "$test_root/original.json" "$schema"
  echo 'Unsupported schema keyword, missing reference and cyclic reference rejected.'
  cp "$agent_root/sources.lock" "$agent_root/prompts.sha256" .
  # The business package must also build without a backend source tree.
  bash build.sh --logic-only
  cmp "build/$logic.jar" "$test_root/logic.jar"
  [[ ! -e build/agent.jar ]]
  cp -R "$agent_root/src" .
  bash build.sh
  cmp build/agent.jar "$test_root/first.jar"
  cmp "build/$rpc.jar" "$test_root/rpc.jar"
  cmp "build/$logic.jar" "$test_root/logic.jar"
  printf '0000000000000000000000000000000000000000000000000000000000000000  audit.md\n' >> prompts.sha256
  if bash build.sh > "$test_root/refusal.log" 2>&1; then exit 1; fi
  grep -q 'audit.md: FAILED' "$test_root/refusal.log"
  cmp "build/$rpc.jar" "$test_root/rpc.jar"
  cmp build/agent.jar "$test_root/first.jar"
  cmp "build/$logic.jar" "$test_root/logic.jar"
)
echo 'Identical rebuild and failed-upgrade recovery passed.'
