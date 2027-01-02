// The last numbered Markdown and its receipt live in the same source commit.
// Never infer an edition from an editable copy in the documentation repository.
const {execFileSync} = require('node:child_process')
const {createHash} = require('node:crypto')
const {mkdtempSync, readFileSync, rmSync} = require('node:fs')
const {tmpdir} = require('node:os')
const {join} = require('node:path')
const assert = require('node:assert/strict')

const file = 'outputs/Gee-Operating-Contract.md'
const receipt = 'ci/public-contract/edition.json'
const git = (...args) => execFileSync('git',args,{encoding:'utf8',maxBuffer:8*1024*1024}).trimEnd()
const hash = text => createHash('sha256').update(text).digest('hex')
function read(rev,path) {
  assert.match(git('ls-tree',rev,'--',path),/^100644 blob /,'Missing or unsafe '+path)
  const bytes = execFileSync('git',['cat-file','blob',rev+':'+path])
  const text = bytes.toString('utf8')
  assert(Buffer.from(text).equals(bytes) && !text.includes('\0'),'Expected UTF-8')
  return text
}
function parse(text) {
  const lines = text.split('\n')
  const end = lines.at(-1)==='' ? lines.length-2 : lines.length-1
  // Older receipts and queued edits carry the version on a separate line.
  const legacy = lines[0]==='# Gee operating contract'
  const index = legacy ? 2 : 0
  const prefix = legacy ? 'v ' : '# Gee Operating Contract v'
  assert(lines[index]?.startsWith(prefix),'Missing contract title or version')
  const version = lines[index].slice(prefix.length)
  assert.match(version,/^(0|[1-9]\d*)\.(0|[1-9]\d*)$/)
  assert(lines.slice(index+1,end).join('').trim(),'Missing contract body')
  assert.equal(lines[end],'**End of Gee operating contract · v '+version+'**')
  function format(label) {
    lines[index]=prefix+label
    lines[end]='**End of Gee operating contract · v '+label+'**'
    return lines.join('\n')
  }
  return {version,body:format(''),format}
}
function verified(rev) {
  const text=read(rev,file)
  const contract=parse(text)
  assert.deepEqual(JSON.parse(read(rev,receipt)),{version:contract.version,sha256:hash(text)},
    'The contract changed before publication. Run numbering again on main.')
  return contract
}
function next(previous,edit) {
  const [major,minor]=previous.version.split('.').map(BigInt)
  const [a,b]=edit.version.split('.').map(BigInt)
  if(a>major || (a===major && b>minor)) return edit // already advanced by the editor
  const version=major+'.'+(minor+(previous.body===edit.body ? 0n : 1n))
  return {...edit,version}
}
function changes(range) {
  return git('log','--first-parent','--reverse','--format=%H',range,'--',file).split('\n').filter(Boolean)
}
function plan(head) {
  const base=git('log','-1','--first-parent','--format=%H',head,'--',receipt)
  assert(base,'Missing publication receipt')
  let versioned=verified(base)
  const pending=changes(base+'..'+head)
  // A push with several commits is one edit. Recover separate intervening
  // changes from first-parent history after queued runs, skips or outages.
  const {GITHUB_EVENT_NAME: event,GITHUB_EVENT_PATH: path}=process.env
  if(event==='push') {
    const {before,after}=JSON.parse(readFileSync(path,'utf8'))
    if([before,after].every(s=>/^[0-9a-f]{40}$/.test(s) && !/^0+$/.test(s))) {
      const batch=new Set(changes(before+'..'+after))
      const grouped=pending.filter(rev=>batch.has(rev))
      if(grouped.length>1) pending.splice(pending.indexOf(grouped[0]),grouped.length-1)
    }
  }
  for(const rev of pending) {
    // An incomplete intermediate edit must never block a later valid fix.
    let edit
    try { edit=parse(read(rev,file)) }
    catch(error) {
      if(rev===pending.at(-1)) throw error
      console.warn('Skipping an invalid intermediate revision',rev)
      continue
    }
    versioned=next(versioned,edit)
  }
  const text=versioned.format(versioned.version)
  return {text,version:versioned.version,sha256:hash(text)}
}
const repository='Project-Gee-MH-Advocacy/GeeBackendService'
function github(method,endpoint,body) {
  const result=execFileSync('gh',['api','--hostname','github.com','--method',method,
    'repos/'+repository+'/'+endpoint,'--input','-'],
    {input:JSON.stringify(body),encoding:'utf8',timeout:30000,maxBuffer:8*1024*1024})
  return JSON.parse(result)
}
function number(request) {
  const dir=mkdtempSync(join(tmpdir(),'gee-edition-'))
  try {
    process.env.GIT_INDEX_FILE=join(dir,'index')
    for(let attempt=0;attempt<4;attempt++) {
      git('fetch','--quiet','--no-tags','origin','refs/heads/main')
      const head=git('rev-parse','FETCH_HEAD')
      const {text,version,sha256}=plan(head)
      const stamp=JSON.stringify({version,sha256},null,2)+'\n'
      if(read(head,file)===text && read(head,receipt)===stamp) {
        console.log('Already numbered v'+version,sha256)
        return
      }
      git('read-tree',head)
      for(const [path,data] of [[file,text],[receipt,stamp]]) {
        const blob=execFileSync('git',['hash-object','-w','--stdin'],{input:data,encoding:'utf8'}).trim()
        git('update-index','--cacheinfo','100644,'+blob+','+path)
      }
      const tree=git('write-tree')
      const paths=git('diff-tree','--no-renames','--name-only','-r',head,tree).split('\n')
      assert(paths.length && paths.every(p=>p===receipt || p===file))
      assert.equal(verified(tree).body,parse(read(head,file)).body,'Numbering changed the contract body')

      // Create unreferenced objects first. Never attest a branch tip or a caller-supplied SHA.
      const created=request('POST','git/trees',{
        base_tree:git('rev-parse',head+'^{tree}'),
        tree:[file,receipt].map(path=>({path,mode:'100644',type:'blob',content:read(tree,path)}))
      })
      assert.equal(created.sha,tree,'Remote tree differs from the checked tree')
      const commit=request('POST','git/commits',{
        message:'Record Gee operating contract v'+version,tree,parents:[head]
      })
      assert.match(commit.sha,/^[0-9a-f]{40}$/)
      assert.notEqual(commit.sha,head)
      assert.equal(commit.tree.sha,tree)
      assert.deepEqual(commit.parents.map(parent=>parent.sha),[head])
      const context='Gee / merge tests'
      const status=request('POST','statuses/'+commit.sha,{
        state:'success',context,description:'Verified contract numbering and receipt only. No code changes.'
      })
      assert.equal(status.context,context)
      assert.equal(status.state,'success')
      let updated
      try { updated=request('PATCH','git/refs/heads/main',{sha:commit.sha,force:false}) }
      catch(error) {
        if(attempt===3 || git('ls-remote','origin','refs/heads/main').split('\t')[0]===head) throw error
        continue // a newer main won the race, re-read and rebuild
      }
      assert.equal(updated.object.sha,commit.sha)
      console.log('Recorded v'+version,commit.sha,sha256)
      return
    }
  } finally { rmSync(dir,{recursive:true,force:true}) }
}
module.exports={number}
if(require.main===module) switch(process.argv[2]) {
  case '--check': console.log('v '+verified(process.argv[3]).version); break
  case '--preview': {
    const previous=verified(git('log','-1','--first-parent','--format=%H','HEAD','--',receipt))
    const edit=next(previous,parse(readFileSync(file,'utf8')))
    console.log('v'+edit.version,hash(edit.format(edit.version)))
    break
  }
  case '--publish':
    assert.equal(process.env.GITHUB_REPOSITORY,repository)
    assert.equal(process.env.GITHUB_REF,'refs/heads/main')
    number(github)
    break
  default: throw new Error('Expected --preview, --check REV or --publish')
}
