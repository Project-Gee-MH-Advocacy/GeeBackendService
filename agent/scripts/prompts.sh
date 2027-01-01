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
  bash "$catalogue/scripts/render.sh" v2 "$mode" > "$destination/$mode.md"
done
question="$destination/question.json"
bash "$catalogue/scripts/catalogue.sh" ask-gee/question > "$question"
jq -erj '.template' "$question" > "$destination/question.md"
jq -erj '.separator' "$question" > "$destination/separator.md"
jq -er '.intents[]' "$question" > "$destination/intents.md"
for style in plain next written words; do
  jq -erj --arg style "$style" '.styles[$style]' "$question" > "$destination/$style.md"
done
rm -- "$question"
# An independent baseline makes a catalogue change an explicit backend review.
(
  cd "$destination"
  if command -v sha256sum >/dev/null; then
    sha256sum -c "$baseline"
  else
    shasum -a 256 -c "$baseline"
  fi
)
