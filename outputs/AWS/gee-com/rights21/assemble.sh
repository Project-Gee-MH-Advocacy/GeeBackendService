#!/bin/sh
set -eu
umask 077
[ "$#" -eq 2 ] || { echo 'Usage: sh assemble.sh BASE NEW_FILE' >&2; exit 2; }
root=$(CDPATH='' cd "$(dirname "$0")" && pwd -P)
classes=$(mktemp -d "${TMPDIR:-/tmp}/gee-rights.XXXXXXXX")
trap 'rm -rf -- "$classes"' EXIT
javac --release 21 -proc:none -encoding UTF-8 -Xlint:all -Werror -classpath "$classes" -d "$classes" \
  "$root/../ai/Json.java" "$root/../ai/Prompts.java" "$root/../ai/Stack.java" "$root/Assemble.java"
java -cp "$classes" Assemble "$root/guide.html" "$@"
