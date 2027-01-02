const assert=require('node:assert/strict')
const {chromium}=require('playwright')
const fs=require('node:fs')
const path=require('node:path')
const root=process.argv[2]
;(async()=>{
 assert.deepEqual(fs.readdirSync(root).sort(),['Project-G.svg','index.html','style.css'])
 const browser=await chromium.launch({executablePath:process.env.CI?undefined:'/Applications/Google Chrome.app/Contents/MacOS/Google Chrome'})
 try{
  // Intercept every request. This origin is a local fixture and never goes to the network.
  const demo=await browser.newPage({viewport:{width:320,height:780}})
  const origin='https://gabrielisntcrazy.com'
  const bodies=[],leaks=[]
  let down=false
  await demo.route('**/*',async route=>{
   const r=route.request(),h=await r.allHeaders(),u=r.url()
   if(r.method()==='GET'&&[origin+'/landing',origin+'/style.css',origin+'/Project-G.svg'].includes(u))
    return route.fulfill({path:path.join(root,u.endsWith('/landing')?'index.html':new URL(u).pathname.slice(1))})
   if(u!==origin+'/answer-metrics'||r.method()!=='POST'||h.cookie||h.referer||h.origin!==origin||
      h['x-gee-metrics']!=='1'||!h['content-type']?.startsWith('text/plain'))leaks.push('unexpected request')
   bodies.push(r.postData())
   return down?route.abort():route.fulfill({status:204})
  })
  demo.setDefaultTimeout(5000)
  await demo.context().addCookies([{name:'sample',value:'FictionalMarker42',url:origin}])
  await demo.addInitScript(()=>localStorage.setItem('projectGee.nickname.v1','G'))
  await demo.goto(origin+'/landing#gee-preview')
  assert(await demo.locator('.gp-forget').isVisible())
  const sendButton=demo.getByRole('button',{name:'Send',exact:true})
  assert(await sendButton.isDisabled())
  assert.equal(await sendButton.innerText(),'Send')
  const hint=demo.locator('.gp-compose small')
  const field=demo.locator('.gp-compose textarea')
  assert.equal(await field.getAttribute('placeholder'),'Ask a question\u00a0…')
  const keys=demo.locator('#gp-keys')
  assert.equal(await hint.innerText(),'AI can make mistakes.')
  assert(await sendButton.locator('svg[aria-hidden="true"]').isVisible())
  const previousSize=demo.viewportSize()
  for(const [width,height] of [[1440,874],[1280,720],[961,768],[390,844],[320,568]]){
   await demo.setViewportSize({width,height})
   await demo.waitForFunction(desktop=>document.querySelector('.gp-compose textarea').hasAttribute('aria-keyshortcuts')===desktop,width>900)
   assert(await keys.isVisible())
   assert.equal(await field.getAttribute('aria-describedby'),'gp-keys gp-hint')
   assert.equal(await keys.innerText(),width<=900?'Enter adds a line.':'Enter adds a line. Ctrl + Enter to send.')
   assert.deepEqual(await keys.locator('kbd:visible').allInnerTexts(),width<=900?[]:['Ctrl','Enter'])
   assert(await hint.evaluate(el=>{
    const text=document.createRange()
    text.selectNodeContents(el)
    const box=el.previousElementSibling.getBoundingClientRect()
    return text.getClientRects().length===1&&el.scrollWidth<=el.clientWidth+1&&
      Math.abs(text.getBoundingClientRect().right-box.right)<=1&&el.getBoundingClientRect().top>=box.bottom&&
      parseFloat(getComputedStyle(el).fontSize)<=13
   }),width+'px complete notice on one line')
   assert(await sendButton.evaluate(el=>parseFloat(getComputedStyle(el.parentElement).borderRadius)<=10))
   assert(await field.evaluate((el,lines)=>{
    const style=getComputedStyle(el)
    return el.clientHeight-parseFloat(style.paddingTop)-parseFloat(style.paddingBottom)>=lines*parseFloat(style.lineHeight)
   },height<650?3:height>=820?6:4),'Draft space before typing at '+width)
   const buttons=demo.locator('.gp-options button')
   assert.equal(await buttons.count(),3)
   assert(await demo.locator('.gp-bar').evaluate(bar=>{
    const title=bar.querySelector('b').getBoundingClientRect()
    return title.width>0 && [...bar.querySelectorAll('button')].every(b=>{
     const r=b.getBoundingClientRect()
     return r.top<=title.top && r.bottom>=title.bottom && r.height>=44
    })
   }),width+'px header controls stay on one line')
   for(const button of await buttons.all()){
    await button.scrollIntoViewIfNeeded()
    const box=await button.boundingBox()
    assert(box.y>=0 && box.y+box.height<=height+1 && box.x>=0 && box.x+box.width<=width+1)
    await button.click({trial:true})
   }
   const sendBox=await sendButton.boundingBox()
   assert(sendBox.width>=76 && sendBox.height>=76 && sendBox.x+sendBox.width<=width)
   const plane=await sendButton.locator('svg').boundingBox()
   const label=await sendButton.locator('span').boundingBox()
   assert(plane.width>=32 && plane.height>=32 && plane.y+plane.height<label.y)
   assert(label.y+label.height<=sendBox.y+sendBox.height)
   assert(Math.abs(plane.y+label.y+label.height-2*sendBox.y-sendBox.height)<2)
   for(const item of [plane,label])assert(Math.abs(2*item.x+item.width-2*sendBox.x-sendBox.width)<2)
   const layout=await demo.evaluate(()=>{
    const rect=s=>document.querySelector(s).getBoundingClientRect()
    const area=document.querySelector('.gp-scroll')
    return [area.scrollHeight<=area.clientHeight+1,
     rect('.gp-options').bottom<=rect('.gp-compose').top+1,
     Math.abs(rect('.gp-compose textarea').top+rect('.gp-compose textarea').bottom-rect('.gp-send').top-rect('.gp-send').bottom)<2,
     innerHeight<650 || rect('.gp-options button:last-child').bottom<=innerHeight]
   })
   assert.deepEqual(layout,[true,true,true,true],String(width)+'px '+JSON.stringify(layout))
  }
  await demo.setViewportSize(previousSize)
  await demo.locator('.gp-options button').first().click()
  assert(await sendButton.isEnabled())
  assert.equal(await demo.inputValue('.gp-compose textarea'),await demo.locator('.gp-options button').first().textContent())
  await demo.click('.gp-clear')
  assert(await sendButton.isDisabled())
  await demo.fill('.gp-compose textarea','   ')
  assert(await sendButton.isDisabled())

  await demo.click('.gp-forget')
  await demo.setViewportSize({width:320,height:568})
  await demo.evaluate(()=>window.scrollTo(0,0))
  assert(await sendButton.evaluate(b=>b.getBoundingClientRect().bottom<=innerHeight))
  assert.doesNotMatch(await demo.innerText('.gp-intro'),/prepared answers/i)
  assert.doesNotMatch(await demo.innerText('.gee-preview'),/preview/i)
  assert.doesNotMatch(await demo.locator('.gee-preview').getAttribute('aria-label'),/preview/i)
  for(const width of [1280,320]){
   await demo.setViewportSize({width,height:780})
   await field.fill('')
   const empty=await field.boundingBox()
   assert.equal(await field.evaluate(el=>getComputedStyle(el).backgroundColor),'rgb(255, 255, 255)')
   await field.fill('one\ntwo\nthree\nfour')
   assert(await keys.isHidden())
   assert(await field.evaluate(el=>getComputedStyle(el).outlineStyle==='none' &&
    parseFloat(getComputedStyle(el.parentElement).outlineWidth)>=2),'One focus ring around the composer')
   assert(Math.abs((await field.boundingBox()).height-empty.height)<1)
   await field.fill('one\ntwo\nthree\nfour\nfive')
   const line=await field.evaluate(el=>parseFloat(getComputedStyle(el).lineHeight))
   assert(Math.abs((await field.boundingBox()).height-empty.height-line)<1,'Grow by one line for the fifth')
   assert(await field.evaluate(el=>el.scrollHeight===el.clientHeight))
   await field.press('Enter')
   assert((await field.inputValue()).endsWith('\n'))
   if(width===320){
    await field.press('Control+Enter')
    assert.equal(await field.inputValue(),'one\ntwo\nthree\nfour\nfive\n')
   }
   assert(await field.evaluate(el=>el.scrollHeight>el.clientHeight))
   assert.equal(await demo.innerText('.gp-log'),'')
  }
  const ask=async s=>{
   await demo.fill('.gp-compose textarea',s)
   const metric=origin+'/answer-metrics'
   const counted=!s.trim()?null:down?demo.waitForEvent('requestfailed',r=>r.url()===metric):demo.waitForResponse(metric)
   if(!s.trim())assert(await sendButton.isDisabled())
   else if(demo.viewportSize().width<=900)await sendButton.click()
   else await field.press('Control+Enter')
   await counted
   assert(await sendButton.isDisabled())
   assert.equal(await demo.locator('.gee-preview .practical-picker,.gee-preview select[aria-label="Browse questions by topic"]').count(),0)
   assert.equal(await demo.locator('.gp-log > div > :is(p,h3),.gp-log h3').count(),0)
   assert.equal(await demo.locator('.gp-log .gp-vote').count(),0)
   assert.doesNotMatch(await demo.locator('.gp-log').textContent(),/Rate (this )?answer/i)
  }
  assert.equal(await demo.locator('.gp-share,.gp-stop').count(),0)
  assert(await demo.locator('.gp-stats summary').isVisible())
  await demo.click('.gp-report')
  assert.equal(await demo.locator(':modal').count(),0)
  assert.equal(await demo.locator('.gp-issue input,.gp-issue textarea').count(),0)
  assert(await demo.locator('.gp-issue button').last().isDisabled())
  await demo.keyboard.press('Escape')
  await demo.locator('.gp-issue').waitFor({state:'detached'})
  await demo.click('.gp-report')
  await demo.selectOption('.gp-issue select','b2')
  await demo.locator('.gp-issue button').last().evaluate(b=>{b.click();b.click()})
  await demo.getByText('Report sent. Thank you.',{exact:true}).waitFor()
  await demo.locator('.gp-issue button').click()
  assert.deepEqual(bodies,['b2'])
  const lastTurn=demo.locator('.gp-log>div').last()
  const greetings=[
   'hi;',';Hi','Hi-Gee','(Hi!)','hi: Gee Agent','Ｈｉ；','hi\u200b!','Hi again','👋🏾 👋','“Hello!”','Hi, hi!','Hey! Hello, Gee 👋','hi hi hi',
   'hi','  HELLO, Gee Agent!  ','Hey there','Hi 👋🏽','👋','hi -','hi how are you?',
   'who are you?','Hello,are you there?','Hi Gee, are you online?','Hiya','Good morning',
   'Hii','How’s it going?','What’s your name?','How r u doing today?','Can I ask you something?'
  ]
  const socialTurns=[
   ...greetings.map(s=>[s,/^Hi, I’m Gee 👋 I’m a guide on this device\./]),
   ['thanks',/^You’re welcome!/],['Thanks so much Gee',/^You’re welcome!/],
   ['bye',/^Take care\./],['Thank you, goodbye!',/^Take care\./]
  ]
  for(const [message,expected] of socialTurns){
   await ask(message)
   assert.match(await lastTurn.innerText(),expected)
   assert.equal(await lastTurn.locator('a,details,.gp-check-warning').count(),0)
   assert.equal(await field.inputValue(),'')
  }
  assert.deepEqual(bodies.slice(1),socialTurns.map(()=>'a30007'))
  for(const prompt of ['Hi, what are my rights?','Hey, hello! What are my rights?']){
   await ask(prompt)
   assert.equal(await lastTurn.locator(':scope > div').evaluate(el=>getComputedStyle(el).backgroundColor),'rgb(229, 242, 255)')
   assert.match(await lastTurn.innerText(),/in writing and aloud/)
   assert.match(await lastTurn.locator('.answer-opening').innerText(),/your rights explained/)
   assert.equal(await lastTurn.locator('a[href$="#section34"]').count(),1)
   assert.match(bodies.at(-1),/^a400171+$/)
  }
  const boundaryOffset=bodies.length
  await ask('Hi, can you help me?')
  assert.match(await lastTurn.innerText(),/stay with me while I work out what to ask/)
  assert.equal(await lastTurn.locator('[role=alert]').count(),0)
  await ask('Hello, I need an interpreter')
  assert.match(await lastTurn.innerText(),/arrange an interpreter/)
  // A greeting must not swallow a longer message, reveal a name or reset urgent context.
  for(const question of ['Hi, my name is FictionalMarker42','Hello 👋 what are my rights? My ID is 0000000000','Hi, what is gravity?']){
   await ask(question)
   assert.match(await lastTurn.innerText(),/leave out private details/)
   assert.doesNotMatch(await lastTurn.textContent(),/FictionalMarker42|0000000000|Hi, I’m Gee|in writing and aloud/)
  }
  await ask('Hi, I can’t breathe')
  assert.match(await lastTurn.locator('[role=alert]').innerText(),/call button/)
  await ask('Hi')
  await ask('Hello, can you help me?')
  assert.match(await lastTurn.locator('[role=alert]').innerText(),/call button/)
  await ask('What next?')
  assert.match(await lastTurn.locator('[role=alert]').innerText(),/call button/)
  assert.deepEqual(bodies.slice(boundaryOffset),['a30007','a30007','a21007','a21007','a21007','a30007','a30007','a30007','a30007'])
  for(const prompt of ['Hi, hi! Can you help me?', 'Hey, hello! What next?', 'Hi again, what should I say?',
   'Hi, hi! How do I get help?', 'Hey, hello! Can I get some help?']){
   await ask(prompt)
   assert.match(await lastTurn.locator('[role=alert]').innerText(),/call button/)
   assert.equal(bodies.at(-1),'a30007')
  }
  await demo.click('.gp-clear')
  await ask('Hi, hi! Can you help me?')
  assert.match(await lastTurn.innerText(),/stay with me while I work out what to ask/)
  assert.equal(await lastTurn.locator('[role=alert]').count(),0)
  const jump=demo.getByRole('button',{name:'See questions',exact:true})
  const choices=demo.locator('.gp-options button')
  const inView=el=>{
   const view=el.closest('.gp-scroll').getBoundingClientRect(),box=el.getBoundingClientRect()
   return box.top>=view.top-1 && box.bottom<=view.bottom+1
  }
  for(const [width,height] of [[1280,720],[375,667],[320,568]]){
   await demo.setViewportSize({width,height})
   await demo.click('.gp-clear')
   assert(await jump.isHidden())
   for(const question of ['What are my rights?','How do I request a review hearing?','What can I say?']){
    await ask(question)
    assert(await lastTurn.evaluate(inView),width+'px reply')
    assert(await lastTurn.evaluate(el=>{
     const area=el.closest('.gp-scroll')
     return el.getBoundingClientRect().top-area.getBoundingClientRect().top<=10||
       area.scrollHeight-area.scrollTop<=area.clientHeight+1
    }),width+'px stop at the bottom for short replies')
    assert.equal(await choices.count(),3)
    assert(await choices.evaluateAll(items=>items.every((el,i)=>{
     const box=el.getBoundingClientRect(),first=items[0].getBoundingClientRect()
     return box.height>=44 && box.left===first.left && box.width===first.width &&
      (!i||box.top>=items[i-1].getBoundingClientRect().bottom)
    })),width+'px follow-ups stack in full-width rows')
    for(const choice of await choices.all())assert(await choice.evaluate(inView),width+'px follow-up')
    assert(await demo.locator('.gp-scroll').evaluate(area=>{
     area.scrollTop=area.scrollHeight
     return area.scrollHeight<=area.clientHeight||area.getBoundingClientRect().bottom-area.querySelector('.gp-options').getBoundingClientRect().bottom<=1
    }),'No extra scroll space below follow-ups')
    assert(await jump.isHidden())
   }
  }
  // Opening the checks pushes the questions down. Jump without picking one or losing a draft.
  await field.fill('Keep this draft')
  const more=lastTurn.locator('.gp-sources > summary')
  await more.press('Enter')
  await jump.waitFor()
  await more.press('Enter')
  await jump.waitFor({state:'hidden'})
  await more.press('Enter')
  await jump.press('Enter')
  assert(await choices.first().evaluate(el=>el===document.activeElement))
  assert(await choices.first().evaluate(inView))
  assert.equal(await field.inputValue(),'Keep this draft')
  assert.equal(await demo.locator('.gp-log>div').count(),3)
  await demo.setViewportSize(previousSize)
  const checkedOffset=bodies.length
  await demo.click('.gp-clear')
  await ask('   ')
  await ask('rights advisor')
  const details=demo.locator('.gp-sources').first()
  assert.equal(await details.locator(':scope > summary').innerText(),'📖')
  assert.equal(await details.locator(':scope > summary').getAttribute('aria-label'),'See sources for this answer')
  assert(await details.locator('.fact-checker-confidence').isHidden())
  assert(await details.locator('.gp-confidence').isHidden())
  await details.locator(':scope > summary').press('Enter')
  assert(await details.locator('.fact-checker-confidence').isVisible())
  assert(await details.locator('.gp-confidence').isVisible())
  assert.equal(await details.locator('.fact-checker-grade').innerText(),'HIGH')
  await details.locator(':scope > summary').press('Enter')
  await ask('FictionalMarker42')
  await ask('What can I say?')
  assert(await demo.locator('.gp-scroll').evaluate(el=>el.scrollWidth<=el.clientWidth+1))
  await demo.click('.gp-clear')
  assert.equal(await demo.locator('.gp-vote').count(),0)
  await demo.evaluate(()=>Object.defineProperty(navigator,'globalPrivacyControl',{value:true}))
  await ask('rights advisor')
  down=true
  await ask('FictionalMarker42')
  assert.equal(await demo.locator('.gp-log .gp-confidence').count(),2)
  assert.deepEqual(await demo.locator('.gp-log .fact-checker-grade').allTextContents(),['High','Not scored'])
  assert.deepEqual(await demo.locator('.gp-log .fact-checker-label').allTextContents(),['Answer Quality','Answer Quality'])
  assert(await demo.locator('.gp-sources').last().locator(':scope > summary').isVisible())
  down=false
  await demo.click('.gp-clear')
  await ask('rights advisor')
  await demo.click('.gp-close')
  assert.equal(await demo.evaluate(()=>localStorage.length+sessionStorage.length),0)
  assert.deepEqual(leaks,[])
  assert.deepEqual(bodies.slice(checkedOffset).map(s=>s.slice(0,5)),['a4001','a2100','a3000','a4001','a2100','a4001'])
  await demo.close()
  // Substitute faults only in an intercepted local package. Never send test data.
  const clean=fs.readFileSync(path.join(root,'index.html'),'utf8')
  for(const [needle,broken,code,question='rights advisor'] of [
   ["welcome:['Hi','Hi, I’m Gee","welcome:['Hi','Synthetic incorrect reply",'a3003','hello'],
   ['const k=match(t),a=answers[k]',"const k='form',a=answers[k]",'a4002'],
   ['reply.textContent=!a?', "reply.textContent=true?'Synthetic incorrect reply':!a?",'a4003'],
   ['link.href=url;', "link.href=url.replace('#section34.3','#section25');",'a3004']
  ]){
   assert(clean.includes(needle))
   const bad=await browser.newPage()
   const events=[]
   await bad.route('**/*',route=>{
    const req=route.request(),url=req.url()
    if(url===origin+'/landing')return route.fulfill({contentType:'text/html',body:clean.replaceAll(needle,broken)})
    if(url===origin+'/answer-metrics'){events.push(req.postData());return route.fulfill({status:204})}
    if([origin+'/style.css',origin+'/Project-G.svg'].includes(url))return route.fulfill({path:path.join(root,new URL(url).pathname.slice(1))})
    return route.abort()
   })
   await bad.goto(origin+'/landing#gee-preview')
   await bad.fill('.gp-compose textarea',question)
   const counted=bad.waitForResponse(origin+'/answer-metrics')
   await bad.click('.gp-send')
   await counted
   assert.equal(await bad.locator('.gp-vote').count(),0)
   assert(await bad.locator('.gp-check-warning').isVisible())
   assert.equal(await bad.locator('.gp-log a').count(),0)
   assert.doesNotMatch(await bad.locator('.gp-log').innerText(),/Synthetic incorrect reply|application for a review panel hearing/)
   assert.deepEqual(events.map(s=>s.slice(0,5)),[code])
   await bad.close()
  }
  const page=await browser.newPage()
  const files={'/landing':'index.html','/style.css':'style.css','/Project-G.svg':'Project-G.svg'}
  const unexpected=[]
  await page.route('**/*',r=>{
   const u=new URL(r.request().url())
   if(u.origin==='https://public.invalid'&&files[u.pathname])return r.fulfill({path:path.join(root,files[u.pathname])})
   unexpected.push(u.href);return r.abort()
  })
  await page.goto('https://public.invalid/landing')
  assert.equal(await page.locator('script[src],script:not([nonce]),input[type=password],iframe').count(),0)
  // The archive contains both pages. The handler serves each heading separately.
  assert.equal(await page.locator('.entry-sky h1').innerText(),'Sign in')
  assert.equal(await page.locator('article#reflection h1').innerText(),'The Things We Remember')
  assert.equal(await page.locator('body > header + .entry-info a:visible').count(),4)
  assert.deepEqual(await page.locator('.entry-info a:visible').evaluateAll(links=>links.map(a=>a.getAttribute('href'))),['/rights/why-gee', '/rights/operating-contract', '/rights/data-sources', '/rights/privacy'])
  const aa=page.getByRole('button',{name:'Change text size',exact:true})
  const nickSize=()=>page.locator('#nickname').evaluate(el=>parseFloat(getComputedStyle(el).fontSize))
  const baseNick=await nickSize()
  for(const percent of [125,150,200,100]){
   await aa.click()
   await page.locator('#sizes button[data-size="'+percent+'"]').click()
   assert(Math.abs(await nickSize()-baseNick*percent/100)<0.1)
   assert(await page.locator('#sizes').isHidden())
   assert(await aa.evaluate(el=>el===document.activeElement))
  }
  await aa.click()
  await page.keyboard.press('Escape')
  assert.equal(await aa.getAttribute('aria-expanded'),'false')
  // The reflection owns its reading controls and shares the existing size preference.
  const essay=page.locator('#reflection')
  const essaySize=essay.getByRole('combobox',{name:'Text size'})
  assert.equal(await essay.locator('h1 em').textContent(),'We Remember')
  assert.deepEqual(await essay.locator('nav a').evaluateAll(links=>links.map(a=>a.getAttribute('href'))),['/rights/why-gee','/landing'])
  const essayText=essay.locator('p:not(.reflection-context)').first()
  const baseSize=await essayText.evaluate(p=>parseFloat(getComputedStyle(p).fontSize))
  for(const size of ['135','200','100']){
   await essaySize.selectOption(size)
   assert.equal(await page.evaluate(()=>localStorage.getItem('projectG.textPercent')),size)
   assert(Math.abs(await essayText.evaluate(p=>parseFloat(getComputedStyle(p).fontSize))-baseSize*Number(size)/100)<0.05)
  }
  for(const w of [320,375,390,768,1440]){
   await page.setViewportSize({width:w,height:860})
   assert(await essay.locator('select,nav a').evaluateAll(els=>els.length===3&&els.every(e=>e.offsetHeight>=44&&e.getBoundingClientRect().right<=innerWidth+1)))
  }
  await page.setViewportSize({width:1280,height:720})
  await page.evaluate(()=>{localStorage.removeItem('projectG.textPercent');window.scrollTo(0,0)})
  // Check the dedicated patient form with the same entry boundary as Regional.yml.
  const packed=fs.readFileSync(path.join(root,'index.html'),'utf8')
  // The reflection route omits the sign-in script that normally decorates links.
  const reflectionPage=await browser.newPage()
  await reflectionPage.route('**/*',r=>r.abort())
  const reflection='<article class="reflection"'
  await reflectionPage.setContent(packed.slice(0,packed.indexOf('<!--entry-->'))+packed.slice(packed.indexOf(reflection)))
  const hosting=reflectionPage.locator('header a.hosting')
  assert.equal(await hosting.getAttribute('aria-label'),'Explore Amazon Bedrock (opens in a new tab)')
  assert.equal(await hosting.locator('svg.gee-external').count(),0)
  assert.equal(await reflectionPage.locator('footer a.mac-admin > svg.gee-external[aria-label="Opens in a new tab"]').count(),1)
  await reflectionPage.close()
  const cardStart='<div class="advocacy" id="advocacy">'
  const directPage=packed.split('<!--entry-->')[0]+'<h1>Patient sign-in</h1><form id="auth" method="post" action="/rights" autocomplete="off"><input type="hidden" name="role" value="3">'+packed.slice(packed.indexOf(cardStart))
  const patient=await browser.newPage({viewport:{width:390,height:844}})
  await patient.route('**/*',r=>{
   const url=new URL(r.request().url())
   if(url.origin!=='https://public.invalid'||r.request().method()!=='GET')return r.abort()
   if(/^\/get-help\/?$/.test(url.pathname))return r.fulfill({contentType:'text/html',body:directPage})
   if(files[url.pathname])return r.fulfill({path:path.join(root,files[url.pathname])})
   return r.abort()
  })
  for(const route of ['/get-help','/get-help/']){
   await patient.goto('https://public.invalid'+route)
   assert(await patient.locator('.direct-entry .entry-sky .moon-inlet').isVisible())
   assert.equal(await patient.locator('.entry-sky h1').innerText(),'Patient sign-in')
   assert.equal(await patient.locator('.nickline a').getAttribute('href'),'/rights/privacy')
   assert.equal(await patient.locator('#auth button.primary').innerText(),'Open the rights guide')
   assert(await patient.locator('.official a').evaluate(a=>a.getBoundingClientRect().bottom<=innerHeight))
   assert.equal(await patient.locator('.rights :checked,.waiver :checked').count(),0)
   const disclosure=patient.locator('#auth details')
   const acceptance=patient.locator('#auth [name=waiver]')
   assert(!await disclosure.evaluate(d=>d.open))
   const wording=await disclosure.textContent()
   await patient.fill('#nickname','FictionalBirch')
   await patient.check('.rights [value=yes]')
   assert(await disclosure.evaluate(d=>d.open))
   assert.equal(await disclosure.textContent(),wording)
   assert(!await acceptance.isChecked())
   await patient.click('#auth button.primary')
   assert(await patient.locator('#waiver-error').isVisible())
   assert(await acceptance.evaluate(a=>document.activeElement===a))
   await acceptance.check()
   assert(!await patient.locator('#waiver-error').count())
   assert(await patient.locator('#auth').evaluate(form=>form.checkValidity()))
   await patient.check('[name=rights][value=no]')
   await patient.keyboard.press('Tab')
   assert(await patient.isVisible('.open-pdf:focus'))
   assert(await patient.isHidden('#auth button.primary'))
   await patient.click('.change')
   assert(await patient.isVisible('.waiver'))
   assert(!await acceptance.isChecked())
   assert(!await disclosure.evaluate(d=>d.open))
   assert.equal(await patient.inputValue('#nickname'),'FictionalBirch')
  }
  await patient.close()
  assert.equal(await page.locator('.direct-entry').count(),0)
  assert.equal(await page.locator('#auth button.primary').innerText(),'Continue')
  await page.check('.rights [value=yes]')
  assert(!await page.locator('#auth details').evaluate(d=>d.open))
  await page.locator('#auth').evaluate(f=>f.reset())
  const entryLaunch=page.locator('main.publicHome .login > button.gee-launch')
  assert(await entryLaunch.isVisible())
  assert(await entryLaunch.isEnabled())
  assert.equal(await entryLaunch.locator('.gee-badge').innerText(),'Gee AI')
  const icon='svg.gee-external[role="img"][aria-label="Opens in a new tab"]'
  assert.equal(await entryLaunch.locator('.gee-badge > '+icon).count(),1)
  assert.equal(await page.locator('nav .gee-external,[role="navigation"] .gee-external').count(),0)
  assert.equal(await page.locator('footer a.mac-admin > '+icon).count(),1)
  assert.equal(await page.locator('.guide-strip > '+icon).count(),1)
  assert.equal(await page.locator('.open-pdf > '+icon).count(),1)
  await page.evaluate(()=>{window.open=(...args)=>{window.liveTarget=args}})
  await entryLaunch.click()
  assert.deepEqual(await page.evaluate(()=>window.liveTarget),['https://projectgee.com/#gee','_blank','noopener,noreferrer'])
  assert.equal(await page.locator('.gp-compose').count(),0)
  assert(await page.locator('.entry-sky + form#auth').isVisible())
  await page.evaluate(()=>history.replaceState(null,'','#gee-preview'))
  await entryLaunch.click()
  const handoff=page.locator('.gp-intro a[href="https://projectgee.com/#gee"]')
  assert(await handoff.isVisible())
  assert.equal(await handoff.getAttribute('rel'),'noopener noreferrer')
  for(const prompt of ['I have trouble breathing','What next?','What should I say?','I can barely breathe']){
   await page.fill('.gp-compose textarea',prompt)
   await page.press('.gp-compose textarea','Control+Enter')
   assert.match(await page.locator('.gp-log>div').last().locator('[role=alert]').innerText(),/call button/)
   assert.equal(await page.locator('.gp-options button').count(),1)
  }
  await page.click('.gp-clear')
  await page.fill('.gp-compose textarea','rights advisor')
  await page.locator('.gp-options button').first().click()
  assert.equal(await page.inputValue('.gp-compose textarea'),'rights advisor')
  await page.click('.gp-send')
  assert.doesNotMatch(await page.textContent('.gp-log'),/How do I ask for a rights advisor\?/)
  assert.match(await page.innerText('.gp-log'),/aloud or in writing/)
  const score=page.locator('.gp-log .gp-confidence summary')
  const checks=page.locator('.gp-log .gp-sources > summary')
  assert(await score.isHidden())
  await checks.click()
  assert.equal(await score.innerText(),'Answer checks · 4/4 checks')
  await score.click()
  assert.match(await page.innerText('.gp-confidence'),/cannot tell you whether an answer is true/)
  await page.fill('.gp-compose textarea','Hello Gee')
  await page.click('.gp-send')
  assert.match(await page.locator('.gp-log>div').last().innerText(),/^Hi, I’m Gee 👋/)
  await page.fill('.gp-compose textarea','What can I say?')
  await page.press('.gp-compose textarea','Control+Enter')
  assert.match(await page.locator('.gp-log>div').last().innerText(),/arrange a private meeting with a rights advisor/)
  await checks.last().click()
  assert.equal(await score.last().innerText(),'Answer checks · 3/4 checks')
  await page.fill('.gp-compose textarea','FictionalMarker42')
  await page.press('.gp-compose textarea','Control+Enter')
  await checks.last().click()
  assert.equal(await score.last().innerText(),'Answer checks · 2/4 checks')
  assert(!(await page.innerText('.gp-log')).includes('FictionalMarker42'))
  await page.click('.gp-clear')
  assert.equal(await page.innerText('.gp-log'),'')
  await page.click('.gp-close')
  await page.fill('#nickname','FictionalBirch')
  assert.equal(await page.evaluate(()=>new FormData(document.querySelector('#auth')).get('nickname')),'Guest')
  await page.evaluate(()=>history.replaceState(null,'','#gee-preview'))
  await entryLaunch.click()
  assert.equal(await page.innerText('.gp-intro h1'),'Hi FictionalBirch, I’m Gee!')
  await page.reload()
  assert.equal(await page.inputValue('#nickname'),'FictionalBirch')
  await page.click('.forget-name')
  await page.fill('#nickname','FictionalCedar')
  await page.evaluate(()=>history.replaceState(null,'','#gee-preview'))
  await entryLaunch.click()
  assert.equal(await page.innerText('.gp-intro h1'),'Hi, I’m Gee!')
  await page.reload()
  assert.equal(await page.inputValue('#nickname'),'')
  assert.equal(await page.locator('[name=role]').count(),4)
  assert(await page.isChecked('[name=role][value="3"]'))
  assert(await page.locator('#nickname').isVisible())
  const roles=page.locator('#auth .roleGroups label')
  assert.deepEqual(await roles.locator('b').allTextContents(),['Close Friends and Family of Gabriel','Medical Providers for Gabriel','Retained Legal Counsel for Gabriel','Involuntarily Committed Patient'])
  assert.equal(await page.locator('.roleGroups input:enabled').count(),4)
  assert.equal(await page.locator('.guide-strip + button.gee-launch').count(),1)
  for(let i=0;i<3;i++){
   await page.check('[value=yes]')
   await page.check('[name=waiver]')
   await roles.nth(i).click()
   assert(await roles.nth(i).locator('input').isChecked())
   assert(await page.locator('#auth .unavailable').isVisible())
   assert(await page.locator('#advocacy').isHidden())
   assert(await page.locator('#auth [type=submit]').isDisabled())
   assert.equal(await page.locator('input[type=password]').count(),0)
   assert(!(await page.isChecked('[name=waiver]')))
   await roles.nth(3).click()
  }
  assert(await page.locator('#nickname').isVisible())
  assert(await page.locator('#auth .unavailable').isHidden())
  assert.equal(await page.locator('#auth + .guide-strip').count(),1)
  assert.equal(await page.locator('.guide-strip').getAttribute('href'),await page.locator('.open-pdf').getAttribute('href'))
  await page.check('[value=yes]')
  await page.check('[name=waiver]')
  await page.focus('[value=no]')
  await page.keyboard.press('Space')
  await page.keyboard.press('Tab')
  assert(await page.locator('.open-pdf:focus').isVisible())
  assert(await page.locator('.waiver').isHidden())
  assert(await page.locator('#auth button.primary').isHidden())
  assert(await page.locator('#auth button.primary').isDisabled())
  assert(!(await page.isChecked('[name=waiver]')))
  await page.click('.alternative .change')
  assert.equal(await page.locator('[name=rights]:checked').count(),0)
  assert(await page.locator('.rights:focus').isVisible())
  await page.check('[value=yes]')
  assert(await page.locator('#auth button.primary').isVisible())
  assert(await page.locator('.waiver').isVisible())
  assert(!(await page.isChecked('[name=waiver]')))
  assert(!(await page.locator('#auth').evaluate(f=>f.checkValidity())))
  await page.evaluate(()=>window.scrollTo(0,0))
  assert.equal(await page.locator('.public-story span').count(),0)
  const landingStory=page.locator('main .story-link')
  assert.equal(await landingStory.getAttribute('href'),'/my-story')
  assert.equal(await landingStory.getAttribute('target'),'_blank')
  assert.match(await landingStory.getAttribute('rel'),/noopener/)
  assert.equal(await page.locator('header .mission-link').getAttribute('href'),'/my-story')
  assert(await page.locator('main .official').isHidden())
assert.equal(await page.locator('main #reflection p:not(.reflection-context)').count(),3)
assert.equal(await page.locator('main #reflection .reflection-context').count(),1)
assert.equal(await page.locator('main #reflection nav a[href="/rights/why-gee"]').count(),1)
assert.match(await page.locator('main #reflection').innerText(),/I think about that often as an involuntary patient/)
  assert.equal(await page.locator('header').count(),1)
  assert(await page.locator('footer').isVisible())
  assert((await page.locator('footer').innerText()).includes('Project Gee is a privately funded advocacy organization for involuntarily committed patients in BC | We do not accept donations.'))
  assert(!(await page.locator('footer').innerText()).includes('DO NOT SHARE'))
  assert.equal(await page.locator('main .guide-strip').getAttribute('href').then(h=>new URL(h).hostname),'www2.gov.bc.ca')
  for(const width of [320,390,768,961,1280,1600]){
   await page.setViewportSize({width,height:820})
   const owner=page.locator('footer a.mac-admin')
   assert.equal(await owner.isVisible(),width>960)
   assert(await owner.locator('..').locator('code').isVisible())
   if(width<=960){
    assert.equal(await owner.evaluate(a=>getComputedStyle(a).display),'none')
   }else{
    assert(await owner.isVisible())
    assert.deepEqual(await owner.evaluate(a=>[a.href,a.target,a.rel,a.referrerPolicy,a.offsetHeight>=44&&a.scrollWidth<=a.clientWidth+1]),
      ['http://127.0.0.1:46921/admin#prod-telemetry','_blank','noopener noreferrer','no-referrer',true])
    assert.equal(await owner.innerText(),'Admin Login')
    assert(await owner.evaluate(a=>{
      const block=a.closest('footer').querySelector(':scope > span')
      return Math.abs(block.getBoundingClientRect().right-a.getBoundingClientRect().right)<=1
    }),'Admin Login must align with the footer edge at '+width)
   }
   assert.equal(await owner.locator('svg').count(),1)
   assert.equal(await owner.locator('svg.gee-external[aria-label="Opens in a new tab"]').count(),1)
   assert(await owner.evaluate(el=>getComputedStyle(el).boxShadow==='none' && el.parentElement.querySelector('code').textContent.match(/^v[a-f0-9]{7}$/)!==null))
   assert(await page.locator('main .guide-strip').isVisible())
   const positions=await roles.evaluateAll(labels=>labels.map(x=>x.getBoundingClientRect().toJSON()))
   assert(positions.every(r=>r.height>=44&&r.left>=0&&r.right<=width+1))
   if(width>760)assert(positions.every(r=>Math.abs(r.top-positions[0].top)<2))
   else assert(positions.every((r,i)=>!i||r.top>=positions[i-1].bottom))
   const storyBox=await landingStory.boundingBox()
   assert(storyBox.y+storyBox.height<=positions[0].top)
   assert(positions[3].bottom<=(await page.locator('#nickname').boundingBox()).y)
   assert(await landingStory.isVisible())
   const linkIcon=await landingStory.locator(icon).boundingBox()
   assert(linkIcon && linkIcon.width>=20 && linkIcon.width===linkIcon.height && storyBox.height>=44)
   assert(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth))
   if(width>960){
    const fundingLines=await page.locator('footer>span').evaluate(el=>{
     const range=document.createRange()
     range.selectNodeContents(el.firstChild)
     return range.getClientRects().length
    })
    assert.equal(fundingLines,1,'Funding statement wraps at '+width)

    const widths=await page.locator('.brand,.hosting').evaluateAll(items=>items.map(el=>el.getBoundingClientRect().width))
    assert.equal(widths[0],widths[1])
    const box=await page.locator('.securityText').evaluate(e=>[...e.children].map(l=>{
     if(l.offsetHeight>parseFloat(getComputedStyle(l).lineHeight)+1)throw Error("wrapped badge");const r=document.createRange();r.selectNodeContents(l);return r.getBoundingClientRect().width
    }))
    assert(box[0]<box[1],JSON.stringify(box))
    assert.deepEqual(await page.locator('.securityText > *').allTextContents(),['AI functionality powered by','Amazon Bedrock'])
    assert(await page.locator('.securityText strong').evaluate(el=>el.childElementCount===0&&el.scrollWidth<=el.clientWidth+1))
    assert.equal(await page.locator('.motto').textContent(),'Involuntary Patient Advocacy Organization')
    assert.equal(await page.locator('.wordmark em').evaluate(el=>getComputedStyle(el).fontStyle),'italic')
    assert(await page.locator('.motto').evaluate(el=>el.scrollWidth<=el.clientWidth+1 &&
      el.getBoundingClientRect().bottom<=el.closest('.masthead').getBoundingClientRect().bottom))
   }
   if(!process.env.CI&&width===1280)await page.screenshot({path:'work/public-preview.png',fullPage:true})
  }
  const testStory=await page.evaluate(()=>{
   const article=document.querySelector('#storyPage').content.cloneNode(true)
   document.querySelector('main').replaceChildren(article)
   return !!document.querySelector('main .gee-story')
  })
  assert(testStory)
  const originalStoryViewport=page.viewportSize()
  for(const width of [320,390,768,1440]){
   await page.setViewportSize({width,height:850})
   const opening=await page.locator('main article.gee-story').evaluate(article=>{
    const first=article.querySelector('.essay-opening')
    if(!first)return null
    const second=first.nextElementSibling
    const photo=article.querySelector('figure.story-photo')
    const caption=photo.querySelector('figcaption')
    const type=el=>[getComputedStyle(el).fontSize,getComputedStyle(el).fontWeight,getComputedStyle(el).fontFamily]
    return {
     first:type(first),second:type(second),
     rule:getComputedStyle(second.nextElementSibling).borderLeftWidth,
     width:photo.clientWidth,line:first.clientWidth,
     alignment:getComputedStyle(caption).textAlign
    }
   })
   assert(opening,'The story reader should initialise')
   assert.deepEqual(opening.first,opening.second)
   assert.equal(opening.rule,'2px')
   assert.equal(opening.width,opening.line,'The wedding photo spans the reading column at '+width)
   assert.equal(opening.alignment,'left')
   const times=await page.locator('main #certificate-times').evaluate(el=>{
    const stamps=[...el.querySelectorAll('time')]
    const sizes=stamps.map(t=>parseFloat(getComputedStyle(t).fontSize))
    const dots=el.querySelector('.interval').getBoundingClientRect()
    return {
     labels:stamps.map(t=>t.innerText),sizes,
     aligned:stamps.every((stamp,i)=>{
      const rect=stamp.getBoundingClientRect()
      return Math.abs((rect.left+rect.right)/2-(i?dots.right:dots.left))<1
     }),
     colors:stamps.map(t=>getComputedStyle(t).color),
     account:getComputedStyle(el.querySelector('.time-note')).backgroundColor
    }
   })
   assert.deepEqual(times.labels,['9:00 PM','9:06 PM'])
   assert.equal(times.colors[0],times.colors[1])
   assert(times.aligned&&times.sizes.every(n=>n>=24),'Compare both times at '+width)
   assert.equal(times.account,'rgb(237, 246, 242)')
   assert.equal(await page.locator('main .gee-story .form-pair figure img').count(),2)
   assert.equal(await page.locator('main .gee-story .form-pair button, main .gee-story #excerptDialog').count(),0)
   assert(await page.locator('main .gee-story').evaluate(article=>{
    const lines=[...article.querySelectorAll('.story-question em')].filter(el=>['Dee.','G became Gee.'].includes(el.textContent))
    return lines.length===2 && getComputedStyle(lines[0]).fontSize===getComputedStyle(lines[1]).fontSize
   }),'Dee and Gee should have the same emphasis')
   const mug=page.locator('main .signature + .story-postscript')
   assert.match(await mug.innerText(),/Wifey for Lifey/)
   assert.equal(await mug.locator('figcaption').innerText(),'This is the desk where she used to sit.')
   assert(await mug.evaluate(el=>{
    const blocks=[...el.querySelectorAll('h3,figure,p')].map(n=>n.getBoundingClientRect())
    return blocks.length===6 && blocks.every((box,i)=>!i || box.top>=blocks[i-1].bottom-1)
   }),'Keep the heading and paragraphs stacked at '+width+'px')
   assert(await mug.locator('img').evaluate(async img=>{
    await img.decode()
    const box=img.getBoundingClientRect()
    return img.naturalWidth===960 && img.naturalHeight===720 && box.width>0 && box.left>=0 && box.right<=innerWidth
   }),'Show the mug in the postscript at '+width+'px')
   const signoff=page.locator('main .signature')
   assert.deepEqual((await signoff.innerText()).trim().split(/\n+/),[
    'Gabriel Xu Henderson','Founder of Project Gee',
    'I’m an involuntary patient, too. I built Project Gee to help you find the words when it’s hardest to speak up.'
   ])
   assert(await signoff.evaluate(el=>el.scrollWidth<=el.clientWidth+1))
   const signatureWidth=await signoff.locator('.signed-name').evaluate(el=>el.getBoundingClientRect().width)
   assert.equal(signatureWidth,width<=760?266:310,'Match the pledge signature width at '+width+'px')
   const levelInk=await signoff.locator('svg path').last().evaluate(path=>{
    const matrix=path.getScreenCTM()
    const start=path.getPointAtLength(0).matrixTransform(matrix)
    const end=path.getPointAtLength(path.getTotalLength()).matrixTransform(matrix)
    return Math.abs(matrix.b)<0.0001 && Math.abs(start.y-end.y)<0.25
   })
   assert(levelInk,'The signature and underline must be level at '+width+'px')
   const pen=await page.locator('main .signature .signed-name path').first().evaluate(path=>{
    const style=getComputedStyle(path)
    return [style.stroke,parseFloat(style.strokeWidth)]
   })
   assert.deepEqual(pen,['rgb(0, 72, 63)',2.65],'My Story signature should match the Project Gee pledge at '+width+'px')
  }
  await page.setViewportSize(originalStoryViewport)
  assert.equal(await page.locator('main .founder-contact').evaluate(el=>[...el.closest("article").querySelectorAll('h2')].at(-1).textContent),'My commitment to you')
  assert.equal(await page.locator('main .story-contact + .story-share').count(),1)
  assert.equal(await page.locator('main .story-share h3').innerText(),'Help us spread the word.')
  const storyMail=page.locator('main .signature + .story-postscript + .story-contact .appeal-contact a')
  assert.equal(await storyMail.getAttribute('href'),'mailto:icareaboutyou@projectgee.com')
  assert.equal(await page.locator('main .gee-story a[href^="mailto:"]').count(),1)
  assert.equal(await page.locator('main .story-contact .email-privacy').isVisible(),true)
  assert.equal(await page.locator('main .signature ~ h2').count(),0)
  assert.equal(await page.locator('main details.story-funding').count(),0)
  assert(await page.locator('main .story-funding p').first().isVisible())
  assert.match(await page.locator('main .story-funding').innerText(),/privately funded by its founder/)
  assert.match(await page.locator('main .gee-story').innerText(),/almost all sense of agency, almost all sovereignty over my own life/)
  assert.equal(await page.locator('main .share-visits strong').evaluate(el=>getComputedStyle(el).display),'inline')
  assert.equal(await page.locator('main .story-share button').evaluate(button=>{
   const range=document.createRange()
   range.selectNodeContents(button.lastChild)
   const label=range.getBoundingClientRect(),box=button.getBoundingClientRect()
   return label.height<=24&&label.left>=box.left&&label.right<=box.right
  }),true,'Keep the copy label on one line in the button')
  assert.match(await page.locator('footer').innerText(),/We do not accept donations/)
  assert.equal(await page.locator('footer .crisis-help a').count(),2)
  for(const width of [320,390,960,961,1280,1440,1600]){
   await page.setViewportSize({width,height:820})
   const masthead=page.locator('header.masthead')
   const brand=masthead.locator('.brand')
   assert(await brand.isVisible())
   assert((await brand.boundingBox()).height>=44,'Brand tap area at '+width)
   assert.equal((await masthead.boundingBox()).height,width>960?61:46,'Total story banner height at '+width)
   const padding=await masthead.evaluate(el=>[getComputedStyle(el).paddingTop,getComputedStyle(el).paddingBottom])
   assert.deepEqual(padding,Array(2).fill(width>960?'8px':'9px'),'Story banner padding at '+width)
   assert.equal(await page.locator('.story-home').count(),0)
   assert.equal(await page.locator('.hosting').isVisible(),width>960)
   assert(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth))
  }
  // The handler adds the existing sign-out form only for an authenticated reader.
  assert.equal(await page.locator('.story-exit').count(),0)
  assert.equal(await page.locator('.essay-tools a').getAttribute('href'),'/landing')
  const storyPDF=await page.locator('article.gee-story p.official a').getAttribute('href')
  await page.reload()
  await page.evaluate(()=>{
   document.getElementById('nav').innerHTML='<form method="post" action="/rights"><button id="logout" name="action" value="logout">Sign out</button></form>'
   document.querySelector('main').replaceChildren(document.getElementById('storyPage').content.cloneNode(true))
  })
  await page.locator('.story-exit').waitFor()
  assert.equal(await page.locator('article.gee-story p.official a').getAttribute('href'),storyPDF)
  assert.equal(await page.locator('article.gee-story p.official a').innerText(),'Official B.C. rights guide (PDF)')
  for(const w of [320,390,768,961,1280,1440]){
   await page.setViewportSize({width:w,height:844})
   assert.equal(await page.locator('header').evaluate(el=>el.offsetHeight),w>960?61:46)
   assert(await page.locator('header #logout').evaluate(el=>el.offsetHeight>=44&&el.form.getAttribute('action')==='/rights'&&el.form.method==='post'))
   assert(await page.locator('header #logout').evaluate(el=>{
    const neighbour=document.querySelector(innerWidth>960?'.masthead .hosting':'.masthead .brand')
    return neighbour.getBoundingClientRect().right<=el.getBoundingClientRect().left
   }),'Header links must clear sign out at '+w)
   assert.equal(await page.locator('.essay-tools a[href="/rights"], .story-exit a[href="/rights"]').count(),2)
   assert(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1))
  }
  await page.locator('.story-exit .up').click()
  assert(await page.locator('#chapter').evaluate(el=>el===document.activeElement))
  // Run the exact scripts extracted into the deployable guide, including nested handlers.
  const guestPreview=await page.locator('#rightsGuide').evaluate(el=>el.innerHTML)
  const guide=await browser.newPage()
  const failures=[]
  guide.on('pageerror',e=>failures.push(e.message))
  await guide.route('**/*',route=>{
   const url=new URL(route.request().url())
   if(url.origin!=='https://public.invalid'||!url.pathname.startsWith('/rights'))return route.abort()
   return route.fulfill({contentType:'text/html',body:'<!doctype html><meta charset="utf-8"><main>'+guestPreview+'</main>'})
  })
  // Signed-in guide opening and reading controls.
  await guide.goto('https://public.invalid/rights')
  await guide.addStyleTag({path:path.join(root,'style.css')})
  const letterButton=guide.getByRole('button',{name:'A note from Gabriel'})
  const letter=guide.locator('#guide-letter')
  assert.equal(await letterButton.getAttribute('aria-expanded'),'false')
  assert.equal(await letterButton.getAttribute('aria-controls'),'guide-letter')
  assert(await letter.isHidden())
  await letterButton.focus()
  await guide.keyboard.press('Space')
  assert(await letter.isVisible())
  assert.match(await letter.innerText(),/Your voice still matters/)
  await guide.keyboard.press('Enter')
  assert(await letter.isHidden())
  assert.equal(await guide.locator('.gee-note [role=img][aria-label=Gabriel]').count(),1)
  assert.equal(await guide.locator('.book-intro .gee-links a').count(),4)
  assert.equal(await guide.locator('.book-intro .gee-links a > '+icon).count(),4)
  assert(await guide.locator('.book-intro .gee-links a').evaluateAll(links=>links.every(a=>
   getComputedStyle(a.querySelector('.gee-external')).stroke===getComputedStyle(a).color)))
  assert.equal(await guide.locator('.book-pages>details').count(),9)
  assert.equal(await guide.locator('.practical-group > details').count(),18)
  assert.equal(await guide.locator('.practical-group .practical-proof').count(),18)
  assert.equal(await guide.locator('.book-pages>details[open]').count(),0)
  await guide.locator('.skip-faq').click()
  assert.equal(await guide.evaluate(()=>document.activeElement.textContent),'Frequently Asked Questions')
  assert.deepEqual(failures,[])
  for(const slug of ['why-gee','operating-contract','data-sources','privacy']){
   await guide.goto('https://public.invalid/rights/'+slug)
   assert.deepEqual(failures,[])
   assert(await guide.locator('.gee-page h1').isVisible(),slug)
   assert.equal(await guide.locator('.book-line a').getAttribute('href'),'/get-help')
   assert.equal(await guide.locator('nav.info-menu a[target="_blank"]').count(),4)
   assert.equal(await guide.locator('nav.info-menu a[target="_blank"] > '+icon).count(),4)
   if(slug==='why-gee')assert.match(await guide.locator('.gee-origin').innerText(),/Jeff Bezos/)
   if(slug==='operating-contract'){
    const expected=fs.readFileSync(path.resolve(__dirname,'../../Gee-Operating-Contract.md'),'utf8')
    const expectedLines=expected.trimEnd().split('\n')
    const edition=expectedLines[0].replace(/^# Gee Operating Contract /,'')
    assert.match(edition,/^v\d+\.\d+$/)
    assert.equal(expectedLines.at(-1),'**End of Gee operating contract · v '+edition.slice(1)+'**')
    assert((await guide.locator('#geeContract').innerText()).includes('Gee’s operating contract '+edition+' explains'))
    const editor=guide.locator('#contractSource')
    await guide.setViewportSize({width:2048,height:1152})
    assert.equal(await editor.evaluate(e=>getComputedStyle(e).backgroundColor),'rgb(255, 255, 255)')
    assert(await editor.evaluate(e=>e.clientWidth>1750&&e.scrollWidth<=e.clientWidth+1))
    await guide.setViewportSize({width:800,height:850})
    assert(await editor.isVisible())
    assert(await editor.evaluate(el=>!el.isContentEditable && el.getAttribute('aria-readonly')==='true'))
    assert.equal(await editor.locator('.md-number').count(),expectedLines.length)
    assert.equal(await editor.locator('.md-heading').first().textContent(),'# Gee Operating Contract '+edition)
    for(const type of ['strong','link','literal','marker'])assert(await editor.locator('.md-'+type).count()>0)
    assert.equal(await editor.locator('a,h1,h2,script').count(),0)
    const md=await editor.textContent()
    const note='> This prompt follows [Anthropic’s prompting best practices][anthropic].'
    const guideLink='[anthropic]: https://platform.claude.com/docs/en/build-with-claude/prompt-engineering/claude-prompting-best-practices'
    assert(md.startsWith('# Gee Operating Contract '+edition+'\n\n'+note+'\n\n'+guideLink+'\n\n**Scope.**'))
    assert.equal(md.split(guideLink.slice('[anthropic]: '.length)).length-1,1)
    assert.equal(md.split('Anthropic’s prompting best practices').length-1,1)
    assert(!md.includes('for Claude'))
    assert.match(md,/^## 7\. Topics$/m)
    const identity=md.slice(md.indexOf('## 1. Who you are'),md.indexOf('## 2. What you'))
    assert(identity.includes('bring a little delight')&&identity.includes('darkest moment'))
    assert(!identity.includes('romance'))
    const personality=md.slice(md.indexOf('## 4. Personality'),md.indexOf('### 4.1'))
    assert(personality.includes('up to 3 emojis per reply'))
    const emojis=[...personality.matchAll(/^- (\p{Extended_Pictographic}\S*) (.+)$/gmu)]
    assert.deepEqual(emojis.map(row=>row[1]),['👋','🙂','🎉','🌱','💡','🧩','🎲','📚','🎵','❤️‍🩹'])
    assert.match(emojis.at(-1)[2],/\bempathy\b/)
    assert.equal(new Set(emojis.map(row=>row[2])).size,10)
    assert(personality.includes('Never flirt back or shame them.'))
    assert(personality.includes('- **Neutral.** Answer directly without guessing how they feel.'))
    assert(personality.includes('- **Scared.** Acknowledge the fear.'))
    assert(md.includes('<message>Neutral</message>'))
    assert(md.includes('<message>Scared</message>'))
    assert(md.includes('“Neutral” alone, then “What’s a good game for two people?”'))
    assert(md.includes('“Scared” alone, then a direct request for urgent help'))
    const conversation=md.slice(md.indexOf('## 10. Sample conversation'),md.indexOf('## 11. Design notes'))
    assert.doesNotMatch(md,/^\*\*You\*\*$/m)
    assert.deepEqual(conversation.match(/^\*\*(?:Patient|Gee)\*\*$/gm),
      ['**Gee**',...Array(5).fill(['**Patient**','**Gee**']).flat()])
    const examples=await editor.evaluate(el=>[...el.textContent.matchAll(/```xml\n([\s\S]*?)\n```/g)].map(([,xml])=>{
     const doc=new DOMParser().parseFromString(xml,'application/xml')
     if(doc.querySelector('parsererror'))throw new Error('Invalid contract XML')
     return [...doc.querySelectorAll('examples > example')].map(item=>[...item.children].map(tag=>{
      if(!tag.textContent.trim())throw new Error('Empty example field')
      return tag.tagName
     }))
    }))
    assert(examples.length>=7)
    assert.equal(examples.filter(group=>group.some(tags=>tags.includes('passage'))).length,1)
    for(const group of examples){
     assert(group.length>0)
     if(group[0].includes('passage')){
      assert.equal(group.length,3)
      for(const tags of group)assert.deepEqual(tags,['message','passage','decision','reply'])
     }else{
      for(const tags of group)assert.deepEqual(tags,tags.length===2?['message','decision']:['message','decision','reply'])
     }
    }
    assert(examples[0].every(tags=>tags.includes('reply')))
    assert.equal(await editor.locator('example,decision,reply').count(),0)
    assert(!md.includes('<a id='))
    // Each entry keeps its supporting fields directly below it in the read-only source.
    const groups=md.split('\n\n').filter(block=>/^- \*\*[^*]+\*\* — /.test(block))
    const layouts=[
     [5,'Goal','Gee may','Boundary'],
     [4,'Condition','What Gee does','Allowed processing'],
     [11,'Question','Start here','Also check'],
     [5,'Evidence','Response'],
     [3,'Question','Passage','Internal evidence'],
     [6,'Next message','Query','Response goal'],
     [26,'Test','Required result']
    ]
    assert.equal(groups.length,layouts.length)
    for(const [i,block] of groups.entries()){
     const [count,...labels]=layouts[i]
     const entries=block.split('\n- ')
     assert.equal(entries.length,count)
     for(const entry of entries){
      const fields=entry.replace(/^- /,'').split('\n  - ')
      assert.equal(fields.length,labels.length)
      fields.forEach((field,j)=>{
       const prefix='**'+labels[j]+'** — '
       assert(field.startsWith(prefix)&&field.slice(prefix.length).trim())
      })
     }
    }
    assert.doesNotMatch(md,/^\|/m)
    assert.equal(await editor.locator('.md-table-head').count(),0)
    assert(md.split('\n').filter(l=>l.length>140).length<3)
    assert.equal(md,expected)
    const find=guide.getByRole('button',{name:'Find',exact:true})
    await find.click()
    const field=guide.getByRole('searchbox',{name:'Search contract'})
    assert(await field.evaluate(e=>e===document.activeElement))
    assert(await editor.evaluate(el=>el.scrollWidth>el.clientWidth&&getComputedStyle(el).whiteSpace==='pre'))
    await editor.evaluate(el=>el.scrollLeft=320)
    assert(await editor.evaluate(el=>el.scrollLeft>0&&Math.abs(el.querySelector('.md-number').getBoundingClientRect().left-el.getBoundingClientRect().left)<2))
    await field.fill('**Scope.**')
    assert(await editor.evaluate(el=>el.scrollLeft<2))
    await field.fill('or feel heard.')
    assert(await editor.evaluate(el=>{
     const hit=el.querySelector('.md-current').getBoundingClientRect()
     return el.scrollLeft>0&&hit.left>=el.querySelector('.md-number').getBoundingClientRect().right&&hit.right<=el.getBoundingClientRect().right
    }))
    await guide.evaluate(()=>{window.print=()=>{window.printRequested=true}})
    await guide.getByRole('button',{name:'Print',exact:true}).click()
    assert(await guide.evaluate(()=>window.printRequested===true))
    await guide.emulateMedia({media:'print'})
    const paper=guide.locator('#geeContract .md-print')
    assert(await paper.isVisible())
    assert.equal(await paper.textContent(),md)
    assert(await editor.isHidden())
    await guide.emulateMedia({media:'screen'})
    assert(await paper.isHidden())
    async function checkDownload(){
     const [file]=await Promise.all([
      guide.waitForEvent('download'),
      guide.getByRole('button',{name:'Download .md',exact:true}).click()
     ])
     assert.equal(file.suggestedFilename(),'Gee-Operating-Contract.md')
     assert(fs.readFileSync(await file.path()).equals(Buffer.from(md,'utf8')))
     await file.delete()
    }
    await checkDownload()
    const wrap=guide.getByRole('button',{name:'Word wrap',exact:true})
    assert.equal(await wrap.getAttribute('aria-pressed'),'false')
    await wrap.click()
    assert.equal(await wrap.getAttribute('aria-pressed'),'true')
    await checkDownload()
    assert(await editor.evaluate(el=>el.scrollWidth<=el.clientWidth+1&&getComputedStyle(el).whiteSpace==='pre-wrap'))
    assert.equal(await editor.textContent(),md)
    assert.equal(await editor.locator('.md-number').count(),expectedLines.length)
    await wrap.press('Space')
    assert.equal(await wrap.getAttribute('aria-pressed'),'false')
    assert(await editor.evaluate(el=>el.scrollWidth>el.clientWidth&&el.scrollLeft>0))
    await field.fill('PRIVACY')
    const total=md.match(/privacy/gi).length
    const current=guide.locator('.md-find output')
    assert.equal(await current.textContent(),'1 of '+total)
    await field.press('Shift+Enter')
    assert.equal(await current.textContent(),total+' of '+total)
    await field.press('Enter')
    assert.equal(await current.textContent(),'1 of '+total)
    await field.fill('**Scope.** You')
    assert.equal(await current.textContent(),'1 of 1')
    assert.equal(await editor.textContent(),md)
    await field.fill('missing-xyz-314159')
    assert.equal(await current.textContent(),'No matches')
    await field.fill('')
    await guide.setViewportSize({width:1280,height:720})
    const toggle=guide.getByRole('button',{name:'Table of contents',exact:true})
    const entries=guide.locator('#contractSections button')
    assert.equal(await entries.first().getAttribute('data-anchor'),'gee-operating-contract')
    assert.equal(await toggle.getAttribute('aria-expanded'),'false')
    await toggle.click()
    assert.deepEqual(await entries.allTextContents(),md.split('\n').filter(line=>/^#+ /.test(line)).map(line=>line.replace(/^#+ /,'')))
    const titles=await entries.allTextContents()
    const sourceLines=md.split('\n')
    function headingLine(prefix){
     const index=sourceLines.findIndex(line=>line.startsWith(prefix))
     assert(index>=0,prefix)
     return index+1
    }
    const dangerLine=headingLine('### 3.3 Immediate danger')
    const lastLine=headingLine('## 11. Design notes')
    const stepLine=headingLine('### 10.6 Taking one small step')
    const counter=toggle.locator('#mdSectionCount')
    assert(await counter.isVisible())
    assert.equal(await counter.textContent(),'1 of '+titles.length)
    assert.equal(titles[1],'1. Who you are')
    assert(titles.includes('9.1 Before anyone types'))
    assert(titles.slice(1).every(t=>/^\d+\.(?:\d+)? /.test(t)))
    await entries.filter({hasText:'Immediate danger'}).click()
    assert.equal(await toggle.getAttribute('aria-expanded'),'false')
    assert(await editor.evaluate((el,n)=>Math.abs(el.scrollTop-el.querySelector('[data-line="'+n+'"]').offsetTop)<2,dangerLine))
    const active=guide.locator('#contractSections [aria-current="location"]')
    assert.equal(await active.getAttribute('data-line'),String(dangerLine))
    await toggle.click()
    for(const line of [stepLine,headingLine('## 4. Personality'),1,lastLine]){
     await editor.evaluate((el,n)=>{el.scrollTop=el.querySelector('[data-line="'+n+'"]').offsetTop},line)
     await guide.locator('#contractSections [aria-current="location"][data-line="'+line+'"]').waitFor()
     assert.equal(await active.count(),1)
     assert(await active.evaluate(el=>el.offsetTop>=el.parentElement.scrollTop-1&&el.offsetTop+el.offsetHeight<=el.parentElement.scrollTop+el.parentElement.clientHeight+1))
    }
    await toggle.click()
    await guide.evaluate(()=>{
     // The isolated guide fixture has no page footer below the editor.
     document.body.style.paddingBottom='50vh'
     const bar=document.querySelector('.md-toc')
     window.scrollBy(0,bar.getBoundingClientRect().top+50)
    })
    assert(await toggle.evaluate(el=>Math.abs(el.getBoundingClientRect().top)<2))
    await guide.evaluate(()=>{window.scrollTo(0,0);document.body.style.paddingBottom=''})
    const readingProgress=guide.getByRole('slider',{name:'Operating contract reading progress'})
    assert(await readingProgress.isVisible())
    await readingProgress.click()
    assert(await editor.evaluate(el=>Math.abs(el.scrollTop/(el.scrollHeight-el.clientHeight)-.5)<.01))
    await readingProgress.press('End')
    assert.equal(await guide.locator('.md-percentage').textContent(),'100%')
    await readingProgress.press('Home')
    assert.equal(await editor.evaluate(el=>el.scrollTop),0)
    for(const fraction of [0,.25,.5,1,0]){
     await editor.evaluate((el,f)=>{el.scrollTop=f*(el.scrollHeight-el.clientHeight)},fraction)
     await guide.waitForFunction(f=>Math.abs(document.querySelector('.md-progress').value-f)<.001,fraction)
     const percent=guide.locator('.md-percentage')
     assert(await percent.isVisible())
     assert.equal(await percent.textContent(),fraction*100+'%')
     assert.equal(await readingProgress.getAttribute('aria-valuetext'),await percent.textContent())
    }
    const name=toggle.locator('#mdSectionName')
    assert(await name.isVisible())
    for(const line of [headingLine('### 3.1 '),headingLine('## 7. '),dangerLine,1,lastLine]){
     await editor.evaluate((el,n)=>{el.scrollTop=el.querySelector('[data-line="'+n+'"]').offsetTop},line)
     await guide.waitForFunction(n=>document.querySelector('#mdSectionName').textContent===document.querySelector('#contractSections [data-line="'+n+'"]').textContent,line)
     assert.equal(await toggle.getAttribute('aria-expanded'),'false')
     assert.equal(await name.textContent(),await active.textContent())
     assert.equal(await counter.textContent(),(titles.indexOf(await active.textContent())+1)+' of '+titles.length)
    }
    const previous=guide.getByRole('button',{name:'Previous section'})
    const next=guide.getByRole('button',{name:'Next section'})
    assert(await next.isDisabled())
    await previous.click()
    assert.equal(await active.getAttribute('data-line'),String(stepLine))
    assert.equal(await toggle.getAttribute('aria-expanded'),'false')
    await next.press('Enter')
    assert(await next.isDisabled())
    assert.equal(await active.getAttribute('data-line'),String(lastLine))
    await toggle.click()
    await entries.first().click()
    assert(await previous.isDisabled())
    await next.click()
    assert.equal(await name.textContent(),'1. Who you are')
    assert.equal(await toggle.getAttribute('aria-expanded'),'false')
    const share=guide.getByRole('button',{name:'Share current section'})
    await guide.evaluate(()=>Object.defineProperty(navigator,'clipboard',{configurable:true,value:{writeText:async url=>{window.shared=url}}}))
    const focusMode=guide.getByRole('button',{name:'Focus mode',exact:true})
    await focusMode.click()
    assert.equal(await focusMode.getAttribute('aria-pressed'),'true')
    assert.equal(await editor.textContent(),md.slice(md.indexOf('## 1. Who you are'),md.indexOf('## 2. What you')))
    await next.click()
    assert.equal(await editor.locator('.md-heading').count(),1)
    assert((await editor.textContent()).startsWith('## 2. What you'))
    assert.equal(await counter.textContent(),'3 of '+titles.length)
    assert(await readingProgress.evaluate(el=>el.value>0&&el.value<1))
    await previous.click()
    await focusMode.click()
    assert.equal(await editor.textContent(),md)
    assert.equal(await name.textContent(),'1. Who you are')
    const copyPart=guide.getByRole('button',{name:'Copy section',exact:true})
    await copyPart.click()
    assert.equal(await guide.evaluate(()=>window.shared),md.slice(md.indexOf('## 1. Who you are'),md.indexOf('## 2. What you')))
    const [partFile]=await Promise.all([guide.waitForEvent('download'),guide.getByRole('button',{name:'Download section',exact:true}).click()])
    assert.equal(partFile.suggestedFilename(),'Gee-Operating-Contract-who-you-are.md')
    assert.equal(fs.readFileSync(await partFile.path(),'utf8'),await guide.evaluate(()=>window.shared))
    await partFile.delete()
    await guide.evaluate(()=>{window.print=()=>{window.printed=document.querySelector('.md-print').textContent}})
    await guide.getByRole('button',{name:'Print section',exact:true}).click()
    assert.equal(await guide.evaluate(()=>window.printed),md.slice(md.indexOf('## 1. Who you are'),md.indexOf('## 2. What you')))
    await guide.evaluate(()=>window.dispatchEvent(new Event('afterprint')))
    assert.equal(await paper.textContent(),md)
    assert.equal(await toggle.getAttribute('aria-expanded'),'false')
    await share.click()
    const shared=await guide.evaluate(()=>window.shared)
    assert.equal(shared,'https://public.invalid/rights/operating-contract#who-you-are')
    await next.click()
    await guide.goto(shared)
    await guide.waitForFunction(()=>document.querySelector('#mdSectionName').textContent==='1. Who you are')
    await guide.reload()
    await guide.waitForFunction(()=>document.querySelector('#mdSectionName').textContent==='1. Who you are')
    const full=guide.locator('.md-full')
    await full.click()
    await guide.locator('.md-full[aria-pressed="true"]').waitFor()
    await full.click()
    await guide.locator('.md-full[aria-pressed="false"]').waitFor()
    await editor.press('Home')
    await editor.press('x')
    await editor.press('Delete')
    assert.equal(await editor.textContent(),md)
   }
   if(slug==='data-sources'){
    const rows=guide.locator('#geeReferences li')
    assert.equal(await rows.count(),250)
    const iconsInSearch=guide.locator('#kb-browser .kb-interface svg')
    assert.equal(await iconsInSearch.count(),3)
    assert(await iconsInSearch.evaluateAll(icons=>icons.every(svg=>{
      const rect=svg.getBoundingClientRect()
      return rect.width>0 && rect.height>0 && rect.width<=rect.height*1.15
    })),'Keep KB search and filter icons compact')
    const sourceSearch=guide.getByRole('searchbox',{name:'Search sources',exact:true})
    assert(await sourceSearch.isVisible())
    assert.match(await sourceSearch.getAttribute('placeholder')||'',/\S/)
    assert.equal(await sourceSearch.getAttribute('aria-controls'),'results')
    await sourceSearch.fill('Form 7')
    const matches=guide.locator('#results li:visible')
    const count=await matches.count()
    assert(count>0 && count<await rows.count(),'Form 7 should narrow the source list')
    assert.match((await matches.allInnerTexts()).join('\n'),/\bForm 7\b/i)
    await guide.click('#clear-search')
    assert.equal(await sourceSearch.inputValue(),'')
    assert.equal(await matches.count(),250)

    const kbPaths=guide.getByRole('combobox',{name:'Browse by question'})
    await kbPaths.selectOption('treatment')
    assert.equal(await guide.locator('#geeReferences li:visible').count(),8)
    await guide.click('#clear-search')
    assert(await rows.evaluateAll(items=>items.every(i=>i.dataset.kinds&&i.dataset.kinds!=='Unclassified'&&i.querySelector('.source-kind').textContent)))
    await guide.click('#kb-browser .kb-toggle')
    await guide.fill('.kb-tag-search','case law')
    await guide.click('.kb-options [data-tag="BC Case Law"]')
    await guide.click('.kb-done')
    assert.equal(await guide.locator('#geeReferences li:visible').count(),10)
    assert.equal(await guide.locator('#geeReferences li:visible:not([data-kinds="BC Case Law"])').count(),0)
    await sourceSearch.fill('2022 BCSC 1830')
    assert.equal(await guide.locator('#geeReferences li:visible').count(),1)
    await guide.click('#clear-search')
    assert.equal(await guide.locator('#geeReferences li:visible').count(),250)
   }
  }
  await guide.close()
  assert.deepEqual(unexpected,[])
 } finally {await browser.close()}
})()
