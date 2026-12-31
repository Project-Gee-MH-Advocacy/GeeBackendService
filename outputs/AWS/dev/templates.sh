#!/usr/bin/env bash
# Render a new local file. No network, deployment, or edits to the checked-in templates.
set -euo pipefail
umask 077
case "${1:-}:$#" in
  delivery:2|stack:2|stack:3|operations:3) ;;
  *) echo 'Usage: templates.sh delivery NEW_FILE | stack [build/SHA256.zip] NEW_FILE | operations DEV_TABLE NEW_FILE' >&2; exit 2 ;;
esac
dest=${!#}
[[ $dest == /* ]] || dest="$PWD/$dest"
if [[ -n ${JAVA_HOME_21_X64:-} ]]; then export PATH="$JAVA_HOME_21_X64/bin:$PATH"; fi
cd "$(dirname "$0")"
tmp=$(mktemp -d "${TMPDIR:-/tmp}/gee-dev-stack.XXXXXXXX")
trap 'rm -rf -- "$tmp"' EXIT
java -XX:TieredStopAtLevel=1 -m jdk.compiler/com.sun.tools.javac.Main -source 21 -target 21 -proc:none -Xlint:all -Werror \
    -encoding UTF-8 -d "$tmp" ../gee-com/ai/Json.java DevTemplates.java
java -cp "$tmp" DevTemplates "${@:1:$#-1}" "$dest"
