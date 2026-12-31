#!/usr/bin/env bash
# The original checkout owns these service tests. Never launch its live DEV runners.
set -euo pipefail
umask 077
: "${GEE_SOURCE:?Choose an authorized checkout containing server.mjs and AWS/}"
scratch=$(mktemp -d "${TMPDIR:-/tmp}/gee-services.XXXXXXXX")
trap 'rm -rf -- "$scratch"' EXIT
cd "$GEE_SOURCE"
export AWS_CONFIG_FILE=/dev/null AWS_SHARED_CREDENTIALS_FILE=/dev/null BOTO_CONFIG=/dev/null
export AWS_DEFAULT_REGION=ca-central-1 AWS_EC2_METADATA_DISABLED=true AWS_ACCESS_KEY_ID=testing AWS_SECRET_ACCESS_KEY=testing
export PYTHONDONTWRITEBYTECODE=1
python=${TEST_PYTHON:-python3}
"$python" -B -c 'import boto3,moto,pypdf,reportlab,PIL,imageio_ffmpeg' || {
  echo 'Install the service test dependencies listed in README.md.' >&2
  exit 2
}
node tests/flows.cjs
# A checkout with private Java handlers also verifies every gateway fixture against both handlers.
if [[ -f AWS/gee-com/ai/workers/build.sh ]]; then
  bash AWS/gee-com/ai/workers/build.sh --gateway
else
  "$python" -B AWS/gee-com/ai/test_ai.py
fi
for file in tests/test_member_auth.py tests/dev_mail.py tests/dev_sonnet.py tests/test_sonnet_watch.py \
            tests/test_advocacy.py tests/processing.py AWS/gee-com/test.py \
            tests/advocacy_guests.py tests/advocacy_traffic.py tests/advocacy_trends.py \
            tests/advocacy_web.py tests/public_telemetry.py; do
  "$python" -B "$file" > "$scratch/output" || {
    printf 'Failed %s\n' "$file" >&2
    exit 1
  }
  printf 'PASS %s\n' "$file"
done
