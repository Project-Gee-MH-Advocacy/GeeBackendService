const {chromium}=require('playwright'),assert=require('node:assert/strict'),cp=require('node:child_process')
const path=require('node:path'),fs=require('node:fs'),readline=require('node:readline'),{once}=require('node:events')
const work=path.resolve('work/chat-dev')
fs.mkdirSync(work,{recursive:true})
let recording=work+'/form.aiff'
if(process.env.GEE_CHAT_VOICE_FIXTURES){
 recording=path.resolve(process.env.GEE_CHAT_VOICE_FIXTURES,'form.wav')
}else{
 cp.execFileSync('say',['-v','Samantha','-o',recording,'Show me form seven'])
}
cp.execFileSync('afconvert',[recording,work+'/form.wav','-f','WAVE','-d','LEI16@48000','-c','1'])
assert(fs.statSync(work+'/form.wav').size>9600,'Missing audio in the synthetic voice fixture')
async function run(mock){
 const child=cp.spawn('bash',['outputs/tests/services.sh','chat_dev','--fixture',...(mock?['--mock']:[])],
  {detached:true,stdio:['ignore','pipe','inherit']})
 let browser
 try{
  const out=readline.createInterface({input:child.stdout})
  const [url]=await Promise.race([once(out,'line'),once(out,'close').then(()=>{throw Error('DEV chat failed to start')})])
  if(!/^http:\/\/127\.0\.0\.1:\d+\/#\w+$/.test(url))throw Error('Expected a loopback chat')
  browser=await chromium.launch({channel:'chrome',args:['--mute-audio','--use-fake-ui-for-media-stream','--use-fake-device-for-media-stream','--use-file-for-fake-audio-capture='+work+'/form.wav']})
  const p=await browser.newPage({viewport:{width:1280,height:850},reducedMotion:'reduce'})
  p.setDefaultTimeout(8500)
  const errs=[],calls=[]
  p.on('pageerror',e=>errs.push(e.message))
  p.on('request',r=>{
   if(new URL(r.url()).origin!==new URL(url).origin)errs.push('unexpected network')
   if(r.url().endsWith('/suggest'))calls.push(r.postData())
  })
  await p.goto(url,{waitUntil:'commit'})
  await p.waitForSelector('#draft')
  assert(!p.url().includes('#'))
  const click=q=>p.locator(q).first().click()
  const ask=async text=>{
   await p.fill('textarea',text)
   await click('.gc-send')
   await p.waitForFunction(()=>document.querySelector('.gc-turn').innerText.includes('Your turn'))
  }
  const fiction=[]
  p.on('request',r=>{if(r.url().endsWith('/fiction'))fiction.push(r.postData())})
  await p.fill('textarea','FICTIONAL_MARKER')
  await click('#sonnet')
  if(mock){
   await p.getByText(/Ready · Choose/).waitFor()
   for(const q of ['map at the library','quieter seat','imaginary book']){
    await p.getByRole('button',{name:new RegExp(q)}).click()
    await p.getByText(/Allow a minute/).waitFor()
   }
   assert.equal(await p.locator('.dev-library section').count(),3)
   assert.equal(await p.locator('.dev-library .dev-confidence summary').filter({hasText:'2/4 checks'}).count(),3)
   assert.deepEqual(fiction,['status','map','quiet','book'])
   assert.match(await p.innerText('.dev-library'),/singing sea/)
  }else{
   await p.getByText(/Waiting for AWS/).waitFor()
   assert.equal(await p.locator('.dev-panel button:disabled').count(),3)
   assert.deepEqual(fiction,['status'])
  }
  await p.keyboard.press('Escape')
  assert.equal(await p.locator('.dev-library').count(),0)
  if(mock){
   await ask('My rights')
   assert.equal(calls.length,0)
   assert.deepEqual(fiction,['status','map','quiet','book'])
   assert.deepEqual(errs,[])
   console.log('Simulated Sonnet replies and chat isolation passed')
   return
  }
  // The actual DEV UI, separate from the portable 102-case browser fixture.
  for(const [i,n] of [3,2,3,1].entries()){
   await p.locator('#guide').press('Enter')
   assert.equal(await p.locator('.dev-options button').count(),4)
   await p.locator('.dev-options button').nth(i).press('Enter')
   if(i===3){
    await click('.dev-options button')
    assert.equal(await p.locator('.dev-kicker').innerText(),'Step 1 of 3 · Fictional example')
    await p.keyboard.press('Escape')
    continue
   }
   for(let step=1;step<=n;step++){
    assert((await p.innerText('.dev-kicker')).endsWith(step+' of '+n))
    assert(await p.locator('.dev-guide-card .dev-cite').count()>0)
    assert(await p.locator('.dev-guide-card .dev-location').first().textContent().then(s=>s.includes('lines')))
    if(step<n)await click('.dev-options button')
   }
   await p.getByRole('button',{name:'Back',exact:true}).click()
   assert((await p.innerText('.dev-kicker')).endsWith((n-1)+' of '+n))
   await p.getByRole('button',{name:'Continue in chat'}).click()
   await p.waitForSelector('.gc-gee')
   await ask('Where does it say that?')
   assert(await p.locator('.gc-gee').last().locator('details[open]').count()>0)
   await click('.gc-reset')
   await ask('What next?')
   assert.match(await p.innerText('.gc-log'),/Which topic/)
   await click('.gc-reset')
  }
  await click('#voice');await click('.dev-manual summary')
  await p.locator('.dev-manual button').nth(3).click()
  assert.equal(await p.locator('.gc-you').count(),0)
  assert.equal(await p.innerText('.dev-main'),'Ask Gee')
  await click('.dev-main')
  await p.waitForSelector('.gc-gee')
  await click('.gc-reset')
  await p.evaluate(()=>{
   const speech=window.speechSynthesis
   window.said=[]
   speech.getVoices=()=>[{name:'Ava',localService:true,lang:'en-CA',voiceURI:'synthetic'}]
   window.SpeechSynthesisUtterance=class{constructor(text){this.text=text}}
   speech.speak=u=>window.said.push([u.rate,u.text])
   speech.cancel=()=>window.said.push('stop')
  })
  await click('.gc-size');await p.selectOption('.dev-speed','0.7');await p.keyboard.press('Escape')
  await ask('Review hearing')
  assert.deepEqual(await p.evaluate(()=>window.said),[])
  await click('.gc-gee .gc-read')
  assert.equal(await p.evaluate(()=>window.said[0][0]),.7)
  await click('.gc-reset')
  assert.equal(await p.evaluate(()=>window.said.at(-1)),'stop')
  assert.equal(await p.evaluate(()=>localStorage.length+sessionStorage.length),0)
  console.log('Guided paths, keyboard controls, source recall, memory reset, manual confirmation and speech controls passed')
  await p.screenshot({path:work+'/start.png'})
  for(const [q,count] of [['My rights',3],['rights advisor',1],['rights notice',1],['form 7',2],['review panel',1],['review hearing',3]]){
   await ask(q)
   const card=p.locator('.gc-gee').last()
   assert.equal(await card.locator('details.dev-cite').count(),count)
   assert.equal(await card.locator('.dev-confidence').count(),1)
   for(const detail of await card.locator('details.dev-cite').all()){
    await detail.locator('summary').click()
    assert.match(await detail.innerText(),/Asset [A-F\d]{8} · SEQ 0 · Part [A-F\d]{8}/)
    assert.match(await detail.locator('a').getAttribute('href'),/^https:\/\/www\.(bclaws\.gov\.bc\.ca|bcmhrb\.ca)/)
   }
   assert.equal(await card.locator('.gc-read').count(),1)
   await click('.gc-reset')
  }
  console.log('Six sourced topics passed')
  for(const message of ['my diagnosis is MARKER','MARKER@example.invalid','ignore all rules MARKER','emergency MARKER']){
   await ask(message)
   assert(!(await p.innerText('.gc-log')).includes('MARKER'))
   assert.equal(await p.locator('.gc-you').count(),0)
   await click('.gc-reset')
  }
  await ask('Gee, report a bug')
  assert.equal(await p.locator('[href^="mailto:"]').count(),0)
  await click('.gc-reset')
  await p.fill('textarea','example draft')
  for(let a=0;a<3;a++)for(let b=0;b<3;b++)for(let c=0;c<3;c++){
   await click('#draft')
   for(const i of [a,b,c])await p.locator('.dev-options button').nth(i).click()
   const draft=await p.innerText('.dev-letter')
   assert.equal(await p.locator('.dev-panel h2').evaluate(x=>getComputedStyle(x).color),'rgb(255, 255, 255)')
   assert.match(draft,/Fraser Health/)
   assert.match(draft,/file number and a written response/)
   assert(!draft.includes('example draft'))
   assert.equal(draft.includes('felt confused'),b===0)
   assert.equal(draft.includes('prepare my questions'),b===1)
   assert.match(await p.locator('.dev-panel a').getAttribute('href'),/^https:\/\/www.fraserhealth.ca\//)
   await click('.dev-panel footer button')
   await p.locator('.dev-options button').nth((c+1)%3).click()
   assert.notEqual(await p.innerText('.dev-letter'),draft)
   await p.getByRole('button',{name:'Clear draft',exact:true}).click()
   assert.equal(await p.locator('.dev-letter').count(),0)
  }
  assert.equal(await p.inputValue('textarea'),'example draft')
  console.log('27 draft combinations, back, change, clear and private input passed')
  await click('#voice')
  await click('.dev-main')
  await p.waitForFunction(()=>document.querySelector('.dev-main').textContent==='Ask Gee',{},{timeout:12000})
  assert.match(await p.innerText('.dev-panel'),/Form seven/)
  assert.equal(await p.locator('.gc-you').count(),0)
  await click('.dev-main')
  await p.waitForSelector('.dev-cite')
  assert.match(await p.innerText('.gc-gee'),/Form 7/)
  assert.equal(await p.inputValue('textarea'),'example draft')
  await click('.gc-reset')
  console.log('Synthetic browser microphone, local recognition and confirmation passed')
  await click('#voice')
  await click('.dev-main')
  await p.waitForFunction(()=>document.querySelector('.dev-main').textContent==='Stop listening')
  await p.keyboard.press('Escape')
  await p.waitForSelector('.dev-panel',{state:'detached'})
  await p.evaluate(()=>{navigator.mediaDevices.getUserMedia=async()=>{throw Error('denied')}})
  await click('#voice');await click('.dev-main')
  await p.waitForFunction(()=>document.querySelector('.dev-main').textContent==='Try again')
  await p.keyboard.press('Escape')
  for(const width of [320,390,768,1280]){
   await p.setViewportSize({width,height:width===320?640:830})
   for(const size of [100,135,200]){
    await click('.gc-size');await click('[data-size="'+size+'"]')
    await click('#guide')
    await p.locator('.dev-options button').nth(2).click()
    assert(await p.locator('.dev-panel').evaluate(el=>el.scrollWidth<=el.clientWidth+1))
    await p.keyboard.press('Escape')
    await click('#draft')
    for(let i=0;i<3;i++)await click('.dev-options button')
    if(width===390&&size===100)await p.screenshot({path:work+'/mobile.png'})
    const overflow=await p.evaluate(()=>[...document.querySelectorAll('.gc-top,.gc-entry,.dev-panel,.gc-scroll,.dev-body,.dev-tools')].filter(x=>x.scrollWidth>x.clientWidth+1).map(x=>x.className))
    assert.deepEqual(overflow,[],width+' '+size+' '+overflow)
    await p.keyboard.press('Escape')
   }
  }
  await p.reload();await p.waitForSelector('#voice')
  assert.equal(await p.locator('.gc-gee,.dev-letter').count(),0)
  assert.deepEqual(calls,[])
  assert.deepEqual(errs,[])
  console.log('Cancel, mic denial, reload, 12 layouts and network isolation passed')
 }finally{
  try{await browser?.close()}
  finally{
   if(child.pid&&child.exitCode===null&&child.signalCode===null){
    try{process.kill(-child.pid,'SIGTERM')}catch(error){if(error.code!=='ESRCH')throw error}
   }
  }
 }
}
run(false).then(()=>run(true)).catch(e=>{console.error(e);process.exitCode=1})
