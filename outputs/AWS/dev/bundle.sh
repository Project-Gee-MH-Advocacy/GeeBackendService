#!/usr/bin/env bash
# Build the existing development workers with JDK 21. No network or dependency installation.
set -euo pipefail
umask 077
[[ $# == 2 && -n $1 && -n $2 ]] || { echo 'Usage: bash bundle.sh DEPENDENCY_DIRECTORY NEW_ZIP' >&2; exit 2; }
here=$(cd "$(dirname "$0")" && pwd -P)
classes=$(mktemp -d "${TMPDIR:-/tmp}/gee-bundle.XXXXXXXX")
trap 'rm -rf -- "$classes"' EXIT
java -m jdk.compiler/com.sun.tools.javac.Main -source 21 -target 21 -encoding UTF-8 -proc:none -Xlint:all -Werror \
  -classpath "$classes" -d "$classes" "$here/WorkerBundle.java" "$here/../gee-com/ai/Json.java"
java -cp "$classes" WorkerBundle "$here" "$1" "$2"
