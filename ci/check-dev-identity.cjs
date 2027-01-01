// Run offline in both unprivileged builds. Catch a stale repository identity after a move.
const assert = require('node:assert/strict')
const fs = require('node:fs')
const repo = 'Project-Gee-MH-Advocacy/GeeBackendService'
const id = '1520090859', owner = '375974457'
for (const target of ['web','workers']) {
  const base = 'ci/dev-' + target
  const workflow = fs.readFileSync('.github/workflows/dev-' + target + '.yml','utf8')
  const deploy = fs.readFileSync(base + '/deploy.cjs','utf8')
  const {Statement} = JSON.parse(fs.readFileSync(base + '/trust.json'))
  assert.equal(Statement.length,1)
  const claims = Statement[0].Condition.StringEquals
  const claim = name => claims['token.actions.githubusercontent.com:' + name]
  assert.equal(claim('repository_id'),id)
  assert.equal(claim('repository_owner_id'),owner)
  assert.equal(claim('sub'),'repo:Project-Gee-MH-Advocacy@'+owner+'/GeeBackendService@'+id+':ref:refs/heads/main')
  assert.equal(claim('ref'),'refs/heads/main')
  assert.equal(claim('aud'),'sts.amazonaws.com')
  assert.equal(workflow.split('\n')[0],'name: '+claim('workflow'))
  for (const [key,value] of [['repository_id',id],['repository_owner_id',owner],['ref','refs/heads/main']]) {
    assert.ok(workflow.includes("github."+key+" == '"+value+"'"))
    assert.ok(deploy.includes("assert.equal(e.GITHUB_"+key.toUpperCase()+",'"+value+"')"))
  }
  assert.ok(deploy.includes("assert.equal(e.GITHUB_REPOSITORY,'"+repo+"')"))
  assert.ok(workflow.includes('github.event.repository.private'))
  assert.match(workflow,/on:\n  push:\n    branches: \[main\]/)
  assert.doesNotMatch(workflow,/pull_request|schedule:|1519397221|GeePrivateBackend/)
  assert.ok(workflow.includes('      - ci/check-dev-identity.cjs'))
  assert.ok(workflow.includes('      - ci/dev-'+target+'/**'))
  assert.ok(workflow.includes('      - .github/workflows/dev-'+target+'.yml'))
}
console.log('Both DEV workflows, deployment guards and trust policies agree')
