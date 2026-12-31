#!/usr/bin/env bash
# Run the real CLI wrapper against an isolated fake AWS executable. No SDK, profile or socket.
set -euo pipefail
umask 077
work=$(mktemp -d "${TMPDIR:-/tmp}/gee-cli-test.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
mkdir "$work/fake aws"
export PATH="$work/fake aws:$PATH" GEE_MOCK="$work"
export GEE_AWS_PROFILE=personal-tester GEE_SANDBOX=local GEE_AWS_ACCOUNT=123456789012
export AWS_ACCESS_KEY_ID=example AWS_SESSION_TOKEN=example AWS_PROFILE=default
unset GEE_CONFIRM_DESTROY GEE_BLOCKED_ACCOUNTS
cat > "$work/fake aws/aws" <<'MOCK'
#!/usr/bin/env bash
set -euo pipefail
[[ -z ${AWS_ACCESS_KEY_ID:-} && -z ${AWS_SESSION_TOKEN:-} && -z ${AWS_PROFILE:-} ]]
[[ $AWS_IGNORE_CONFIGURED_ENDPOINT_URLS == true && $AWS_EC2_METADATA_DISABLED == true ]]
if [[ $1 == --version ]]; then echo aws-cli/2.0.0; exit 0; fi
[[ "$*" == '--profile personal-tester --region ca-central-1 --no-cli-pager --output json '* ]]
shift 7
stack=gee-personal-local
account=123456789012
id="arn:aws:cloudformation:ca-central-1:$account:stack/$stack/00000000-0000-0000-0000-000000000000"
name="$stack-GeeSimulator-EXAMPLE"
case "$1 $2" in
  "sts get-caller-identity")
    echo '{"Account":"123456789012","UserId":"TESTER","Arn":"arn:aws:iam::123456789012:user/Tester"}' ;;
  "cloudformation describe-stacks")
    if [[ ! -f "$GEE_MOCK/owner" ]]; then
      echo "An error occurred (ValidationError) when calling the DescribeStacks operation: Stack with id $stack does not exist" >&2
      exit 254
    fi
    owner=$(cat "$GEE_MOCK/owner")
    echo "{\"Stacks\":[{\"StackName\":\"$stack\",\"StackId\":\"$id\",\"StackStatus\":\"CREATE_COMPLETE\",\"Tags\":[{\"Key\":\"GeePurpose\",\"Value\":\"local-simulator-v1\"},{\"Key\":\"GeeSandbox\",\"Value\":\"local\"},{\"Key\":\"GeeOwner\",\"Value\":\"$owner\"}],\"Outputs\":[{\"OutputKey\":\"FunctionArn\",\"OutputValue\":\"arn:aws:lambda:ca-central-1:$account:function:$name\"}]}]}" ;;
  "cloudformation list-stack-resources")
    [[ $4 == "$id" ]]
    echo "{\"StackResourceSummaries\":[{\"LogicalResourceId\":\"GeeSimulator\",\"PhysicalResourceId\":\"$name\",\"ResourceType\":\"AWS::Lambda::Function\"},{\"LogicalResourceId\":\"GeeExecutionRole\",\"PhysicalResourceId\":\"$stack-GeeExecutionRole-EXAMPLE\",\"ResourceType\":\"AWS::IAM::Role\"}]}" ;;
  "cloudformation deploy")
    [[ $4 == "$stack" || $4 == "$id" ]]
    [[ $5 == --template-file && -f $6 ]]
    cp "$6" "$GEE_MOCK/package.json"
    for arg in "$@"; do
      if [[ "$arg" == GeeOwner=* ]]; then echo "${arg#GeeOwner=}" > "$GEE_MOCK/owner"; fi
    done
    echo deploy >> "$GEE_MOCK/writes" ;;
  "cloudformation delete-stack")
    [[ $4 == "$id" ]]
    rm "$GEE_MOCK/owner"
    echo delete >> "$GEE_MOCK/writes" ;;
  "cloudformation wait") [[ $3 == stack-delete-complete && $5 == "$id" ]] ;;
  *) exit 99 ;;
esac
MOCK
chmod +x "$work/fake aws/aws"
cli() { bash dev/personal/stack.sh "$@"; }
reject() { if "$@" > /dev/null 2>&1; then echo 'Expected a refusal' >&2; exit 1; fi; }
[[ $(command -v aws) == "$work/fake aws/aws" ]]
GEE_AWS_ACCOUNT=000000000000 reject cli deploy
GEE_BLOCKED_ACCOUNTS=123456789012 reject cli deploy
GEE_AWS_PROFILE=default reject cli deploy
GEE_AWS_PROFILE=project-g-prod reject cli deploy
GEE_SANDBOX=../other reject cli deploy
reject cli resolve
cli plan >/dev/null
[[ ! -e $work/writes ]]
cli deploy >/dev/null
cli deploy >/dev/null
[[ $(cli resolve) == arn:aws:lambda:ca-central-1:123456789012:function:gee-personal-local-GeeSimulator-EXAMPLE ]]
node - "$work/package.json" <<'JS'
const assert = require('node:assert/strict')
const spec = require(process.argv[2]).Resources
assert.deepEqual(Object.keys(spec).sort(), ['GeeExecutionRole','GeeSimulator'])
assert.equal(spec.GeeSimulator.Properties.InlineCode, require('fs').readFileSync('dev/simulator/index.js','utf8'))
assert(!spec.GeeSimulator.Properties.CodeUri && !spec.GeeSimulator.Properties.Events)
assert.deepEqual(Object.keys(spec.GeeExecutionRole.Properties), ['AssumeRolePolicyDocument'])
JS
reject cli destroy
cp "$work/owner" "$work/previous"
echo wrong > "$work/owner"
reject cli deploy
GEE_CONFIRM_DESTROY=gee-personal-local reject cli destroy
cp "$work/previous" "$work/owner"
GEE_CONFIRM_DESTROY=gee-personal-local cli destroy >/dev/null
GEE_CONFIRM_DESTROY=gee-personal-local cli destroy >/dev/null
[[ $(cat "$work/writes") == $'deploy\ndeploy\ndelete' ]]
echo 'Personal sandbox checks passed with simulated AWS CLI.'
