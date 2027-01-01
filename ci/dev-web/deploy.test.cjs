const test = require('node:test')
const assert = require('node:assert/strict')
const {candidate,deploy,digest,serialize}=require('./deploy.cjs')
const current=require('../../outputs/AWS/Dev.json')
const before=current.Resources.Web.Properties.Code.ZipFile
const after=before+'\n'
const next=candidate(current,after,digest(after))
function fake() {
  let code=before
  return {writes:[],fresh(){},smoke(){},read:()=>({code}),current:()=>code,
    update(body,name){this.writes.push(name);code=body.Resources.Web.Properties.Code.ZipFile}}
}
test('Only Web inline code changes',()=>{
  const copy=structuredClone(next)
  copy.Resources.Web.Properties.Code.ZipFile=before
  assert.deepEqual(copy,current)
  const io=fake()
  deploy(current,next,io)
  assert.deepEqual(io.writes,['candidate'])
  deploy(next,next,io)
  assert.deepEqual(io.writes,['candidate'])
})
test('Reject wrong hash, oversized template, public URL or wrong function',()=>{
  assert.throws(()=>candidate(current,after,digest(before)))
  const big='x'.repeat(52000)
  assert.throws(()=>candidate(current,big,digest(big)))
  for(const [key,field,value] of [['Endpoint','AuthType','NONE'],['Web','FunctionName','other']]){
    const copy=structuredClone(current)
    copy.Resources[key].Properties[field]=value
    assert.throws(()=>candidate(copy,after,digest(after)))
  }
})
test('Drift and superseded commits stop before a write',()=>{
  for(const change of [{read:()=>({code:'drift'})},{fresh(){throw Error('stale')}}]){
    const io=Object.assign(fake(),change)
    assert.throws(()=>deploy(current,next,io))
    assert.deepEqual(io.writes,[])
  }
})
test('Smoke failure rolls back only our revision',()=>{
  for(const concurrent of [false,true]){
    const io=fake()
    io.smoke=()=>{throw Error('smoke')}
    if(concurrent)io.smoke=()=>{io.current=()=> 'newer';throw Error('smoke')}
    assert.throws(()=>deploy(current,next,io),/smoke/)
    assert.deepEqual(io.writes,concurrent?['candidate']:['candidate','rollback'])
  }
})

test('ASCII transport round-trips the literal handler and stays below the API limit',()=>{
  const wire=serialize(current)
  assert(!/[^\x00-\x7F]/.test(wire))
  assert.deepEqual(JSON.parse(wire),current)
  assert(Buffer.byteLength(wire)<=51200)
})
test('Legacy template accepts only the verified live bytes and skips an identical update',()=>{
  const lossy=JSON.parse(JSON.stringify(current).replace(/[^\x00-\x7F]/g,'?'))
  const io=fake()
  io.current=()=>lossy.Resources.Web.Properties.Code.ZipFile
  if(digest(before)==='d7162030b99ad4a0f7f0919f2880d493e7ce3a934426c6825469c857549fd1f3'){
    deploy(lossy,current,io)
    assert.deepEqual(io.writes,[])
    const recovery=fake()
    recovery.smoke=()=>{throw Error('smoke')}
    assert.throws(()=>deploy(lossy,next,recovery),/smoke/)
    assert.deepEqual(recovery.writes,['candidate','rollback'])
    assert.equal(recovery.read().code,before)
  }
  const drift=fake()
  drift.read=()=>({code:before+' '})
  assert.throws(()=>deploy(lossy,next,drift),/differs/)
  assert.deepEqual(drift.writes,[])
})
