const assert = require('node:assert/strict')
const fs = require('node:fs')
const {execFileSync} = require('node:child_process')
const {createHash} = require('node:crypto')
const stack = 'arn:aws:cloudformation:ca-central-1:436001847949:stack/project-g-synthetic-dev/33a1a320-04a6-11f2-8bdc-02569e9287b5'
const bucket = 'project-g-synthetic-dev-436001847949-ca-central-1'
const kms = 'arn:aws:kms:ca-central-1:436001847949:key/a15ca334-2832-415a-86e3-51d7b0038ee2'
const queues = {
  "Text": "https://sqs.ca-central-1.amazonaws.com/436001847949/project-g-synthetic-dev-TextQueue-zm9fZmqOSmTa",
  "Image": "https://sqs.ca-central-1.amazonaws.com/436001847949/project-g-synthetic-dev-ImageQueue-oINYtytM86BD",
  "Audio": "https://sqs.ca-central-1.amazonaws.com/436001847949/project-g-synthetic-dev-AudioQueue-Xmk8M0IJx8YK",
  "Video": "https://sqs.ca-central-1.amazonaws.com/436001847949/project-g-synthetic-dev-VideoQueue-s1Eio21u1uRO"
}
const kinds = Object.keys(queues)
const fn = k => 'project-g-fixture-'+k.toLowerCase()
const hash = bytes => createHash('sha256').update(bytes).digest('hex')
function plan(t, configs, digest, version) {
  assert.match(digest,/^[a-f0-9]{64}$/)
  assert.ok(version && version !== 'null')
  const next = structuredClone(t)
  for (const k of kinds) {
    const r = next.Resources[k], p = r.Properties, c = configs[k]
    assert.equal(r.Type,'AWS::Lambda::Function')
    assert.equal(p.FunctionName,fn(k))
    assert.equal(c.FunctionName,fn(k))
    assert.equal(c.State,'Active')
    assert.equal(c.LastUpdateStatus,'Successful')
    assert.equal(c.Runtime,p.Runtime)
    assert.equal(c.Handler,p.Handler)
    assert.ok(['python3.12:pipeline.handler','java21:Pipeline::handleRequest'].includes(p.Runtime+':'+p.Handler))
    assert.deepEqual(p.Role,{'Fn::GetAtt':[k+'Role','Arn']})
    assert.equal(c.Environment.Variables.KIND,k.toLowerCase())
    assert.equal(c.Environment.Variables.SOURCE_ARN,'arn:aws:sqs:ca-central-1:436001847949:'+queues[k].split('/').pop())
    assert.deepEqual(p.Code.S3Bucket,{Ref:'Bucket'})
    assert.equal(p.Code.S3Key,'build/'+Buffer.from(c.CodeSha256,'base64').toString('hex')+'.zip')
    Object.assign(p,{Runtime:'java21',Handler:'Pipeline::handleRequest'})
    Object.assign(p.Code,{S3Key:'build/'+digest+'.zip',S3ObjectVersion:version})
  }
  return next
}
function release(before, after, io) {
  const changed = !require('node:util').isDeepStrictEqual(before,after)
  if (changed) {
    io.idle()
    io.fresh()
    assert.deepEqual(io.template(),before)
    io.update(after)
  }
  try {
    assert.deepEqual(io.template(),after)
    io.verify()
  } catch (error) {
    if (changed && require('node:util').isDeepStrictEqual(io.template(),after)) {
      console.error('Worker checks failed. Restoring the prior template.')
      io.update(before)
      assert.deepEqual(io.template(),before)
    }
    throw error
  }
  console.log(changed ? 'Worker deployment verified' : 'Unchanged worker deployment verified')
}
function aws(...args) {
  return JSON.parse(execFileSync('aws',[...args,'--region','ca-central-1','--output','json','--no-cli-pager'],{encoding:'utf8',stdio:['ignore','pipe','pipe']})||'{}')
}
const cf = (op,...args) => aws('cloudformation',op,'--stack-name',stack,...args)
function template() {
  const body = cf('get-template','--template-stage','Original').TemplateBody
  return typeof body==='string'?JSON.parse(body):body
}
const config = k => aws('lambda','get-function-configuration','--function-name',fn(k))
function upload(path,digest) {
  const args = ['--bucket',bucket,'--key','build/'+digest+'.zip']
  const checksum = Buffer.from(digest,'hex').toString('base64')
  try {
    aws('s3api','put-object',...args,'--if-none-match','*','--body',path,
      '--server-side-encryption','aws:kms','--ssekms-key-id',kms,'--checksum-sha256',checksum)
  } catch(e) {
    if (!String(e.stderr).includes('PreconditionFailed')) throw e
  }
  const head = aws('s3api','head-object',...args,'--checksum-mode','ENABLED')
  assert.equal(head.ChecksumSHA256,checksum)
  assert.equal(head.SSEKMSKeyId,kms)
  return head.VersionId
}
// Accept concurrent editorial changes only when GitHub proves a complete forward comparison.
function unrelated(diff) {
  const safe = path => ['README.md','AGENTS.md','outputs/AWS/dev/README.md'].includes(path) ||
    (path.startsWith('outputs/AWS/gee-com/') && path !== 'outputs/AWS/gee-com/ai/Json.java')
  return diff.status==='ahead' && diff.files?.length>0 && diff.files.length<300 &&
    diff.files.every(f=>safe(f.filename) && (!f.previous_filename || safe(f.previous_filename)))
}
function main() {
  const e=process.env, dir=e.RUNNER_TEMP, path=dir+'/workers.zip'
  const digest=hash(fs.readFileSync(path))
  assert.equal(digest,e.EXPECTED_DIGEST)
  assert.equal(e.GITHUB_REPOSITORY,'Project-Gee-MH-Advocacy/GeeBackendService')
  assert.equal(e.GITHUB_REPOSITORY_ID,'1520090859')
  assert.equal(e.GITHUB_REPOSITORY_OWNER_ID,'375974457')
  assert.equal(e.GITHUB_REF,'refs/heads/main')
  function fresh() {
    const head=execFileSync('gh',['api','repos/'+e.GITHUB_REPOSITORY+'/git/ref/heads/main','--jq','.object.sha'],{encoding:'utf8'}).trim()
    if (head!==e.GITHUB_SHA) {
      assert.match(head,/^[0-9a-f]{40}$/)
      const changes=execFileSync('gh',['api','repos/'+e.GITHUB_REPOSITORY+'/compare/'+e.GITHUB_SHA+'...'+head,
        '--jq','{status, files:[.files[]|{filename,previous_filename}]}'],{encoding:'utf8'})
      assert.ok(unrelated(JSON.parse(changes)),'Stale worker revision. Rerun on current main.')
    }
    const [live]=cf('describe-stacks').Stacks
    assert.ok(!live.RoleARN && ['UPDATE_COMPLETE','CREATE_COMPLETE','UPDATE_ROLLBACK_COMPLETE'].includes(live.StackStatus))
  }
  fresh()
  const before=template(), configs=Object.fromEntries(kinds.map(k=>[k,config(k)]))
  plan(before,configs,digest,'preflight')
  const version=upload(path,digest)
  const after=plan(before,configs,digest,version)
  release(before,after,{fresh,template,
    idle() {
      for (const url of Object.values(queues)) {
        const attrs=aws('sqs','get-queue-attributes','--queue-url',url,'--attribute-names',
          'ApproximateNumberOfMessages','ApproximateNumberOfMessagesNotVisible','ApproximateNumberOfMessagesDelayed').Attributes
        assert.deepEqual(Object.values(attrs),['0','0','0'],'Worker queue is busy')
      }
    },
    update(t) {
      const file=dir+'/workers-stack.json'
      fs.writeFileSync(file,JSON.stringify(t),{mode:0o600})
      cf('update-stack','--template-body','file://'+file,'--capabilities','CAPABILITY_NAMED_IAM')
      aws('cloudformation','wait','stack-update-complete','--stack-name',stack)
    },
    verify() {
      for (const k of kinds) {
        const c=config(k)
        assert.equal(c.Runtime,'java21')
        assert.equal(c.Handler,'Pipeline::handleRequest')
        assert.equal(c.State,'Active')
        assert.equal(c.LastUpdateStatus,'Successful')
        assert.equal(Buffer.from(c.CodeSha256,'base64').toString('hex'),digest)
        const out=dir+'/'+k+'.json'
        const res=aws('lambda','invoke','--function-name',fn(k),'--cli-binary-format','raw-in-base64-out',
          '--payload','{"deploymentCheck":true}','--cli-read-timeout','105',out)
        assert.equal(res.StatusCode,200)
        assert.ok(!res.FunctionError,k+' invocation failed')
        const report=JSON.parse(fs.readFileSync(out))
        assert.deepEqual(report,{kind:k.toLowerCase(),fixtures:k==='Image'?1:2})
        console.log(k,'verified',report.fixtures,'fixtures',digest)
      }
    }
  })
}
module.exports={unrelated,plan,release,kinds,queues,fn}
if (require.main===module) {
  try { main() } catch (err) {
    console.error('Deployment failed',String(err.stderr || err.message).slice(0,400),err.stack.split('\n').find(x=>x.includes('deploy.cjs:')))
    process.exitCode=1
  }
}
