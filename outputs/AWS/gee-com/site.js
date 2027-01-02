(()=>{
const $=s=>document.querySelector(s),all=s=>[...document.querySelectorAll(s)]
const count=$('#visitorCount')
if(count)watchVisits()
function watchVisits(){
 const valid=v=>/^(?:0|[1-9]\d{0,2}(?:,\d{3})*)$/.test(v)
 const number=v=>BigInt(v.replaceAll(',',''))
 let last=valid(count.textContent)?number(count.textContent):null
 count.parentNode.hidden=last===null
 if(location.protocol!=='https:'||!['projectgee.com','www.projectgee.com'].includes(location.hostname))return
 let pending
 function unavailable(){
  // Keep the high-water mark in memory for the footer and Stats.
  count.parentNode.hidden=true
  if(count.textContent)count.textContent=''
  delete count.dataset.checked
 }
 async function sync(restore=false){
  if(!restore&&(pending||document.hidden))return
  if(!restore&&navigator.onLine===false){unavailable();return}
  pending?.abort()
  const request=pending=new AbortController()
  const timeout=setTimeout(()=>request.abort(),8000)
  try{
   const r=await fetch(restore?'/statistics/restore':'/visitor-count',{
    method:restore?'POST':'GET',credentials:'omit',referrerPolicy:restore?'same-origin':'no-referrer',
    cache:'no-store',mode:'same-origin',signal:request.signal
   })
   const v=r.status===200?await r.text():''
   if(request!==pending)return
   if(!valid(v)||(last!==null&&number(v)<last)){unavailable();return}
   last=number(v)
   if(count.textContent!==v)count.textContent=v
   count.parentNode.hidden=false
   count.dataset.checked=new Date().toLocaleTimeString()
  }catch{if(request===pending)unavailable()}
  finally{clearTimeout(timeout);if(request===pending)pending=null}
 }
 function stop(){pending?.abort();pending=null}
 addEventListener('pagehide',stop)
 addEventListener('pageshow',e=>{if(e.persisted)sync(['/', '/landing', '/get-help'].includes(location.pathname))})
 document.addEventListener('visibilitychange',()=>{if(!document.hidden)sync()})
 addEventListener('offline',()=>{stop();unavailable()})
 addEventListener('online',()=>sync())
 setInterval(()=>sync(),5000)
 if(last===null||navigator.onLine===false)sync()
}
function setupShare(share,story){
 const button=share.querySelector('button'),result=share.querySelector('.share-result')
 const visits=share.querySelector('.share-visits'),intro=share.querySelector('.share-intro')
 share.hidden=button.hidden=false
 button.onclick=async()=>{
  const url=new URL(story?'/my-story':'/',location.origin).href
  try{
   await navigator.clipboard.writeText(url)
   result.textContent=story?'Story link copied.':'Home link copied.'
  }catch{result.textContent=url}
 }
 let near=false,pending,checked=0
 function show(n){
  visits.hidden=n===null
  if(intro)intro.hidden=!visits.hidden
  if(n===null){visits.replaceChildren();return}
  const value=document.createElement('strong')
  value.textContent=n.toLocaleString('en-CA')
  visits.replaceChildren(value,n===1?' page view':' page views',' across Project Gee in the last 3 days')
 }
 async function refresh(){
  if(!near||document.hidden||pending)return
  const time=Date.now()
  if(Math.floor(checked/86400000)!==Math.floor(time/86400000))show(null)
  else if(time-checked<300000)return
  const request=pending=new AbortController()
  const timer=setTimeout(()=>request.abort(),12000)
  try{
   const r=await fetch('/statistics/summary',{credentials:'omit',mode:'same-origin',redirect:'error',cache:'no-store',referrerPolicy:'no-referrer',signal:request.signal})
   if(!r.ok)throw Error()
   const {version,at,pageViews3d}=await r.json()
   const now=Date.now()/1000
   const counts=['entry','help','guide','story','about','sources','privacy','how'].map(k=>pageViews3d[k])
   if(version!==1||!Number.isSafeInteger(at)||at>now+60||now-at>600||
      Math.floor(at/86400)!==Math.floor(now/86400)||!counts.every(n=>Number.isSafeInteger(n)&&n>=0))throw Error()
   const total=counts.reduce((sum,n)=>sum+n,0)
   if(!Number.isSafeInteger(total))throw Error()
   checked=at*1000
   show(total)
  }catch{show(null)}
  finally{clearTimeout(timer);pending=null}
 }
 // Only load the public totals when the share panel is near the reader.
 if(window.IntersectionObserver){
  new IntersectionObserver(([entry])=>{near=entry.isIntersecting;refresh()},{rootMargin:'300px'}).observe(share)
 }else{near=true;refresh()}
 document.addEventListener('visibilitychange',refresh)
 setInterval(refresh,300000)
}
if(location.protocol==='https:'&&['projectgee.com','www.projectgee.com'].includes(location.hostname)){
 const story=location.pathname==='/my-story'
 const share=story?$('.story-share'):['/','/landing'].includes(location.pathname)&&$('.home-share')
 if(share)setupShare(share,story)
}
{
const links=document.querySelector('header nav[aria-label="Main"]')
const phone=matchMedia('(max-width:960px)')
const help=document.createElement('div')
help.className='menu-help'
for(const item of all('footer .crisis-help :is(.support-title,a)'))help.append(item.cloneNode(true))
links.closest('header').append(help)
const button=document.createElement('button')
button.type='button'
button.id='phone-nav-toggle'
links.id='phone-nav-links'
button.setAttribute('aria-controls',links.id)
button.innerHTML='<svg viewBox="0 0 20 16" aria-hidden="true"><path class="lines" d="M2 2h16M2 8h16M2 14h16"/><path class="cross" d="M4 2l12 12M16 2L4 14"/></svg>Menu'
const setOpen=open=>button.setAttribute('aria-expanded',String(open))
const isOpen=()=>button.getAttribute('aria-expanded')==='true'
setOpen(false)
links.before(button)
button.addEventListener('click',()=>setOpen(!isOpen()))
phone.addEventListener('change',()=>setOpen(phone.matches&&links.contains(document.activeElement)))
document.addEventListener('keydown',e=>{
if(e.key==='Escape'&&isOpen()){setOpen(false);button.focus()}
})
document.addEventListener('click',e=>{
if(!button.contains(e.target)&&!links.contains(e.target)&&!help.contains(e.target))setOpen(false)
})
window.addEventListener('pageshow',e=>{if(e.persisted)setOpen(false)})
}
const rightsURL='/rights'
const html=document.documentElement,zoom=$('#zoom'),sizes=$('#sizes'),box=$('dialog'),panel=$('#panel')
if(['/', '/landing', '/my-story'].includes(location.pathname))document.body.classList.add('show-visitor-count')
if(!box.show)return
document.querySelector('main').after(box)
document.querySelector('header').append(sizes)
if($('.knowledge h1'))document.title=$('.knowledge h1').textContent+' | Project Gee'
let baseTitle=document.title
let startY=0
function finish(){
 if(box.open)box.close()
 clear()
 document.title=baseTitle
 if(opener?.isConnected)opener.focus({preventScroll:true})
 window.scrollTo(0,startY)
}
addEventListener('popstate',()=>{
 if(box.open)finish()
 const key=location.hash.slice(1)
 if(history.state?.geePanel===key)display(key,true)
})
addEventListener('keydown',event=>{
 if(event.key==='Escape'&&box.open&&sizes.hidden&&!event.defaultPrevented)close()
})
document.body.classList.add('ready')
function menus(which=''){
 const big=which==='font'&&sizes.hidden
 sizes.hidden=!big
 zoom.setAttribute('aria-expanded',String(big))
}
zoom.onclick=()=>menus('font')
for(const btn of all('[data-size]'))btn.onclick=()=>{
 html.dataset.size=btn.dataset.size;html.classList.toggle('enlarged',btn.dataset.size!=='100')
 for(const sz of all('[data-size]'))sz.setAttribute('aria-pressed',sz===btn)
 menus();zoom.focus()
}
addEventListener('keydown',e=>{if(e.key==='Escape'&&!sizes.hidden){e.preventDefault();menus();zoom.focus()}})
let prev,opener,expiry
// A normal tab can only request full screen during a real user action.
// Installed copies already have a display mode. Never take over a desktop or an existing session.
const touchBrowser=matchMedia('(pointer:coarse) and (hover:none) and (display-mode:browser) and (max-width:1024px)')
let chatFullscreen=false
async function expandChat(){
 if(!touchBrowser.matches||!document.fullscreenEnabled||document.fullscreenElement||!html.requestFullscreen)return
 try{
  await html.requestFullscreen({navigationUI:'hide'})
  chatFullscreen=document.fullscreenElement===html
  if(prev!=='gee')leaveFullscreen()
 }catch{} // The browser may decline. The same chat still fits the visible area.
}
function leaveFullscreen(){
 if(chatFullscreen&&document.fullscreenElement===html)document.exitFullscreen().catch(()=>{})
 chatFullscreen=false
}
document.addEventListener('fullscreenchange',()=>{
 if(document.fullscreenElement!==html)chatFullscreen=false
 fitKeyboard()
})
function fitKeyboard(){
 if(!window.visualViewport||!box.querySelector('[data-panel=gee]'))return
 const v=window.visualViewport
 if(!v.height||v.scale!==1)return
 box.toggleAttribute('data-short',v.height<340)
 box.style.setProperty('--visible-height',v.height+'px')
 box.style.setProperty('--visible-top',v.offsetTop+'px')
}
window.visualViewport?.addEventListener('resize',fitKeyboard)
window.visualViewport?.addEventListener('scroll',fitKeyboard)
function wipeDraft(){
 if(prev==='gee'){
  $('#close').removeAttribute('aria-describedby')
  leaveFullscreen()
 }
 panel.querySelector('[data-panel=gee]')?.dispatchEvent(new Event('gee-close'))
 const field=panel.querySelector("textarea");if(field)field.value=""}
function clear(){wipeDraft();clearTimeout(expiry);panel.replaceChildren();prev=null}
function close(){
 if(!box.open)return
 finish()
 if(history.state?.geePanel)history.back()
 else if(location.hash)history.replaceState(history.state,'',location.pathname+location.search)
}
$('#close').onclick=close;box.addEventListener('cancel',e=>{e.preventDefault();close()})
box.addEventListener('click',e=>{if(e.target===box){let r=box.getBoundingClientRect();if(e.clientX<r.left||e.clientX>r.right||e.clientY<r.top||e.clientY>r.bottom)close()}})
function display(id,back=false){
 const source=document.getElementById(id)
 if(!source||source.closest('#library')===null)return
 const page=source.cloneNode(true);page.removeAttribute('id');page.dataset.panel=id
 let h=page.querySelector('h2');h.id='heading';h.tabIndex=-1
 if(prev&&!back&&prev!==id){const rtn=document.createElement('button'),last=prev;rtn.id='return';rtn.textContent='← Back to '+(last==='gee'?'Gee':document.querySelector('#'+last+' h2').textContent);rtn.onclick=()=>display(last,true);page.prepend(rtn)}
 wipeDraft();prev=id;clearTimeout(expiry);panel.replaceChildren(page)
 if(id==='story'){
  for(const el of page.querySelectorAll('svg [id]'))el.id='open-'+el.id
  for(const el of page.querySelectorAll('svg *'))for(const a of el.getAttributeNames()){
    const v=el.getAttribute(a);if(v.includes('url(#'))el.setAttribute(a,v.replaceAll('url(#','url(#open-'))
  }
 }
 if(id==='gee'||id==='practice')practise(page)
 if(id==='support')showSupport(page)
 if(id==='words')for(const quote of page.querySelectorAll('blockquote')){
  const size=document.createElement('button')
  size.type='button';size.className='phrase-size'
  size.textContent='Show large'
  size.setAttribute('aria-label','Show large · '+quote.previousElementSibling.textContent)
  size.onclick=()=>{
   const large=quote.classList.toggle('large-phrase')
   size.textContent=large?'Show regular size':'Show large'
   size.setAttribute('aria-label',size.textContent+' · '+quote.previousElementSibling.textContent)
   if(large)quote.scrollIntoView({block:'center'})
  }
  quote.after(size,copyWords(quote))
 }
 if(!box.open){
  startY=window.scrollY
  box.show()
 }
 if(location.hash!=='#'+id){
  const method=history.state?.geePanel?'replaceState':'pushState'
  history[method]({geePanel:id},'','#'+id)
 }
 document.title=h.textContent.trim()+' | Project Gee'
 box.scrollIntoView({block:'start'})
 fitKeyboard();box.scrollTop=0;h.focus({preventScroll:true})
}
document.addEventListener('click',e=>{
 if(!e.target.closest('.type'))menus()
 const a=e.target.closest('[data-open]')
 if(!a)return
 e.preventDefault();if(!box.open)opener=a;display(a.dataset.open);if(a.dataset.law)panel.querySelector('[data-help=law]').click()
 if(e.isTrusted&&a.dataset.open==='gee'&&prev==='gee')expandChat()
 if(a.dataset.opinion){
  const field=panel.querySelector('textarea')
  field.value='Can I get a second opinion?'
  field.dispatchEvent(new Event('input'));field.focus()
 }
})
addEventListener('pagehide',()=>{if(box.open)finish()})
function practise(page){
  const production=['projectgee.com','www.projectgee.com'].includes(location.host)&&location.protocol==='https:'
  // One numeric report per displayed reply. Never use chat text, account data or persistent storage.
  async function report(code){
   if(!production||!(/^(a[0-4][01][01][0-5]7(?:[1-6]{0,12}|[89])|r[01]|b[0-3])$/).test(code))return false
   try{
    const response=await fetch('/answer-metrics',{method:'POST',body:code,headers:{'X-Gee-Metrics':'1'},
     credentials:'omit',referrerPolicy:'no-referrer',redirect:'error',cache:'no-store',keepalive:true})
    return response.status===204
   }catch{return false}
  }
  function installBugReport(host,anchor){
   if(!production)return
   const button=document.createElement('button')
   button.type='button';button.className='gp-report';button.textContent='Report a bug'
   host.insertBefore(button,anchor)
   button.onclick=()=>{
    const box=document.createElement('dialog')
    box.className='gp-issue';box.setAttribute('aria-label','Report a bug')
    box.innerHTML='<h2>Report a bug</h2><p>Only the category goes to Gee. No chat text, screenshot or contact details are sent. This report won’t reach a care team.</p>'+
     '<label>What went wrong?<select><option value="">Choose a category</option><option value="b0">Wrong or unrelated answer</option><option value="b1">Source or link problem</option><option value="b2">Something didn’t work</option><option value="b3">Other problem</option></select></label>'+
     '<p role="status"></p><div><button type="button">Cancel</button><button type="button" disabled>Send report</button></div>'
    const select=box.querySelector('select'),note=box.querySelector('[role=status]')
    const [cancel,submit]=box.querySelectorAll('button')
    let busy=false
    select.onchange=()=>{submit.disabled=busy||!select.value}
    box.onkeydown=e=>{if(e.key==='Escape'){e.stopPropagation();box.close()}}
    box.onclose=()=>{button.disabled=false;box.remove();if(button.isConnected)(button.closest('.chat-more')?.querySelector('summary')||button).focus({preventScroll:true})}
    cancel.onclick=()=>{box.close();box.remove();button.disabled=false;button.focus()}
    submit.onclick=async()=>{
     if(busy||!box.open||!/^b[0-3]$/.test(select.value))return
     busy=true;select.disabled=true;submit.disabled=true;note.textContent='Sending…'
     const ok=await report(select.value)
     if(!box.isConnected||!box.open)return
     cancel.textContent='Close'
     if(ok){
      note.textContent='Report sent. Thank you.'
      submit.remove();select.parentElement.remove();cancel.focus()
     }else{
      note.textContent='Couldn’t confirm delivery. You can try again.'
      busy=false;select.disabled=false;submit.disabled=false;submit.textContent='Try again'
     }
    }
    button.disabled=true
    if(host.matches('.gp-bar,.chat-tools'))host.after(box)
    else host.append(box)
    box.show();select.focus()
   }
  }
  if(page.dataset.panel==='gee'){
   page.querySelector('.close-note').id='chat-close-note'
   $('#close').setAttribute('aria-describedby','chat-close-note')
   const tools=page.querySelector('.chat-tools'),erase=page.querySelector('.erase')
   installBugReport(tools,erase)
   const more=document.createElement('details'),toggle=document.createElement('summary')
   more.className='chat-more'
   toggle.textContent='•••'
   toggle.setAttribute('aria-label','Chat options')
   const options=document.createElement('div')
   options.append(...tools.querySelectorAll('button'))
   more.append(toggle,options)
   tools.append(more)
   page.addEventListener('click',e=>{
    if(!more.contains(e.target)||e.target.closest('button'))more.open=false
   })
   page.addEventListener('keydown',e=>{
    if(e.key==='Escape'&&more.open){e.preventDefault();more.open=false;toggle.focus()}
   })
   page.addEventListener('focusin',e=>{
    if(!more.contains(e.target))more.open=false
   })
   startQuestions(page,countAnswer,()=>{clearTimeout(expiry);expiry=setTimeout(close,900000)})
   return
  }
  installBugReport(page,page.querySelector('.response'))
  // Match the displayed suggestion to the chosen control using a separate, fixed reference.
  const approved=[["It can be hard to take everything in at once. You can start with one question.","Could you tell me in plain language why I have to stay?","Could we look at the certificate together? I want to understand what it says."],["It hurts to feel left out of a conversation about your own life. What do you most want them to hear?","I’d like a minute to tell you what happened in my own words.","Before we decide what comes next, could you tell me what you heard me say?"],["You can ask for help with the first step. Saying this here doesn’t file a request.","I’d like a review hearing. Could you help me get Form 7?","Could we go through the review application and the dates together?"],["It can be hard to ask for company when you’re feeling scared. A few words are enough.","I’m scared. Could you sit with me for a little while?","Could you help me call someone I trust?"]]
  function assessPractice(button,index,alternate,reply){
   try{
    const labels=['I don’t know why I’m here.','I feel like no one is listening.','I want to ask for a review.','I’m scared and I feel alone.']
    const wanted=labels.indexOf(button.textContent.trim())
    if(wanted<0)return 2
    if(wanted!==index||button.dataset.topic!==String(wanted)||button.getAttribute('aria-pressed')!=='true')return 2
    const item=approved[wanted]
    if(reply.querySelector('p')?.textContent!==item[0]||reply.querySelector('blockquote')?.textContent!=='“'+item[alternate?2:1]+'”')return 3
    const links=reply.querySelectorAll('a')
    if(links.length!==1||links[0].getAttribute('href')!==(wanted===3?'#support':'/rights'))return 4
    // Suggested questions are not assertions of fact. Check the Form 7 reference
    // in this prompt without turning a practice exercise into an accuracy pass.
    if(wanted===2&&!alternate){
     const verdict=geeEvidence('practiceReview',reply.querySelector('blockquote').textContent,
      [['397F25A9',0,'46FCB668','https://www.bclaws.gov.bc.ca/civix/document/id/crbc/crbc/233_99#page=18']])
     if(verdict!==1)return 4
    }
    return 0
   }catch{return 5}
  }
  function countAnswer(container,passed,miss,slow,result,audit=[]){
   if(!production)return
   if([2,3,4].includes(result)){
    const caution=document.createElement('p')
    caution.className='gp-check-warning'
    caution.textContent='I withheld the original reply because a check failed. '+geeReasons(audit)
    container.append(caution)
   }
   return report('a'+passed+Number(miss)+Number(slow)+result+geeCounts(result,audit))
  }
  async function ratePractice(container,passed,slow,verdict){
   const controls=document.createElement('div')
   controls.className='gp-vote'
   container.append(controls)
   const counted=await countAnswer(container,passed,false,slow,verdict)
   if(!controls.isConnected)return
   if(!counted){controls.remove();return}
   const message=document.createElement('span')
   message.setAttribute('role','status')
   message.textContent='Rate this answer (optional)'
   controls.append(message)
   let used=false
   for(const [label,code] of [['Correct','r1'],['Wrong','r0']]){
    const button=document.createElement('button')
    button.type='button';button.textContent=label
    button.onclick=async()=>{
     if(used||!controls.isConnected)return
     used=true;controls.replaceChildren(message);message.textContent='Sending rating…'
     const sent=await report(code)
     if(controls.isConnected)message.textContent=sent?'Rating shared.':'Couldn’t confirm your rating.'
    }
    controls.append(button)
   }
  }

 const choices=[
 ['It can be hard to take everything in at once. You can start with one question.','Could you tell me in plain language why I have to stay?','Could we look at the certificate together? I want to understand what it says.'],
 ['It hurts to feel left out of a conversation about your own life. What do you most want them to hear?','I’d like a minute to tell you what happened in my own words.','Before we decide what comes next, could you tell me what you heard me say?'],
 ['You can ask for help with the first step. Saying this here doesn’t file a request.','I’d like a review hearing. Could you help me get Form 7?','Could we go through the review application and the dates together?'],
 ['It can be hard to ask for company when you’re feeling scared. A few words are enough.','I’m scared. Could you sit with me for a little while?','Could you help me call someone I trust?']]
 const response=page.querySelector('.response'),buttons=[...page.querySelectorAll('[data-topic]')]
 function reset(){clearTimeout(expiry);expiry=setTimeout(close,900000)}
 reset()
 buttons.forEach((btn,i)=>btn.onclick=()=>{
  const start=performance.now()
  reset();buttons.forEach(el=>el.setAttribute('aria-pressed',el===btn))
  const [intro,line,other]=choices[i];let alt=false
  let words=document.createElement('blockquote'),phrase=document.createElement('button'),help=document.createElement('a')
  words.textContent='“'+line+'”';phrase.textContent='Try another way'
  if(i===3){help.dataset.open='support';help.href='#support'}else help.href=rightsURL;help.textContent=i===3?'Find support':'Read about my rights'
  response.replaceChildren(document.createElement('p'),words,phrase,help);response.firstChild.textContent=intro
  const score=document.createElement('details'),summary=document.createElement('summary'),note=document.createElement('p')
  const ratings=document.createElement('div')
  note.textContent='This reply uses prepared wording, matches your choice and has a length check. It has no direct citation. Checks cannot tell you whether it is true.'
  score.append(summary,note);response.append(score,ratings)
  function displayed(start){
   // A preset always matches and uses prepared wording. No direct source is attached.
   const length=intro.length+words.textContent.length
   const passed=2+Number(length>0&&length<=4000)
   summary.textContent='Answer checks · '+passed+'/4 checks'
   ratings.replaceChildren()
   response.scrollIntoView({block:'nearest'})
   const verdict=assessPractice(btn,i,alt,response)
   if(verdict>1)response.replaceChildren(document.createTextNode('I couldn’t check that suggestion. Try another question.'),ratings)
   response.querySelector('.fact-checker-confidence')?.remove()
   ratings.before(geeFactChecker.meter(verdict===0?'none':'unavailable'))
   if(production)void ratePractice(ratings,passed,performance.now()-start>=2000,verdict)
  }
  phrase.onclick=()=>{
   const start=performance.now()
   reset();alt=!alt;words.textContent='“'+(alt?other:line)+'”'
   displayed(start)
  }
  displayed(start)
 })
}
function showSupport(page){
 const choices=page.querySelectorAll('[data-help]')
 function pick(which){
  choices.forEach(btn=>btn.setAttribute('aria-pressed',btn.dataset.help===which))
  page.querySelector('.law').hidden=which!=='law'
  page.querySelector('.advice').hidden=which!=='advice'
 }
 choices.forEach(btn=>btn.onclick=()=>pick(btn.dataset.help))
 pick('advice')
}
function copyWords(quote){
 const button=document.createElement('button'),status=document.createElement('span')
 const tools=document.createElement('span')
 tools.className='quote-tools'
 button.type='button'
 button.textContent='Copy words'
 status.setAttribute('role','status')
 tools.append(button,status)
 let timer
 button.onclick=async()=>{
  try{
   await navigator.clipboard.writeText(quote.textContent.replace(/^“|”$/g,''))
   status.textContent='Copied'
  }catch{
   getSelection()?.selectAllChildren(quote)
   status.textContent='Select the words and copy them.'
  }
  clearTimeout(timer)
  timer=setTimeout(()=>status.textContent='',4000)
 }
 return tools
}
function guideChoices(){
 const choices=all('[data-path]'),steps=all('.qa>details'),reset=$('.all-paths')
 const menu=$('.choose-path'),field=menu.querySelector('input'),matches=$('.guide-matches')
 const library=$('.guide-tools a:not(.back)').getAttribute('href')
 geePractical.guide(steps,false)
 for(const link of all('.qa .direct-source'))link.textContent=link.textContent.replace(/^MHRB ·/,'Mental Health Review Board ·')
 for(const title of all('.qa .practical-proof summary'))title.textContent='Where this answer comes from'
 const interpreter=steps[2].querySelector('[data-question="interpreter"]')
 if(interpreter){
  const contact=document.createElement('p')
  contact.className='board-contact'
  contact.innerHTML='<a href="https://www.bcmhrb.ca/contact-us/" rel="noreferrer" target="_blank">Mental Health Review Board</a><a href="tel:+18336602325">Call 1-833-660-2325 in B.C.</a>'
  interpreter.querySelector('.practical-next').after(contact)
 }
 const actions=[
  ['Explore your options with a rights advisor','support'],
  ['Practise asking staff to explain','practice'],
  ['Find a hearing advocate','support','law'],
  ['Ask Gee about a second opinion','gee','opinion'],
  ['See how to request a meeting','support'],
  ['Talk to an independent rights advisor','support']
 ]
 steps.forEach((step,i)=>{
  const [label,target,mode]=actions[i]
  const action=document.createElement('a')
  action.className='next-action'
  action.href='#'+target
  action.dataset.open=target
  if(mode)action.dataset[mode]='1'
  action.textContent=label+' →'
  const sources=document.createElement('a')
  sources.className='guide-sources'
  sources.href=library+'#'+['guide-admission','rights','guide-hearing','guide-treatment','guide-rights','guide-complaints'][i]
  sources.textContent='More sources on this topic →'
  const quote=step.querySelector('blockquote')
  const cue=document.createElement('div')
  cue.className='quote-head'
  cue.innerHTML='<strong>You can say</strong>'
  cue.append(copyWords(quote))
  quote.before(cue)
  const firstGroup=step.querySelector('.practical-group')
  step.insertBefore(action,firstGroup)
  step.insertBefore(sources,firstGroup)
  const back=document.createElement('button')
  back.className='question-return'
  back.textContent='↑ Back to questions'
  back.onclick=()=>{field.focus({preventScroll:true});menu.scrollIntoView()}
  step.append(back)
 })
 const directory=libraryTopics(library)
 $('.guide-grid').after(directory)
 const list=menu.querySelector('[role=group]')
 const options=[]
 const clean=text=>text.toLowerCase().replace(/[’']/g,'').replace(/[^a-z0-9]+/g,' ').replace(/\b(records|hearings)\b/g,word=>word.slice(0,-1)).replace(/\btranslator\b/g,'interpreter').trim()
 const aliases=['detention admission held certificate hospital stay go home here involuntary let out detained','notice form 13.1 explained','panel form 7','medication meds medicine treatment second 2nd opinion','advice advocate talk private','mistreatment staff care report']
 const hints={
  chart:'see access request hospital chart file health notes',
  lawyer:'lawyer legal aid counsel representation speak talk',
  interpreter:'language translation hearing',
  disclosure:'read documents hearing papers',
  filing:'apply request hearing form 7',
  missing:'missing incomplete redacted records',
  delay:'delay reschedule change date',
  reasons:'result decision outcome',
  family:'family',communication:'language translation accessibility',
  youth:'child teen minor youth',leave:'home discharge',
  correction:'fix correction wrong information error mistake inaccurate change health medical hospital chart notes'
 }
 for(const [index,step] of steps.entries()){
  for(const item of [step,...step.querySelectorAll('.practical-group > details')]){
   const label=item.querySelector('summary').textContent
   const extra=item===step?choices[index].textContent+' '+aliases[index]:item.parentElement.querySelector('h3').textContent
   const key=item===step?'':item.querySelector('[data-question]')?.dataset.question
   options.push({index,item,label,terms:clean(label+' '+extra+' '+(hints[key]||''))})
  }
 }
 for(const link of directory.querySelectorAll('a')){
  const key=link.hash.slice(7)
  options.push({label:link.textContent,terms:clean(link.textContent+' '+(hints[key]||'')),link})
 }
 const status=document.createElement('p')
 status.setAttribute('role','status')
 matches.before(status)
 function search(){
  const query=clean(field.value)
  matches.replaceChildren()
  list.hidden=!!query
  matches.hidden=!query
  status.textContent=''
  if(!query)return
  const words=query.split(' ').filter(word=>!/^(how|can|do|i|a|the|my|to|get|want|need|an|for|is|of|what|when|where|why|would|could|am|are|me|at|with|find|please|wont|they|in|about|im)$/.test(word))
  for(const {index,item,label,terms,link} of options){
   if(!words.length||!words.every(word=>(' '+terms).includes(' '+word)))continue
   if(link){
    const source=link.cloneNode(true)
    source.textContent='Sources · '+label
    matches.append(source)
    continue
   }
   const button=document.createElement('button')
   button.textContent=label
   button.onclick=()=>pick(index,item)
   matches.append(button)
  }
  const count=matches.childElementCount
  status.textContent=count?count+(count===1?' question':' questions'):'No questions found. Try “hearing” or “records”.'
  if(!count){
   list.hidden=false
   const more=document.createElement('a')
   more.href=library;more.textContent='Search the Knowledge Base →'
   matches.append(more)
  }
 }
 function pick(index,item=steps[index]){
  field.value='';search()
  choices.forEach((btn,n)=>btn.setAttribute('aria-pressed',n===index))
  steps.forEach((step,n)=>{step.hidden=index!==-1&&index!==n;step.open=index===n||index===-1&&n===0})
  reset.hidden=index===-1
  if(index!==-1)choices[index].after(reset)
  else list.after(reset)
  if(index!==-1){
   item.open=true
   const title=item.querySelector('summary')
   title.focus({preventScroll:true})
   const rect=title.getBoundingClientRect()
   if(rect.top<0||rect.bottom>innerHeight*.55)title.scrollIntoView({block:'start'})
  }
 }
 field.oninput=search
 field.onkeydown=event=>{
  if(event.key==='Enter'&&!event.isComposing&&matches.firstElementChild){
   event.preventDefault()
   matches.firstElementChild.click()
  }
 }
 choices.forEach((btn,n)=>btn.onclick=()=>pick(n))
 for(const [index,step] of steps.entries()){
  step.addEventListener('toggle',()=>choices[index].classList.toggle('reading',step.open))
 }
 choices[0].classList.add('reading')
 reset.onclick=()=>{pick(-1);choices[0].focus()}
 menu.hidden=false
 pick(-1)
}

/* INSERT_SHARED_KB */
if($('.knowledge'))mountKnowledgeBase($('#kb-browser'))
if($('.guide'))guideChoices()
const servicePath=location.pathname
/* Recruitment banner */
const banner=$('.recruit')
if(banner&&['/','/landing'].includes(servicePath)){
 // Cookie access can throw. Closing still works for the current page.
 function dismissed(){
  try{return document.cookie.split(';').some(part=>part.trim()==='geeBannerClosed=1')}
  catch{return false}
 }
 banner.hidden=dismissed()
 banner.querySelector('button').onclick=()=>{
  banner.hidden=true
  $('#intro').focus({preventScroll:true})
  try{document.cookie='geeBannerClosed=1; Domain=projectgee.com; Path=/; Max-Age=34560000; Secure; SameSite=Lax'}catch{}
 }
 function syncBanner(){
  if(!banner.hidden&&dismissed())banner.hidden=true
 }
 addEventListener('pageshow',e=>{if(e.persisted)syncBanner()})
 document.addEventListener('visibilitychange',()=>{if(!document.hidden)syncBanner()})
}
/* End recruitment banner */
const isStats=servicePath==='/rights/how-it-works'&&new URLSearchParams(location.search).get('view')==='stats'
const entry=isStats?null:{'/get-help':'support','/rights/privacy':'privacy','/rights/why-gee':'story','/rights/how-it-works':'how-it-works'}[servicePath]
const topic=servicePath==='/rights'&&new URLSearchParams(location.search).get('topic')
const single=topic==='hearing'||topic==='complaints'
const nav=$('header nav')
const parentPage=servicePath==='/rights/privacy'
const currentPath=single?rightsURL+'?topic='+topic:parentPage?'/rights/how-it-works':servicePath
const active=isStats?nav.querySelector('.stats-link'):nav.querySelector('a[href="'+currentPath+'"]')
if(active){
nav.querySelectorAll('[aria-current]').forEach(a=>a.removeAttribute('aria-current'))
active.setAttribute('aria-current',parentPage?'location':'page')
}
if(isStats){
/* INSERT_STATS */
}else if(entry||single){
const page=document.createElement('article')
page.className='reader service-page'
const back=document.createElement('a')
back.className='back';back.href=single?rightsURL:'/';back.textContent=single?'← All rights questions':'← Back to Project Gee'
const title=document.createElement('h1')
if(single){
const hearing=topic==='hearing'
const step=$('.qa > details:nth-child('+(hearing?3:6)+')')
title.textContent=hearing?'Review hearings':'Make a complaint'
const question=step.querySelector('summary')
question.remove()
page.append(...step.childNodes,$('.guide .note'))
}else{
const source=document.getElementById(entry)
page.dataset.panel=entry
title.textContent=source.querySelector('h2').textContent
source.querySelector('h2').remove()
page.append(...source.childNodes)
if(entry==='support')showSupport(page)
}
if(entry==='how-it-works'||entry==='privacy'){
page.classList.add('how-guide')
page.prepend(title)
}else if(entry==='story'){
page.prepend(back)
page.querySelector('.origin-heading').append(title)
}else page.prepend(back,title)
$('main').replaceChildren(page)
document.title=title.textContent+' | Project Gee'
}
else if(!$('.knowledge')&&['#story','#privacy','#support','#words','#gee','#gee-preview'].includes(location.hash))display(location.hash.slice(1).replace('gee-preview','gee'))
else if(location.hash==='#rights'&&!$('.guide'))location.replace(rightsURL)
else if(location.hash==='#sources'&&!$('.knowledge'))location.replace($('a[href$="/rights/data-sources"],a[href="Project-Gee-Sources.html"]').href)
if(entry==='how-it-works'||parentPage||servicePath==='/rights/data-sources'){
const bar=$('.how-nav')
const pages=$('.knowledge .kb-pages')
if(pages){
 pages.append(bar)
 pages.hidden=false
 pages.addEventListener('keydown',event=>{
  if(event.key==='Escape'){pages.open=false;pages.querySelector('summary').focus()}
 })
}else{
 const compact=matchMedia('(max-width:680px)')
 const menu=document.createElement('details')
 menu.className='how-pages'
 menu.innerHTML='<summary>Related pages</summary>'
 const place=()=>{
  if(compact.matches){
   $('main').prepend(menu)
   menu.append(bar)
  }else{
   $('main').prepend(bar)
   menu.remove()
  }
 }
 menu.onkeydown=e=>{if(e.key==='Escape'){menu.open=false;menu.querySelector('summary').focus()}}
 compact.addEventListener('change',place)
 place()
}
const links=[...bar.children]
const views=all('main [data-view]')
const jump=$('main .how-actions a[href="#deep-dive"]')
if(jump)jump.addEventListener('click',()=>{$('main .technical').open=true})
const title=$('main h1')
function renderGuide(event){
if(event&&location.hash==='#practice')return
const view=views.find(v=>v.dataset.view===location.hash.slice(1))||views[0]
const current=view?links.find(a=>a.hash.slice(1)===view.dataset.view):links.find(a=>a.pathname===location.pathname)
for(const link of links){
if(link===current)link.setAttribute('aria-current','page')
else link.removeAttribute('aria-current')
}
if(!view)return
if(event&&bar.closest('details'))bar.closest('details').open=false
for(const item of views)item.hidden=item!==view
title.textContent=view.dataset.title
document.title=title.textContent+' | Project Gee'
const deepDive=location.hash==='#deep-dive'&&view.querySelector('#deep-dive')
if(deepDive){
deepDive.parentElement.open=true
deepDive.focus({preventScroll:true})
const reveal=()=>deepDive.scrollIntoView({block:'start'})
reveal()
// Scroll restoration and the packed guide styles can finish in either order.
if(!event){
 const align=()=>{if(document.activeElement===deepDive&&deepDive.parentElement.open)reveal()}
 addEventListener('pageshow',()=>requestAnimationFrame(align),{once:true})
 const styles=new MutationObserver(()=>{styles.disconnect();align()})
 styles.observe($('style'),{childList:true})
}
}else if(event){
title.tabIndex=-1
title.focus({preventScroll:true})
window.scrollTo(0,0)
}
}
renderGuide()
if(views.length)addEventListener('hashchange',renderGuide)
}
function openPractice(){
 if(location.hash!=='#practice'||box.open)return
 baseTitle=document.title
 display('practice',true)
}
openPractice()
addEventListener('hashchange',openPractice)
})()
