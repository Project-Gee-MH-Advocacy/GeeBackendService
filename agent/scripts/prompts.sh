#!/usr/bin/env bash
set -euo pipefail
[[ $# == 2 && -d "$1" && ! -e "$2" ]] || { echo 'Usage: prompts.sh CATALOGUE NEW_DIRECTORY' >&2; exit 2; }
for tool in bash jq; do command -v "$tool" >/dev/null || exit 1; done
baseline="$(cd "$(dirname "$0")/.." && pwd)/prompts.sha256"
catalogue=$1
destination=$2
bash "$catalogue/scripts/verify.sh"
mkdir "$destination"
for mode in single multiple audit audit-form; do
  bash "$catalogue/scripts/render.sh" v2 "$mode" > "$destination/$mode.txt"
done
question="$catalogue/prompts/ask-gee/question.json"
jq -erj '.template' "$question" > "$destination/question.txt"
jq -erj '.separator' "$question" > "$destination/separator.txt"
jq -er '.intents[]' "$question" > "$destination/intents.txt"
for style in plain next written words; do
  jq -erj --arg style "$style" '.styles[$style]' "$question" > "$destination/$style.txt"
done
# An independent baseline makes a catalogue change an explicit backend review.
(
  cd "$destination"
  if command -v sha256sum >/dev/null; then
    sha256sum -c "$baseline"
  else
    shasum -a 256 -c "$baseline"
  fi
)
