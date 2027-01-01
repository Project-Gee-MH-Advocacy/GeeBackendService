const {test}=require('node:test')
const a=require('node:assert/strict')
const {plan,release,kinds,queues,fn}=require('./deploy.cjs')
const digest='c'.repeat(64), old='b'.repeat(64)
const t={Resources:{Bucket:{keep:true}}}, configs={}
for(const k of kinds){
  const base={FunctionName:fn(k),Runtime:'java21',Handler:'Pipeline::handleRequest'}
  configs[k]={...base,State:'Active',LastUpdateStatus:'Successful',CodeSha256:Buffer.from(old,'hex').toString('base64'),
    Environment:{Variables:{KIND:k.toLowerCase(),SOURCE_ARN:'arn:aws:sqs:ca-central-1:436001847949:'+queues[k].split('/').pop()}}}
  t.Resources[k]={Type:'AWS::Lambda::Function',Properties:{...base,Role:{'Fn::GetAtt':[k+'Role','Arn']},
    Code:{S3Bucket:{Ref:'Bucket'},S3Key:'build/'+old+'.zip'}}}
}
const next=plan(t,configs,digest,'v2')
test('only four code references change',()=>{
  const expected=structuredClone(t)
  for(const k of kinds){
    const p=expected.Resources[k].Properties
    Object.assign(p.Code,{S3Key:'build/'+digest+'.zip',S3ObjectVersion:'v2'})
  }
  a.deepEqual(next,expected)
})
test('reject runtime or handler drift even if live and deployed values match',()=>{
  for (const key of ['Runtime','Handler']) {
    const before=structuredClone(t), live=structuredClone(configs)
    before.Resources.Text.Properties[key]=live.Text[key]='retired'
    a.throws(()=>plan(before,live,digest,'v'))
  }
})
test('reject wrong target, missing version and digest drift',()=>{
  const x=structuredClone(configs)
  x.Text.FunctionName='other'
  a.throws(()=>plan(t,x,digest,'v'))
  a.throws(()=>plan(t,configs,digest,'null'))
  a.throws(()=>plan(t,{...configs,Audio:{...configs.Audio,CodeSha256:'AAAA'}},digest,'v'))
})
test('no-op still checks live workers',()=>{
  let checked=false
  release(next,next,{template:()=>next,verify(){checked=true}})
  a.ok(checked)
})
test('busy queues and stale runs block changes',()=>{
  for(const field of ['idle','fresh']){
    let writes=0
    a.throws(()=>release(t,next,{template:()=>t,idle(){},fresh(){},[field](){throw Error('blocked')},update(){writes++}}),/blocked/)
    a.equal(writes,0)
  }
})
test('restore only our own failed deployment',()=>{
  for(const drift of [true,false]){
    let live=t
    a.throws(()=>release(t,next,{template:()=>live,idle(){},fresh(){},update(v){live=v},
      verify(){if(drift) live='newer';throw Error('failed smoke')}}),/failed smoke/)
    a.equal(live,drift?'newer':t)
  }
})

test('allow only complete forward changes outside worker inputs',()=>{
  const {unrelated}=require('./deploy.cjs')
  const file={filename:'outputs/AWS/gee-com/site.js'}
  const check=(files,status='ahead')=>unrelated({status,files})
  a.ok(check([file]))
  a.ok(!check([file],'diverged'))
  a.ok(!check(Array(300).fill(file)))
  a.ok(!check([{...file,previous_filename:'outputs/AWS/dev/java/Pipeline.java'}]))
  a.ok(!check([{filename:'outputs/AWS/gee-com/ai/Json.java'}]))
  a.ok(!check([{filename:'.github/workflows/dev-workers.yml'}]))
})
