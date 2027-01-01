#!/usr/bin/env bash
# Materialize only pinned, public inputs directly from Git objects.
set -euo pipefail
[[ $# == 2 && -f "$1" && -d "$2" ]] || { echo 'Usage: resolve.sh LOCK EMPTY_DIRECTORY' >&2; exit 2; }
for tool in git tar; do command -v "$tool" >/dev/null || exit 1; done
lock=$1
destination=$2
while read -r name revision extra; do
  case "$name" in
    GeeAgentBusinessLogicImpl|GeeAgentOrchestrator|GeeAgentTelemetry|GeeAgentFactChecker|GeeLargeLanguageModelPrompts|GeeTestingPlatform) ;;
    *) echo 'Unexpected dependency' >&2; exit 1 ;;
  esac
  [[ -z "$extra" && $revision =~ ^[0-9a-f]{40}$ ]] || { echo 'Invalid dependency pin' >&2; exit 1; }
  mkdir "$destination/$name"
  if [[ -n "${GEE_SOURCES:-}" ]]; then
    repo="$GEE_SOURCES/$name"
    [[ -d "$repo/.git" || -f "$repo/.git" ]] || { echo "Missing local clone of $name" >&2; exit 1; }
  else
    repo="$destination/$name.git"
    git init --bare --quiet "$repo"
    GIT_TERMINAL_PROMPT=0 git -C "$repo" fetch --no-tags --quiet --depth=1 \
      "https://github.com/Project-Gee-MH-Advocacy/$name.git" "$revision"
  fi
  [[ $(git -C "$repo" rev-parse --verify "$revision^{commit}") == "$revision" ]] || exit 1
  paths=(src/main/java)
  case "$name" in
    GeeAgentBusinessLogicImpl) paths=(src/main/java src/test/java) ;;
    GeeLargeLanguageModelPrompts) paths=(prompts evaluations scripts work-orders) ;;
    GeeTestingPlatform) paths=(agent/src) ;;
  esac
  git -C "$repo" archive --format=tar "$revision" "${paths[@]}" | tar -xf - -C "$destination/$name"
  printf 'Resolved %s at %s\n' "$name" "$revision"
done < "$lock"
