'use strict'
const assert = require('node:assert/strict')
const {createHash} = require('node:crypto')
const {execFileSync} = require('node:child_process')
const {readFileSync, readdirSync, lstatSync} = require('node:fs')
const {join} = require('node:path')

const repo = 'Project-Gee-MH-Advocacy/GeeBackendService'
const ref = 'refs/heads/main'
const owner = '375974457'
const workflow = 'Release Project Gee website'
const file = '.github/workflows/website-release.yml'
const hash = input => createHash('sha256').update(input).digest('hex')

// Compute from the two public files, independent of tar/zip transport metadata.
function digest(folder) {
  const names = ['gee-com.html', 'public.zip']
  assert.deepEqual(readdirSync(folder).sort(), names)
  return 'sha256:' + hash(names.map(name => {
    const path = join(folder, name)
    const stat = lstatSync(path)
    assert(stat.isFile() && stat.size > 0 && stat.size <= 8 * 1024 * 1024)
    return hash(readFileSync(path))
  }).join(''))
}

function guard(e, checkout, current) {
  const sha = e.GITHUB_SHA
  assert.match(sha, /^[0-9a-f]{40}$/)
  const expected = {
    GITHUB_REPOSITORY: repo, GITHUB_REPOSITORY_ID: '1520090859',
    GITHUB_REPOSITORY_OWNER_ID: owner, GITHUB_ACTOR_ID: owner,
    GITHUB_WORKFLOW: workflow, GITHUB_WORKFLOW_REF: repo + '/' + file + '@' + ref,
    GITHUB_REF: ref, GITHUB_REF_PROTECTED: 'true',
    GITHUB_EVENT_NAME: 'workflow_dispatch', GITHUB_RUN_ATTEMPT: '1',
    REVIEWED_SHA: sha
  }
  for (const [key,value] of Object.entries(expected)) assert.equal(e[key],value,key)
  assert.equal(checkout,sha,'Checkout differs from reviewed commit')
  assert.equal(current,sha,'Main moved. Review the new commit.')
  assert(e.RELEASE_APPROVAL === '' || e.RELEASE_APPROVAL === 'PUBLISH ' + sha)
}

if (require.main === module) {
  if (process.argv[2] === 'digest') console.log(digest(process.argv[3]))
  else {
    assert.equal(process.argv[2],'guard')
    const read = (cmd,...args) => execFileSync(cmd,args,{encoding:'utf8'}).trim()
    guard(process.env,read('git','rev-parse','HEAD'),
      read('gh','api','--hostname','github.com','repos/'+repo+'/git/ref/heads/main','--jq','.object.sha'))
  }
}
module.exports = {guard, digest}
