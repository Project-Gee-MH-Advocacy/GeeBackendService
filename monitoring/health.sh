#!/usr/bin/env bash
# Manage just the monitoring stack. No site writes or GitHub dispatches.
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."
stack=project-gee-com-health
region=ca-central-1
fail() { printf '%s\n' "$1" >&2; exit 1; }
[[ $# == 1 && ( $1 == deploy || $1 == verify ) ]] || fail 'Usage: bash monitoring/health.sh deploy|verify'
command -v aws >/dev/null || fail 'AWS CLI v2 required.'
command -v jq >/dev/null || fail 'jq required.'
export AWS_PAGER='' AWS_IGNORE_CONFIGURED_ENDPOINT_URLS=true
cloud() { aws --region "$region" --output json "$@"; }

# Same account pin as the website release checker, independent of the selected CLI profile.
account=$(cloud sts get-caller-identity | jq -er '.Account | select(test("^[0-9]{12}$"))')
digest=$(printf '%s' "$account" | openssl dgst -sha256 | awk '{print $NF}')
[[ $digest == 26c6b6bc68e2e1d11756f624f0e2da6e30f8d100141bd807142694427da4aa0f ]] || fail 'Unexpected AWS account.'
fn="arn:aws:lambda:$region:$account:function:$stack"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

if [[ $1 == deploy ]]; then
  node --test dev/tests/health.test.mjs
  node monitoring/stack.cjs > "$tmp/stack.json"
  params=()
  if [[ -n ${GEE_HEALTH_TOPIC:-} ]]; then
    [[ $GEE_HEALTH_TOPIC == "arn:aws:sns:$region:$account:"* ]] || fail 'Unexpected alarm destination.'
    params=(--parameter-overrides "AlarmTopic=$GEE_HEALTH_TOPIC")
  fi
  cloud cloudformation deploy --stack-name "$stack" --template-file "$tmp/stack.json" \
    --capabilities CAPABILITY_IAM --no-fail-on-empty-changeset ${params[@]+"${params[@]}"}
  cloud lambda wait function-active-v2 --function-name "$fn"
fi

cloud scheduler get-schedule --group-name "$stack" --name "$stack" |
  jq -e --arg arn "$fn" '.State=="ENABLED" and .ScheduleExpression=="cron(1/5 * * * ? *)"
    and .FlexibleTimeWindow.Mode=="OFF" and .Target.Arn==$arn
    and (.Target.Input|fromjson).tick=="<aws.scheduler.scheduled-time>"' >/dev/null ||
  fail 'The five-minute schedule could not be confirmed.'

if [[ $1 == deploy ]]; then
  cloud lambda invoke --function-name "$fn" --payload '{}' --cli-binary-format raw-in-base64-out "$tmp/reply" |
    jq -e '.StatusCode==200 and (.FunctionError|not)' >/dev/null &&
    jq -e '.ok==true' "$tmp/reply" >/dev/null ||
    fail 'The stack was deployed but the live smoke check failed. Inspect its CloudWatch log.'
  echo 'Schedule enabled and manual smoke passed. Run verify after two scheduled checks.'
else
  # A successful manual invocation never counts as evidence of a running schedule.
  # Ignore results from the previous deployment, even for back-to-back releases.
  since=$(cloud lambda get-function-configuration --function-name "$fn" --query LastModified |
    node -e 'const ms = Date.parse(JSON.parse(require("node:fs").readFileSync(0, "utf8")));
      if (!Number.isFinite(ms)) process.exit(1);
      console.log(Math.max(ms, Date.now() - 900000))')
  cloud logs filter-log-events --log-group-name "/aws/lambda/$stack" \
    --start-time "$since" --filter-pattern '"gee-health"' > "$tmp/logs.json"
  jq -e --argjson since "$since" '
    [.events[].message | split("gee-health ")[1] | fromjson? | select((.tick|type)=="number" and .tick>=$since)]
    | group_by(.tick) | map({tick: .[0].tick, ok: all(.[];
        .ok == true and .checks.visitors.result == "ok" and .checks.visitorsWWW.result == "ok"
        and .checks.founder.result == "ok" and .checks.founderWWW.result == "ok")}) | .[-2:]
    | if length==2 and .[1].tick-.[0].tick==300000 and (.[1].tick/1000 | now - . >= 0 and now - . < 390)
         and all(.[]; .ok)
      then . else error("Need two recent, healthy scheduled checks five minutes apart") end
  ' "$tmp/logs.json"
  cloud cloudwatch describe-alarms --alarm-names "$stack" |
    jq -e '.MetricAlarms[0] | {AlarmName,StateValue,AlarmActions} | select(.StateValue=="OK")' ||
    fail 'CloudWatch has not confirmed a healthy alarm state.'
fi
