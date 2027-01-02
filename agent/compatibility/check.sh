#!/usr/bin/env bash
# Read the gateway inputs as data. Only the pinned catalogue renderer runs.
set -euo pipefail
umask 077
[[ $# == 0 ]] || exit 2
cd "$(dirname "$0")"
tmp=$(mktemp -d "${TMPDIR:-/tmp}/gee-compat.XXXXXXXX")
trap 'rm -rf -- "$tmp"' EXIT
grep '^GeeLargeLanguageModelPrompts ' ../sources.lock > "$tmp/catalogue.lock"
bash ../scripts/resolve.sh "$tmp/catalogue.lock" "$tmp"
catalogue="$tmp/GeeLargeLanguageModelPrompts"
service=../../outputs/AWS/gee-com/ai
for name in ask-gee/question ask-gee/v2 development/answer-preview; do
  bash "$catalogue/scripts/catalogue.sh" "$name" > "$tmp/${name##*/}.json"
done
for file in "$catalogue"/prompts/development/fixtures/*.md; do
  cmp "$file" "../../outputs/AWS/dev/prompts/${file##*/}"
done

project() {
  local file
  local -a docs=()
  for file in "$1"/prompts/{runtime,catalogue}/*.md; do
    docs+=(--rawfile "${file##*/}" "$file")
  done
  jq -nceSa "${docs[@]}" --rawfile answer "$1/Answer.java" --rawfile stack "$1/Stack.java" \
    --rawfile focus "$1/focus.json" --slurpfile public "$1/public.json" \
    --slurpfile preview "$tmp/answer-preview.json" --slurpfile version "$tmp/v2.json" \
    --slurpfile question "$tmp/question.json" -f project.jq > "$tmp/private.json" || return 1
  (cd "$tmp" && "${hash[@]}" -c "$baseline")
}

baseline="$PWD/private.sha256"
if command -v sha256sum >/dev/null; then hash=(sha256sum); else hash=(shasum -a 256); fi
project "$service"
echo 'Checked DEV fixtures, answer and audit variants, intents, styles and all 32 focus rules.'

mkdir "$tmp/service"
cp -R "$service"/{Answer.java,Stack.java,focus.json,public.json,prompts} "$tmp/service/"
reject_change() {
  local file=$1 change=$2
  sed "$change" "$service/$file" > "$tmp/service/$file"
  if cmp -s "$service/$file" "$tmp/service/$file" || project "$tmp/service" >/dev/null 2>&1; then
    echo "Compatibility test failed for $file" >&2
    exit 1
  fi
  cp "$service/$file" "$tmp/service/$file"
}

for file in audit answer plain-language channel chat answer-parts grounded verify-grounded follow-up verify-follow-up variants-parts welcome-parts; do
  reject_change "prompts/runtime/$file.md" '$s/$/ unreviewed/'
done
reject_change prompts/catalogue/public.md '3s/$/ unreviewed/'
reject_change focus.json 's/representation and legal help/Changed topic/'
reject_change focus.json 's/involuntary admission criteria/Changed topic/'
reject_change Answer.java 's/ + FOLLOW_AUDIT,/ + FOLLOW_SCRIPT,/'
reject_change Answer.java 's/Prompts\.text("chat")/Prompts.text("answer")/'
reject_change Stack.java 's/Prompts.text("channel")/Prompts.text("answer")/'
echo 'Rejected unreviewed Markdown, topic and prompt wiring changes.'
