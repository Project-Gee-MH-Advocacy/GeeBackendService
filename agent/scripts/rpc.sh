#!/usr/bin/env bash
# Build into the caller's private scratch directory. Never read credentials or fetch inputs.
set -euo pipefail
export LC_ALL=C
work=$1
release=$2
stamp=$3
cd GeeRpcFormat
mkdir "$work/rpc-classes" "$work/rpc-tests"
[[ $(<rpc/VERSION) =~ ^1\.[0-9]+\.[0-9]+$ ]] || {
  echo 'Expected RPC version 1.x.y' >&2
  exit 1
}
for schema in rpc/v1/*.schema.json; do
  jq -es --arg id "https://projectgee.com/$schema" 'length == 1 and .[0]["$id"] == $id' "$schema" >/dev/null
done
jq -ers -f compile.jq rpc/v1/*.schema.json > "$work/Catalogue.java"
compile=(javac --source "$release" --target "$release" -encoding UTF-8 -Xlint:all -Werror -proc:none -sourcepath '')
"${compile[@]}" -d "$work/rpc-classes" "$work/Catalogue.java" src/main/java/com/projectgee/rpc/v1/*.java
jar --create --date="$stamp" --file "$work/GeeRpcFormat.jar" -C "$work/rpc-classes" . rpc/VERSION rpc/v1/*.schema.json
"${compile[@]}" -cp "$work/GeeRpcFormat.jar" -d "$work/rpc-tests" src/test/java/com/projectgee/rpc/v1/*.java
java -ea -cp "$work/GeeRpcFormat.jar:$work/rpc-tests" com.projectgee.rpc.v1.FormatTest
