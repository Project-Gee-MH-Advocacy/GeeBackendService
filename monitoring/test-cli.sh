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
      def event($tick; $ok):
        {result:"ok"} as $read |
        (if $mode=="legacy" then {} elif $mode=="missing-www" then {visitors:$read}
         elif $mode=="missing-apex" then {visitorsWWW:$read} else {visitors:$read,visitorsWWW:$read} end) as $checks |
        {message: ("INFO gee-health "+({tick:$tick,ok:$ok,checks:$checks}|tojson)+"\n")};
      ((now|floor)*1000 - (if $mode=="stale" then 450000 else 90000 end)) as $last |
      {events:[event($last - (if $mode=="gap" then 600000 else 300000 end); true),
               event((if $mode=="manual" then null else $last end); $mode!="failed")]}' ;;
  'cloudwatch describe-alarms')
    if [[ ${CASE:-} == alarm ]]; then echo '{"MetricAlarms":[{"StateValue":"ALARM"}]}'
    else echo '{"MetricAlarms":[{"StateValue":"OK"}]}'; fi ;;
  *) exit 2 ;;
esac
STUB
chmod +x aws
export PATH="$tmp:$PATH"
unset GEE_HEALTH_TOPIC CASE ACCOUNT
reject() {
  if bash monitoring/health.sh "$1" >/dev/null 2>&1; then echo "Unexpected success: ${CASE:-account}" >&2; exit 1; fi
}
ACCOUNT=111111111111 reject deploy
[[ $(cat calls) == 'sts get-caller-identity' ]]
bash monitoring/health.sh deploy >/dev/null
CASE=smoke reject deploy
bash monitoring/health.sh verify >/dev/null
for scenario in disabled failed manual stale gap updated legacy missing-www missing-apex alarm; do
  CASE=$scenario reject verify
done
echo 'Health deployment and schedule verification passed with simulated AWS CLI.'
