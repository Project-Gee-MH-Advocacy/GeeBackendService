#!/usr/bin/env bash
# The shared launcher refuses repeated --scope flags, including overrides.
set -euo pipefail
exec bash "$(dirname "$0")/../../../ci/dispatch.sh" --scope founder "$@"
