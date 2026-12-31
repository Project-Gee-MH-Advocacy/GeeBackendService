#!/usr/bin/env bash
# Offline service checks against the authorized source tree.
set -euo pipefail
umask 077
: "${GEE_SOURCE:?Choose an authorized checkout containing server.mjs and AWS/}"
cd "$GEE_SOURCE"
export AWS_CONFIG_FILE=/dev/null AWS_SHARED_CREDENTIALS_FILE=/dev/null
export AWS_DEFAULT_REGION=ca-central-1 AWS_EC2_METADATA_DISABLED=true
unset AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY AWS_SESSION_TOKEN AWS_PROFILE
bash AWS/gee-com/build.sh test
node tests/flows.cjs
bash tests/services.sh all
bash tests/services.sh web
