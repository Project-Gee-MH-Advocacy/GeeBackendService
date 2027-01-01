// The cloud job reads code as data. Never evaluate the application with deployment credentials.
const fs = require('node:fs')
const {execFileSync} = require('node:child_process')
const {createHash} = require('node:crypto')
const assert = require('node:assert/strict')
const stack = 'arn:aws:cloudformation:ca-central-1:436001847949:stack/project-g-dev/0f5354d0-049e-11f2-b384-02ffe4bc9915'
const fn = 'project-g-dev'
const digest = text => createHash('sha256').update(text).digest('hex')
const parse = s => typeof s === 'string' ? JSON.parse(s) : s
// CloudFormation GetTemplate can replace literal non-ASCII characters with '?'.
// JSON escapes preserve the exact handler while keeping the submitted bytes ASCII.
const serialize = body => JSON.stringify(body).replace(/[^\x00-\x7F]/g,
  ch => '\\u' + ch.charCodeAt(0).toString(16).padStart(4,'0'))
function candidate(current, code, expected) {
  assert.equal(digest(code), expected, 'Unverified build')
  const next = structuredClone(current)
  const {Web,Endpoint} = next.Resources
  assert.equal(Web.Type,'AWS::Lambda::Function')
  assert.equal(Web.Properties.FunctionName,fn)
  assert.equal(Web.Properties.Runtime,'nodejs24.x')
  assert.equal(Web.Properties.Handler,'index.handler')
  assert.deepEqual(Object.keys(Web.Properties.Code),['ZipFile'])
  assert.equal(Endpoint.Type,'AWS::Lambda::Url')
  assert.equal(Endpoint.Properties.AuthType,'AWS_IAM')
  assert.equal(typeof Web.Properties.Code.ZipFile,'string')
  Web.Properties.Code.ZipFile = code
  assert(Buffer.byteLength(serialize(next)) <= 51200,'Inline CloudFormation limit exceeded')
  return next
}
function aws(service,operation,...args) {
  const out = execFileSync('aws',[service,operation,'--region','ca-central-1','--output','json','--no-cli-pager',...args],{encoding:'utf8'})
  return out.trim() ? JSON.parse(out) : {}
}
const cf = (op,...args) => aws('cloudformation',op,'--stack-name',stack,...args)
const lambda = op => aws('lambda',op,'--function-name',fn)
const template = () => parse(cf('get-template','--template-stage','Original').TemplateBody)
function deployed() {
  const url = lambda('get-function-url-config')
  assert.equal(url.AuthType,'AWS_IAM')
  assert.match(url.FunctionUrl,/^https:\/\/[a-z0-9]+\.lambda-url\.ca-central-1\.on\.aws\/$/)
  const {Configuration:c,Code} = lambda('get-function')
  assert.equal(c.FunctionName,fn)
  assert.equal(c.State,'Active')
  assert.equal(c.LastUpdateStatus,'Successful')
  const bytes = execFileSync('curl',['--fail','--silent','--proto','=https','--max-time','40','--config','-'],{input:'url = '+JSON.stringify(Code.Location)})
  assert.equal(digest(bytes),Buffer.from(c.CodeSha256,'base64').toString('hex'))
  const dir = fs.mkdtempSync(process.env.RUNNER_TEMP+'/dev-check-')
  try {
    const zip=dir+'/live.zip'
    fs.writeFileSync(zip,bytes,{mode:0o600})
    return {url:url.FunctionUrl,code:execFileSync('unzip',['-p',zip,'index.js'],{encoding:'utf8'})}
  } finally { fs.rmSync(dir,{recursive:true,force:true}) }
}
function smoke(url) {
  const e = process.env
  const cfg = 'user = "'+e.AWS_ACCESS_KEY_ID+':'+e.AWS_SECRET_ACCESS_KEY+'"\nheader = "x-amz-security-token: '+e.AWS_SESSION_TOKEN+'"\n'
  const args = ['--silent','--show-error','--max-time','25','--output','/dev/null','--write-out','%{http_code}',url]
  assert.equal(execFileSync('curl',args,{encoding:'utf8'}),'403')
  assert.equal(execFileSync('curl',[...args,'--aws-sigv4','aws:amz:ca-central-1:lambda','--config','-'],{encoding:'utf8',input:cfg}),'200')
}
function update(body, path) {
  fs.writeFileSync(path,serialize(body),{mode:0o600,flag:'wx'})
  cf('update-stack','--template-body','file://'+path,'--capabilities','CAPABILITY_NAMED_IAM')
  execFileSync('aws',['cloudformation','wait','stack-update-complete','--stack-name',stack,'--region','ca-central-1'],{stdio:'inherit'})
}
function deploy(current, next, io) {
  const recorded = current.Resources.Web.Properties.Code.ZipFile
  const before = io.read().code
  const after = next.Resources.Web.Properties.Code.ZipFile
  // The first deployment stored literal Unicode. GetTemplate reads nine characters
  // as question marks. Trust that specific ZIP only by its independently tested digest.
  // Restore the exact bytes in memory for rollback. Never resubmit unchanged code.
  const legacy = digest(before)==='d7162030b99ad4a0f7f0919f2880d493e7ce3a934426c6825469c857549fd1f3' &&
    recorded===before.replace(/[^\x00-\x7F]/g,'?') && recorded!==before
  assert(legacy || before===recorded,'Deployed code differs from stack template')
  const rollback = candidate(current,before,digest(before))
  io.fresh()
  const changed = before!==after
  if (changed) io.update(next,'candidate')
  try {
    const live = io.read()
    assert.equal(digest(live.code),digest(after))
    assert.equal(digest(io.current()),digest(changed ? after : recorded),'Stack readback mismatch')
    io.smoke(live.url)
  } catch (error) {
    if (changed && io.current()===after) {
      io.update(rollback,'rollback')
      assert.equal(digest(io.read().code),digest(before))
    }
    throw error
  }
  console.log(changed?'DEV updated and verified':'DEV already current and verified',digest(after))
}
module.exports={candidate,deploy,digest,serialize}
if(require.main===module) {
  try {
  const e=process.env
  assert.equal(e.GITHUB_REPOSITORY,'Project-Gee-MH-Advocacy/GeeBackendService')
  assert.equal(e.GITHUB_REPOSITORY_ID,'1520090859')
  assert.equal(e.GITHUB_REPOSITORY_OWNER_ID,'375974457')
  assert.equal(e.GITHUB_REF,'refs/heads/main')
  const state=cf('describe-stacks').Stacks[0]
  assert(!state.RoleARN && ['CREATE_COMPLETE','UPDATE_COMPLETE','UPDATE_ROLLBACK_COMPLETE'].includes(state.StackStatus))
  const original=template()
  const next=candidate(original,JSON.parse(fs.readFileSync('outputs/AWS/Dev.json')).Resources.Web.Properties.Code.ZipFile,e.EXPECTED_DIGEST)
  deploy(original,next,{
    read:deployed,smoke,
    fresh:()=>assert.equal(execFileSync('gh',['api','repos/'+e.GITHUB_REPOSITORY+'/git/ref/heads/main','--jq','.object.sha'],{encoding:'utf8'}).trim(),e.GITHUB_SHA,'Superseded commit'),
    current:()=>template().Resources.Web.Properties.Code.ZipFile,
    update:(body,name)=>update(body,e.RUNNER_TEMP+'/'+name+'.json')
  })
  } catch (error) {
    console.error('DEV verification failed:',error.name,error.status ?? '',error.code ?? '',String(error.stack).match(/deploy[.]cjs:[0-9]+:[0-9]+/)?.[0])
    process.exitCode=1
  }
}
