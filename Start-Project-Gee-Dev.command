#!/bin/bash
set -euo pipefail
umask 077
here=$(cd "$(dirname "$0")" && pwd -P)
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
# A Mac with the original trusted local checkout can launch all three services.
# The portable contributor preview uses only the bundled synthetic fixtures.
source_root="$here/outputs"
if [[ "${GEE_PREVIEW_ONLY:-0}" == 1 ]]; then
  unset GEE_SOURCE
elif [[ -z ${GEE_SOURCE:-} && -f "$source_root/server.mjs" ]]; then
  export GEE_SOURCE="$source_root"
fi
if [[ -z ${GEE_SOURCE:-} ]]; then
  echo 'Contributor preview selected. Set GEE_SOURCE to run both original sites and disposable records.'
fi
if ! command -v node >/dev/null || ! node -e 'process.exit(process.versions.node.startsWith("24.") ? 0 : 1)'; then
  if [[ -x "/Applications/ChatGPT.app/Contents/Resources/node" ]]; then
    export PATH="/Applications/ChatGPT.app/Contents/Resources:$PATH"
  fi
fi
if [[ $# == 0 ]]; then export GEE_OPEN=1; fi
exec /bin/bash "$here/gee" "$@"
