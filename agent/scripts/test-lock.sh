#!/usr/bin/env bash
set -euo pipefail
[[ $# == 0 ]] || exit 2
cd "$(dirname "$0")/.."
scratch=$(mktemp -d "${TMPDIR:-/tmp}/gee-lock.XXXXXXXX")
trap 'rm -rf -- "$scratch"' EXIT
bash scripts/check-lock.sh sources.lock

reject() {
  if bash scripts/check-lock.sh "$scratch/candidate" >/dev/null 2>&1; then
    echo "Accepted $1" >&2
    exit 1
  fi
}
sed '2d' sources.lock > "$scratch/candidate"
reject omission
awk 'NR == 1 { first = $0 } { print (NR == 2 ? first : $0) }' sources.lock > "$scratch/candidate"
reject duplicate
sed '1s/ [^ ]*$/ main/' sources.lock > "$scratch/candidate"
reject branch
sed '3s/$/ extra/' sources.lock > "$scratch/candidate"
reject extra-field
sed '2s/^[^ ]*/Unknown/' sources.lock > "$scratch/candidate"
reject unknown
printf '%s' "$(cat sources.lock)" > "$scratch/candidate"
reject truncated
echo 'Dependency inventory verified. Six invalid locks rejected.'
