const test = require('node:test')
const assert = require('node:assert/strict')
const {candidate,deploy,digest}=require('./deploy.cjs')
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
    if(concurrent)io.current=()=> 'newer'
    assert.throws(()=>deploy(current,next,io),/smoke/)
    assert.deepEqual(io.writes,concurrent?['candidate']:['candidate','rollback'])
  }
})
