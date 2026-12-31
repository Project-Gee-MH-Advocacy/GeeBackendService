#!/usr/bin/env bash
# Check a clean private checkout offline. Never dispatch, retrieve artifacts or contact a website.
set -euo pipefail
cd "$(dirname "$0")/.."
fail() { printf '%s\n' "$1" >&2; exit 1; }
[[ $# -le 1 ]] || fail 'Usage: bash ci/check-release.sh [sibling-GeeTestingPlatform-checkout]'
if [[ -n ${JAVA_HOME_21_X64:-} ]]; then export PATH="$JAVA_HOME_21_X64/bin:$PATH"; fi
java -m jdk.compiler/com.sun.tools.javac.Main -version 2>&1 | grep -Eq '^javac 21([.]|$)' || fail 'Use JDK 21.'

# The contributor, module and release jobs must agree with the checkout and documented local setup.
local_workflow=.github/workflows/local-development.yml
revision=$(awk '$1 == "ref:" { print $2 }' "$local_workflow")
[[ $revision =~ ^[0-9a-f]{40}$ ]] || fail 'Expected one full GeeTestingPlatform revision.'
for job in tests modules release; do
  grep -Fxq "    uses: Project-Gee-MH-Advocacy/GeeTestingPlatform/.github/workflows/$job.yml@$revision" "$local_workflow" ||
    fail "Mismatched $job workflow revision."
done
[[ $(grep -Fxc "      tests_sha: $revision" "$local_workflow") == 3 ]] || fail 'Mismatched test inputs.'
grep -Fxq "git -C GeeTestingPlatform switch --detach $revision" README.md || fail 'Refresh the contributor preview revision.'
if [[ $# == 1 ]]; then
  [[ -f $1/release/verify.sh && $(git -C "$1" rev-parse HEAD) == "$revision" ]] ||
    fail 'Use the documented GeeTestingPlatform checkout.'
fi

# Treat each repository-local workflow path as data. Never run commands extracted from YAML.
paths=$(grep -hEo '(ci|outputs)/[A-Za-z0-9_./-]+\.(java|sh|cjs)' \
  "$local_workflow" .github/workflows/{production-preview,verify-package}.yml | sort -u)
while IFS= read -r path; do
  [[ -f $path ]] || fail "Missing workflow input: $path"
done <<< "$paths"
bash ci/release.sh test
bash ci/dispatch.sh --test
bash outputs/AWS/prod/publish.sh --offline
bash ci/production-preview.sh --test
bash outputs/AWS/prod/gateway/monitor.sh --test
bash outputs/tests/gee_contract/contract.sh unit
echo "Release checks passed for GeeTestingPlatform $revision"
