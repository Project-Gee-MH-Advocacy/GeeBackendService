#!/usr/bin/env bash
# Manage just the monitoring stack. No site writes or GitHub dispatches.
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."
stack=project-gee-com-health
region=ca-central-1
fail() { printf '%s\n' "$1" >&2; exit 1; }
[[ $# == 1 && ( $1 == deploy || $1 == verify || $1 == verify-launch ) ]] ||
  fail 'Usage: bash monitoring/health.sh deploy|verify|verify-launch'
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
  jq -es --argjson since "$since" '
    def milliseconds: type=="number" and isfinite and .>=0 and .==floor;
    def healthy:
      .ok==true and (.checks as $checks |
        all("home","rights","answer","badge","visitors","visitorsWWW";
          $checks[.] | .result=="ok" and (.ms | milliseconds)));
    select(length==1) | .[0].events | select(type=="array")
    | [.[].message | select(contains("gee-health ")) | split("gee-health ")[1] | fromjson
      | if has("tick") and .tick==null then empty
        elif (.tick | milliseconds) then select(.tick>=$since)
        else error("Invalid scheduled time") end]
    | group_by(.tick) | .[-2:] | map({tick: .[0].tick, ok: all(.[]; healthy)})
    | select(length==2 and .[1].tick-.[0].tick==300000
        and (now*1000 - .[1].tick | .>=0 and .<390000) and all(.[]; .ok))
  ' "$tmp/logs.json" 2>/dev/null || fail 'Need two recent, healthy scheduled checks five minutes apart.'

  # Match the stack topic format without printing destinations.
  cloud cloudwatch describe-alarms --alarm-names "$stack" |
    jq -es --arg name "$stack" --arg topic "^arn:aws:sns:$region:$account:[a-zA-Z0-9_-]{1,256}\\z" '
      def configured: type=="array" and length>0 and all(.[]; type=="string" and test($topic));
      select(length==1) | .[0].MetricAlarms | select(type=="array" and length==1) | .[0]
      | select(.AlarmName==$name and .StateValue=="OK")
      | {AlarmName, StateValue, actionsEnabled: (.ActionsEnabled==true),
         alarmConfigured: (.AlarmActions | configured), recoveryConfigured: (.OKActions | configured)}
    ' > "$tmp/alarm.json" 2>/dev/null ||
    fail 'CloudWatch has not confirmed a healthy alarm state.'
  cat "$tmp/alarm.json"
  if jq -e '.actionsEnabled and .alarmConfigured and .recoveryConfigured' "$tmp/alarm.json" >/dev/null; then
    echo 'Direct alarm and recovery notifications configured. Delivery unverified.' >&2
  else
    echo 'Direct notifications disabled or incomplete. Delivery unverified.' >&2
    [[ $1 == verify ]] || fail 'Launch verification requires enabled alarm and recovery actions.'
  fi
fi
