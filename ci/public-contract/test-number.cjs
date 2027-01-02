// Exercise the production checks using a local Git repository in place of GitHub.
const assert = require('node:assert/strict')
const {execFileSync} = require('node:child_process')
const {number} = require('./number.cjs')

assert.equal(process.env.GIT_ALLOW_PROTOCOL,'file')
const fault=process.argv[2]
const git=(...args)=>execFileSync('git',args,{encoding:'utf8'}).trimEnd()
let parent, tree, commit, checked, raced=false
const stages=[]
function request(method,endpoint,body) {
  assert.notEqual(fault,'no-writes','Unexpected API call')
  if(endpoint==='git/trees') {
    stages.push('tree')
    assert.equal(method,'POST')
    parent=git('rev-parse','FETCH_HEAD')
    assert.equal(body.base_tree,git('rev-parse',parent+'^{tree}'))
    assert.deepEqual(body.tree.map(e=>e.path),
      ['outputs/Gee-Operating-Contract.md','ci/public-contract/edition.json'])
    git('read-tree',body.base_tree)
    for(const entry of body.tree) {
      assert.equal(entry.mode,'100644')
      assert.equal(entry.type,'blob')
      const blob=execFileSync('git',['hash-object','-w','--stdin'],
        {input:entry.content,encoding:'utf8'}).trim()
      git('update-index','--cacheinfo',entry.mode+','+blob+','+entry.path)
    }
    tree=git('write-tree')
    return {sha:fault==='tree' ? body.base_tree : tree}
  }
  if(endpoint==='git/commits') {
    stages.push('commit')
    assert.equal(method,'POST')
    assert.deepEqual(body.parents,[parent])
    assert.equal(body.tree,tree)
    commit=git('commit-tree',tree,'-p',parent,'-m',body.message)
    return {sha:fault==='head' ? parent : commit,
      tree:{sha:fault==='commit' ? parent : tree},parents:fault==='parent' ? [] : [{sha:parent}]}
  }
  if(endpoint==='statuses/'+commit) {
    stages.push('status')
    assert.equal(method,'POST')
    assert.equal(body.context,'Gee / merge tests')
    assert.equal(body.state,'success')
    assert.equal(git('rev-parse',commit+'^'),parent)
    assert.equal(git('rev-parse',commit+'^{tree}'),tree)
    assert.notEqual(git('ls-remote','origin','refs/heads/main').split('\t')[0],commit)
    checked=commit
    return {...body,state:fault==='status' ? 'failure' : body.state}
  }
  stages.push('update')
  assert.equal(method,'PATCH')
  assert.equal(endpoint,'git/refs/heads/main')
  assert.equal(checked,commit)
  assert.deepEqual(body,{sha:checked,force:false})
  if(fault==='denied') throw Error('Ref update denied')
  if(fault==='race' && !raced) {
    raced=true
    const other=git('commit-tree',parent+'^{tree}','-p',parent,'-m','Concurrent change')
    git('push','-q','origin',other+':refs/heads/main')
    throw Error('Main advanced')
  }
  git('push','-q','origin',checked+':refs/heads/main')
  return {object:{sha:checked}}
}
const stop={tree:1,head:2,commit:2,parent:2,status:3,denied:4}[fault]
const steps=['tree','commit','status','update']
if(stop) {
  assert.throws(()=>number(request))
  assert.deepEqual(stages,steps.slice(0,stop))
} else {
  number(request)
  if(fault==='race') assert.deepEqual(stages,steps.concat(steps))
}
