// Opt-in live public checks. Submit only a fictional nickname. No private sign-in.
const {chromium,firefox,webkit}=require('playwright'),assert=require('node:assert/strict')
async function check(engine,options){
 const b=await engine.launch(options)
 try{
  for(const host of ['gabrielisntcrazy.com','www.gabrielisntcrazy.com']){
   const origin='https://'+host
   const page=await b.newPage({viewport:{width:host.startsWith('www.')?390:1280,height:840}})
   page.setDefaultTimeout(15000)
   let posts=0
   const results=[]
   page.on('response',r=>{if(r.request().method()==='POST'){posts++;results.push(r.status())}})
   await page.goto(origin+'/rights')
   await page.waitForURL(origin+'/landing')
   await page.fill('#nickname','Fiction')
   await page.check('[value=yes]')
   await page.check('[name=waiver]')
   await page.click('button[type=submit]')
   await page.waitForURL(origin+'/rights')
   await page.waitForSelector('#logout')
   assert.deepEqual(results,[303])
   for(let i=0;i<2;i++){
    const result=await page.reload()
    assert.equal(result.request().method(),'GET')
    assert.equal(result.status(),200)
    assert.equal(page.url(),origin+'/rights')
    await page.waitForSelector('#logout')
   }
   await page.goto(origin+'/reflection')
   await page.reload()
   await page.waitForSelector('#logout')
   await page.goBack()
   await page.waitForURL(origin+'/rights')
   await page.click('.brand')
   await page.waitForURL(origin+'/landing')
   await page.reload()
   await page.click('#resume')
   await page.waitForURL(origin+'/rights')
   assert.equal(posts,1)
   await page.click('#logout')
   await page.waitForURL(origin+'/landing')
   await page.reload()
   await page.goto(origin+'/rights')
   await page.waitForURL(origin+'/landing')
   assert.deepEqual(results,[303,303])
   assert.equal(await page.inputValue('#nickname'),'')
   await page.close()
   console.log(engine.name(),host,'entry, repeated GET reload, reflection, Back, home and logout passed')
  }
 }finally{await b.close()}
}
;(async()=>{
 for(const engine of [chromium,firefox,webkit]){
  try{await check(engine,engine===chromium?{channel:'chrome'}:{})}
  catch(e){console.error(engine.name(),e.message.slice(0,280));process.exitCode=1}
 }
})()
