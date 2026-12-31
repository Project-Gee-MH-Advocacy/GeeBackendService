#!/usr/bin/env bash
# Run only on a local preview directory. --stack prints the inactive monitor template.
set -euo pipefail
umask 077
[[ $# == 1 ]] || { echo "Usage: bash monitor.sh DIRECTORY | --stack | --test" >&2; exit 2; }
here=$(cd "$(dirname "$0")" && pwd -P)
if [[ -n ${JAVA_HOME_21_X64:-} ]]; then export PATH="$JAVA_HOME_21_X64/bin:$PATH"; fi
tmp=$(mktemp -d "${TMPDIR:-/tmp}/gee-preview.XXXXXXXX")
tmp=$(cd "$tmp" && pwd -P)
trap 'rm -rf -- "$tmp"' EXIT
compiler=(java -XX:TieredStopAtLevel=1 -m jdk.compiler/com.sun.tools.javac.Main
  -encoding UTF-8 -proc:none -Xlint:all -Werror -source 21 -target 21 -d "$tmp"
  "$here/../../gee-com/ai/Json.java")
case "$1" in
  --stack)
    cd "$here"
    "${compiler[@]}" MonitorStack.java
    java -cp "$tmp" MonitorStack ;;
  --test)
    cd "$here"
    "${compiler[@]}" GatewayMonitor.java MonitorStack.java TestMonitor.java
    java -cp "$tmp" TestMonitor ;;
  *)
    "${compiler[@]}" "$here/GatewayMonitor.java"
    java -cp "$tmp" GatewayMonitor "$here/monitor.cjs" "$1" ;;
esac
