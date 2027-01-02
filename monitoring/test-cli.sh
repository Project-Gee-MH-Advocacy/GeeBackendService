#!/usr/bin/env bash
# Run with no AWS access. Stub the approved account only in the disposable copy.
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/monitoring" "$tmp/dev/tests"
cp monitoring/{canary,stack}.cjs "$tmp/monitoring/"
cp dev/tests/health.test.mjs "$tmp/dev/tests/"
pin=$(printf 123456789012 | openssl dgst -sha256 | awk '{print $NF}')
sed "s/^\[\[ \$digest == [0-9a-f]* /[[ \$digest == $pin /" monitoring/health.sh > "$tmp/monitoring/health.sh"
cd "$tmp"
cat > aws <<'STUB'
#!/usr/bin/env bash
set -euo pipefail
[[ $1 == --region && $2 == ca-central-1 && $3 == --output && $4 == json ]]
shift 4
echo "$1 $2" >> calls
case "$1 $2" in
  'sts get-caller-identity') echo "{\"Account\":\"${ACCOUNT:-123456789012}\"}" ;;
  'cloudformation deploy')
    [[ "$*" == *'--stack-name project-gee-com-health '* && "$*" == *'--no-fail-on-empty-changeset'* ]]
    jq -e '.Resources.Schedule.Properties.State=="ENABLED"' "$6" >/dev/null ;;
  'lambda wait') [[ $3 == function-active-v2 ]] ;;
  'scheduler get-schedule')
    node -e 'const s=require("./monitoring/stack.cjs").Resources.Schedule.Properties;
      s.Target.Arn="arn:aws:lambda:ca-central-1:123456789012:function:project-gee-com-health";
      if(process.env.CASE==="disabled") s.State="DISABLED";
      console.log(JSON.stringify(s))' ;;
  'lambda invoke')
    echo '{"ok":true}' > "${!#}"
    if [[ ${CASE:-} == smoke ]]; then echo '{"StatusCode":200,"FunctionError":"Unhandled"}'
    else echo '{"StatusCode":200}'; fi ;;
  'lambda get-function-configuration')
    node -e 'console.log(JSON.stringify(new Date(Date.now()-(process.env.CASE==="updated"?180:3600)*1000)))' ;;
  'logs filter-log-events')
    jq -n --arg mode "${CASE:-}" '
      def report($tick):
        {result:"ok",ms:12} as $read |
        {tick:$tick,ok:true,checks:{home:$read,rights:$read,answer:$read,badge:{result:"ok",ms:0},
          visitors:$read,visitorsWWW:$read}};
      def event: {message: ("INFO gee-health "+tojson+"\n")};
      ((now|floor)*1000 - (if $mode=="stale" then 450000 elif $mode=="future" then -90000 else 90000 end)
        + (if $mode=="fractional-tick" then 0.5 else 0 end)) as $last |
      report($last - (if $mode=="gap" then 600000 else 300000 end)) as $first |
      {events:[
        if $mode=="mixed" then ($first | .checks.answer.result="unready" | event) else empty end,
        ($first | event),
        (report($last) |
          if $mode=="manual" then .tick=null
          elif $mode=="failed" then .ok=false
          elif $mode=="legacy" then del(.checks.home,.checks.rights,.checks.answer,.checks.badge)
          elif ($mode|startswith("missing-")) then del(.checks[$mode[8:]])
          elif $mode=="failed-step" then .checks.rights.result="guide"
          elif $mode=="no-ms" then del(.checks.answer.ms)
          elif $mode=="string-ms" then .checks.home.ms="12"
          elif $mode=="negative-ms" then .checks.visitorsWWW.ms=-1
          elif $mode=="fractional-ms" then .checks.badge.ms=0.5
          else . end | event),
        if $mode=="truncated" then {message:"INFO gee-health {\"tick\":"}
        elif $mode=="string-tick" then ($first | .tick |= tostring | event)
        elif $mode=="retries" then (report(null) | event), ($first | event)
        else empty end
      ]}' ;;
  'cloudwatch describe-alarms')
    [[ $3 == --alarm-names && $4 == project-gee-com-health ]]
    jq -n --arg mode "${CASE:-}" '
      ["arn:aws:sns:ca-central-1:123456789012:fixture-private"] as $actions |
      {AlarmName:"project-gee-com-health",StateValue:"OK",ActionsEnabled:true,
        AlarmActions:$actions,OKActions:$actions} |
      if $mode=="alarm" then .StateValue="ALARM"
      elif $mode=="wrong-name" then .AlarmName="other"
      elif $mode=="disabled-actions" then .ActionsEnabled=false
      elif $mode=="no-actions" then del(.AlarmActions,.OKActions)
      elif $mode=="no-alarm" then .AlarmActions=[]
      elif $mode=="no-recovery" then .OKActions=[]
      elif $mode=="invalid-action" then .OKActions=[" "]
      elif $mode=="other-account" then .AlarmActions=["arn:aws:sns:ca-central-1:111111111111:fixture-private"]
      else . end | {MetricAlarms:[.]}' ;;
  *) exit 2 ;;
esac
STUB
chmod +x aws
export PATH="$tmp:$PATH"
unset GEE_HEALTH_TOPIC CASE ACCOUNT
check() {
  local status=0
  bash monitoring/health.sh "$1" >output 2>&1 || status=$?
  if [[ $status != "$2" ]] || ! grep -Fq "$3" output || grep -q 'fixture-private' output; then
    echo "Unexpected $1 result for ${CASE:-account} (exit $status)" >&2
    exit 1
  fi
}
ACCOUNT=111111111111 check deploy 1 'Unexpected AWS account'
[[ $(cat calls) == 'sts get-caller-identity' ]]
bash monitoring/health.sh deploy >/dev/null
CASE=smoke check deploy 1 'live smoke check failed'
: >calls
CASE=disabled check verify 1 'schedule could not be confirmed'
for scenario in legacy failed manual stale future gap updated fractional-tick string-tick mixed truncated failed-step \
    missing-{home,rights,answer,badge,visitors,visitorsWWW} no-ms string-ms negative-ms fractional-ms; do
  CASE=$scenario check verify 1 'Need two recent'
done
for command in verify verify-launch; do
  CASE=healthy check "$command" 0 'Direct alarm and recovery notifications configured'
  CASE=retries check "$command" 0 'Delivery unverified'
  CASE=alarm check "$command" 1 'healthy alarm'
  CASE=wrong-name check "$command" 1 'healthy alarm'
done
for scenario in disabled-actions no-actions no-alarm no-recovery invalid-action other-account; do
  CASE=$scenario check verify 0 'Direct notifications disabled or incomplete'
  CASE=$scenario check verify-launch 1 'Direct notifications disabled or incomplete'
done
CASE=mixed check verify-launch 1 'Need two recent'
if grep -Eq '^(cloudformation deploy|lambda invoke)$' calls; then echo 'Verification attempted a write' >&2; exit 1; fi
echo 'Health deployment and schedule verification passed with simulated AWS CLI.'
