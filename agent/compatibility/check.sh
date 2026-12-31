#!/usr/bin/env bash
# Read-only bridge for the earlier public-site service. Never execute the source being compared.
set -euo pipefail
umask 077
[[ $# == 0 ]] || exit 2
cd "$(dirname "$0")"
tmp=$(mktemp -d "${TMPDIR:-/tmp}/gee-compat.XXXXXXXX")
trap 'rm -rf -- "$tmp"' EXIT
grep '^GeeLargeLanguageModelPrompts ' ../sources.lock > "$tmp/catalogue.lock"
bash ../scripts/resolve.sh "$tmp/catalogue.lock" "$tmp"
catalogue="$tmp/GeeLargeLanguageModelPrompts/prompts"
service=../../outputs/AWS/gee-com/ai

project() {
  jq -nceSa --rawfile answer "$1/answer.py" --rawfile stack "$1/stack.py" \
    --slurpfile public "$1/public.json" \
    --slurpfile preview "$catalogue/development/answer-preview.json" \
    --slurpfile version "$catalogue/ask-gee/v2.json" \
    --slurpfile question "$catalogue/ask-gee/question.json" \
    -f project.jq > "$tmp/private.json" || return 1
  (cd "$tmp" && "${hash[@]}" -c "$baseline")
}

baseline="$PWD/private.sha256"
if command -v sha256sum >/dev/null; then hash=(sha256sum); else hash=(shasum -a 256); fi
project "$service"
echo 'Shared prompt variants, 9 intents, 4 styles, 13 shared and 19 private focus rules verified.'

reject_change() {
  local file=$1 change=$2
  cp "$service"/{answer.py,stack.py,public.json} "$tmp/"
  sed "$change" "$service/$file" > "$tmp/$file"
  if cmp -s "$service/$file" "$tmp/$file" || project "$tmp" >/dev/null 2>&1; then
    echo "Compatibility test failed for $file" >&2
    exit 1
  fi
}

reject_change answer.py 's/changed actors/unchanged actors/'
reject_change public.json 's/What are the rules about/Unreviewed wording/'
reject_change stack.py 's/representation and legal help/Changed topic/'
reject_change stack.py 's/involuntary admission criteria/Changed topic/'
reject_change answer.py 's/Explain only this procedure/Unreviewed procedure/'
reject_change answer.py 's/Keep the exact qualifications/Unreviewed draft/'
reject_change answer.py 's/Scope is a coverage instruction/Unreviewed coverage/'
reject_change answer.py 's/Continue the conversation/Unreviewed follow-up/'
reject_change answer.py 's/Review this actual follow-up/Unreviewed follow-up review/'
echo 'Rejected changes to shared rules, procedure wording, grounded answers and follow-ups.'
