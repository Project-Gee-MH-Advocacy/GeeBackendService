#!/usr/bin/env bash
# Test the business package in isolation before compiling any backend code.
set -euo pipefail
[[ $# == 0 || ( $# == 1 && $1 == --logic-only ) ]] || { echo 'Usage: bash agent/build.sh [--logic-only]' >&2; exit 2; }
for tool in javac java jar git tar jq mktemp; do
  command -v "$tool" >/dev/null || { echo "Missing $tool" >&2; exit 1; }
done
cd "$(dirname "$0")"
release=$(<.java-version)
compiler=$(javac -version)
[[ $compiler == "javac $release" || $compiler == "javac $release."* ]] || { echo "Use JDK $release" >&2; exit 1; }
bash scripts/check-lock.sh sources.lock
mkdir -p build
work=$(mktemp -d "$PWD/build/agent.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
logic=GeeAgentBusinessLogicImpl
sources="$work/inputs"
mkdir "$work/logic" "$work/logic-tests" "$sources"
grep -E '^(GeeAgentOrchestrator|GeeFactCheckerOracle|GeeLargeLanguageModelPrompts)[[:space:]]' \
  sources.lock > "$work/logic/sources.lock"
bash scripts/resolve.sh "$work/logic/sources.lock" "$sources"
bash scripts/prompts.sh "$sources/GeeLargeLanguageModelPrompts" "$work/logic/prompts"
compile=(javac --source "$release" --target "$release" -encoding UTF-8 -Xlint:all -Werror -proc:none -sourcepath '')
stamp=2025-01-01T00:00:00Z
for name in GeeAgentOrchestrator GeeFactCheckerOracle; do
  "${compile[@]}" -cp "$work/logic" -d "$work/logic" "$sources/$name"/src/main/java/com/projectgee/*/*.java
done
"${compile[@]}" -cp "$work/logic" -d "$work/logic" "$logic"/src/main/java/com/projectgee/businesslogic/*.java
jar --create --file "$work/$logic.jar" --date="$stamp" -C "$work/logic" .
"${compile[@]}" -cp "$work/$logic.jar" -d "$work/logic-tests" "$logic"/src/test/java/com/projectgee/businesslogic/*.java
java -ea -cp "$work/$logic.jar:$work/logic-tests" com.projectgee.businesslogic.BusinessLogicTest

artifacts=("$logic.jar")
if [[ $# == 0 ]]; then
  mkdir "$work/classes" "$work/tests"
  grep -E '^(GeeAgentTelemetry|GeeTestingPlatform)[[:space:]]' sources.lock > "$work/backend.lock"
  bash scripts/resolve.sh "$work/backend.lock" "$sources"
  "${compile[@]}" -cp "$work/$logic.jar" -d "$work/classes" \
    "$sources/GeeAgentTelemetry"/src/main/java/com/projectgee/*/*.java \
    src/main/java/com/projectgee/backend/*.java
  # Lambda consumes a single JAR. Bundle the exact classes and prompts tested above.
  (cd "$work/classes" && jar --extract --file "$work/$logic.jar" com prompts)
  cp sources.lock "$work/classes/"
  jar --create --file "$work/agent.jar" --date="$stamp" -C "$work/classes" .
  "${compile[@]}" -cp "$work/agent.jar" -d "$work/tests" \
    "$sources/GeeTestingPlatform"/agent/src/com/projectgee/testing/*.java \
    src/test/java/com/projectgee/backend/*.java
  java -ea -cp "$work/agent.jar:$work/tests" com.projectgee.backend.PipelineTest
  artifacts+=(agent.jar)
fi

for artifact in "${artifacts[@]}"; do
  mv "$work/$artifact" "build/$artifact"
  if command -v sha256sum >/dev/null; then
    sha256sum "build/$artifact"
  else
    shasum -a 256 "build/$artifact"
  fi
done
