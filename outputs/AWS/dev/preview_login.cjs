// Manual, isolated DEV preview. No credentials in console output or URLs.
const {chromium}=require('playwright')
const lab=require('./login_lab.cjs')
const messages=[]
let inbox
function receive(m){
 messages.push(m)
 if(inbox&&!inbox.isClosed())void render().catch(()=>{})
}
function render(){
 return inbox.evaluate(rows=>{
  if(location.href!=='about:blank')return
  document.title='Fictional inbox | Project Gee DEV'
  document.body.replaceChildren()
  const heading=document.createElement('h1')
  heading.textContent='Project Gee · DEV inbox'
  const note=document.createElement('p')
  note.textContent='Synthetic accounts only. The administrator username is admin. Copy the temporary password into the sign-in window. Never reuse a real password. Closing the browser ends this test.'
  document.body.append(heading,note)
  for(const {email,password} of rows){
   const name=document.createElement('h2'),value=document.createElement('code')
   name.textContent=email
   value.textContent=password
   document.body.append(name,value)
  }
 },messages)
}
lab(receive,async(url,pin)=>{
 const browser=await chromium.launch({headless:false,channel:'chrome',args:['--ignore-certificate-errors-spki-list='+pin]})
 try{
  inbox=await browser.newPage()
  await inbox.setContent('<!doctype html><meta http-equiv="Content-Security-Policy" content="default-src \'none\'; style-src \'unsafe-inline\'"><style>body{max-width:40rem;margin:10vh auto;color:#10324a;font:18px/1.6 system-ui}h2{font-size:18px;margin-bottom:0}code{color:#006659;overflow-wrap:anywhere}</style><body></body>')
  await render()
  const admin=await browser.newPage()
  await admin.goto(url+'/admin')
  const member=await browser.newPage()
  await member.goto(url+'/landing')
  await admin.bringToFront()
  await new Promise(resolve=>{
   const done=()=>{if([admin,member,inbox].every(p=>p.isClosed()))resolve()}
   for(const p of [admin,member,inbox])p.on('close',done)
   browser.on('disconnected',resolve)
  })
 }finally{await browser.close()}
}).catch(()=>{console.error('DEV preview failed. Check the DEV AWS session, browser and port 47921.');process.exitCode=1})
