#!/usr/bin/env bash
set -euo pipefail
umask 077
export LC_ALL=C

fail() { printf '%s\n' "$1" >&2; exit 1; }

here=$(cd "$(dirname "$0")" && pwd -P)
# shellcheck source=env.sh
source "$here/env.sh"
gee_aws_env

command_name=${1-}
case "$#:$command_name" in
  1:plan|1:deploy|1:resolve|1:destroy) ;;
  *) fail 'Usage: stack.sh plan|deploy|resolve|destroy' ;;
esac

slug='^[a-z][a-z0-9]*(-[a-z0-9]+)*$'
profile=${GEE_AWS_PROFILE-}
name=${GEE_SANDBOX-}
[[ $profile == personal-* && ${profile#personal-} =~ $slug && ${#profile} -le 48 ]] ||
  fail 'Set GEE_AWS_PROFILE to a dedicated personal-<name> profile.'
case "$profile" in *prod*|*project*|*gee*) fail 'Shared profiles are forbidden.' ;; esac
[[ $name =~ $slug && ${#name} -le 24 ]] ||
  fail 'GEE_SANDBOX must start with a letter and use 1–24 lowercase letters, digits and single internal hyphens.'
[[ ${GEE_AWS_ACCOUNT-} =~ ^[0-9]{12}$ ]] || fail 'Set GEE_AWS_ACCOUNT to the expected 12-digit personal account ID.'
if [[ -n ${GEE_BLOCKED_ACCOUNTS-} ]]; then
  [[ $GEE_BLOCKED_ACCOUNTS =~ ^[0-9]{12}(,[0-9]{12})*$ ]] || fail 'Invalid GEE_BLOCKED_ACCOUNTS list.'
  [[ ,$GEE_BLOCKED_ACCOUNTS, != *,"$GEE_AWS_ACCOUNT",* ]] || fail 'The requested account is blocked.'
fi

stack="gee-personal-$name"
region=ca-central-1
if [[ $command_name == destroy && ${GEE_CONFIRM_DESTROY-} != "$stack" ]]; then
  fail "Set GEE_CONFIRM_DESTROY=$stack for this delete."
fi
command -v node >/dev/null || fail 'Node.js 24 is required.'
command -v aws >/dev/null || fail 'AWS CLI v2 is required.'
if [[ -n ${GEE_SOURCE:-} ]]; then
  node - "$GEE_SOURCE/server.mjs" <<'CHECK'
const { readFileSync } = require('node:fs')
const source = readFileSync(process.argv[2], 'utf8')
const accounts = source.match(/\b[0-9]{12}\b/g) || []
if (accounts.includes(process.env.GEE_AWS_ACCOUNT)) {
  console.error('The requested AWS account appears in the shared checkout. Use a separate personal account.')
  process.exit(1)
}
CHECK
fi
version=$(aws --version) || fail 'Cannot identify AWS CLI.'
[[ $version == aws-cli/2.* ]] || fail 'AWS CLI v2 is required.'
scratch=$(mktemp -d "${TMPDIR:-/tmp}/gee-personal.XXXXXXXX")
trap 'rm -rf -- "$scratch"' EXIT

aws_call() {
  aws --profile "$profile" --region "$region" --no-cli-pager --output json "$@"
}
guard() { node "$here/guard.mjs" "$scratch" "$@"; }

if [[ $command_name == plan || $command_name == deploy ]]; then
  guard package
fi
aws_call sts get-caller-identity >"$scratch/identity" || fail 'Could not verify the personal AWS identity.'
owner=$(guard owner)

# Only the specific missing-stack error is evidence that creation is safe.
inspect_stack() {
  stack_id=''
  function_arn=''
  if aws_call cloudformation describe-stacks --stack-name "$stack" >"$scratch/stack" 2>"$scratch/error"; then
    stack_id=$(guard stack "$owner" "$command_name")
    aws_call cloudformation list-stack-resources --stack-name "$stack_id" >"$scratch/resources"
    function_arn=$(guard resources "$command_name")
  elif ! grep -Fxq "An error occurred (ValidationError) when calling the DescribeStacks operation: Stack with id $stack does not exist" "$scratch/error"; then
    fail 'Stack lookup failed. Check credentials, region and CloudFormation read access.'
  fi
}
inspect_stack
case "$command_name" in
  plan)
    change=create
    if [[ -n $stack_id ]]; then change=update; fi
    printf 'Read-only plan for %s in %s (%s, account ending %s)\n' "$stack" "$region" "$profile" "${GEE_AWS_ACCOUNT:8}"
    printf 'Would %s a private simulator Lambda and a trust-only IAM role. No public URLs or buckets.\n' "$change"
    ;;
  deploy)
    printf 'Deploying %s in %s (%s, account ending %s)\n' "$stack" "$region" "$profile" "${GEE_AWS_ACCOUNT:8}"
    aws_call cloudformation deploy --stack-name "${stack_id:-$stack}" --template-file "$scratch/template.json" \
      --capabilities CAPABILITY_IAM --no-fail-on-empty-changeset \
      --tags GeePurpose=local-simulator-v1 "GeeSandbox=$name" "GeeOwner=$owner"
    inspect_stack
    [[ -n $function_arn ]] || fail 'Deployment could not be verified. Check CloudFormation before retrying.'
    printf 'Verified %s.\n' "$stack"
    ;;
  resolve)
    [[ -n $function_arn ]] || fail 'Deploy the personal simulator before running it.'
    printf '%s\n' "$function_arn"
    ;;
  destroy)
    if [[ -z $stack_id ]]; then printf '%s is already absent.\n' "$stack"; exit 0; fi
    printf 'Removing %s in %s (%s, account ending %s)\n' "$stack" "$region" "$profile" "${GEE_AWS_ACCOUNT:8}"
    aws_call cloudformation delete-stack --stack-name "$stack_id"
    aws_call cloudformation wait stack-delete-complete --stack-name "$stack_id"
    printf 'Removed %s.\n' "$stack"
    ;;
esac
