#!/usr/bin/env bash
# Test the format and business packages in isolation before compiling the backend.
set -euo pipefail
[[ $# == 0 || ( $# == 1 && ( $1 == --logic-only || $1 == --rpc-only ) ) ]] ||
  { echo 'Usage: bash agent/build.sh [--rpc-only|--logic-only]' >&2; exit 2; }
for tool in javac java jar jq mktemp; do
  command -v "$tool" >/dev/null || { echo "Missing $tool" >&2; exit 1; }
done
cd "$(dirname "$0")"
release=$(<.java-version)
compiler=$(javac -version)
[[ $compiler == "javac $release" || $compiler == "javac $release."* ]] || { echo "Use JDK $release" >&2; exit 1; }
mkdir -p build
work=$(mktemp -d "$PWD/build/agent.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
stamp=2025-01-01T00:00:00Z
publish() {
  local artifact
  for artifact in "$@"; do
    mv "$work/$artifact" "build/$artifact"
    if command -v sha256sum >/dev/null; then
      sha256sum "build/$artifact"
    else
      shasum -a 256 "build/$artifact"
    fi
  done
}

if [[ ${1:-} != --rpc-only ]]; then bash scripts/check-lock.sh sources.lock; fi
bash scripts/rpc.sh "$work" "$release" "$stamp"
if [[ ${1:-} == --rpc-only ]]; then
  publish GeeRpcFormat.jar
  exit 0
fi

logic=GeeAgentBusinessLogicImpl
sources="$work/inputs"
mkdir "$work/logic" "$work/logic-tests" "$sources"
grep -E '^(GeeAgentBusinessLogicImpl|GeeAgentOrchestrator|GeeAgentFactChecker|GeeLargeLanguageModelPrompts)[[:space:]]' \
  sources.lock > "$work/logic/sources.lock"
bash scripts/resolve.sh "$work/logic/sources.lock" "$sources"
bash scripts/prompts.sh "$sources/GeeLargeLanguageModelPrompts" "$work/logic/prompts"
compile=(javac --source "$release" --target "$release" -encoding UTF-8 -Xlint:all -Werror -proc:none -sourcepath '')
(cd "$work/logic" && jar --extract --file "$work/GeeRpcFormat.jar" com rpc)
for name in GeeAgentOrchestrator GeeAgentFactChecker; do
  "${compile[@]}" -cp "$work/logic" -d "$work/logic" "$sources/$name"/src/main/java/com/projectgee/*/*.java
done
"${compile[@]}" -cp "$work/logic" -d "$work/logic" "$sources/$logic"/src/main/java/com/projectgee/businesslogic/*.java
jar --create --file "$work/$logic.jar" --date="$stamp" -C "$work/logic" .
"${compile[@]}" -cp "$work/$logic.jar" -d "$work/logic-tests" "$sources/$logic"/src/test/java/com/projectgee/businesslogic/*.java
java -ea -cp "$work/$logic.jar:$work/logic-tests" com.projectgee.businesslogic.BusinessLogicTest

artifacts=(GeeRpcFormat.jar "$logic.jar")
if [[ $# == 0 ]]; then
  mkdir "$work/classes" "$work/tests"
  grep -E '^(GeeAgentTelemetry|GeeTestingPlatform)[[:space:]]' sources.lock > "$work/backend.lock"
  bash scripts/resolve.sh "$work/backend.lock" "$sources"
  "${compile[@]}" -cp "$work/$logic.jar" -d "$work/classes" \
    "$sources/GeeAgentTelemetry"/src/main/java/com/projectgee/*/*.java \
    src/main/java/com/projectgee/backend/*.java
  # Lambda consumes a single JAR. Bundle the exact classes and prompts tested above.
  (cd "$work/classes" && jar --extract --file "$work/$logic.jar" com prompts rpc)
  cp sources.lock "$work/classes/"
  jar --create --file "$work/agent.jar" --date="$stamp" -C "$work/classes" .
  "${compile[@]}" -cp "$work/agent.jar" -d "$work/tests" \
    "$sources/GeeTestingPlatform"/agent/src/com/projectgee/testing/*.java \
    src/test/java/com/projectgee/backend/*.java
  java -ea -cp "$work/agent.jar:$work/tests" com.projectgee.backend.PipelineTest
  artifacts+=(agent.jar)
fi

publish "${artifacts[@]}"
