#!/bin/sh
set -eu
umask 077
root=$(CDPATH='' cd "$(dirname "$0")" && pwd -P)
classes=$(mktemp -d "${TMPDIR:-/tmp}/gee-plan.XXXXXXXX")
trap 'rm -rf -- "$classes"' EXIT
javac --release 21 -encoding UTF-8 -proc:none -Xlint:all -Werror -classpath "$classes" -d "$classes" \
    "$root/../ai/Json.java" "$root/Slots.java" "$root/RouterMigration.java" "$root/Plan.java"
java -cp "$classes" Plan "$@"
