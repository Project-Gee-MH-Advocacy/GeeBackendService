#!/usr/bin/env bash
# Launch the private release checker or run its isolated tests.
set -euo pipefail
umask 077
cd "$(dirname "$0")"
classes=$(mktemp -d "${TMPDIR:-/tmp}/gee-dispatch.XXXXXXXX")
trap 'rm -rf -- "$classes"' EXIT
main=Dispatch
sources=(Dispatch.java release/ReleaseSource.java ../outputs/AWS/gee-com/ai/Json.java)
if [[ $# == 1 && $1 == --test ]]; then
  main=TestDispatch
  sources+=(TestDispatch.java)
  shift
fi
java -m jdk.compiler/com.sun.tools.javac.Main -encoding UTF-8 -Xlint:all -Werror -proc:none \
  -classpath "$classes" -d "$classes" "${sources[@]}"
java -cp "$classes" "$main" "$@"
