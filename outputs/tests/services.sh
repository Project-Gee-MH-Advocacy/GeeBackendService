#!/usr/bin/env bash
# Thin JDK launcher. Production archives contain only handlers, their transport and public resources.
set -euo pipefail
umask 077
root=$(cd "$(dirname "$0")/../.." && pwd -P)
if [[ -n ${JAVA_HOME:-} ]]; then export PATH="$JAVA_HOME/bin:$PATH"; fi
javac -version 2>&1 | grep -Eq '^javac 21([.]|$)' || { echo 'Use JDK 21' >&2; exit 2; }
stage=$(mktemp -d "${TMPDIR:-/tmp}/gee-services.XXXXXXXX")
trap 'rm -rf -- "$stage"' EXIT
stage=$(cd "$stage" && pwd -P)
compiler=(javac --release 21 -encoding UTF-8 -proc:none -Xlint:all -Werror)
dest=${2:-}
if [[ -n "$dest" && "$dest" != /* ]]; then dest="$PWD/$dest"; fi
cd "$root"
runtime=(outputs/AWS/gee-com/ai/Json.java outputs/AWS/shared/Aws.java outputs/AWS/prod/java/*.java)
if [[ ${1:-} == package ]]; then
  [[ $# == 2 && -n "$dest" && ! -e "$dest" && ! -L "$dest" ]] || exit 2
  "${compiler[@]}" -d "$stage/classes" "${runtime[@]}"
  jar --create --file "$stage/runtime.jar" --date=2025-01-01T00:00:00Z -C "$stage/classes" . -C outputs/AWS/prod/resources .
  (set -C; cat "$stage/runtime.jar" > "$dest")
  exit 0
fi
case "${1:-}" in
  identity|build_identity) [[ $# == 2 ]] || exit 2; set -- "$1" "$dest";;
esac
"${compiler[@]}" -d "$stage/classes" "${runtime[@]}" outputs/AWS/dev/*.java outputs/AWS/dev/java/*.java outputs/AWS/dev/chat/java/*.java \
  outputs/tests/java/*.java test/java/services/*.java
# Preserve stdin for the line-oriented login broker. Forward shutdown to long-lived previews.
java -ea -Djava.awt.headless=true -cp "$stage/classes:outputs/AWS/prod/resources" Services "$@" <&0 &
child=$!
stop_service() {
  kill -TERM "$child" 2>/dev/null || true
  wait "$child" 2>/dev/null || true
  exit 143
}
trap stop_service INT TERM HUP
wait "$child"
