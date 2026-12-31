const lab=require('../AWS/dev/login_lab.cjs')
const {chromium}=require('playwright'),assert=require('node:assert/strict'),crypto=require('node:crypto')
const roles=['Friend or Family Member','Medical Treatment Provider','Retained Legal Counsel']
const answers=Array.from({length:10},(_,i)=>'fictional'+i)
process.env.GEE_LOGIN_TEST='1'
const live=process.argv.includes('--live-dev')
if(live)process.env.GEE_DESK='browser-'+crypto.randomBytes(10).toString('hex')
const inbox=new Map()
const password=()=> 'Aa6!'+crypto.randomBytes(24).toString('hex')
function otp(key){
 let bits=''
 for(const c of key)bits+='ABCDEFGHIJKLMNOPQRSTUVWXYZ234567'.indexOf(c).toString(2).padStart(5,'0')
 const secret=Buffer.from(bits.match(/.{8}/g).map(x=>parseInt(x,2)))
 const t=Buffer.alloc(8)
 t.writeBigUInt64BE(BigInt(Math.floor(Date.now()/30000)))
 const h=crypto.createHmac('sha1',secret).update(t).digest()
 return String((h.readUInt32BE(h[19]&15)&0x7fffffff)%1000000).padStart(6,'0')
}
async function post(p,path,body={},expected=200){
 const response=await p.evaluate(async([path,body])=>{
  const r=await fetch('/'+path,{method:'POST',body:JSON.stringify(body),headers:{'Content-Type':'application/json'}})
  return [r.status,await r.json()]
 },[path,body])
 assert.equal(response[0],expected,path+' '+response[0])
 return response[1]
}
const fill=async(p,values)=>{for(const [k,v] of Object.entries(values))await p.fill('[name='+k+']:visible',v)}
const select=(p,i)=>p.locator('.privateRoles label').nth(i).click()
async function login(p,user,first=true){
 const submit=()=>p.click('#privateLogin button')
 const input=p.locator('#privateLogin [name=value]')
 if(!first||user.role==='admin'){
  await p.goto(user.role==='admin'?'/admin':'/landing')
  if(user.role!=='admin')await select(p,roles.indexOf(user.role))
 }
 await fill(p,{username:user.username,password:first?inbox.get(user.email):user.password})
 await submit()
 if(first){
  await input.fill(user.password)
  await submit()
  user.secret=await p.locator('#privateLogin code').innerText()
 }
 await input.fill(otp(user.secret))
 await submit()
 await p.waitForSelector('#logout')
 const cookie=(await p.context().cookies()).find(x=>x.name==='__Host-gee')
 assert(cookie?.secure&&cookie.httpOnly&&cookie.sameSite==='Strict')
 assert.equal(await p.locator('#access').count(),user.role==='admin'?1:0)
 await p.click('.brand')
 await p.waitForURL('**/landing')
 await p.waitForSelector('#resume')
 await p.reload()
 await p.click('#resume')
 await p.waitForSelector('#logout')
 assert.equal((await post(p,'state')).u.role,user.role)
 console.log(user.role,first?'enrolment, MFA, session restore':'returning MFA','passed')
 return cookie
}
async function test(url,pin){
 const b=await chromium.launch({executablePath:process.env.CI?undefined:'/Applications/Google Chrome.app/Contents/MacOS/Google Chrome',
  args:['--ignore-certificate-errors-spki-list='+pin]})
 try{
  const page=async()=>{
   const p=await b.newPage({baseURL:url})
   p.setDefaultTimeout(14000)
   p.on('pageerror',e=>console.error(e.name,e.message.slice(0,90)))
   p.on('response',r=>{if(r.status()>=400)console.log(new URL(r.url()).pathname,r.status())})
   return p
  }
  const admin=await page(),owner={username:'admin',role:'admin',email:'admin@example.invalid',password:password()}
  await login(admin,owner)
  await admin.click('#access')
  await admin.click('#keys')
  for(const [i,a] of answers.entries())await admin.locator('#keysform [name=answer]').nth(i).fill(a)
  await admin.click('#keysform button')
  await admin.waitForSelector('#invite')
  assert((await post(admin,'access')).configured)
  await admin.click('#close')
  const guest=await page()
  await guest.goto('/landing')
  await guest.fill('#nickname','Fiction')
  await guest.check('[name=rights][value=yes]')
  await guest.check('[name=waiver]')
  await guest.click('#guest button')
  await guest.waitForSelector('#logout')
  assert.equal((await post(guest,'state')).records.length,0)
  await post(guest,'access',{},403)
  await guest.close()
  const ids=[]
  for(const [matter,scope] of [['Medical',roles],['Criminal',[roles[2]]],['Divorce',[roles[0],roles[2]]],['Medical',[]]]){
   const r=await post(admin,'save',{title:'Synthetic '+matter,matters:[matter],category:'Legal Document',created:'2026-12-30',
    description:'Fictional fixture.',reporter:'00000000',people:[],notes:'private note',roles:scope})
   ids.push(r.id)
  }
  let shared
  if(live){
   admin.setDefaultTimeout(35000)
   await admin.click('#batchFiles')
   await admin.setInputFiles('#files',['outputs/tests/fictional/dialogue.mp4','outputs/tests/Fictional-Record.pdf'])
   await admin.click('#batch button')
   await admin.waitForSelector('#speakers',{timeout:180000})
   assert.equal((await post(admin,'state')).records.length,4)
   await admin.waitForFunction(()=>document.querySelector('video')?.readyState>=1)
   await admin.click('#link')
   await admin.fill('#people input','Alex')
   await admin.locator('#speakers select').first().selectOption({index:1})
   await admin.check('[value=Medical]')
   await admin.check('[name=roles][value="Friend or Family Member"]')
   await admin.fill('[name=description]','Fictional scripted conversation.')
   await admin.fill('[name=comment]','Test approval')
   await admin.click('#record .primary')
   await admin.waitForFunction(()=>document.querySelector('.viewer img')?.naturalWidth>0)
   admin.once('dialog',d=>d.accept())
   await admin.click('#reject')
   await admin.waitForSelector('text=No files awaiting review.')
   await admin.click('#close')
   shared=(await post(admin,'state')).records.find(x=>x.title==='dialogue.mp4').id
   assert.equal(shared.length,8)
   console.log('Video transcription, confirmed speaker, approval, PDF preview and rejection passed')
  }
  const members=[]
  for(const [i,role] of roles.entries()){
   const username='fictional'+i,email=username+'@example.invalid',user={username,role,email,password:password()}
   const bar={lsbc:'SYN1234',year:'2018'}
   await admin.click('#access')
   await admin.fill('#invite [name=email]',email)
   await admin.selectOption('#invite [name=role]',role)
   if(i===2)await fill(admin,bar)
   await admin.click('#invite button')
   const code=await admin.locator('#modal code').innerText()
   await admin.click('#close')
   const p=await page()
   await p.goto('/landing')
   await post(p,'state',{},401)
   await post(p,'login',{},403)
   await post(p,'challenge',{email,code,role:roles[(i+1)%3]},400)
   await select(p,i)
   await p.click('#switch')
   await fill(p,{name:'Fictional Tester',email,code})
   await p.click('#go')
   await fill(p,{username,password:inbox.get(email)})
   if(!i){
    for(const [j,a] of answers.entries())await p.locator('[name=answer]').nth(j).fill(j<7?a:'wrong')
    await p.click('#go')
    await p.waitForSelector('#error:not(:empty)')
    await p.locator('[name=answer]').nth(7).fill(answers[7])
   }else if(i===1)await p.check('[name=consent]')
   else await fill(p,bar)
   await p.click('#go')
   await p.waitForSelector('#privateLogin [name=username]')
   await post(p,'challenge',{email,code,role},400)
   const cookie=await login(p,user)
   await post(p,'access',{},403)
   await post(p,'audit',{},403)
   await post(p,'history',{id:ids[3]},404)
   const {records}=await post(p,'state')
   if(live){
    const record=await post(p,'history',{id:shared},i===0?200:404)
    if(i===0){
     assert.equal(record[0].approval,undefined)
     assert.equal(Object.keys(record[0].speakers).length,1)
     assert(record[0].output.turns.length>=2)
    }
   }
   assert.deepEqual(records.filter(r=>r.id!==shared).map(r=>r.id).sort(),[[ids[0],ids[2]],[ids[0]],ids.slice(0,3)][i].sort())
   await p.click('#logout')
   await p.waitForSelector('#adminlogin')
   await p.context().addCookies([cookie])
   await post(p,'state',{},401)
   members.push([p,user])
  }
  console.log('Role scopes, denied admin operations and logout replay passed')
  if(live)await new Promise(r=>setTimeout(r,31000))
  for(const [p,user] of members){
   await login(p,user,false)
   await admin.click('#access')
   admin.once('dialog',d=>d.accept())
   const button=admin.locator('[data-revoke="'+user.email+'"]')
   await button.click()
   await button.waitFor({state:'detached'})
   await admin.click('#close')
   await post(p,'state',{},401)
   await p.reload()
   await p.waitForSelector('#adminlogin')
  }
  const audit=await post(admin,'audit')
  assert(audit.verified&&audit.rows.some(x=>x.action==='Revoke access'))
  assert(!JSON.stringify(audit).includes(owner.password))
  await admin.click('#logout')
  await admin.waitForSelector('#adminlogin')
  await login(admin,owner,false)
  await post(admin,'logout')
  console.log('Immediate revocation, audit integrity and administrator logout passed')
 }finally{await b.close()}
}
lab(({email,password})=>inbox.set(email,password),test,live?undefined:require('node:path').join(__dirname,'login_broker.py')).catch(e=>{console.error(e.name,e.message.split('Call log')[0],e.stack?.split('\n').filter(x=>x.includes('login_integration.cjs')).join('\n'));process.exitCode=1})
