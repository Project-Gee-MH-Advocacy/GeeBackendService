#!/usr/bin/env bash
# Explicit operator requests only. These commands are separate from the offline checks.
set -euo pipefail
umask 077
here=$(cd "$(dirname "$0")" && pwd -P)
tmp=$(mktemp -d "${TMPDIR:-/tmp}/gee-operator.XXXXXXXX")
trap 'rm -rf -- "$tmp"' EXIT
javac -version 2>&1 | grep -Eq '^javac 21([.]|$)' || { echo 'Use JDK 21' >&2; exit 1; }
javac --release 21 -proc:none -encoding UTF-8 -Xlint:all -Werror -d "$tmp" "$here/../gee-com/ai/Json.java" \
  "$here/../shared/Aws.java" "$here/java/"*.java
java -Djava.awt.headless=true -Dgee.dev="$here" -cp "$tmp" DevCommand "$@"
