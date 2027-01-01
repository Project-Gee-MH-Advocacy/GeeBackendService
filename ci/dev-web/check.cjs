// Run in the unprivileged build job, never with an AWS session.
const fs = require('node:fs')
const vm = require('node:vm')
const assert = require('node:assert/strict')
const { createHash } = require('node:crypto')
const { test } = require('node:test')
const template = JSON.parse(fs.readFileSync('outputs/AWS/Dev.json', 'utf8'))
const { Web, Endpoint } = template.Resources
const code = Web.Properties.Code.ZipFile
const account = '000000000042'
const ctx = { invokedFunctionArn: 'arn:aws:lambda:ca-central-1:' + account + ':function:project-g-dev' }
const handler = {}
class Offline {
  send() { throw Error('A static web request must not contact AWS') }
}
const modules = {
  '@aws-sdk/client-dynamodb': { DynamoDBClient: Offline },
  '@aws-sdk/client-secrets-manager': { SecretsManagerClient: Offline },
  ...Object.fromEntries(['node:crypto','node:sqlite','node:util','node:zlib'].map(id => [id, require(id)]))
}
vm.runInNewContext(code, {
  Buffer, exports: handler, process: { env: {} },
  require(id) { assert(Object.hasOwn(modules,id), id); return modules[id] }
}, { timeout: 5000 })
function request(path, id = account, method = 'GET') {
  return handler.handler({ rawPath: path, headers: {}, requestContext: {
    domainName: 'dev.invalid', http: { method }, authorizer: id ? { iam: { accountId: id } } : {}
  } }, ctx)
}
test('Only the IAM-protected DEV web handler is eligible', () => {
  assert.equal(Web.Properties.FunctionName, 'project-g-dev')
  assert.equal(Web.Properties.Runtime, 'nodejs24.x')
  assert.equal(Web.Properties.Handler, 'index.handler')
  assert.equal(Endpoint.Properties.AuthType, 'AWS_IAM')
  assert.equal(typeof handler.handler, 'function')
})
test('Anonymous and cross-account calls fail', async () => {
  for (const id of [null,'000000000073']) assert.equal((await request('/',id)).statusCode,403)
})
test('Synthetic signed page and admin routes render and unknown paths fail', async () => {
  const root = await request('/')
  assert.equal(root.statusCode,200)
  assert.match(root.body,/<html/i)
  assert.equal((await request('/admin')).body,root.body)
  assert.equal((await request('/absent')).statusCode,404)
  assert.equal((await request('/',account,'POST')).statusCode,400)
})
console.log('Web source SHA-256', createHash('sha256').update(code).digest('hex'))
