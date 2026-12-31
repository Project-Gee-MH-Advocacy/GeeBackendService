#!/usr/bin/env bash
# Reproducible, self-contained Java 21 worker archive. Never include a caller's dependency tree.
set -euo pipefail
umask 077
[[ $# == 1 && -n $1 ]] || { echo 'Usage: bash bundle.sh NEW_ZIP' >&2; exit 2; }
here=$(cd "$(dirname "$0")" && pwd -P)
tmp=$(mktemp -d "${TMPDIR:-/tmp}/gee-bundle.XXXXXXXX")
trap 'rm -rf -- "$tmp"' EXIT
mkdir "$tmp/classes" "$tmp/tools"
javac -version 2>&1 | grep -Eq '^javac 21([.]|$)' || { echo 'Use JDK 21' >&2; exit 1; }
javac --release 21 -encoding UTF-8 -proc:none -Xlint:all -Werror -classpath "$tmp/classes" -d "$tmp/classes" \
  "$here/../shared/Aws.java" "$here/../gee-com/ai/Json.java" "$here/java/"{Dev,Media,DevPdf,DevStore,Pipeline,Speech}.java
javac --release 21 -encoding UTF-8 -proc:none -Xlint:all -Werror -classpath "$tmp/classes" -d "$tmp/tools" "$here/WorkerBundle.java"
java -Djava.awt.headless=true -Dgee.dev="$here" -cp "$tmp/tools:$tmp/classes" WorkerBundle "$here" "$tmp/classes" "$1"
