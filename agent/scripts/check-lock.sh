#!/usr/bin/env bash
# Validate the entire dependency inventory before fetching the first revision.
set -euo pipefail
[[ $# == 1 && -f "$1" ]] || { echo "Usage: check-lock.sh LOCK" >&2; exit 2; }
LC_ALL=C awk '
  BEGIN {
    count = split("GeeAgentBusinessLogicImpl GeeAgentFactChecker GeeAgentOrchestrator GeeAgentTelemetry GeeLargeLanguageModelPrompts GeeTestingPlatform", names)
  }
  NF != 2 || NR > count || $1 != names[NR] || length($2) != 40 || $2 ~ /[^0-9a-f]/ || seen[$1]++ { bad = 1 }
  END { exit (bad || NR != count) }
' "$1" || { echo "Invalid agent dependency list or revision" >&2; exit 1; }
# read -r in the resolver requires the last record to end with a newline.
[[ $(wc -l < "$1") -eq 6 ]] || { echo "Incomplete dependency lock" >&2; exit 1; }
