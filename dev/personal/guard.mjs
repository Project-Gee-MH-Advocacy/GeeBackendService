import { createHash } from 'node:crypto'
import { lstatSync, readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { isDeepStrictEqual } from 'node:util'

const [, , directory, action, arg, mode] = process.argv
const { GEE_AWS_ACCOUNT: account, GEE_AWS_PROFILE: profile, GEE_SANDBOX: sandbox } = process.env
const region = 'ca-central-1'
const name = `gee-personal-${sandbox}`
const read = file => JSON.parse(readFileSync(join(directory, file), 'utf8'))
function check(condition, message) {
  if (condition) return
  console.error(message)
  process.exit(1)
}

// Only this one file belongs in CloudFormation. Avoid directory uploads, local
// website bundles, SAM build caches and generated roles with default log access.
function buildTemplate() {
  const root = new URL('../', import.meta.url)
  const source = new URL('simulator/index.js', root)
  const input = new URL('template.json', root)
  check(lstatSync(input).isFile() && lstatSync(new URL('simulator/', root)).isDirectory() &&
    lstatSync(source).isFile(), 'Expected regular local simulator files.')
  const template = JSON.parse(readFileSync(input, 'utf8'))
  const spec = template.Resources?.GeeSimulator
  check(typeof template.Description === 'string' && isDeepStrictEqual(template, {
    AWSTemplateFormatVersion: '2010-09-09',
    Transform: 'AWS::Serverless-2016-10-31',
    Description: template.Description,
    Resources: {
      GeeSimulator: {
        Type: 'AWS::Serverless::Function',
        Properties: { CodeUri: 'simulator/', Handler: 'index.handler', Runtime: 'nodejs24.x', Timeout: 5, MemorySize: 128 }
      }
    },
    Outputs: { FunctionArn: { Value: { 'Fn::GetAtt': ['GeeSimulator', 'Arn'] } } }
  }), 'SAM template changed. Review the personal deployment boundary before deploying.')
  delete spec.Properties.CodeUri
  spec.Properties.InlineCode = readFileSync(source, 'utf8')
  spec.Properties.Role = { 'Fn::GetAtt': ['GeeExecutionRole', 'Arn'] }
  template.Resources.GeeExecutionRole = {
    Type: 'AWS::IAM::Role',
    Properties: {
      AssumeRolePolicyDocument: {
        Version: '2012-10-17',
        Statement: [{ Effect: 'Allow', Action: 'sts:AssumeRole', Principal: { Service: 'lambda.amazonaws.com' } }]
      }
    }
  }
  const output = JSON.stringify(template)
  check(Buffer.byteLength(output) <= 51200 && !output.includes('{{resolve:'),
    'The simulator must fit an inline template without dynamic references.')
  writeFileSync(join(directory, 'template.json'), output, { flag: 'wx', mode: 0o600 })
}

function verifyIdentity() {
  const { Account, UserId, Arn } = read('identity')
  const principal = new RegExp(`^arn:aws:(iam::${account}:user/|sts::${account}:assumed-role/).+`)
  check(Account === account && principal.test(Arn) && typeof UserId === 'string' && /^[A-Za-z0-9]+(:|$)/.test(UserId),
    'Expected a dedicated user or assumed role in the designated personal AWS account.')
  // AWS rotates session names. Tag the stable user or role ID plus the local profile.
  const key = [account, UserId.split(':')[0], profile].join('/')
  return createHash('sha256').update(key).digest('hex').slice(0, 24)
}

function verifyStack(owner, operation) {
  const { Stacks } = read('stack')
  const stack = Stacks[0]
  const prefix = `arn:aws:cloudformation:${region}:${account}:stack/${name}/`
  check(Stacks.length === 1 && stack.StackName === name && stack.StackId.startsWith(prefix) &&
    /^[a-f0-9-]{36}$/i.test(stack.StackId.slice(prefix.length)) && !stack.ParentId && !stack.RoleARN,
    'Unexpected CloudFormation stack identity, parent or service role.')
  const tags = Object.fromEntries(stack.Tags.map(tag => [tag.Key, tag.Value]))
  check(tags.GeePurpose === 'local-simulator-v1' && tags.GeeSandbox === sandbox && tags.GeeOwner === owner,
    'Ownership check failed. Use the original profile and sandbox or choose a new name.')
  const allowed = ['CREATE_COMPLETE', 'UPDATE_COMPLETE', 'UPDATE_ROLLBACK_COMPLETE']
  if (operation === 'destroy') allowed.push('ROLLBACK_COMPLETE', 'DELETE_FAILED')
  check(allowed.includes(stack.StackStatus), 'Unexpected stack status. Check CloudFormation before retrying.')
  return stack.StackId
}

function verifyResources(operation) {
  const { StackResourceSummaries: rows } = read('resources')
  const types = new Map([['GeeSimulator', 'AWS::Lambda::Function'], ['GeeExecutionRole', 'AWS::IAM::Role']])
  const { StackStatus, Outputs } = read('stack').Stacks[0]
  const cleanup = operation === 'destroy' && ['ROLLBACK_COMPLETE', 'DELETE_FAILED'].includes(StackStatus)
  for (const { LogicalResourceId: key, ResourceType: type, PhysicalResourceId: id } of rows) {
    check(types.get(key) === type && types.delete(key) && (cleanup && !id || id.startsWith(`${name}-`)),
      'Unexpected stack resources. No changes made.')
  }
  if (cleanup) return ''
  check(types.size === 0, 'Incomplete simulator stack.')
  const physical = rows.find(row => row.LogicalResourceId === 'GeeSimulator').PhysicalResourceId
  const arn = `arn:aws:lambda:${region}:${account}:function:${physical}`
  check(/^[a-zA-Z0-9_-]{1,64}$/.test(physical) && Outputs?.length === 1 &&
    Outputs[0].OutputKey === 'FunctionArn' && Outputs[0].OutputValue === arn,
    'Function output does not match the stack resource.')
  return arn
}

try {
  switch (action) {
    case 'package': buildTemplate(); break
    case 'owner': console.log(verifyIdentity()); break
    case 'stack': console.log(verifyStack(arg, mode)); break
    case 'resources': console.log(verifyResources(arg)); break
    default: check(false, 'Unknown validation command.')
  }
} catch {
  check(false, 'Could not validate the local package or AWS response. Inspect the sandbox before retrying.')
}
