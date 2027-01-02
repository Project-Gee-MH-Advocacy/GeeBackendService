const fs=require('node:fs'),os=require('node:os'),path=require('node:path')
const {fork,execFileSync}=require('node:child_process')
const {once}=require('node:events')
const crypto=require('node:crypto')
module.exports=async function lab(inbox,run,broker='identity_bridge'){
 const root=path.resolve(__dirname,'../..'),dir=fs.mkdtempSync(path.join(os.tmpdir(),'gee-lab-'))
 let child
 try{
  for(const f of ['server.mjs','app.js', 'Gee-Operating-Contract.md','style.css','Project-G.svg','AWS/dev/private.mjs','AWS/dev/fixtures.json','tests/fictional','tests/Fictional-Record.pdf','rights-advisor.jpg','rights-scenes.jpg','rights-phone.jpg','rights-forms.jpg',
    'story-cover.jpg','story-home.jpg','story-wedding.jpg','story-first-night.jpg','story-harbour.jpg','story-flight.jpg','story-mug.jpg','story-care-team.jpg','form-signed.png','form-admission.png'])
   fs.cpSync(path.join(root,f),path.join(dir,f),{recursive:true})
  fs.copyFileSync(path.join(__dirname,'entry.js'),dir+'/entry.js')
  fs.copyFileSync(root+'/AWS/prod/private_form.js',dir+'/private_form.js')
  fs.writeFileSync(dir+'/index.html',fs.readFileSync(root+'/index.html','utf8').replace('defer src=/app.js','type=module src=/entry.js'))
  execFileSync('openssl',['req','-newkey','rsa:2048','-nodes','-x509','-days','1','-keyout','dev.key','-out','dev.crt','-subj','/CN=127.0.0.1'],{cwd:dir,stdio:'ignore'})
  const cert=new crypto.X509Certificate(fs.readFileSync(dir+'/dev.crt'))
  const pin=crypto.createHash('sha256').update(cert.publicKey.export({type:'spki',format:'der'})).digest('base64')
  const env={...process.env,DEV_BROKER:broker,GEE_SERVICES:path.join(root,'tests','services.sh'),GEE_ISOLATED_DEV:'1'}
  env.GEE_DESK=broker==='identity_bridge'?(process.env.GEE_DESK||'preview'):''
  delete env.FILES;delete env.FILE_KEY
  child=fork(dir+'/server.mjs',[],{cwd:dir,env})
  await new Promise((resolve,reject)=>{
   child.on('message',m=>m.ready?resolve():inbox(m))
   child.on('exit',()=>reject(Error('DEV service exited')))
   child.on('error',reject)
  })
  await run('https://127.0.0.1:'+(env.GEE_LOGIN_TEST==='1'?47922:47921),pin)
 }finally{
  try{
   if(child?.connected){
    const exit=once(child,'exit')
    child.disconnect()
    const [code]=await exit
    if(code!==0)throw Error('Check DEV cleanup')
   }
  }finally{fs.rmSync(dir,{force:true,recursive:true})}
 }
}
