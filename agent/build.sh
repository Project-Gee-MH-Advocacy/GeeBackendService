#!/usr/bin/env bash
# Build the exact artifact tested by the public consumer contract.
set -euo pipefail
[[ $# == 0 ]] || { echo 'Usage: bash agent/build.sh' >&2; exit 2; }
for tool in javac java jar git tar jq mktemp; do
  command -v "$tool" >/dev/null || { echo "Missing $tool" >&2; exit 1; }
done
cd "$(dirname "$0")"
[[ $(javac -version 2>&1) == "javac 17."* ]] || { echo 'Use JDK 17' >&2; exit 1; }
bash scripts/check-lock.sh sources.lock
mkdir -p build
work=$(mktemp -d "$PWD/build/agent.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
mkdir "$work/classes" "$work/tests" "$work/inputs"
sources="$work/inputs"
bash scripts/resolve.sh sources.lock "$sources"
bash scripts/prompts.sh "$sources/GeeLargeLanguageModelPrompts" "$work/classes/prompts"
cp sources.lock "$work/classes/"
modules=(GeeAgentTelemetry GeeAgentOrchestrator GeeFactCheckerOracle)
compile=(javac --release 17 -encoding UTF-8 -Xlint:all -Werror -proc:none)
for name in "${modules[@]}"; do
  "${compile[@]}" -d "$work/classes" "$sources/$name"/src/main/java/com/projectgee/*/*.java
done
"${compile[@]}" -cp "$work/classes" -d "$work/classes" src/main/java/com/projectgee/backend/*.java
jar --create --file "$work/agent.jar" --date=2025-01-01T00:00:00Z -C "$work/classes" .
"${compile[@]}" -cp "$work/agent.jar" -d "$work/tests" \
  "$sources/GeeTestingPlatform"/agent/src/com/projectgee/testing/*.java \
  src/test/java/com/projectgee/backend/*.java
java -ea -cp "$work/agent.jar:$work/tests" com.projectgee.backend.PipelineTest
mv "$work/agent.jar" build/agent.jar
if command -v sha256sum >/dev/null; then
  sha256sum build/agent.jar
else
  shasum -a 256 build/agent.jar
fi
