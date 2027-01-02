#!/usr/bin/env bash
# One reviewed catalogue for the Lambda and the HTML. No network access or AWS credentials needed.
set -euo pipefail
umask 077
usage() {
  echo 'Usage: bash build.sh test | answer NEW_DIRECTORY | patient FILE [--offline | --match-page SNAPSHOT] | founder ZIP | sites NEW_DIRECTORY' >&2
  exit 2
}
mode=${1:-}
case "$mode" in
  test) [[ $# == 1 ]] || usage ;;
  answer|founder|sites) [[ $# == 2 && -n $2 ]] || usage ;;
  patient)
    [[ $# -ge 2 && -n $2 && ( $# == 2 || ( $# == 3 && $3 == --offline ) ||
        ( $# == 4 && $3 == --match-page && -n $4 ) ) ]] || usage
    if [[ $# == 4 && $4 != /* ]]; then set -- "$1" "$2" "$3" "$PWD/$4"; fi
    ;;
  *) usage ;;
esac
dest=${2:-}
if [[ -n $dest && $dest != /* ]]; then dest="$PWD/$dest"; fi
if [[ -n $dest && ( -L $dest || -e $dest ) ]]; then
  echo 'Choose a new output path.' >&2
  exit 2
fi
if [[ -n ${JAVA_HOME_21_X64:-} ]]; then export PATH="$JAVA_HOME_21_X64/bin:$PATH"; fi
command -v java >/dev/null || { echo 'Install JDK 21.' >&2; exit 2; }
compiler=(java -m jdk.compiler/com.sun.tools.javac.Main)
# Java may announce inherited VM options before printing the compiler version.
"${compiler[@]}" -version 2>&1 | grep -E '^javac 21([.]|$)' >/dev/null || { echo 'Use JDK 21.' >&2; exit 2; }
compiler+=(-encoding UTF-8 -proc:none -Xlint:all -Werror -source 21 -target 21)
cd "$(dirname "$0")"
tmp=$(mktemp -d "${TMPDIR:-/tmp}/gee-build.XXXXXXXX")
tmp=$(cd "$tmp" && pwd -P)
trap 'rm -rf -- "$tmp"' EXIT
classes="$tmp/classes"
data="$tmp/data"
mkdir "$classes" "$data"
unset AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY AWS_SESSION_TOKEN AWS_PROFILE
if [[ $mode == founder ]]; then
  "${compiler[@]}" -d "$classes" ai/Json.java ../prod/PublicSite.java
  java -cp "$classes" PublicSite "$dest"
  exit 0
fi
if [[ $mode == patient || $mode == sites ]]; then
  "${compiler[@]}" -d "$classes" ai/Json.java ai/Prompts.java ai/Stack.java ai/TestStack.java ../prod/PublicSite.java SiteBuild.java
  mkdir "$classes/prompts"
  cp ai/prompts/runtime/*.md "$classes/prompts/"
  (cd ai && java -cp "$classes" Stack "$data" && java -cp "$classes" TestStack "$data" >&2)
  if [[ $mode == sites ]]; then
    mkdir -- "$dest"
    java -cp "$classes" SiteBuild "$dest/gee-com.html" "$data/bridge.json"
    java -cp "$classes" PublicSite "$dest/public.zip"
  else
    java -cp "$classes" SiteBuild "$dest" "$data/bridge.json" "${@:3}"
  fi
  exit 0
fi

cd ai
runtime="$tmp/runtime"
mkdir "$runtime" "$runtime/prompts"
cp prompts/runtime/*.md "$runtime/prompts/"
"${compiler[@]}" -d "$runtime" Answer.java AwsClient.java Json.java LambdaHandler.java Router.java Prompts.java
"${compiler[@]}" -cp "$runtime" -d "$classes" Stack.java TestStack.java TestAi.java TestRuntime.java TestRouter.java ../deploy/*.java ../rights21/*.java
java -ea -cp "$classes:$runtime" TestAssemble ../rights21/guide.html "$tmp"
java -cp "$classes:$runtime" Stack "$data"
java -cp "$classes:$runtime" TestStack "$data"
cp "$data/bundle.json" "$data/version.txt" "$runtime/"
jar="$tmp/gee-answer.jar"
java -m jdk.jartool/sun.tools.jar.Main --create --file "$jar" --date=2025-01-01T00:00:00Z -C "$runtime" .
# Run against the actual deployment bytes. The test and generator classes remain outside the JAR.
java -ea -cp "$jar:$classes" TestRouter
java -ea -cp "$jar:$classes" TestSlots "$data/template.json" "$tmp"
java -ea -cp "$jar:$classes" TestRuntime "$data"
TABLE=demo GEE_SLOT=green java -ea -cp "$jar:$classes" TestRuntime "$data"
java -ea -cp "$jar:$classes" TestAi "$data" "$tmp/replay"
# Replay the actual gateway requests in a separate JVM. Each package owns its JSON and AWS classes.
GEE_REVISION=$(<"$data/version.txt") GEE_EXPECTED_WORKER_SHA256=$(<"$data/worker.sha256") \
  bash workers/build.sh --replay "$tmp/replay" "$tmp/gee-workers.jar"
if [[ $mode == test ]]; then
  "${compiler[@]}" -cp "$classes:$runtime" -d "$classes" ../SiteBuild.java ../../prod/PublicSite.java ../../../../test/java/TestSites.java
  (cd .. && java -ea -cp "$classes:$runtime" TestSites "$tmp")
fi
if [[ $mode == answer ]]; then
  mkdir -- "$dest"
  cp "$jar" "$tmp/gee-workers.jar" "$dest/"
  cp "$data/template.json" "$dest/gee-answer.json"
  cp "$data/version.txt" "$dest/"
  (cd "$dest"
   if command -v sha256sum >/dev/null; then
     sha256sum gee-answer.jar gee-workers.jar gee-answer.json version.txt
   else
     shasum -a 256 gee-answer.jar gee-workers.jar gee-answer.json version.txt
   fi > SHA256SUMS)
fi
