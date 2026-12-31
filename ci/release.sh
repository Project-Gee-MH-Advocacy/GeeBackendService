#!/usr/bin/env bash
# The launcher only selects and compiles the Java 21 entry point. No credentials are needed for tests or packaging.
set -euo pipefail
umask 077
if [[ -n ${JAVA_HOME_21_X64:-} ]]; then export PATH="$JAVA_HOME_21_X64/bin:$PATH"; fi
root=$(cd "$(dirname "$0")/.." && pwd -P)
classes=$(mktemp -d "${TMPDIR:-/tmp}/gee-release.XXXXXXXX")
trap 'rm -rf -- "$classes"' EXIT
compiler=(java -m jdk.compiler/com.sun.tools.javac.Main)
"${compiler[@]}" -version 2>&1 | grep -Eq '^javac 21([.]|$)' || { echo 'Use JDK 21.' >&2; exit 2; }
sources=("$root/outputs/AWS/gee-com/ai/Json.java" "$root/outputs/AWS/shared/Aws.java")
main=Release
case "${1:-}" in
  package-switch)
    [[ $# == 2 && -n $2 && ! -e $2 && ! -L $2 ]] || { echo 'Usage: bash ci/release.sh package-switch NEW_JAR' >&2; exit 2; }
    sources+=("$root"/ci/release/{ReleaseSupport,ReleaseCloud,PageSwitch}.java) ;;
  test)
    [[ $# == 1 ]] || exit 2
    main=TestRelease
    sources+=("$root"/ci/release/*.java "$root"/ci/tests/*.java) ;;
  fetch-release|promote|rehearse)
    sources+=("$root"/ci/release/*.java) ;;
  *) echo 'Usage: bash ci/release.sh test | package-switch NEW_JAR | fetch-release OPTIONS | rehearse alpha|gamma OPTIONS | promote fetch|alpha|gamma|prod OPTIONS' >&2; exit 2 ;;
esac
"${compiler[@]}" --release 21 -encoding UTF-8 -proc:none -Xlint:all -Werror -classpath "$classes" -d "$classes" "${sources[@]}"
if [[ $1 == package-switch ]]; then
  if command -v sha256sum >/dev/null; then sha256sum "$root/outputs/AWS/gee-com/Site.yml"; else shasum -a 256 "$root/outputs/AWS/gee-com/Site.yml"; fi | awk '{print $1}' > "$classes/site.sha256"
  java -m jdk.jartool/sun.tools.jar.Main --create --file "$2" --date=2025-01-01T00:00:00Z -C "$classes" .
else
  java -ea -Dgee.root="$root" -cp "$classes" "$main" "$@"
fi
