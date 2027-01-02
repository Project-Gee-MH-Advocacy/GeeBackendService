'use strict'
const assert = require('node:assert/strict')
const {test} = require('node:test')
const fs = require('node:fs')
const {join} = require('node:path')
const {guard,digest} = require('./site-release.cjs')
const sha = 'a'.repeat(40)
const run = {
  GITHUB_SHA:sha, REVIEWED_SHA:sha, GITHUB_REPOSITORY:'Project-Gee-MH-Advocacy/GeeBackendService',
  GITHUB_REPOSITORY_ID:'1520090859', GITHUB_REPOSITORY_OWNER_ID:'375974457',
  GITHUB_ACTOR_ID:'375974457', GITHUB_WORKFLOW:'Release Project Gee website',
  GITHUB_WORKFLOW_REF:'Project-Gee-MH-Advocacy/GeeBackendService/.github/workflows/website-release.yml@refs/heads/main',
  GITHUB_REF:'refs/heads/main', GITHUB_REF_PROTECTED:'true', GITHUB_EVENT_NAME:'workflow_dispatch',
  GITHUB_RUN_ATTEMPT:'1', RELEASE_APPROVAL:''
}
test('only the owner can request the current reviewed main once', () => {
  guard(run,sha,sha)
  guard({...run,RELEASE_APPROVAL:'PUBLISH '+sha},sha,sha)
  for (const key of Object.keys(run)) assert.throws(()=>guard({...run,[key]:'other'},sha,sha))
  assert.throws(()=>guard(run,'other',sha))
  assert.throws(()=>guard(run,sha,'other'))
})
test('reject private extras, links and changed public bytes', t => {
  const folder = fs.mkdtempSync(join(require('node:os').tmpdir(),'site-test-'))
  t.after(()=>fs.rmSync(folder,{recursive:true}))
  const page = join(folder,'gee-com.html'), zip = join(folder,'public.zip')
  fs.writeFileSync(page,'page')
  fs.writeFileSync(zip,'archive')
  const value = digest(folder)
  fs.writeFileSync(page,'changed')
  assert.notEqual(value,digest(folder))
  fs.unlinkSync(page)
  fs.symlinkSync(zip,page)
  assert.throws(()=>digest(folder))
  fs.writeFileSync(join(folder,'private'),'forbidden')
  assert.throws(()=>digest(folder))
})
test('manual website jobs match both trust policies', () => {
  const file = fs.readFileSync('.github/workflows/website-release.yml','utf8')
  assert.match(file,/^name: Release Project Gee website\non:\n  workflow_dispatch:/)
  assert.doesNotMatch(file,/pull_request|workflow_run:|push:|schedule:|secrets: inherit|GeePrivateBackend/)
  assert.equal(file.match(/id-token: write/g).length,3)
  assert.equal(file.match(/node ci\/site-release.cjs guard/g).length,4)
  const build = file.slice(0,file.indexOf('\n  alpha:'))
  assert.match(build,/digest=\$\(node ci\/site-release\.cjs digest[^]*bash ci\/release\.sh rehearse alpha --source website[^]*uses: actions\/upload-artifact/)
  assert.doesNotMatch(build,/id-token: write/)
  for (const [,action] of file.matchAll(/uses: (\S+)/g)) assert.match(action,/@[a-f0-9]{40}$/)
  for (const name of ['stage-stack','production-access']) {
    const policy = fs.readFileSync('ci/'+name+'.yml','utf8')
    for (const claim of [run.GITHUB_WORKFLOW, run.GITHUB_REPOSITORY_ID, run.GITHUB_REPOSITORY_OWNER_ID, run.GITHUB_REF])
      assert(policy.includes(claim))
    assert(!policy.includes('GeePrivateBackend'))
  }
})
