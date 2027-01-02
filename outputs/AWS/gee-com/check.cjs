const {chromium}=require('playwright'),fs=require('fs'),assert=require('node:assert/strict');
async function checkLinkHover(page,selector){
 const appearance=link=>link.evaluate(a=>{
   const s=getComputedStyle(a)
   return [s.color,s.background,s.filter,s.boxShadow,s.textDecorationLine,s.borderBottomColor,
     getComputedStyle(a,'::before').transform]
 })
 await page.mouse.move(0,0)
 const links=page.locator(selector)
 assert(await links.count()>0)
 for(const link of await links.all()){
   const before=await appearance(link)
   await link.hover()
   assert.deepEqual(await appearance(link),before,'Hover changed '+await link.getAttribute('href'))
 }
}
async function checkSuggestions(panel){
 assert.equal(await panel.locator('.practical-picker,select[aria-label="Browse questions by topic"]').count(),0)
 const valid=await panel.locator('.chat-prompts button').evaluateAll(buttons=>buttons.every(button=>{
   const icons=button.querySelectorAll(':scope > svg.gee-external')
   return icons.length===0&&
     !getComputedStyle(button,'::after').content.includes('↗')
 }))
 assert(valid,'Same-tab questions must not carry new-tab icons')
 assert(await panel.locator('.chat-prompts button').evaluateAll(items=>{
   const first=items[0].getBoundingClientRect()
   return items.every((el,i)=>{
     const r=el.getBoundingClientRect()
     const aligned=r.left===first.left&&r.width===first.width&&(!i||r.top>=items[i-1].getBoundingClientRect().bottom)
     return aligned&&r.height>=(el.closest('.starters')?48:44)&&el.scrollWidth<=el.clientWidth+1&&
       r.left>=0&&r.right<=innerWidth&&getComputedStyle(el).backgroundImage==='none'
   })
 }),'Questions should stack in full-width rows without clipping')
}
async function checkButtonIcons(page){
 // Exercise native submit targets and controls using window.open without opening a tab.
 const counts=await page.evaluate(async()=>{
   const fixture=document.createElement('div')
   fixture.innerHTML=`<form id="test-new-tab" target="_blank">
     <button>Submit</button><button formtarget="_self">Here</button>
     <button type="button" data-new-tab>Preview</button><button type="button">Stay</button>
     <button formtarget="_BLANK">Open</button></form>
     <button form="test-new-tab">Outside form</button>
     <a role="button" href="/rights" target="_blank">Guide</a>
     <header><button data-new-tab>Header</button></header>
     <footer><button data-new-tab>Footer</button></footer>
     <nav><a href="/" target="_blank">Menu</a></nav>
     <div role="navigation"><button data-new-tab>Navigation</button></div>`
   document.body.append(fixture)
   const buttons=[...fixture.querySelectorAll('button,a')]
   const icons=async()=>{
     await new Promise(requestAnimationFrame)
     return buttons.map(b=>b.querySelectorAll('svg.gee-external[aria-label="Opens in a new tab"]').length)
   }
   const first=await icons()
   fixture.querySelector('form').target='_self'
   buttons[1].formTarget='_blank'
   buttons[2].removeAttribute('data-new-tab')
   buttons[4].type='button'
   buttons[6].target='_self'
   fixture.querySelector('nav').append(buttons[7])
   fixture.append(buttons[9])
   const second=await icons()
   fixture.remove()
   return [first,second]
 })
 assert.deepEqual(counts,[[1,0,1,0,1,1,1,1,1,0,0],[0,1,0,0,0,0,0,0,1,1,0]])
}
async function checkVisibleButton(page,selector){
 const icon=page.locator(selector+' > svg.gee-external[aria-label="Opens in a new tab"]')
 assert.equal(await icon.count(),1,selector)
 assert(await icon.isVisible(),selector)
}
async function checkNewTabIcons(page){
 const mismatches=await page.locator('a').evaluateAll(links=>links.filter(link=>{
   const external=link.hasAttribute('href')&&link.target.toLowerCase()==='_blank'&&
     !link.matches('.masthead a.hosting')&&!link.closest('nav:not(.gee-links,.info-menu),[role="navigation"]')
   const icons=link.querySelectorAll('svg.gee-external')
   return icons.length!==Number(external)||link.textContent.includes('↗')||
     getComputedStyle(link,'::after').content.includes('↗')||
     (external&&(!icons[0].matches('[role="img"][aria-label="Opens in a new tab"][viewBox="0 0 16 16"]')||
       getComputedStyle(icons[0]).stroke!==getComputedStyle(link).color||
       (!link.closest('header,[role="banner"]')&&!getComputedStyle(link).textDecorationLine.includes('underline'))||
       (link.getClientRects().length&&!icons[0].getBoundingClientRect().width)))
 }).map(link=>link.textContent.trim()))
 assert.deepEqual(mismatches,[])
}
async function checkSendPlacement(send,mobile){
 const fit=await send.evaluate((button,mobile)=>{
   const box=button.getBoundingClientRect()
   const composer=button.closest('.composer').getBoundingClientRect()
   const field=button.closest('.composer').querySelector('textarea').getBoundingClientRect()
   if(field.right>=box.left||box.bottom>innerHeight+1||box.right>innerWidth)return false
   if(!mobile)return box.width>=76&&box.height>=76&&Math.abs(box.top+box.bottom-field.top-field.bottom)<2
   const right=composer.right-box.right,bottom=composer.bottom-box.bottom
   return Math.abs(box.width-box.height)<1&&box.width>=48&&right>=6&&right<=10&&
     Math.abs(right-bottom)<1&&Math.abs(box.height-Math.max(48,composer.height/3))<9
 },mobile)
 assert(fit,mobile?'Square Send in the lower right with equal insets':'Send centered beside the draft')
}
async function checkPhoneChat(browser,html){
 const viewport={width:375,height:667}
 const p=await browser.newPage({viewport,isMobile:true,hasTouch:true,reducedMotion:'reduce'})
 p.setDefaultTimeout(5000)
 const errors=[]
 p.on('pageerror',e=>errors.push(e.message))
 const [before,home,,,after]=html.split('<!--GEE_PAGE-->')
 await p.route('**/*',r=>{
   const path=new URL(r.request().url()).pathname
   if(path==='/')return r.fulfill({contentType:'text/html',body:before+home+after})
   if(path==='/gee-answer'){
     assert.equal(r.request().postData(),'status')
     return r.fulfill({json:{state:'ready'}})
   }
   return r.fulfill({body:'123'})
 })
 await p.goto('https://projectgee.com/#gee')
 const panel=p.locator('dialog [data-panel=gee]'),field=panel.locator('textarea')
 const stream=panel.locator('.chat-stream'),latest=panel.locator('.latest')
 await field.waitFor()
 for(const [width,height,lines] of [[320,568,3],[375,667,4],[390,844,6]]){
   await p.setViewportSize({width,height})
   await p.waitForFunction(()=>Math.abs(document.querySelector('dialog[open]').clientHeight-visualViewport.height)<2)
   const empty=await field.boundingBox()
   await field.fill(Array(lines).fill('Line').join('\n'))
   assert.equal((await field.boundingBox()).height,empty.height,'Room for '+lines+' lines before typing')
   assert(await field.evaluate(el=>el.scrollHeight<=el.clientHeight+1))
   await field.fill('')
 }
 // A touch tablet stays button-only even above the phone breakpoint.
 await p.setViewportSize({width:1024,height:768})
 const keys=panel.locator('#send-keys')
 assert(await keys.isHidden())
 assert.equal(await field.getAttribute('aria-describedby'),'ask-hint')
 assert.equal(await field.getAttribute('aria-keyshortcuts'),null)
 await field.fill('Unsent draft')
 assert(await keys.isHidden())
 await field.press('Control+Enter')
 await field.press('Meta+Enter')
 assert.equal(await field.inputValue(),'Unsent draft')
 assert.equal(await panel.locator('.chat-exchange').count(),0)
 await field.fill('')
 await p.setViewportSize(viewport)
 const ask=async text=>{
   const replies=panel.locator('.chat-exchange'),count=await replies.count()
   await field.fill(text)
   await panel.locator('.send-question').tap()
   await replies.nth(count).waitFor()
 }
 const visible=el=>{
   const box=el.getBoundingClientRect(),area=el.closest('.chat-stream').getBoundingClientRect()
   return box.top>=area.top-1&&box.bottom<=area.bottom+1
 }
 await panel.locator('.chat-status').filter({hasText:/^No one monitors this chat\./}).waitFor()
 assert(await keys.isHidden())
 const resize=async size=>{
   await p.setViewportSize(size)
   await p.waitForFunction(()=>Math.abs(document.querySelector('dialog[open]').clientHeight-visualViewport.height)<2)
 }
 const send=panel.locator('.send-question')
 const formats=[[320,568],[390,844],[568,320],[667,320],[844,390],[507,768],[600,720],[768,1024],[1024,768],[1180,820]]
 for(const [width,height] of formats){
   await resize({width,height})
   await checkSuggestions(panel)
   const welcome=await panel.locator('.chat-hello').boundingBox()
   const intro=await panel.locator('.chat-intro').boundingBox()
   const notice=await panel.locator('.about-chat').boundingBox()
   assert(intro.y+intro.height<=notice.y+1 && notice.y+notice.height<=welcome.y+welcome.height+1,
     'The full chat notice stays below the artwork at '+width+'×'+height)
   const rows=panel.locator('.chat-prompts')
   const questions=await rows.boundingBox()
   assert(await rows.evaluate(visible)&&await panel.locator('.chat-hello').evaluate(visible),
     'Welcome and all three questions visible at '+width+'×'+height)
   if(height<=390)assert(welcome.x+welcome.width<=questions.x,'Landscape questions beside welcome')
   else assert(welcome.y+welcome.height<=questions.y,'Questions below welcome')
   if(width>=600&&height>=720)assert((await rows.locator('button').first().boundingBox()).height>=60)
   await checkSendPlacement(send,true)
   const draftHeight=(await field.boundingBox()).height
   if(height<=390)assert(draftHeight>=48&&draftHeight<=52,'Compact field on short screens')
   else assert(draftHeight>=100,'Keep the full field at '+width)
   assert(await panel.locator('.ask-hint').evaluate(el=>el.getBoundingClientRect().bottom<=innerHeight+1))
 }
 await resize(viewport)
 const empty=await send.boundingBox()
 await field.fill('one\ntwo\nthree\nfour\nfive')
 assert(await field.evaluate(el=>el.scrollHeight<=el.clientHeight+1&&el.clientHeight>=5*parseFloat(getComputedStyle(el).lineHeight)))
 const grown=await send.boundingBox()
 assert.equal(grown.x,empty.x)
 await checkSendPlacement(send,true)
 await field.fill('')
 await p.waitForFunction(()=>{
   const icons=[...document.querySelectorAll('dialog .starters button')].map(button=>
     getComputedStyle(button,'::before').backgroundImage)
   return new Set(icons).size===3&&icons.every(icon=>icon.includes('data:image/svg+xml'))
 })
 for(const question of await panel.locator('.chat-prompts button').all()){
   assert(await question.evaluate(visible),'Starter above the input')
   assert(await question.evaluate(el=>{
     const text=document.createRange()
     text.selectNodeContents(el)
     return el.offsetHeight>=48&&text.getClientRects().length===1
   }),'Each starter has one line of text and a full tap target')
 }
 await ask('Hi')
 assert(await panel.locator('.chat-prompts').evaluate(visible),'All follow-ups visible after Hi')
 await ask('What are my rights?')
 const answer=panel.locator('.answer-text').last()
 assert(await answer.evaluate(visible),'Keep the entire opening paragraph on screen')
 assert.equal(await panel.locator('.answer-head .fact-checker-label').last().innerText(),'Answer Quality')
 const rating=panel.locator('.answer-head .fact-checker-heading').last()
 assert.equal(await rating.locator('.fact-checker-grade').innerText(),'HIGH')
 assert.doesNotMatch(await rating.innerText(),/source support/i)
 await stream.evaluate(el=>el.scrollTop=0)
 await latest.tap()
 assert(await latest.isHidden())
 assert(await answer.evaluate(visible))
 assert(await panel.locator('.gee-bubble').last().evaluate(el=>el===document.activeElement))
 const jump=panel.locator('.jump-prompts')
 const first=panel.locator('.chat-prompts button').first()
 await field.fill('Unsent draft')
 for(const [width,height] of [[375,667],[568,320],[507,768]]){
   await resize({width,height})
   await panel.locator('.gee-bubble').last().evaluate(el=>el.scrollIntoView({block:'start'}))
   const more=panel.getByRole('button',{name:/^Read more/})
   await more.waitFor()
   for(let i=0;i<5&&await more.isVisible();i++){
     const [before,room]=await stream.evaluate(el=>[el.scrollTop,el.clientHeight])
     await more.tap()
     const after=await stream.evaluate(el=>el.scrollTop)
     assert(after>before&&after<before+room,'Read the next lines without skipping any at '+width)
   }
   await panel.getByRole('button',{name:'Suggested questions',exact:true}).waitFor()
   assert(await panel.locator('.review-note').last().evaluate(visible),'Review warning before suggestions')
   assert(await panel.locator('.answer-sources summary').first().evaluate(visible),'Sources before suggestions')
   if(width===507)await jump.press('Enter')
   else await jump.tap()
   assert(await first.evaluate(visible))
   assert(await first.evaluate(el=>el===document.activeElement))
   assert.equal(await field.inputValue(),'Unsent draft')
   assert(await stream.evaluate(el=>{
     el.scrollTop=el.scrollHeight
     const last=el.querySelector('.chat-prompts').getBoundingClientRect()
     return el.getBoundingClientRect().bottom-last.bottom<=parseFloat(getComputedStyle(el).paddingBottom)+1
   }),'No scrolling into empty space after the last question')
 }
 await field.fill('')
 await resize(viewport)
 assert.equal(await panel.locator('.chat-exchange').count(),2)
 assert.equal(await field.inputValue(),'')
 await ask('Why does the moon shine?')
 assert.match(await panel.locator('.gee-turn').last().innerText(),/up to 3 earlier messages from you and Gee’s replies/)
 for(const choice of ['.gee-chat-allow','.gee-chat-decline']){
   const button=panel.locator(choice)
   assert(await button.evaluate(visible))
   assert((await button.boundingBox()).height>=44)
 }
 await panel.locator('.gee-chat-decline').tap()
 await panel.locator('.answer-text').filter({hasText:'I didn’t send that message'}).waitFor()
 await field.fill('Unsent draft')
 for(const [width,height] of [[375,310],[667,320],[844,390],[1024,410],[768,1024],[507,768],[375,667]]){
   await resize({width,height})
   assert.equal(await field.inputValue(),'Unsent draft')
   const box=await send.boundingBox()
   assert(box.y>=0&&box.y+box.height<=height&&box.x+box.width<=width)
   assert(await stream.evaluate(el=>el.scrollWidth<=el.clientWidth+1))
   if(width>=560&&height<=410){
     assert((await stream.boundingBox()).height>=height/2,'Keep half the landscape screen for replies')
   }
 }
 const close=p.locator('dialog #close')
 assert.equal(await panel.locator('.close-note').count(),0)
 assert.equal(await close.getAttribute('aria-describedby'),null)
 await close.tap()
 await panel.waitFor({state:'detached'})
 assert.equal(await close.getAttribute('aria-describedby'),null)
 await p.locator('.actions .secondary').tap()
 assert.equal(await field.inputValue(),'')
 assert.equal(await panel.locator('.chat-exchange').count(),0)
 assert.equal(await p.evaluate(()=>localStorage.length+sessionStorage.length),0)
 await close.tap()
 await p.locator('#zoom').tap()
 await p.locator('[data-size="200"]').tap()
 // Chromium cannot resize a fullscreen window. Rotate before the tap enters fullscreen.
 await p.waitForFunction(()=>!document.fullscreenElement)
 await p.setViewportSize({width:568,height:320})
 await p.locator('.actions .secondary').tap()
 await p.waitForFunction(()=>Math.abs(document.querySelector('dialog[open]').clientHeight-visualViewport.height)<2)
 const title=panel.locator('.chat-hello h3')
 assert(await title.evaluate(visible),'The enlarged heading stays below the toolbar in landscape')
 assert.equal(await panel.locator('.chat-intro').evaluate(el=>getComputedStyle(el).backgroundImage),'none',
   'Keep enlarged text on a plain background')
 const last=panel.locator('.chat-prompts button').last()
 await last.scrollIntoViewIfNeeded()
 assert(await last.evaluate(visible),'The final question stays reachable at 200%')
 assert(await stream.evaluate(el=>el.scrollWidth<=el.clientWidth+1))
 // The tap above can enter fullscreen. Keep the enlarged chat open while Chromium resizes.
 await p.evaluate(async()=>{if(document.fullscreenElement)await document.exitFullscreen()})
 await resize({width:320,height:310})
 const compact=await send.boundingBox()
 assert(compact.y+compact.height<=310&&(await stream.boundingBox()).height>=60,
   'Zoomed chat keeps Send and a line of conversation visible above the keyboard')
 assert.deepEqual(errors,[])
 await p.close()
}
(async()=>{
 const browser=await chromium.launch(process.env.CI?{}:{channel:'chrome'})
 try {
 const [static,essay]=fs.readFileSync(process.argv[2],'utf8').replaceAll('GEE_NONCE','ZmFrZV90ZXN0').replaceAll('VISITORS','1,234').split('<!--GEE_ESSAY-->')
 await checkPhoneChat(browser,static)
 assert.doesNotMatch(essay, /<article id="how-it-works">|function mountKnowledgeBase\(/)
 const errors=[]
 // Keep the original colours as stops in each stronger gradient.
 const landingPalette=[
   ['rgb(243, 249, 249), rgb(220, 235, 237) 58%, rgb(190, 220, 225)','rgb(18, 56, 73)','rgb(119, 157, 165)'],
   ['rgb(43, 118, 130), rgb(38, 100, 114) 35%, rgb(25, 78, 91) 78%, rgb(16, 63, 78)','rgb(255, 255, 255)','rgb(25, 78, 91)'],
   ['rgb(42, 85, 113), rgb(25, 61, 84) 40%, rgb(11, 38, 58)','rgb(255, 255, 255)','rgb(11, 38, 58)']
 ].map(([tones,color,borderColor])=>({
   backgroundImage:'linear-gradient(90deg, '+tones+')',color,borderColor,borderRadius:'5px'
 }))
 for (const width of [1440,390,320,768,1024]){
   const p=await browser.newPage({viewport:{width,height:880},reducedMotion:'reduce'})
   p.setDefaultTimeout(5000)
   p.on('pageerror',e=>errors.push(e.message))
   p.on('console',m=>{if(m.type()==='error')errors.push(m.text().slice(0,180))})
   const counts=[]
   let visitorValue='1,235'
   const views={entry:1200,help:2,guide:4,story:9,about:11,sources:5,privacy:3,how:7}
   await p.route('**/*',async r=>{
     const u=new URL(r.request().url())
     if(u.href==='https://projectgee.com/gee-answer'){
       assert.equal((await r.request().allHeaders()).cookie,undefined)
       assert.equal(r.request().postData(),'status')
       return r.fulfill({json:{state:'offline'}})
     }
     if(u.href==='https://projectgee.com/answer-metrics'){
       const h=await r.request().allHeaders()
       if(h.cookie||h.referer||h.origin!==u.origin||h['x-gee-metrics']!=='1'||r.request().method()!=='POST')errors.push('invalid metric')
       counts.push(r.request().postData())
       return r.fulfill({status:204})
     }
     const [before,home,guide,kb,after]=static.split('<!--GEE_PAGE-->')
     const page={'/my-story':essay,'/':home,'/landing':home,'/get-help':home,'/rights/how-it-works':home,'/rights/privacy':home,'/rights/why-gee':home,'/rights':guide,'/rights/data-sources':kb}[u.pathname]
     // Mirror the document titles and active-page markers set by Site.yml.
     const title={'/rights':'Know your rights','/rights/data-sources':'Data Sources (KB)'}[u.pathname]
     let header=title?before.replaceAll('Project Gee | Help for involuntary patients in B.C.',title+' | Project Gee'):before
     if(u.pathname==='/rights')header=header.replaceAll('href="/rights"','href="/rights" aria-current="page"')
     if(u.origin==='https://projectgee.com'&&page)return r.fulfill({contentType:'text/html',body:page===essay?essay:header+page+after,headers:{'content-security-policy':"default-src 'none'; script-src 'nonce-ZmFrZV90ZXN0'; style-src 'nonce-ZmFrZV90ZXN0'; img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'"}})
     if(u.href==='https://projectgee.com/statistics/summary'){
       const h=await r.request().allHeaders()
       assert.equal(r.request().method(),'GET')
       assert(!h.cookie&&!h.authorization&&!h.referer)
       return r.fulfill({json:{version:1,at:Math.floor(Date.now()/1000),pageViews3d:views}})
     }
     if(u.href==='https://projectgee.com/visitor-count'){
       assert.equal(r.request().method(),'GET')
       assert.equal((await r.request().allHeaders()).referer,undefined)
       return r.fulfill({contentType:'text/plain',body:visitorValue})
     }
     errors.push(u.href.slice(0,80));return r.abort()
   })
   await p.goto('https://projectgee.com/my-story')
   await checkLinkHover(p,'nav.essay-tools a:visible')
   const cover=p.locator('main .essay-cover')
   assert.equal(await cover.locator('h1').textContent(),'My story. My mission.')
   assert.equal(await cover.locator('time').getAttribute('datetime'),'2026-12-30')
   assert(await cover.evaluate(async el=>{
     const art=el.querySelector('img'),copy=el.querySelector('.essay-title')
     await art.decode()
     const image=art.getBoundingClientRect(),title=copy.getBoundingClientRect()
     const frame=el.getBoundingClientRect(),fade=getComputedStyle(el,'::after').backgroundImage
     const stacked=title.bottom<=image.top+1,tools=el.parentElement.querySelector('.essay-tools')
     if(tools.scrollWidth>tools.clientWidth+1)return false
     if(Math.abs(image.width-frame.width)>1 || (innerWidth>=1024 && Math.abs(frame.width-844)>1))return false
     if(stacked ? fade!=='none' : !fade.includes('50%'))return false
     return art.src.startsWith('data:image/jpeg;base64,')&&art.alt.includes('cats')&&
       art.naturalWidth===3*art.naturalHeight&&copy.scrollWidth<=copy.clientWidth+1&&
       (stacked||title.right<=image.left+image.width*.49)
   }),'Keep the wide cover and centre the fade only behind the side-by-side title at '+width+'px')
   await checkNewTabIcons(p)
   await checkVisibleButton(p,'main a.story-code')
   await checkVisibleButton(p,'main .story-guide a')
   await checkButtonIcons(p)
   assert.match(await p.locator('main .gee-story').innerText(),/Alexa was already in people’s homes when I joined Amazon[\s\S]*Alexa’s artifacts/)
   assert.equal(await p.locator('.signature .signed-name').evaluate(el=>el.getBoundingClientRect().width),width<=760?266:310)
   const checkShare=async(selector,path)=>{
     const card=p.locator(selector)
     await card.scrollIntoViewIfNeeded()
     await card.locator('.share-visits strong').waitFor()
     assert.match(await card.innerText(),/1,241 page views across Project Gee in the last 3 days/)
     assert(await card.evaluate(el=>el.scrollWidth<=el.clientWidth+1))
     const button=card.getByRole('button',{name:path==='/'?'Copy home link':'Copy story link'})
     await p.evaluate(()=>Object.defineProperty(navigator,'clipboard',{configurable:true,
       value:{writeText:async text=>{window.copied=text}}}))
     await button.click()
     assert.equal(await p.evaluate(()=>window.copied),'https://projectgee.com'+path)
     await p.evaluate(()=>Object.defineProperty(navigator,'clipboard',{value:undefined}))
     await button.click()
     assert.equal(await card.getByRole('status').textContent(),'https://projectgee.com'+path)
     await p.evaluate(()=>{delete navigator.clipboard;scrollTo(0,0)})
   }
   await checkShare('.story-share','/my-story')
   assert.equal(await p.locator('.story-share strong').evaluate(el=>getComputedStyle(el).display),'inline')
   assert.match(await p.locator('.story-funding').innerText(),/privately funded by its founder/)
   assert(await p.locator('.story-funding p').first().isVisible())
   assert.match(await p.locator('main .gee-story').innerText(),/almost all sense of agency, almost all sovereignty over my own life/)
   assert.equal(await p.locator('.story-contact a').getAttribute('href'),'mailto:icareaboutyou@projectgee.com')
   assert.equal(await p.locator('main .gee-story .form-pair figure img').count(),2)
   const signedCaption=p.locator('main .gee-story .form-pair figcaption').first()
   assert.match(await signedCaption.innerText(),/Form 4\.2 signed by attending psychiatrist,\nDr\. J$/)
   assert.equal(await p.locator('main .gee-story .form-pair button, main .gee-story #excerptDialog').count(),0)
   assert(await p.locator('main .gee-story').evaluate(article=>{
    const lines=[...article.querySelectorAll('.story-question em')].filter(el=>['Dee.','G became Gee.'].includes(el.textContent))
    return lines.length===2 && getComputedStyle(lines[0]).fontSize===getComputedStyle(lines[1]).fontSize
   }),'Dee and Gee should have the same emphasis')
   const mug=p.locator('main .signature + .story-postscript')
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
   assert.equal(await p.locator('main .gee-story .story-photo').count(),5)
   const team=p.locator('main .gee-story .care-team')
   assert.match(await team.locator('figcaption').innerText(),/Brittney, Anna, Dr\. Cheung and Dr\. Lam,\s+thank you/)
   assert(await team.evaluate(async figure=>{
     const img=figure.querySelector('img')
     await img.decode()
     const photo=img.getBoundingClientRect(),caption=figure.querySelector('figcaption').getBoundingClientRect()
     return img.src.startsWith('data:image/jpeg;base64,') && img.naturalWidth===img.naturalHeight &&
       photo.width>0 && Math.abs(photo.width-photo.height)<1 && caption.top>=photo.bottom &&
       [photo,caption].every(box=>box.left>=0 && box.right<=innerWidth+1)
   }),'Keep the care team and thank-you together at '+width+'px')
   const flight=p.locator('main .gee-story .flight-pair')
   assert.equal(await flight.locator('figure').count(),2)
   assert(await flight.evaluate(async pair=>{
    const photos=Array.from(pair.querySelectorAll('figure img'))
    for(const photo of photos){
     photo.loading='eager'
     await photo.decode()
     const box=photo.getBoundingClientRect()
     if(!photo.naturalWidth||!photo.alt.trim()||box.width<=0||box.left< -1||box.right>innerWidth+1)return false
    }
    return photos.length===2
   }),'Show both flight photographs at '+width+'px')
   const passage=p.locator('main .gee-story p').filter({hasText:'A year later, Erissa'})
   assert.equal(await passage.count(),1)
   assert.equal(await passage.locator('a').innerText(),'passed away')
   assert.match(await passage.locator('a').getAttribute('href'),/^https:\/\/www\.cbc\.ca\/news\/[^?#]+-1\.5665679$/)
   assert(await passage.evaluate(el=>el.previousElementSibling?.textContent.includes('Erissa Yong-Wilson')
     &&el.textContent.includes('those same mountains, as treacherous as they were beautiful.')
     &&el.nextElementSibling?.textContent.includes('Sometimes I wish I could move the edge of that photograph')),
     'Keep the flight remembrance between the introduction and the wish')
   assert(await p.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1))
   // Exercise the reader's internal links without sending a message or contacting a service.
   const reader=p.locator('main .gee-story')
   assert.doesNotMatch(await reader.textContent(),/least of your concerns|16 messages/i)
   const checkThread=async(thread,count)=>{
     assert.equal(await thread.locator('p').count(),count)
     assert(await thread.evaluate(el=>{
       const first=el.querySelector('.mine span'),other=el.querySelector('p:not(.mine) span')
       const sent=getComputedStyle(first),received=getComputedStyle(other)
       const parent=getComputedStyle(el.parentElement)
       const available=el.parentElement.clientWidth-parseFloat(parent.paddingLeft)-parseFloat(parent.paddingRight)
       return Math.abs(el.offsetWidth-available)<=1 &&
         sent.backgroundColor==='rgb(43, 96, 234)' && sent.color==='rgb(255, 255, 255)' &&
         received.backgroundColor==='rgb(239, 240, 243)' && received.color==='rgb(16, 17, 20)' &&
         getComputedStyle(first.parentElement).textAlign==='right' && getComputedStyle(other.parentElement).textAlign==='left'
     }),'Messages use the reader width, with blue replies on the right and gray on the left')
   }
   await checkThread(reader.locator('#december-22-messages'),2)
   for(const [origin,record] of [['december-22-messages','original-messages'],['christmas-eve','original-email']]){
    const link=reader.locator('#'+origin+' .source-link')
    assert(await link.evaluate(el=>{
     const box=el.getBoundingClientRect(),style=getComputedStyle(el,'::after')
     return parseFloat(style.top)===5 && parseFloat(style.bottom)===5 && box.height>=48 && box.left>=0 && box.right<=innerWidth+1 && el.scrollWidth<=el.clientWidth+1
      && (el.closest('.dec22') ? style.backgroundColor==='rgb(237, 242, 255)' && parseFloat(style.borderRadius)>=18
        : style.backgroundImage.includes('linear-gradient') && parseFloat(style.borderRadius)===5)
    }),'Keep the full story link visible inside its button at '+width+'px')
    const section=reader.locator('#'+record)
    await link.click()
    await section.waitFor()
    assert.equal(new URL(p.url()).hash,'#'+record)
    assert.equal(await reader.locator('h1').isVisible(),false)
    assert.equal(await reader.locator('.story-source:visible').count(),1)
    if(record==='original-messages'){
     const thread=section.getByRole('group',{name:'15 messages between Gabriel and his wife'})
     await checkThread(thread,15)
     assert.deepEqual(await thread.locator('p:not(.mine) b').allTextContents(),Array(4).fill('My wife'))
     assert.equal(await link.textContent(),'Read 15 messages')
     const preview=reader.locator('#december-22-messages')
     const messages=await thread.locator('p span').allTextContents()
     assert.deepEqual(await preview.locator('p span').allTextContents(),[messages[0],messages[4]])
     assert.equal(await preview.locator('p:not(.mine) b').textContent(),'My wife')
     assert.equal(await preview.locator('.message-gap').textContent(),'3 messages in between')
     assert.equal(await thread.locator('p span').last().textContent(),'Ok ill call then')
     assert.match(await section.innerText(),/File \[number withheld\]/)
    }else{
     assert.match(await section.innerText(),/RE: Seperation and next steps/)
     assert.deepEqual(await section.locator('.mail-fields b').allTextContents(),['From','To','Date'])
     assert.equal(await section.locator('.mail-fields time').innerText(),'December 24, 2026 7:27 PM')
     assert.equal(await section.locator('.letter-paper>p').count(),14)
     assert.equal(await section.locator('.letter-paper>p').first().textContent(),'Dear [name withheld],')
     assert(await section.locator('.letter-paper').evaluate(el=>
      /Cert #CA\d{6}\b/.test(el.innerText) && !el.querySelector('a[href^="mailto:"]') &&
      !el.innerHTML.includes('@') &&
      [...el.querySelectorAll('.mail-fields span')].map(s=>s.textContent).join(',')==='Gabriel,Name withheld'))
    }
    for(const size of ['200','100']){
     await p.locator('#size').selectOption(size)
     assert(await p.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1))
    }
    await section.locator('.source-back').last().click()
    await p.waitForFunction(()=>document.activeElement.classList.contains('source-link'))
    assert.equal(new URL(p.url()).hash,'#'+origin)
    assert(await link.isVisible())
    assert.equal(await section.isVisible(),false)
   }
   for(const path of ['/','/get-help','/my-story','/rights','/rights/data-sources']){
     await p.goto('https://projectgee.com'+path+'#practice')
     await checkNewTabIcons(p)
     const practice=p.locator('dialog[open] [data-panel=practice]')
     await practice.waitFor()
     assert.equal(await practice.locator('[data-topic]').count(),4)
     await p.reload()
     await practice.waitFor()
     await p.click('dialog #close')
     assert.equal(new URL(p.url()).hash,'')
     assert.equal(new URL(p.url()).pathname,path)
     assert.equal(await p.locator('dialog[open]').count(),0)
   }
   await p.goto('https://projectgee.com/')
   assert.deepEqual(errors,[])
   assert.equal(await p.locator('#visitorCount').isVisible(),width>760)
   await checkShare('.home-share','/')
   const signed=p.locator('.signed')
   const titleBox=await p.locator('#pledge').boundingBox()
   const ink=await signed.locator('svg').boundingBox()
   const levelInk=await signed.locator('svg path').last().evaluate(path=>{
    const matrix=path.getScreenCTM()
    const start=path.getPointAtLength(0).matrixTransform(matrix)
    const end=path.getPointAtLength(path.getTotalLength()).matrixTransform(matrix)
    return Math.abs(matrix.b)<0.0001 && Math.abs(start.y-end.y)<0.25
   })
   assert(levelInk,'The signature and underline must be level at '+width+'px')
   const pen=await signed.locator('svg path').first().evaluate(el=>{
     const css=getComputedStyle(el)
     return [css.stroke,parseFloat(css.strokeWidth)]
   })
   assert.deepEqual(pen,['rgb(0, 72, 63)',2.65],'Pledge handwriting must override the default icon stroke')
   const letter=await p.locator('.letter').boundingBox()
   assert(Math.abs(ink.x-titleBox.x)<1 && ink.y>=titleBox.y+titleBox.height && ink.width>=230)
   assert(letter.x>=ink.x+ink.width || letter.y>=(await signed.boundingBox()).y+(await signed.boundingBox()).height)
   assert.equal(await signed.locator('strong').innerText(),'Gabriel Xu Henderson')
   assert.equal(await signed.locator('span').innerText(),'Founder of Project Gee')
   assert.equal(await signed.locator('em').innerText(),'I’m an involuntary patient, too. I built Project Gee to help you find the words when it’s hardest to speak up.')
   assert(await signed.evaluate(el=>{
     const lines=Array.from(el.children,n=>n.getBoundingClientRect())
     return lines.every((line,i)=>line.right<=innerWidth && (!i || line.top>=lines[i-1].bottom))
   }))
   const paths=p.locator('.help .choices > a')
   assert.equal(await paths.count(),3)
   assert(await paths.evaluateAll(links=>links.every(a=>{
    const r=a.getBoundingClientRect()
    return r.height>=44 && r.left>=0 && r.right<=innerWidth+1 && a.scrollWidth<=a.clientWidth+1
   })),'All three help choices must fit at '+width)
   if(width>850)assert(await paths.evaluateAll(links=>new Set(links.map(a=>Math.round(a.querySelector('b').getBoundingClientRect().top))).size===1),'Align the bottom actions')
   const personal=p.locator('.hero .story-action')
   assert.equal(await personal.getAttribute('href'),'/my-story')
   assert.equal(await personal.getAttribute('target'),null)
   assert(await personal.isVisible())
   assert.equal(await personal.textContent(),'Gabriel’s Personal Journey →')
   assert.equal(await p.locator('.hero .free').textContent(),'Free to use. No account or name needed.')
   const note=await p.locator('.hero .free').boundingBox(),journey=await personal.boundingBox()
   assert(note.x+note.width<journey.x && Math.abs(note.y+note.height/2-journey.y-journey.height/2)<1,
     'Keep the free-use note and journey side by side at '+width)
   const lines=await p.locator('.action-info > *').evaluateAll(labels=>labels.map(label=>{
     const range=document.createRange()
     range.selectNodeContents([...label.childNodes].find(n=>n.nodeType===Node.TEXT_NODE && n.textContent.trim()))
     return range.getClientRects().length
   }))
   assert.deepEqual(lines,[1,1],'Keep both labels on one line at '+width)
   assert(journey.height>=44 && journey.x+journey.width<=width+1)
   assert.equal(await personal.locator('svg').count(),0)
   assert.equal(await personal.getAttribute('aria-label'),null)
   const [rights,advocate,chat]=await p.locator('.actions a').evaluateAll(links=>links.map(el=>el.getBoundingClientRect().toJSON()))
   assert.equal(await p.locator('.actions .primary').innerText(),'Explore Your Rights')
   assert.equal(await p.locator('.actions .primary svg').count(),0)
   const landingButtons=await p.locator('.hero .actions a').evaluateAll(links=>links.map(link=>{
     const {backgroundImage,color,borderColor,borderRadius}=getComputedStyle(link)
     return {backgroundImage,color,borderColor,borderRadius}
   }))
   assert.deepEqual(landingButtons,landingPalette,'Keep the same gradients and 5px corners at '+width)
   assert(rights.height>=48 && advocate.height>=44)
   assert(advocate.right<=chat.left && advocate.top===chat.top && chat.height===advocate.height)
   if(width>960){
     assert(rights.right<=advocate.left && rights.top===advocate.top && rights.height===advocate.height,
       'Align all three desktop actions at '+width)
     const copy=await p.locator('.hero .copy').boundingBox()
     assert(rights.left===copy.x && chat.right<=width)
   }else{
     assert(rights.bottom<=advocate.top && rights.left===advocate.left && Math.abs(rights.right-chat.right)<1)
   }
   assert.equal(await p.locator('.actions .secondary small').innerText(),'AI')
   const footer=p.locator('footer')
   const owner=p.locator('footer a.mac-admin')
   assert.equal(await owner.isVisible(),width>960)
   assert(await footer.isVisible())
   assert.equal(await owner.locator('..').locator('code').isVisible(),width>760)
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
   assert.equal(await footer.locator('.crisis-help a').count(),2)
   assert.equal(await footer.locator('a').count(),3)
   assert.equal(await footer.evaluate(el=>getComputedStyle(el).paddingBottom),width<=960?'18px':'5px')
   const language=p.getByRole('combobox',{name:'Language',exact:true})
   assert.deepEqual(await language.locator('option').allTextContents(),['English'])
   assert.equal(await language.inputValue(),await p.locator('html').getAttribute('lang'))
   const code=p.locator('header .language span')
   assert(await code.isVisible())
   assert.equal(await code.innerText(),'EN')
   assert(await language.evaluate(select=>{
     const r=select.getBoundingClientRect()
     for(let x=r.left+1;x<r.right;x++)
       if(document.elementFromPoint(x,r.top+r.height/2)!==select)return false
     return true
   }),'The globe, EN and arrow must all open the language selector')
   const left=await language.boundingBox(),right=await p.locator('#zoom').boundingBox()
   assert(left.width>=44&&left.height>=44&&left.width===right.width&&left.y===right.y)
   if(width<=960){
     const menu=await p.locator('#phone-nav-toggle').boundingBox()
     const brand=await p.locator('.masthead .brand').boundingBox()
     assert(menu.x+menu.width<=left.x&&left.x+left.width+12<=brand.x&&brand.x+brand.width+12<=right.x)
     if(width===320||width===390){
       // Simulate wider glyphs even on hosts without the Linux system font.
       assert(await p.locator('.motto').evaluate(el=>{
         const original=el.style.cssText
         try{
           el.style.fontFamily='Arial,sans-serif'
           el.style.letterSpacing='.085em'
           const range=document.createRange()
           range.selectNodeContents(el)
           return range.getClientRects().length<=2 && el.scrollWidth<=el.clientWidth+1 &&
             el.getBoundingClientRect().bottom<=el.closest('.masthead').getBoundingClientRect().bottom
         }finally{el.style.cssText=original}
       }),'Keep the advocacy line within two rows at '+width)
     }
     if(width===320){
       const wide=await p.locator('.masthead .brand').evaluate(el=>{
         const text=[...el.querySelectorAll('.wordmark,.motto')]
         const fonts=text.map(node=>node.style.fontFamily)
         text.forEach(node=>node.style.fontFamily='Arial,sans-serif')
         const rect=el.getBoundingClientRect().toJSON()
         text.forEach((node,i)=>node.style.fontFamily=fonts[i])
         return rect
       })
       assert(left.x+left.width+12<=wide.left&&wide.right+12<=right.x,
         'Keep 12px beside both header controls with the Arial fallback')
     }
   }else{
     const nav=await p.locator('header nav').boundingBox()
     assert(left.x+left.width+16<=nav.x&&nav.x+nav.width+16<=right.x)
     assert(Math.abs(left.x+right.x+right.width-width)<1)
   }
   await language.focus()
   assert(await language.evaluate(el=>getComputedStyle(el.parentElement).outlineStyle==='solid'))
   await language.selectOption({label:'English'})
   await language.press('Escape')
   assert.equal(await p.locator('#zoom').getAttribute('aria-expanded'),'false')
   const inline=p.locator('header nav > a')
   const toggle=p.locator('#phone-nav-toggle')
   assert.equal(await toggle.isVisible(),width<=960)
   if(width<=960){
     assert(!await inline.first().isVisible())
     assert(await p.locator('.actions a').evaluateAll(items=>items.every(a=>a.scrollWidth<=a.clientWidth+1)))
     await toggle.click()
     assert.equal(await toggle.getAttribute('aria-expanded'),'true')
     assert.equal(await p.locator('header .menu-help a:visible').count(),2)
     assert.equal(await p.locator('.menu-help .support-title').innerText(),await footer.locator('.support-title').innerText())
   }
   assert.equal(await p.locator('#moreToggle,#otherPages,#menu').count(),0)
   assert.deepEqual(await inline.allTextContents(),['My Story','Your Rights','Find an Advocate','Review Hearings','Complaints','Knowledge Base','Why G?','How it Works','Our Stats','Dev Platform'])
   assert.equal(await inline.last().getAttribute('href'),'https://developer-platform.projectgee.com/')
   assert.equal(await inline.last().getAttribute('rel'),'noreferrer')
   assert.equal(await p.locator('header a[href^="/#"],header nav [data-open],header nav a[href*="#"]').count(),0)
   assert.equal(new Set(await inline.evaluateAll(links=>links.map(a=>a.href))).size,10)
   assert(await inline.evaluateAll((links,w)=>{
     const nav=links[0].parentElement
     const rows=new Set(links.map(a=>a.offsetTop)).size
     const last=links.at(-1).getBoundingClientRect()
     const stats=links.at(-2).getBoundingClientRect()
     return last.top===stats.top&&last.left>=stats.right-1&&
       rows===(w<=680?5:w<=960?2:1)&&nav.scrollWidth<=nav.clientWidth+1&&links.every(a=>{
       const r=a.getBoundingClientRect()
       const label=document.createRange()
       label.selectNodeContents(a)
       const fits=r.height>=44 && (w>680 || label.getClientRects().length===1)
       return r.left>=-0.5&&r.right<=w+0.5&&fits&&a.scrollWidth<=a.clientWidth+1&&a.scrollHeight<=a.clientHeight+1
     })
   },width),'All ten links must fit with Dev Platform to the right of Our Stats at '+width)
   if(width===1024){
     await p.setViewportSize({width:961,height:880})
     assert(await inline.evaluateAll(links=>links.every(a=>{
       const range=document.createRange()
       for(const word of a.textContent.matchAll(/[a-z]+/gi)){
         range.setStart(a.firstChild,word.index)
         range.setEnd(a.firstChild,word.index+word[0].length)
         if(range.getClientRects().length>1)return false
       }
       return true
     })),'Keep each word intact at the narrowest desktop width')
     await p.setViewportSize({width,height:880})
   }
   assert(await p.locator('header nav a[href="/rights/how-it-works"]').isVisible())
   assert(await p.locator('header nav a[href="/rights/how-it-works?view=stats"]').isVisible())
   await checkLinkHover(p,'header a:visible')
   if(width<=960){
     await p.keyboard.press('Escape')
     assert(!await inline.first().isVisible())
     assert.equal(await toggle.getAttribute('aria-expanded'),'false')
   }
   assert.equal(await p.locator('.motto').textContent(),'Involuntary Patient Advocacy Organization')
   assert.equal(await p.locator('.wordmark em').evaluate(el=>getComputedStyle(el).fontStyle),'italic')
   assert(await p.locator('.motto').evaluate(el=>el.scrollWidth<=el.clientWidth+1 &&
     el.getBoundingClientRect().bottom<=el.closest('.masthead').getBoundingClientRect().bottom))
   if(width>760) assert.match(await footer.innerText(),/privately funded advocacy organization for involuntarily committed patients in BC \| We do not accept donations\./)
   assert.match(await footer.innerText(),/Canada · 24\/7/)
   for(const scheme of ['tel','sms']){
     const button=footer.locator('a[href^="'+scheme+':988"]')
     assert(await button.evaluate(a=>a.offsetHeight>=44 && getComputedStyle(a,'::before').top==='5px'))
   }
   assert.equal(await p.locator('form,[type=password],a[href*=login]').count(),0)
   assert(!/log in|login|sign in|sign up/i.test((await p.locator('body').innerText()).replace(await owner.innerText(),'')))
   const fit=async()=>assert(await p.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1&&[...document.querySelectorAll('dialog[open]')].every(d=>d.scrollWidth<=d.clientWidth+1)),width+' overflow')
   const mast=await p.locator('.masthead').boundingBox()
   const bannerHeight=width<=960?46:61
   assert((await p.locator('.masthead .brand').boundingBox()).height>=44,'Brand tap area at '+width)
   assert(Math.abs(mast.height-bannerHeight)<0.1,'Shared banner height at '+width)
   assert.equal(await p.locator('.masthead .mission-link b').textContent(),'Our mission')
   const logo=await p.locator('.masthead .brand img').boundingBox()
   assert(Math.abs(logo.y+logo.height/2-mast.y-(bannerHeight-1)/2)<1)
   const bedrock=p.locator('.masthead a.hosting')
   assert.equal(await bedrock.isVisible(),width>960)
   assert.equal(await bedrock.getAttribute('href'),'https://aws.amazon.com/bedrock/')
   assert.equal(await bedrock.getAttribute('target'),'_blank')
   assert.equal(await bedrock.getAttribute('aria-label'),'Explore Amazon Bedrock (opens in a new tab)')
   assert.equal(await bedrock.locator('svg.gee-external').count(),0)
   const mark=await p.locator('.masthead .wordmark').boundingBox()
   const gap=width<=960?12:width<=1140?14:18
   assert(Math.abs(mark.x-logo.x-logo.width-gap)<0.1,'Shield gap at '+width)
   await fit()
   if(process.env.SNAPS)await p.screenshot({path:'work/landing-'+width+'.png',fullPage:true})
   assert.equal(await p.locator('.eyebrow').textContent(),'Involuntary patient advocacy')
   const recruit=p.locator('main .recruit')
   const dismiss=recruit.getByRole('button',{name:'Close recruitment banner',exact:true})
   const contact=recruit.getByRole('link',{name:'Reach out now',exact:true})
   const invitation='We’re recruiting passionate software engineers and registered nurses to contribute as volunteers to our platform.'
   assert.equal(await recruit.locator('p').innerText(),'🙋 '+invitation)
   assert.equal(await contact.getAttribute('aria-describedby'),'recruiting')
   assert.equal(await recruit.locator('#recruiting > [aria-hidden="true"]').innerText(),'🙋')
   assert.equal(await contact.getAttribute('href'),'mailto:admin@projectgee.com')
   assert.equal(await contact.getAttribute('target'),null)
   const linkBox=await contact.boundingBox()
   assert(linkBox.height>=44 && linkBox.y+linkBox.height<=(await p.locator('.eyebrow').boundingBox()).y)
   const message=recruit.locator('p')
   const recruitLead=message.locator('strong')
   assert.equal(await recruitLead.innerText(),'We’re recruiting')
   assert.equal(await recruitLead.evaluate(el=>getComputedStyle(el).fontStyle),'italic')
   assert.equal(await message.evaluate(el=>getComputedStyle(el).fontStyle),'normal')
   assert.equal(await message.evaluate(el=>getComputedStyle(el).textAlign),'center')
   const messageBox=await message.boundingBox()
   const closeBox=await dismiss.boundingBox()
   assert(closeBox.width>=44&&closeBox.height>=44&&closeBox.x+closeBox.width<=width)
   for(const item of [messageBox,linkBox]){
     assert(item.x+item.width<=closeBox.x+1||item.y>=closeBox.y+closeBox.height,'Keep the close button clear at '+width)
   }
   const centred=(left,right)=>Math.abs((left+right-width)/2)<1
   if(linkBox.y>=messageBox.y+messageBox.height-1){
     assert(centred(messageBox.x,messageBox.x+messageBox.width),'Centre the recruitment message at '+width)
     assert(centred(linkBox.x,linkBox.x+linkBox.width),'Centre the contact link at '+width)
   }else{
     assert(centred(messageBox.x,linkBox.x+linkBox.width),'Centre the recruitment row at '+width)
   }
   assert.match(await p.locator('.hero .offer').innerText(),/under the authority of the B\.C\. Mental Health Act/)
   assert.equal(await p.locator('.hero .offer i').innerText(),'Mental Health Act')
   assert.equal(await p.locator('.actions .secondary').getAttribute('aria-label'),'Chat with Gee AI')
   assert.deepEqual(await p.locator('.actions a').evaluateAll(links=>links.map(el=>el.getAttribute('href'))),['/rights','#support','#gee'])
   assert.equal(await p.locator('header nav a[href*="#"]').count(),0)
   for(const key of ['gee','words','support']){
     const trigger=p.locator('main [data-open="'+key+'"]').last()
     await trigger.click()
     assert.equal(await p.locator(':modal').count(),0)
     assert.equal(await p.locator('main').isVisible(),false)
     assert.equal(new URL(p.url()).hash,'#'+key)
     assert(await p.locator('dialog [data-panel="'+key+'"]').isVisible())
     await fit()
      if(key==='words'){
       const size=p.locator('dialog .phrase-size').first()
       const opinion=p.getByRole('heading',{name:'I want a second opinion.'})
       assert(await opinion.isVisible())
       assert.equal(await opinion.evaluate(el=>el.nextElementSibling.textContent),
        '“I’d like a second opinion about my treatment. Could you help me make that request?”')
       const phrase=p.locator('dialog blockquote').first()
       const font=()=>phrase.evaluate(el=>parseFloat(getComputedStyle(el).fontSize))
       const before=await font()
       await size.click();assert(await font()>before);await fit()
       await size.click();assert.equal(await font(),before)
      }
     if(key==='gee'){
       const chatPanel=p.locator('dialog [data-panel=gee]')
       const hello=chatPanel.locator('.chat-hello')
       assert(await hello.isVisible())
       assert.equal(await hello.locator('h3').textContent(),'Hi, I’m Gee')
       assert.equal(await chatPanel.locator('.chat-links,.chat-about,[data-open=practice],[data-open=support]').count(),0)
       const contract=hello.locator('.about-chat a')
       assert.equal(await contract.textContent(),'Rules I follow')
       assert.equal(await contract.getAttribute('href'),'https://github.com/Project-Gee-MH-Advocacy/GeeBackendService/blob/main/outputs/Gee-Operating-Contract.md')
       assert.equal(await contract.getAttribute('rel'),'noreferrer')
       assert.equal(await contract.getAttribute('target'),'_blank')
       assert.doesNotMatch(await chatPanel.innerText(),/preview/i)
       assert.doesNotMatch(await p.locator('.actions .secondary').getAttribute('aria-label'),/preview/i)
       assert.equal(await chatPanel.locator('.chat-prompts button').count(),3)
       await checkSuggestions(chatPanel)
       await p.mouse.move(0,0)

       assert(await p.locator('body>dialog[open]').evaluate(el=>{
         const r=el.getBoundingClientRect()
         const expected=matchMedia('(max-width:900px),(max-height:620px)').matches?innerWidth:innerWidth*.9
         return Math.abs(r.width-expected)<2 && Math.abs(r.left+r.right-innerWidth)<2 &&
           el.querySelector('.ask-area').getBoundingClientRect().bottom<=innerHeight+1
       }),'Chat must follow the viewport and keep the composer visible')
       const input=p.locator('dialog textarea'),send=p.locator('dialog .send-question')
       const keys=chatPanel.locator('#send-keys')
       assert.equal(await chatPanel.getByRole('textbox',{name:'Ask Gee',exact:true}).count(),1)
       assert.equal(await input.getAttribute('placeholder'),'Ask a question\u00a0…')
       const hint=chatPanel.locator('.ask-hint')
       assert.equal(await hint.innerText(),'AI can make mistakes, check all facts.')
       assert.equal(await chatPanel.locator('.ask-area .ask-hint').count(),0)
       assert(await hint.evaluate(el=>{
         const title=el.closest('.chat-tools').querySelector('#heading').getBoundingClientRect()
         const box=el.getBoundingClientRect()
         return box.height>0&&box.top>=title.bottom-1&&Math.abs(box.left-title.left)<1&&
           box.bottom<=el.closest('.chat-tools').getBoundingClientRect().bottom&&el.scrollWidth<=el.clientWidth+1
       }),'Show the AI notice directly below the chat title at '+width)
       assert(await input.evaluate(el=>parseFloat(getComputedStyle(el.closest('.composer')).borderRadius)<=10))
       const mobile=width<=900
       assert.equal(await keys.isVisible(),!mobile)
       assert.deepEqual(await keys.locator('kbd:visible').allInnerTexts(),mobile?[]:['Ctrl','Enter'])
       assert.equal(await input.getAttribute('aria-describedby'),mobile?'ask-hint':'send-keys ask-hint')
       if(!mobile)assert(await keys.evaluate(el=>{
         const hint=el.getBoundingClientRect(),box=el.previousElementSibling.getBoundingClientRect()
         return el===document.getElementById('send-keys')&&hint.left>=box.left&&hint.right<=box.right&&hint.bottom<=box.bottom&&hint.top>box.top+35
       }))
       const visibleRows=async rows=>assert(await input.evaluate((el,n)=>{
         const css=getComputedStyle(el),padding=parseFloat(css.paddingTop)+parseFloat(css.paddingBottom)
         return Math.floor((el.clientHeight-padding)/parseFloat(css.lineHeight))===n&&
           parseFloat(getComputedStyle(el.closest('.ask-area')).paddingTop)>=14
       },rows),rows+' visible lines with space above the input at '+width)
       await visibleRows(6)
       await input.fill('one\ntwo\nthree\nfour\nfive\nsix')
       await visibleRows(6)
       const sendBox=await send.boundingBox()
       for(const length of [359,360,400]){
         await input.fill('a'.repeat(length))
         assert.equal(await chatPanel.locator('.draft-status').isVisible(),length>=360)
         assert.equal((await send.boundingBox()).x,sendBox.x)
         await checkSendPlacement(send,mobile)
       }
       await input.fill('one\ntwo\nthree\nfour\nfive\nsix\nseven')
       await visibleRows(7)
       assert(await keys.isHidden())
       assert(await input.evaluate(el=>el.scrollHeight<=el.clientHeight+1))
       await input.press('End')
       await input.press('Enter')
       await visibleRows(7)
       assert(await input.evaluate(el=>el.scrollHeight>el.clientHeight))
       await input.fill('')
       await visibleRows(6)
       const draft=async s=>{await input.fill(s);await showReply(()=>send.click());assert.equal(await input.inputValue(),'')}
       const last=p.locator('.gee-turn').last()
       const showReply=async submit=>{
         const counted=p.waitForResponse('https://projectgee.com/answer-metrics')
         await submit()
         assert(await hello.isHidden())
         const guide=last.locator('.local-reference')
         // The mocked service is offline. The separate guide must open by itself.
         if(await guide.count()){
           await last.locator('.local-reference[open] .answer-text').waitFor()
           assert.equal(await guide.locator('.answer-label').innerText(),'Prepared guide')
         }
         await counted
         await last.locator('.answer-text').waitFor()
         assert.equal(await chatPanel.locator('.practical-picker').count(),0)
         assert.equal(await last.locator('.gp-vote,.answer-feedback').count(),0)
         assert.doesNotMatch(await last.textContent(),/Rate (this )?answer/i)
       }
       const check=async (q,expected)=>{await draft(q);assert.match(await last.innerText(),expected,q);await fit()}
       assert(await input.isVisible());assert(await send.isDisabled())
       const options=chatPanel.locator('.chat-more')
       const menu=options.locator('summary')
       const reportButton=options.locator('.gp-report')
       const clearChat=async()=>{
         await menu.click()
         await options.locator('.erase').click()
         assert(!await options.evaluate(d=>d.open))
         assert.equal(await chatPanel.locator('.chat-exchange').count(),0)
         assert(await hello.isVisible())
         await visibleRows(width===320?3:6)
       }
       assert.equal(await menu.getAttribute('aria-label'),'Chat options')
       assert.equal(await send.getAttribute('aria-label'),'Send')
       assert.equal(await send.innerText(),'Send')
       await checkSendPlacement(send,mobile)
       assert(await send.evaluate(button=>{
         const icon=button.querySelector(':scope > svg[aria-hidden="true"][focusable="false"]')
         const box=button.getBoundingClientRect(),mark=icon?.getBoundingClientRect()
         const label=button.querySelector('span').getBoundingClientRect()
         return mark?.width>=22&&mark.height>=22&&
           Math.abs(mark.top+label.bottom-box.top-box.bottom)<2&&
           mark.bottom<label.top&&label.bottom<=box.bottom&&label.height>0&&
           [mark,label].every(r=>Math.abs(r.x+r.width/2-box.x-box.width/2)<=2)&&
           button.scrollWidth<=button.clientWidth&&button.scrollHeight<=button.clientHeight&&
           getComputedStyle(icon).fill===getComputedStyle(button).color
       }),'Send has a centered plane above its label beside the draft at '+width)
       assert(await send.locator('svg path').evaluate(path=>{
         const inside=(x,y)=>path.isPointInFill(new DOMPoint(x,y))
         return inside(22,3)&&inside(3,11)&&inside(18,20)&&!inside(12,3)&&!inside(3,20)
       }),'The folded Send plane points to the upper right')
       await input.fill('   ')
       assert(await send.isDisabled())
       await input.fill('')
       assert.equal(await chatPanel.locator('#heading').textContent(),'Chat with Gee AI')
       assert(await input.evaluate(el=>parseFloat(getComputedStyle(el).fontSize)>=16))
       assert(await p.locator('body>dialog[open]').evaluate(dialog=>{
         const banner=dialog.querySelector('.chat-tools'),r=banner.getBoundingClientRect()
         const controls=['#heading','.chat-more summary','#close']
         return Math.abs(r.top-dialog.getBoundingClientRect().top)<1 && r.height<=(innerWidth>700?80:120) &&
           getComputedStyle(banner).backgroundColor==='rgb(255, 255, 255)' &&
           getComputedStyle(banner).color==='rgb(12, 48, 70)' &&
           controls.every(selector=>{
             const el=banner.querySelector(selector)||dialog.querySelector(selector),b=el.getBoundingClientRect()
             return b.width>0 && b.height>0 && b.left>=r.left && b.right<=r.right && b.top>=r.top && b.bottom<=r.bottom &&
               (!el.matches('button,summary') || (b.height>=44 && el.contains(document.elementFromPoint(b.x+b.width/2,b.y+b.height/2))))
           })
       }),'Chat identity, title and controls must fit together in one banner')
       assert(!await reportButton.isVisible())
       await menu.press('Enter')
       assert(await reportButton.isVisible())
       assert.equal(await options.locator('input,label').count(),0)
       assert.deepEqual(await options.locator('button').allInnerTexts(),['Report a bug','Clear chat'])
       const readable=async()=>assert(await reportButton.evaluate(button=>{
         const rgb=color=>color.match(/[\d.]+/g).map(Number)
         const luminance=channels=>channels.slice(0,3).reduce((sum,value,i)=>{
           const v=value/255
           return sum+[.2126,.7152,.0722][i]*(v<=.04045?v/12.92:((v+.055)/1.055)**2.4)
         },0)
         const style=getComputedStyle(button),bg=rgb(style.backgroundColor),alpha=bg[3]??1
         const menu=rgb(getComputedStyle(button.parentElement).backgroundColor)
         const back=luminance(menu.map((v,i)=>bg[i]*alpha+v*(1-alpha)))
         const ink=luminance(rgb(style.color))
         return (Math.max(ink,back)+.05)/(Math.min(ink,back)+.05)>=4.5
       }),'Report a bug text contrast must reach 4.5 to 1')
       await readable()
       await p.keyboard.press('Tab')
       assert(await reportButton.evaluate(b=>b===document.activeElement))
       await readable()
       await menu.focus()
       await reportButton.hover()
       await readable()
       await p.keyboard.press('Escape')
       assert(await chatPanel.isVisible())
       assert(!await options.evaluate(d=>d.open))
       assert(await menu.evaluate(el=>el===document.activeElement))
       await menu.click()
       assert(await options.locator('button').evaluateAll(items=>items.length===2&&items.every(el=>{
         const r=el.getBoundingClientRect()
         return r.left>=0&&r.right<=innerWidth+1&&r.height>=44&&r.bottom<=innerHeight&&
           el.contains(document.elementFromPoint(r.x+r.width/2,r.y+r.height/2))
       })),'Both menu actions must be reachable')
       await reportButton.click()
       assert.equal(await p.locator(':modal').count(),0)
       assert(await p.locator('dialog.gp-issue').isVisible())
       assert.equal(await p.locator('.gp-issue :is(input,textarea)').count(),0)
       await p.locator('.gp-issue button').first().click()
       await p.locator('.gp-issue').waitFor({state:'detached'})
       assert.equal(counts.length,0)
       assert(await input.isVisible())
       if(width===320)await p.setViewportSize({width,height:568})
       if(process.env.SNAPS)await p.screenshot({path:'work/ask-start-'+width+'.png'})
       const question=p.locator('dialog .chat-prompts button').first()
       assert.equal(await question.innerText(),'Why can’t I leave?')
       const composerFill=el=>getComputedStyle(el).backgroundColor
       const emptyFill=await input.evaluate(composerFill)
       const idleSend=await send.evaluate(composerFill)
       assert.equal(emptyFill,'rgb(255, 255, 255)')
       await input.fill('Keep this fictional draft')
       assert.equal(await input.evaluate(composerFill),emptyFill)
       assert.equal(await send.evaluate(composerFill),'rgb(0, 103, 95)')
       assert.notEqual(await send.evaluate(composerFill),idleSend)
       assert(await input.evaluate(el=>parseFloat(getComputedStyle(el.closest('.composer')).outlineWidth)>=2))
       await question.click()
       assert.equal(await input.inputValue(),'Keep this fictional draft')
       assert(await hello.isVisible())
       assert.equal(await chatPanel.locator('.chat-exchange').count(),0)
       assert.equal(counts.length,0)
       await input.fill('')
       await showReply(()=>question.click())
       await checkSuggestions(chatPanel)
       assert.equal(await input.inputValue(),'')
       assert.equal(await chatPanel.locator('.chat-exchange').count(),1)
       assert.equal(await chatPanel.locator('.chat-question,.patient-summary,.hidden-message').count(),0)
       assert.doesNotMatch(await chatPanel.locator('.chat-log').textContent(),/Why can’t I leave\?|In short,|Your topic:/)
       assert.deepEqual(await chatPanel.locator('.speaker strong').allInnerTexts(),['PATIENT','GEE AGENT'])
       assert(await chatPanel.locator('.speaker time').evaluateAll(ts=>ts.length===2&&ts.every(t=>t.textContent&&Number.isFinite(Date.parse(t.dateTime)))))
       const patient=chatPanel.locator('.chat-exchange > .patient-bubble')
       assert(await patient.isVisible())
       const patientGreen='rgb(216, 246, 228)',agentBlue='rgb(229, 242, 255)'
       assert.equal(await patient.evaluate(composerFill),patientGreen)
       assert(await patient.locator('.privacy-note').isVisible())
       assert.equal(await keys.isVisible(),!mobile)
       if(!mobile)assert.equal(await keys.innerText(),'Enter adds a line. Ctrl + Enter to send.')
       const hiddenPatient='Patient'+await patient.locator('time').textContent()+'Message redacted for privacy (show)'
       assert.equal(await patient.textContent(),hiddenPatient)
       const toggle=patient.getByRole('button')
       const checkAction=async words=>{
         const action=toggle.locator('.message-action')
         assert.equal(await action.innerText(),'('+words+')')
         assert.equal(await action.evaluate(el=>getComputedStyle(el).textDecorationLine),'none')
         assert.equal(await action.locator('span').innerText(),words)
         assert.equal(await action.locator('span').evaluate(el=>getComputedStyle(el).textDecorationLine),'underline')
       }
       await checkAction('show')
       assert(await patient.evaluate(el=>{
         const label=el.querySelector('.privacy-note')
         const note=label.getBoundingClientRect()
         const action=el.querySelector('.message-action').getBoundingClientRect()
         const button=el.querySelector('button').getBoundingClientRect()
         return getComputedStyle(label).fontWeight==='700'&&
           note.height<=parseFloat(getComputedStyle(label).lineHeight)+1&&
           note.right<=action.left&&Math.abs(note.top-action.top)<=1&&
           button.width>=el.clientWidth-1&&button.height>=el.clientHeight-1&&
           el.scrollWidth<=el.clientWidth+1
       }),'Keep (show) beside the bold redaction in one button at '+width)
       assert.equal(await toggle.getAttribute('aria-expanded'),'false')
       assert((await toggle.boundingBox()).height>=44)
       await input.fill('Keep this draft')
       await patient.locator('.privacy-note').click()
       assert.equal(await toggle.getAttribute('aria-expanded'),'true')
       await checkAction('hide')
       assert.equal(await patient.locator('.sent-message').innerText(),'Why can’t I leave?')
       assert.equal(await patient.evaluate(composerFill),patientGreen)
       await patient.locator('.sent-message').click()
       assert.equal(await patient.textContent(),hiddenPatient)
       await patient.locator('.speaker').click()
       assert.equal(await toggle.getAttribute('aria-expanded'),'true')
       await toggle.press('Space')
       assert.equal(await patient.textContent(),hiddenPatient)
       await toggle.press('Enter')
       assert.equal(await toggle.getAttribute('aria-expanded'),'true')
       await toggle.locator('.message-action').click()
       assert.equal(await patient.textContent(),hiddenPatient)
       assert.equal(await toggle.getAttribute('aria-expanded'),'false')
       assert.equal(await input.inputValue(),'Keep this draft')
       await input.fill('')
       const replyFill=await chatPanel.locator('.chat-exchange > .gee-bubble').evaluate(composerFill)
       assert.equal(replyFill,agentBlue)
       assert.equal(new Set([replyFill,emptyFill,await patient.evaluate(composerFill)]).size,3)
       await chatPanel.locator('.turn-cue').filter({hasText:/^Your turn/}).waitFor()
       await visibleRows(width===320?3:6)
       assert.equal(counts.length,1)
       await clearChat()
       counts.length=0
       await input.fill('Can I ask for a review hearing?')
       assert.equal(await input.getAttribute('aria-keyshortcuts'),mobile?null:'Control+Enter Meta+Enter')
       assert.equal(await input.getAttribute('enterkeyhint'),'enter')
       await input.press('End');await input.press('Enter');await input.press('Shift+Enter')
       assert((await input.inputValue()).endsWith('\n\n'))
       for(const modifier of [{repeat:true},{isComposing:true},{keyCode:229},{shiftKey:true},{altKey:true}]){
         await input.dispatchEvent('keydown',{key:'Enter',ctrlKey:true,...modifier})
       }
       assert(await hello.isVisible())
       assert.equal(counts.length,0)
       if(mobile){
         await input.press('Control+Enter')
         await input.press('Meta+Enter')
         assert.equal(await input.inputValue(),'Can I ask for a review hearing?\n\n')
         assert.equal(await chatPanel.locator('.chat-exchange').count(),0)
       }
       await showReply(()=>mobile?send.click():input.press(width===1440?'Meta+Enter':'Control+Enter'))
       assert.equal(await chatPanel.locator('.chat-exchange').count(),1)
       assert.equal(await input.inputValue(),'')
       assert.match(await last.innerText(),/section 22/)
       assert(await last.evaluate(el=>{
         const answer=el.querySelector('.answer-text'),rect=answer.getBoundingClientRect()
         const stream=el.closest('.chat-stream').getBoundingClientRect()
         const extra=[el.querySelector('blockquote'),el.querySelector('.answer-sources > summary')]
         return rect.top>=stream.top-1 && rect.top+parseFloat(getComputedStyle(answer).lineHeight)<=stream.bottom &&
           extra.every(n=>n&&n.getBoundingClientRect().top>=rect.bottom-1&&parseFloat(getComputedStyle(n).fontSize)<parseFloat(getComputedStyle(answer).fontSize))
       }),'The reply should lead the suggested wording and checks at '+width)
       if(width===320){
         await patient.getByRole('button',{name:/\(show\)/}).click()
         assert(await patient.evaluate(el=>{
           const box=s=>el.querySelector(s).getBoundingClientRect()
           return box('.sent-message').top>=box('.speaker').bottom
         }),'The revealed question must clear the timestamp at 320px')
         await patient.getByRole('button',{name:/\(hide\)/}).click()
       }
       const sources=last.locator('.answer-sources > summary')
       assert.equal(await sources.innerText(),'📖')
       assert.equal(await sources.getAttribute('aria-label'),'See sources for this answer')
       assert(await last.locator('.direct-source').first().isHidden())
       assert(await last.locator('.answer-head .fact-checker-confidence').isVisible())
       assert(await last.locator('.fact-checker-reason').isHidden())
       assert.equal(await last.getByRole('meter').getAttribute('aria-valuetext'),'High')
       if(process.env.SNAPS)await p.screenshot({path:'work/ask-reply-'+width+'.png'})
       await sources.click()
       assert.equal(await last.locator('.direct-source').count(),2)
       await checkNewTabIcons(p)
       assert(await last.locator('.direct-source').first().isVisible())
       assert(await last.locator('.direct-source').evaluateAll(links=>links.every(a=>
         a.lastElementChild?.matches('svg.gee-external')&&!getComputedStyle(a,'::before').content.includes('🔗'))))
       assert(await last.locator('.fact-checker-confidence').isVisible())
       assert.equal(await last.locator('.direct-source').first().getAttribute('href'),'https://www.bclaws.gov.bc.ca/civix/document/id/complete/statreg/96288_01#section25')
       await sources.click()
       assert(await last.locator('.answer-head .fact-checker-confidence').isVisible())
       assert(await last.locator('.direct-source').first().isHidden())
       await check('What next?',/Use Form 7 to ask/)
       const followUp=chatPanel.locator('.chat-exchange').last()
       assert.equal(await followUp.locator('.patient-bubble').evaluate(composerFill),patientGreen)
       assert.equal(await followUp.locator('.gee-bubble').evaluate(composerFill),agentBlue)
       await check('I would like a second opinion about my treatment',/another medical opinion/)
       await check('How do I get an independent rights advisor?',/independent of your care team/)
       await check('Can I get an advocate for my hearing?',/1-888-685-6222/)
       await check('What is the capital of Peru?',/Lima/)
       await check('My name is TestExample, PHN 9230123481. What are my rights?',/personal details private/)
       assert.equal(await patient.last().locator('button').count(),0)
       await check('My name is TestExample and I can’t breathe',/call button now/)
       assert.equal(await patient.last().locator('button').count(),0)
       assert(!/TestExample|9230123481|Peru/.test(await p.locator('dialog').innerText()))
       assert.equal(await p.evaluate(()=>localStorage.length+sessionStorage.length),0)
       assert.equal(await p.locator('.gee-turn .fact-checker-confidence').count(),7)
       assert.deepEqual(await p.locator('.gee-turn .fact-checker-grade').allInnerTexts(),[...Array(5).fill('HIGH'),...Array(2).fill('NOT SCORED')])
       assert.equal(counts.length,8)
       assert.deepEqual(counts.map(c=>c[4]),['1','1','1','1','1','0','0','0'])
       assert(counts.every(c=>/^a[0-4][01][01][0-5]7(?:[1-6]{0,12}|[89])$/.test(c)))
       await clearChat();assert.equal(await p.locator('.gee-turn').count(),0)
       await input.fill('draft to clear')
       await p.keyboard.press('Escape')
       await p.click('.actions .secondary')
       assert.equal(await input.inputValue(),'')
       assert(await hello.isVisible())
       if(width===320)await p.setViewportSize({width,height:880})
       await p.keyboard.press('Escape')
       await p.click('main [data-open=words]')
       await p.click('dialog [data-open=practice]')
       assert(await p.locator('dialog [data-panel=practice]').isVisible())
       counts.length=0

       for(const btn of await p.locator('dialog [data-topic]').all()){
         await btn.click();const words=p.locator('dialog blockquote'),before=await words.textContent()
         await p.waitForSelector('dialog .gp-vote button')
         assert.equal(await p.locator('dialog .response details:not(.fact-checker-confidence) summary').innerText(),'Answer checks · 3/4 checks')
         await p.getByRole('button',{name:'Try another way'}).click();assert.notEqual(await words.textContent(),before)
         await p.waitForSelector('dialog .gp-vote button')
         await fit()
       }
       await p.locator('dialog .gp-vote button').first().evaluate(b=>{b.click();b.click()})
       await p.getByText('Rating shared.',{exact:true}).waitFor()
       await p.locator('dialog .gp-report').click()
       await p.selectOption('.gp-issue select','b1')
       await p.locator('.gp-issue button').last().click()
       await p.getByText('Report sent. Thank you.',{exact:true}).waitFor()
       await p.locator('.gp-issue button').click()
       assert.deepEqual(counts,[...Array(8).fill('a30007'),'r1','b1'])
     }
     await p.keyboard.press('Escape');assert(!await p.locator('dialog').isVisible())
   }
   // The public entry counter and the dated production figures are separate.
   let refreshed=false
   await p.route('**/statistics/summary',async r=>{
     const h=await r.request().allHeaders()
     assert.equal(r.request().url(),'https://projectgee.com/statistics/summary')
     assert.equal(r.request().method(),'GET')
     assert(!h.cookie&&!h.referer&&!h.authorization)
     const chat={Answers:20,SlowAnswer:3,NoMatch:2,Friction:4,AutoCheckError:0,
       AutoPass:14,AutoWrongAnswer:2,AutoUngraded:refreshed?4:3,IntentMismatch:1,WordingMismatch:0,SourceMismatch:1,
       ClaimAudits:18,ClaimRepliesPassed:14,ClaimRepliesBlocked:2,ClaimRouteBlocked:1,
       ClaimAuditIncomplete:0,NoFactualClaim:2,ClaimsPresented:25,
       ClaimsSupported:27,ClaimsContradicted:1,ClaimsUnsubstantiated:2,
       ClaimsMissingCondition:0,ClaimsWrongNumber:0,ClaimsInvalidEvidence:0}
     const web={entry:15,help:2,guide:1,story:0,about:0,sources:0,privacy:1,how:1,
       traffic_tool0:8,traffic_tool1:1,traffic_tool2:2,traffic_tool3:0,traffic_tool4:1,traffic_tool5:3,
       speed_reports:12,speed_compact:5,speed_wide:7,speed_first:8,speed_firstslow:1,
       speed_paint:10,speed_paintslow:0,speed_dom:12,speed_domslow:3,
       speed_load:10,speed_loadslow:2,speed_compactknown:4,speed_compactslow:2,speed_wideknown:6,speed_wideslow:0}
     return r.fulfill({json:{version:1,at:2000000000,pageViews3d:views,periods:[1,7,30].map(days=>({days,
       chat:days===1?{...chat,ClaimsSupported:null,ClaimsWrongNumber:null,AutoPass:null,ClaimAudits:null}:
         days===30?{...chat,Friction:1,AutoUngraded:6,ClaimAudits:21,ClaimsPresented:28}:chat,
       web:days===30?null:days===1?{...web,guide:null,traffic_tool1:null,speed_compactknown:1,speed_wideknown:0,
         speed_first:13,speed_paintslow:null,speed_dom:0,speed_domslow:0}:web}))}})
   })
   if(width<=960&&!await inline.first().isVisible())await toggle.click()
   await p.click('header nav a.stats-link')
   await p.waitForURL('https://projectgee.com/rights/how-it-works?view=stats')
   assert.equal(await p.title(),'Our Stats | Project Gee')
   assert.equal(await p.locator('main h1').innerText(),'Our Stats')
   assert.equal(await p.locator('header nav [aria-current]').textContent(),'Our Stats')
   await checkLinkHover(p,'.gs-jump a:visible')
   assert.equal(await p.locator('main .hero,main .how-nav,dialog[open]').count(),0)
   assert.equal(await p.locator('.gs [data-measure]').count(),35)
   assert.deepEqual(await p.locator('.gs-body>section').evaluateAll(nodes=>nodes.map(n=>n.id)),
     ['chat-stats','website','answers','original','speed','definitions'])
   const selected=p.locator('[data-period][aria-pressed=true]')
   assert.deepEqual(await selected.allInnerTexts(),['7 days','7 days'])
   assert.match(await p.locator('#chat-stats .gs-stamp').innerText(),/Snapshot .*UTC/)
   // The three slow replies and two unmatched replies overlap by one.
   const live=p.locator('.gs-live')
   await live.getByText('20 replies measured',{exact:true}).waitFor()
   const gauges=live.locator('.gs-dial')
   const arcs=()=>gauges.evaluateAll(nodes=>nodes.map(d=>d.querySelector('circle+circle')?.getAttribute('stroke-dasharray')??null))
   assert.deepEqual(await gauges.locator('strong').allTextContents(),['90%','80%'])
   assert.deepEqual(await arcs(),['90 100','80 100'])
   assert.equal(await gauges.locator('svg[aria-hidden="true"]').count(),2)
   const checkCircles=async()=>assert(await gauges.evaluateAll(nodes=>nodes.every(d=>{
     const face=d.querySelector('svg').getBoundingClientRect()
     const value=d.querySelector('strong').getBoundingClientRect()
     return face.width>0&&Math.abs(face.width-face.height)<1&&value.width<face.width*.8&&
       Math.abs(value.left+value.width/2-face.left-face.width/2)<1&&
       getComputedStyle(d.querySelector('circle+circle')).strokeLinecap==='butt'
   })),'Keep each percentage inside its circle and small gaps visible')
   await checkCircles()
   assert.match(await live.innerText(),/27 of 30 graded claims had support\.\s*3 lacked full support/)
   assert.deepEqual(await live.locator('.gs-replies .gs-gauge h3').allTextContents(),['Topic matched, under 2,000 ms','Slow or unmatched'])
   const split=live.locator('.gs-replies .gs-gauge small')
   assert.deepEqual(await split.allTextContents(),['16 replies','4 replies (20%)','1 had both. Counted once.'])
   assert.deepEqual(await live.locator('.gs-grid b').allTextContents(),['15%','10%','0%'])
   const grades=live.locator('.gs-grades')
   assert.equal(await grades.locator('small').first().innerText(),'16 of 20 replies graded (80%)')
   assert.match(await grades.innerText(),/4 without a recorded grade/)
   assert.deepEqual(await grades.locator('span').allTextContents(),['14 passed','2 flagged','3 ungraded','1 missing'])
   assert.deepEqual(await grades.locator('rect').evaluateAll(bars=>bars.map(b=>[+b.getAttribute('x'),+b.getAttribute('width'),getComputedStyle(b).stroke])),
     [[0,14,'none'],[14,2,'none'],[16,3,'none'],[19,1,'none']])
   assert.equal(await p.locator('.gs-checks dd').nth(1).textContent(),'—')
   const speed=p.locator('.gs-speed')
   assert.equal(await speed.locator('strong').innerText(),'80%')
   assert.match(await speed.innerText(),/8 of 10 timed loads under 3,000 ms/)
   assert.match(await speed.innerText(),/10 full load times.*20 page loads/)
   if(width<=850)assert((await speed.boundingBox()).y<(await p.locator('.gs-pages').boundingBox()).y)
   // 20 page loads, 15 classified requests and 12 browser reports have distinct denominators.
   const traffic=p.locator('.gs-pages')
   assert.equal(await traffic.locator('h4').innerText(),'Traffic signals · 15 requests')
   assert.deepEqual(await traffic.locator('h4 ~ .gs-line b').allTextContents(),['8','7'])
   assert.deepEqual(await traffic.locator('h4 ~ .gs-line progress').evaluateAll(bars=>bars.map(b=>b.max)),[15,15])
   assert.equal(await speed.locator('h4').innerText(),'Load stages · 12 browser reports')
   assert.deepEqual(await speed.locator('.gs-line b').allTextContents(),['50%','100%','87.5%','100%','75%','80%'])
   assert.deepEqual(await speed.locator('.gs-line small').allTextContents(),[
     '2 of 4 · 2 slow · 1 untimed','6 of 6 · 0 slow · 1 untimed',
     '7 of 8 · 1 slow · 4 untimed','10 of 10 · 0 slow · 2 untimed',
     '9 of 12 · 3 slow · 0 untimed','8 of 10 · 2 slow · 2 untimed'])
   assert.deepEqual(await speed.locator('progress').evaluateAll(bars=>bars.map(b=>[b.value,b.max])),
     [[2,4],[6,6],[7,8],[10,10],[9,12],[8,10]])
   assert.deepEqual(await speed.locator('h4 ~ .gs-line span').evaluateAll(rows=>rows.map(r=>r.firstChild.data.replace(/\s/g,' '))),
     ['First response under 800 ms','First content under 1,800 ms','Page ready under 2,000 ms','Full load under 3,000 ms'])
   const evidence=p.locator('.gs-checks details').filter({hasText:'Claims and evidence'})
   const proof=evidence.locator('.gs-proof')
   await evidence.locator('summary').press('Enter')
   assert.deepEqual(await proof.locator('h3').allInnerTexts(),['Why 3 claims fell short','Drafts checked · 18'])
   assert.deepEqual(await proof.locator('.gs-line span').allInnerTexts(),
     ['Insufficient evidence','Source disagreed','Missing condition','Wrong number','Unverifiable source'])
   assert.deepEqual(await proof.locator('progress').evaluateAll(bars=>bars.map(b=>[b.value,b.max])),
     [[2,3],[1,3],[0,3],[0,3],[0,3]])
   assert.deepEqual(await proof.locator('dd').allInnerTexts(),['14','2','1','0','2'])
   assert.match(await proof.innerText(),/2 replies without a recorded draft check/)
   await fit()
   for(const label of ['1 day','30 days','7 days']){
     const section=label==='1 day'?'#chat-stats':'#website'
     const button=p.locator(section+' [data-period]').filter({hasText:label})
     await button.evaluate(b=>b.scrollIntoView({block:'center',behavior:'instant'}))
     const top=(await button.boundingBox()).y
     await button.press('Enter')
     assert(await button.evaluate(b=>document.activeElement===b))
     assert(Math.abs((await button.boundingBox()).y-top)<2)
     assert.deepEqual(await selected.allInnerTexts(),[label,label])
     assert((await p.locator('#gs-window').innerText()).includes(label))
     const range=await p.locator('.gs-stamp span').innerText()
     assert.match(range,{'1 day':/Snapshot 18 May 2033/,'30 days':/Snapshot 19 Apr.*18 May 2033/,'7 days':/Snapshot 12.*18 May 2033/}[label])
     assert(range.endsWith('03:33 UTC'))
     assert.equal(await grades.count(),label==='7 days'?1:0)
     if(label!=='7 days')assert.match(await live.innerText(),/Check totals are incomplete/)
     if(label==='1 day'){
       assert.deepEqual(await speed.locator('.gs-line b').allTextContents(),['—','—','—','—','—','80%'])
       assert.deepEqual(await speed.locator('.gs-line small').allTextContents(),[
         'Counts conflict · 1 timed · 2 slow · 4 untimed','No timings · 0 slow · 7 untimed',
         'Counts conflict · 13 timed · 1 slow · — untimed','Incomplete · 10 timed · — slow · 2 untimed',
         'No timings · 0 slow · 12 untimed','8 of 10 · 2 slow · 2 untimed'])
       assert.equal(await speed.locator('progress').count(),1)
       assert.equal(await traffic.locator('h3').innerText(),'— page loads')
       assert.equal(await traffic.locator('progress').count(),0)
       assert.deepEqual(await traffic.locator('h4 ~ .gs-line b').allTextContents(),['8','—'])
       assert.equal(await traffic.locator('.gs-line').filter({hasText:'Home'}).locator('b').innerText(),'15')
     }
     if(label==='30 days')assert.equal(await speed.count(),0)
     assert(await proof.isVisible())
     assert.equal(await proof.locator('progress').count(),label==='7 days'?5:0)
     assert.equal(await gauges.first().innerText(),label==='7 days'?'90%':'—')
     if(label!=='7 days')assert.match(await proof.innerText(),/Draft totals are incomplete/)
     if(label==='1 day'){
       assert.match(await live.innerText(),/Claim totals unavailable/)
       assert.equal(await proof.locator('.gs-line b').last().innerText(),'—')
     }
     if(label==='30 days'){
       assert.match(await live.innerText(),/Claim totals don’t add up/)
       assert.match(await proof.innerText(),/27 supported · 28 claims shown/)
     }
     const inconsistent=label==='30 days'
     assert.equal(await gauges.last().innerText(),inconsistent?'—':'80%')
     assert.deepEqual(await split.allTextContents(),inconsistent?['—','—']:['16 replies','4 replies (20%)','1 had both. Counted once.'])
     assert.deepEqual(await arcs(),[label==='7 days'?'90 100':null,inconsistent?null:'80 100'])
     assert.equal(await p.locator('.gs-checks dd').first().textContent(),inconsistent?'—':'20%')
     assert.equal(await p.locator('.gs-checks .gs-list>div').filter({hasText:'Degraded responses'}).locator('dd').textContent(),inconsistent?'1':'4')
     await fit()
   }
   await evidence.locator('summary').press('Enter')
   assert.equal(await p.locator('#definitions summary').first().textContent(),'Response Degradation Rate and check errors')
   assert.doesNotMatch(await p.locator('.gs').textContent(),/friction/i)
   assert.equal(await p.locator('.gs-checks details').count(),3)
   if(width===390){
     const first=p.locator('.gs-checks summary').first()
     await first.press('Enter')
     refreshed=true
     await p.evaluate(()=>window.dispatchEvent(new Event('online')))
     await grades.getByText('0 missing',{exact:true}).waitFor()
     assert(await first.evaluate(el=>el.parentElement.open&&document.activeElement===el))
     assert.equal(await p.locator('.gs-checks dd').nth(1).textContent(),'87.5%')
     await first.press('Enter')
   }
   for(const detail of await p.locator('.gs-checks summary,.gs-browser summary').all()){
     await detail.press('Enter')
     await fit()
     await detail.press('Enter')
   }
   assert.deepEqual(await p.locator('.gs-rings strong').allTextContents(),['98','100'])
   const topics=p.locator('.gs-topics')
   await topics.locator('summary').press('Enter')
   assert.equal(await topics.locator('li').count(),9)
   assert.equal(await topics.locator('li b').evaluateAll(a=>a.reduce((s,b)=>s+Number(b.textContent.split('/')[0]),0)),98)
   assert.equal(await topics.locator('li i').count(),100)
   assert.equal(await topics.locator('li i.gap').count(),2)
   await fit()
   await topics.locator('summary').press('Enter')
   assert.equal(await p.locator('.gs-dots i').count(),100)
   assert.equal(await p.locator('#original .gs-score .gs-number').textContent(),'100 / 100')
   assert(await p.locator('#original .gs-score').evaluate(el=>{
     const style=getComputedStyle(el)
     return style.backgroundImage.includes('gradient') && style.backgroundColor==='rgb(16, 57, 74)'
   }),'The headline needs a dark background')
   assert(await p.locator('.gs-history strong').evaluateAll(labels=>labels.every(label=>{
     const range=document.createRange()
     range.selectNodeContents(label)
     return range.getClientRects().length===1 && label.scrollWidth<=label.clientWidth+1
   })),'Each percentage must stay on one line')
   // Require a real refresh from 1,234. A static first paint used to pass here.
   const waitVisits=value=>p.waitForFunction(v=>document.querySelector('#gs-visits').textContent===v,value,{timeout:12000})
   await waitVisits('1,235')
   assert.match(await p.locator('#gs-status').innerText(),/^Checked at /)
   if(width===390){
     for(const value of ['', '1,235', '1,234', '1,236']){
       visitorValue=value
       await p.evaluate(()=>window.dispatchEvent(new Event('online')))
       const unavailable=!value||value==='1,234'
       await waitVisits(unavailable?'—':value)
       if(unavailable)assert.equal(await p.locator('#gs-status').innerText(),'Count unavailable')
       else assert.match(await p.locator('#gs-status').innerText(),/^Checked at /)
     }
   }
   await p.locator('.gs-expand').click()
   for(const [i,n] of [84,98,99,98,100].entries()){
     await p.locator('[data-test="'+i+'"]').press('Enter')
     assert.equal(await p.locator('.gs-dots .gs-miss').count(),100-n)
     assert.equal(await p.locator('.gs-review details[open]').count(),5)
     assert.equal(await p.locator('.gs-history [aria-pressed=true] strong').innerText(),n+'%')
     assert.equal(await p.locator('.gs-kpis h3').last().innerText(),'Slow or unmatched')
     assert.equal(await p.locator('.gs-kpis b').nth(1).innerText(),['1,400','2,050','1,880','1,970','1,770'][i]+' ms')
     assert.doesNotMatch(await p.locator('.gs').textContent(),/\bseconds?\b|\d\s*s\b/i)
     assert.equal(await p.locator('[data-measure="Friction"] dt').innerText(),'Degraded responses')
     await fit()
   }
   await p.locator('.gs-expand').click()
   assert.equal(await p.locator('.gs-review details[open]').count(),0)
   for(const [i,n] of [242,176,210].entries()){
     await p.locator('[data-load="'+i+'"]').click()
     assert.equal(await p.locator('.gs-load .gs-number').innerText(),String(n))
     assert((await p.locator('.gs-load p').innerText()).includes(['1,421','1,710','1,650'][i]+' ms median'))
     assert.match(await p.locator('.gs-network').textContent(),/60,000 ms/)
     assert.equal(await p.locator('.gs-bin b').evaluateAll(a=>a.reduce((s,b)=>s+Number(b.textContent),0)),n)
   }
   await p.click('#zoom');await p.click('[data-size="200"]')
   await p.locator('.gs-expand').click()
   await evidence.locator('summary').press('Enter')
   assert(await proof.isVisible())
   await checkCircles()
   await fit()
   await p.goto('https://projectgee.com/')
   for(const path of ['/rights/why-gee','/rights/how-it-works','/get-help','/rights?topic=hearing','/rights?topic=complaints']){
     if(width<=960&&!await inline.first().isVisible())await toggle.click()
     await p.click('header nav a[href="'+path+'"]')
     await p.waitForURL('https://projectgee.com'+path)
     assert(await p.locator('main .service-page h1').isVisible())
     assert.equal(await p.locator('.hero,.recruit,dialog[open]').count(),0)
     if(path==='/get-help'){
       await checkVisibleButton(p,'main .advice a.primary')
       const call=p.locator('main .advice a[href^="tel:"]')
       assert.match(await p.locator('main .advice p').first().innerText(),/doesn’t take bookings/)
       assert(await call.evaluate(el=>el.getBoundingClientRect().bottom<=innerHeight))
       await p.click('#zoom');await p.click('[data-size="200"]');await fit()
       assert(await p.locator('.help-tabs button').evaluateAll(links=>links.every(el=>el.scrollWidth<=el.clientWidth+1)))
       await p.click('#zoom');await p.click('[data-size="100"]')
     }
     if(path==='/rights/how-it-works'){
       const guideBar=p.locator('main .how-nav')
       const verifyGuide=async (label,title)=>{
         const current=guideBar.locator('a[aria-current=page]').filter({hasText:label})
         await current.waitFor({state:'attached'})
         if(width<=680&&label!=='Knowledge Base'&&!await guideBar.isVisible())await p.click('.how-pages summary')
         await current.waitFor()
         assert.deepEqual(await guideBar.locator('a').allTextContents(),['Overview','Answer checks','Testing','Privacy','Knowledge Base'])
         assert.equal(await guideBar.locator('[aria-current=page]').innerText(),label)
         assert.equal(await p.locator('main h1').innerText(),title)
         assert.equal(await inline.count(),10)
         assert.equal(await p.title(),title+' | Project Gee')
         assert.equal(await p.locator('header nav [aria-current]').textContent(),label==='Knowledge Base'?'Knowledge Base':'How it Works')
         assert.equal(await p.locator('dialog[open]').count(),0)
         await fit()
       }
       await verifyGuide('Overview','How Gee works')
       await checkLinkHover(p,'nav.how-nav a:visible')
       const how=p.locator('main .how-guide')
       assert.equal(await how.locator('[data-view]:visible .how-steps li').count(),3)
       assert.match(await how.innerText(),/interpreter/)
       const reveal=how.locator('summary:visible').first()
       await reveal.focus()
       await reveal.press('Enter')
       assert.match(await how.innerText(),/practice exercise uses prepared replies/)
       assert.doesNotMatch(await how.textContent(),/Review before sending|Send this question to AI|Change what Gee understood/)
       const jump=how.locator('a[href="#deep-dive"]')
       await jump.focus()
       await jump.press('Enter')
       await how.locator('#deep-dive:focus').waitFor()
       await how.locator('.technical[open] .how-request').waitFor()
       assert.match(await how.locator('.how-request').innerText(),/ask\/7\/18\/next\/0/)
       assert.equal(await how.locator('.how-request dt').count(),5)
       assert(await how.locator('.technical[open]').isVisible())
       if(width<=680)await guideBar.waitFor({state:'hidden'})
       await verifyGuide('Overview','How Gee works')
       await p.reload()
       await how.locator('#deep-dive:focus').waitFor()
       await p.waitForFunction(()=>{
         const target=document.querySelector('main #deep-dive:focus')
         // Check the final position after the packed guide styles have landed.
         if(!target||!parseFloat(getComputedStyle(target).scrollMarginTop))return false
         const rect=target.getBoundingClientRect()
         return rect.top>=0&&rect.bottom<=innerHeight
       })
       await p.click('#zoom');await p.click('[data-size="200"]');await fit()
       await p.click('#zoom');await p.click('[data-size="100"]')
       await verifyGuide('Overview','How Gee works')
       await guideBar.getByText('Answer checks').click()
       await verifyGuide('Answer checks','Answer checks')
       assert.match(await how.innerText(),/same model/)
       await how.locator('.how-next:visible').click()
       await verifyGuide('Testing','Testing Gee')
       assert.match(await how.innerText(),/210 responses/)
       assert.deepEqual(await how.locator('.how-times:visible dd').allTextContents().then(values=>values.slice(-2)),['1,650 ms','2,230 ms'])
       assert.equal(await how.locator('.how-source').getAttribute('href'),'https://github.com/Project-Gee-MH-Advocacy/GeeTechnicalDocumentation#readme')
       assert.equal(await how.locator('[data-view]:visible a[href*="?view=stats#"]').count(),2)
       await p.goBack()
       await verifyGuide('Answer checks','Answer checks')
       await guideBar.getByText('Privacy').click()
       await verifyGuide('Privacy','Privacy and page counts')
       assert.match(await how.innerText(),/15 minutes/)
       assert.match(await how.innerText(),/Canada or the United States/)
       await guideBar.getByText('Knowledge Base').click()
       await p.locator('.knowledge .kb-pages summary').click()
       await verifyGuide('Knowledge Base','Knowledge Base')
       await p.locator('.knowledge .kb-pages summary').press('Escape')
       assert.equal(await guideBar.isVisible(),false)
       await p.locator('#search').waitFor()
     }
     if(path==='/rights/why-gee'){
       assert.equal(await p.locator('main h1').innerText(),'Why "G"?')
       const storyText=await p.locator('main .origin-text').innerText()
       assert.match(storyText,/Jeff Bezos[\s\S]*Star Trek[\s\S]*Project D[\s\S]*Alexa\+[\s\S]*Gee, that was easy/)
       assert.equal(await p.locator('main .origin-package').textContent(),'com.amazon.dee.app')
       assert(await p.locator('main .origin-bridge img').evaluate(async img=>{
         await img.decode()
         return img.alt.includes('Enterprise')&&img.naturalWidth===336&&Math.abs(img.clientWidth-Math.min(336,img.parentElement.clientWidth))<1
       }))
       await p.locator('main .origin-extra summary').click()
       assert.match(await p.locator('main .origin-extra').innerText(),/BeerService/)
       assert.equal(await p.locator('main .origin-text a[href="/get-help"]').count(),1)
       await p.click('main .origin-text [data-open="words"]')
       assert(await p.locator('dialog[open] [data-panel=words]').isVisible())
       await p.keyboard.press('Escape')
       await p.waitForURL('https://projectgee.com/rights/why-gee')
       const h=(await p.locator('main .origin-cover').boundingBox()).height
       assert(Math.abs(h-Math.max(120,Math.min(180,.11*width)))<1)
       const cover=p.locator('main .origin-heading')
       assert.match(await cover.innerText(),/Our Story/)
       assert(await cover.evaluate(el=>parseFloat(getComputedStyle(el).fontSize)>=34))
       assert.equal(await cover.locator('h1').count(),1)
       assert.equal(await p.locator('main h3.origin-hour time').innerText(),'2:00 a.m.')
       assert(await p.locator('main .origin-text :is(blockquote,.origin-hour,.origin-paper,.origin-ending,.origin-links a)').evaluateAll(els=>
         els.length===7&&els.every(el=>getComputedStyle(el).backgroundColor==='rgba(0, 0, 0, 0)')))
     }
     if(path.endsWith('complaints'))assert.equal(await p.locator('main .complaint-links a').count(),3)
     await fit()
     await p.goto('https://projectgee.com/')
   }
   await p.click('.actions .primary')
   await p.waitForURL('https://projectgee.com/rights')
   assert.equal(await p.locator('main h1').innerText(),'Know your rights')
   // PatientHandler adds aria-current to double-quoted rights links in the whole header, including styles.
   if(width>680&&width<=960){
     assert.equal(await toggle.getAttribute('aria-expanded'),'false')
     assert.deepEqual(await p.locator('header nav > a:visible').evaluateAll(links=>links.map(a=>a.pathname)),
       ['/rights','/get-help'],'The collapsed guide menu must show just the two tablet shortcuts')
   }
   // The icon masks unpack with the guide styles. The links themselves are present immediately.
   await p.waitForFunction(()=>getComputedStyle(document.querySelector('header nav > a'),'::before').maskImage.includes('data:image/svg+xml'))
   const icons=await p.locator('header nav > a').evaluateAll(links=>links.map(a=>getComputedStyle(a,'::before').maskImage))
   assert.equal(icons.length,10)
   assert(icons.every(icon=>icon.includes('data:image/svg+xml')),'Each navigation link needs its SVG mask on the active rights page')
   assert.equal(await p.locator('dialog[open],.hero,.recruit').count(),0)
   assert.equal(await p.locator('.qa>details').count(),6)
   assert.equal(await p.locator('.practical-group > details').count(),18)
   assert.equal(await p.locator('.practical-group .practical-proof').count(),18)
   await fit()
   if(process.env.SNAPS)await p.screenshot({path:'work/guide-'+width+'.png',fullPage:true})
   assert.equal(await p.locator('[data-path]').count(),6)
   const finder=p.getByRole('searchbox',{name:'Find a question'})
   const matches=p.locator('.guide-matches')
   const clipboard=fail=>p.evaluate(fail=>{
    window.copied=[]
    Object.defineProperty(navigator,'clipboard',{configurable:true,value:{
     writeText:async value=>{if(fail)throw new Error('No clipboard');window.copied.push(value)}
    }})
   },fail)
   const quote=p.locator('.qa blockquote').first()
   const copy=p.locator('.qa .quote-tools button').first()
   await clipboard(false)
   await copy.press('Enter')
   assert.deepEqual(await p.evaluate(()=>window.copied),[(await quote.innerText()).slice(1,-1)])
   await clipboard(true)
   await copy.click()
   assert.equal(await p.evaluate(()=>getSelection().toString()),await quote.innerText())
   await fit()
   const sourcePaths=await p.locator('.guide .kb-start a').evaluateAll(links=>links.map(a=>a.hash))
   assert.equal(new Set(sourcePaths).size,17)
   await finder.fill('zzzzzzz')
   assert.match(await p.locator('.choose-path [role=status]').innerText(),/No questions found/)
   assert.equal(await matches.locator('a').getAttribute('href'),'/rights/data-sources')
   assert.equal(await p.locator('[data-path]:visible').count(),6)
   await finder.fill('interpreter')
   assert.equal(await matches.locator('button').count(),1)
   await finder.press('Enter')
   assert.match(await p.locator('.practical-group summary:focus').innerText(),/interpreter/)
   assert(await p.locator('.practical-group details[open] .practical-proof').isVisible())
   assert.equal(await finder.inputValue(),'')
   assert.equal(new URL(p.url()).href,'https://projectgee.com/rights')
   assert.equal(await p.locator('.board-contact a[href^="tel:"]').getAttribute('href'),'tel:+18336602325')
   for(const [phrase,match] of [['talk to a lawyer','legal help'],['see my chart','medical records'],['request my records','medical records'],['why am I here','leave'],['what are my rights','rights']]){
    await finder.fill(phrase)
    assert((await matches.locator('button').first().innerText()).includes(match),phrase)
   }
   for(const phrase of ['fix my record','correct my medical record','wrong information','records']){
    await finder.fill(phrase)
    assert(await matches.locator('[href="/rights/data-sources#guide-correction"]').isVisible())
   }
   await finder.clear()
   for(const [query,title] of [['they won’t let me out','leave'],['2nd opinion','another opinion'],['my meds','another opinion'],['apply for a hearing','Form 7'],['missing records','missing pages']]){
    await finder.fill(query)
    assert((await matches.locator('button').first().innerText()).includes(title),query)
   }
   await finder.clear()
   await fit()
   for(let n=0;n<6;n++){
    await p.click('[data-path="'+n+'"]')
    assert.equal(await p.locator('.qa>details:visible').count(),1)
    assert(await p.locator('.qa>details').nth(n).locator('blockquote').isVisible())
    assert(await p.locator('.qa>details').nth(n).getByRole('button',{name:'Copy words'}).isVisible())
    if(width<=860){
     await p.locator('.qa>details:visible .question-return').click()
     assert(await finder.evaluate(input=>document.activeElement===input))
    }
    await fit()
   }
   await p.click('[data-path="2"]')
   const nested=p.locator('.qa>details:visible .practical-group details').first()
   const sign=()=>nested.locator(':scope>summary').evaluate(el=>getComputedStyle(el,'::after').content)
   assert.equal(await sign(),'"+"')
   await nested.locator(':scope>summary').click()
   assert.equal(await sign(),'"−"')
   assert.equal(await p.locator('.qa .form-action').getAttribute('href'),'/rights/data-sources#form7')
   await p.click('.qa>details:visible .next-action')
   assert(await p.locator('dialog .law a[href="tel:+18886856222"]').isVisible())
   await p.click('dialog [data-help="advice"]')
   assert(await p.locator('dialog .advice a[href="tel:+16046814070"]').isVisible())
   await p.click('button#close');await p.click('.all-paths')
   assert.equal(await p.locator('.qa>details:visible').count(),6)
   await p.click('.companion .primary');await p.click('button#close')
   await p.click('.qa>details:nth-child(3) summary')
   await p.click('.qa>details:nth-child(3) a.cite')
   await p.waitForURL('https://projectgee.com/rights/data-sources#hearing')
   await p.locator('#results .kb-entry').first().waitFor({state:'attached'})
   await checkNewTabIcons(p)
   const entries=p.locator('#results li:visible')
   const more=p.locator('.kb-show-more')
   assert.equal(await entries.count(),20)
   assert.match(await p.locator('.source-count').innerText(),/20 of 56 sources/)
   await more.click();assert.equal(await entries.count(),40)
   assert(await entries.nth(20).locator('.kb-primary:focus').isVisible())
   await more.click();assert.equal(await entries.count(),56)
   assert(!await more.isVisible())
   assert(await entries.evaluateAll(rows=>rows.every(r=>r.dataset.topics.split(' ').includes('hearing'))))
   await p.click('#clear-search');await fit()
   assert.equal(await entries.count(),20)
   assert.match(await p.locator('.source-count').innerText(),/20 of 250 sources/)
   const directory=p.locator('.knowledge .kb-start')
   assert.deepEqual(await directory.locator('a').evaluateAll(links=>links.map(a=>a.hash)),sourcePaths)
   assert.deepEqual((await p.locator('.kb-pick option[value]:not([value=""])').evaluateAll(opts=>opts.map(o=>'#guide-'+o.value))).sort(),sourcePaths.slice().sort())
   const hearings=directory.getByText('Review hearings',{exact:true})
   await hearings.click()
   await directory.locator('[href="#guide-prepare"]').press('Enter')
   await p.waitForSelector('.kb-context:focus')
   assert.equal(await entries.count(),13)
   await p.click('.kb-next summary')
   await p.click('.kb-next [href="#guide-result"]')
   await p.waitForFunction(()=>document.querySelector('.kb-pick').value==='result')
   assert.equal(await entries.count(),12)
   await p.goBack()
   await p.waitForFunction(()=>document.querySelector('.kb-pick').value==='prepare')
   assert.equal(await entries.count(),13)
   await p.goBack()
   await p.waitForSelector('.kb-start summary:focus')
   assert(await hearings.evaluate(el=>el===document.activeElement))
   assert.equal(await entries.count(),20)
   await hearings.click()
   assert.equal(await p.locator('#results li:has(.source-kind)').count(),250)
   assert.equal(await p.locator('#results .kb-ids').evaluateAll(els=>new Set(els.flatMap(el=>el.querySelector('.kb-parts')?.textContent.match(/[0-9A-F]{8}/g)||[])).size),283)
   assert.equal(await p.locator('#results a').evaluateAll(els=>els.every(a=>a.protocol==='https:'&&a.target==='_blank'&&a.relList.contains('noreferrer'))),true)
   assert.equal(await p.locator('main h1').innerText(),'Knowledge Base')
   assert.equal(await p.locator('.kb-fallback').count(),0)
   assert.equal(await p.locator('.kb-entry .kb-primary').count(),250)
   const controls=p.locator('.kb-find :is(input,select,button):visible')
   assert(await controls.evaluateAll(nodes=>nodes.every(n=>n.getBoundingClientRect().height>=44)))
   const rounded=p.locator('.kb-find,.kb-search input,.kb-path,.kb-toggle,.kb-quick [data-tag=forms],.kb-entry:first-child,.kb-entry:first-child .kb-keep,.kb-entry:first-child summary,.kb-footnote')
   assert.equal(await rounded.count(),9)
   assert(await rounded.evaluateAll(nodes=>nodes.every(n=>getComputedStyle(n).borderTopLeftRadius==='6px')))
   if(process.env.SNAPS)await p.screenshot({path:'work/kb-'+width+'.png'})
   for(const [q,n] of [['BC Mental Health Act',63],['zzzzzzz',0],['8EDD9463',2],['46FCB668',1],['',250]]){
    await p.fill('#search',q)
    assert.equal(await entries.count(),Math.min(n,20),q)
     assert.equal(await more.isVisible(),n>20)
     if(n>20)assert((await p.locator('.source-count').innerText()).includes('of '+n+' sources'))
   }
   for(const [q,prefix] of [['Form 7','Form 7'],['7','Form 7'],['Form 13.1','Form 13.1'],['section 22(5)','Section 22'],['Can I leave?','']]){
    await p.fill('#search',q)
    assert(await entries.count()>0,q)
    assert((await entries.first().locator('h2').textContent()).startsWith(prefix),q)
   }
   await p.click('#clear-search')
   await p.click('.kb-quick [data-tag=forms]');assert.equal(await entries.count(),20)
   await more.click();assert.equal(await entries.count(),39)
   await p.click('.kb-toggle')
   await p.locator('.kb-tag-search:focus').press('Escape')
   assert(await p.locator('.kb-toggle:focus').isVisible())
   await p.click('.kb-toggle');await p.fill('.kb-tag-search','case law')
   assert.equal(await p.locator('.kb-options button:visible').count(),1)
   await p.click('.kb-options button:visible')
   assert.equal(await entries.count(),0)
   await p.click('.kb-done')
   await p.click('.kb-quick [data-tag=forms]')
   assert.equal(await entries.count(),10)
   await p.click('#clear-search');await p.click('#results li:first-child summary')
   assert(await p.locator('#results li:first-child small').isVisible())

   const choices=p.getByRole('combobox',{name:'Browse by question'})
   assert.equal(await choices.locator('option').count(),18)
   assert.equal(await p.locator('#results .kb-note').count(),250)
   await choices.selectOption('prepare')
   assert.equal(await p.locator('.kb-question').innerText(),'What should I bring to my hearing?')
   await fit()
   assert.equal(await entries.count(),13)
   await p.fill('#search','translator')
   assert((await entries.count())>0)
   await p.click('#clear-search')
   await p.fill('#search','Burnaby hospital records')
   assert((await entries.first().textContent()).includes('Fraser Health'))
   for(const phrase of ['fix my record','correct my medical record','wrong information']){
    await p.fill('#search',phrase)
    assert.equal(await entries.first().locator('.kb-primary').getAttribute('data-source'),'HIMFIX')
   }
   await p.fill('#search','interpreter for my hearing')
   assert.equal(await entries.first().locator('.kb-primary').getAttribute('data-source'),'998DA1DF')
   await p.click('#clear-search');assert.equal(await entries.count(),20)

   await p.fill('#search','What should I bring to my hearing?')
   assert.equal(await entries.count(),13)
   await p.fill('#search','How do I request a hearing?')
   assert((await entries.first().innerText()).includes('Form 7'))
   const bookmark=async()=>{
    const row=entries.first(),link=row.locator('.kb-primary')
    const expected=await link.evaluate(a=>a.href)
    await row.getByRole('button',{name:/^Add to list/}).click()
    assert.equal(await row.locator('.kb-keep').getAttribute('aria-pressed'),'true')
    return expected
   }
   const form=await bookmark()
   await p.fill('#search','ASL')
   const asl=await bookmark()
   const myList=p.getByRole('button',{name:'My list (2)',exact:true})
   assert(await myList.isVisible())
   await entries.first().getByRole('button',{name:'View my list →'}).click()
   assert.equal(await entries.count(),2)
   assert.equal(await entries.getByRole('button',{name:'View my list →'}).count(),0)
   await clipboard(false)
   const copyLinks=p.getByRole('button',{name:'Copy 2 links',exact:true})
   await copyLinks.press('Enter')
   const links=await p.evaluate(()=>window.copied[0])
   assert.deepEqual(links.split('\n').filter(s=>s.startsWith('https:')),[form,asl])
   await clipboard(true)
   await copyLinks.click()
   assert.equal(await p.getByLabel('Links to copy').inputValue(),links)
   await fit()
   await p.getByRole('button',{name:'Back to results',exact:true}).click()
   assert.equal(await p.inputValue('#search'),'ASL')
   await myList.click()
   await p.getByRole('button',{name:'Clear list',exact:true}).click()
   assert.equal(await p.inputValue('#search'),'ASL')
   assert.equal(await p.locator('.kb-manual,.kb-view:visible,.kb-keep[aria-pressed=true]').count(),0)
   await p.click('#clear-search')
   assert.equal(await entries.count(),20)
   await p.fill('#search','Form 4')
   await p.locator('#search').press('Enter')
   assert(await entries.first().locator('.kb-primary:focus').isVisible())
   assert((await entries.first().innerText()).includes('Form 4.1'))
   await p.click('#clear-search')
   await p.click('#zoom');await p.click('[data-size="200"]');await fit()
   assert(await p.locator('.kb-intro h1').evaluate(el=>el.scrollWidth<=el.clientWidth+1))
   await p.click('.knowledge .back');await p.waitForURL('https://projectgee.com/rights')
   await p.click('#zoom');await p.click('[data-size="200"]');await fit()
   assert(await p.locator('.guide summary:visible').evaluateAll(items=>items.every(el=>{
     const range=document.createRange()
     const text=document.createTreeWalker(el,NodeFilter.SHOW_TEXT)
     while(text.nextNode()){
       const node=text.currentNode
       for(const word of node.data.matchAll(/[a-z]{5,}/gi)){
         range.setStart(node,word.index)
         range.setEnd(node,word.index+word[0].length)
         if(range.getClientRects().length>1)return false
       }
     }
     return true
   })),'Keep enlarged question and topic labels readable at '+width)
   await p.click('.guide .back');await p.waitForURL('https://projectgee.com/')
   await p.click('#zoom');await p.click('[data-size="200"]');await fit()
   if(width===1440){
    for(const resized of [1920,961,1024,1100,1280,1440]){
     await p.setViewportSize({width:resized,height:880})
     assert(await inline.evaluateAll(links=>links.every(a=>{
      const range=document.createRange()
      range.selectNodeContents(a)
      const box=a.getBoundingClientRect()
      return [...range.getClientRects()].every(r=>r.top>=box.top-1&&r.bottom<=box.bottom+1)
     })), 'Navigation text clipped at 200% after resizing to '+resized)
    }
   }
   assert(await dismiss.isVisible())
   assert.deepEqual(await p.context().cookies(),[])
   await contact.focus()
   await p.keyboard.press('Tab')
   assert(await dismiss.evaluate(el=>el===document.activeElement&&getComputedStyle(el).outlineStyle!=='none'))
   await p.keyboard.press('Enter')
   assert(await recruit.isHidden()&&await personal.isVisible())
   assert(await p.locator('#intro:focus').isVisible())
   const cookies=await p.context().cookies()
   assert.equal(cookies.length,1)
   const {name,value,secure,sameSite,domain,path,expires}=cookies[0]
   assert.deepEqual([name,value,secure,sameSite,domain,path],['geeBannerClosed','1',true,'Lax','.projectgee.com','/'])
   assert(expires>Date.now()/1000)
   await p.reload()
   assert(await recruit.isHidden())
   await p.goto('https://projectgee.com/landing')
   assert(await recruit.isHidden())
   await p.context().clearCookies()
   await p.reload()
   assert(await dismiss.isVisible())
   if(width===390){
     for(const route of ['/my-story','/get-help','/rights','/rights/data-sources','/rights/privacy','/rights/how-it-works','/rights/why-gee']){
       await p.goto('https://projectgee.com'+route)
       assert(await recruit.isHidden(),route)
     }
     await p.addInitScript(()=>Object.defineProperty(document,'cookie',{
       get(){throw Error('Cookies blocked')},set(){throw Error('Cookies blocked')}
     }))
     await p.goto('https://projectgee.com/')
     await dismiss.click()
     assert(await recruit.isHidden()&&await personal.isVisible())
   }
   assert.deepEqual(errors,[]);console.log('PASS',width,mast.height)
   await p.close()
 }
 }finally{await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1})
