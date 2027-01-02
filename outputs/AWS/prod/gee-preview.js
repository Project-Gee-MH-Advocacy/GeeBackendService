function installGeePreview(){
 const liveLink=document.createElement('template')
 liveLink.innerHTML='<a href="https://projectgee.com/#gee" target="_blank" rel="noopener noreferrer">Open Project Gee AI</a>'
 const key='projectGee.nickname.v1'
 const valid=name=>typeof name==='string'&&/^[\p{L}\p{M}0-9_’-]{1,32}$/u.test(name)
 function saved(){
  try{const name=localStorage.getItem(key);return valid(name)?name:''}catch{return ''}
 }
 function save(name){
  try{
   if(valid(name))localStorage.setItem(key,name)
   else localStorage.removeItem(key)
   return true
  }catch{return false}
 }
 function rememberName(form){
  const name=form.querySelector('#nickname').value.trim()
  const keep=form.querySelector('.remember-name').checked&&valid(name)
  save(keep?name:'')
  form.querySelector('.forget-name').hidden=!saved()
 }
 function bind(form){
  const field=form.querySelector('#nickname'),remember=form.querySelector('.remember-name')
  const forget=form.querySelector('.forget-name')
  field.value=saved()
  forget.hidden=!field.value
  function forgetName(){
   save('')
   field.value=''
   remember.checked=false
   forget.hidden=true
   field.focus()
  }
  forget.onclick=forgetName
  remember.onchange=()=>{if(!remember.checked){save('');forget.hidden=true}}
  // The browser transmits only the constant Guest placeholder.
  form.addEventListener('submit',()=>{
   const name=field.value.trim()
   if(form.querySelector('[name=rights]:checked')?.value==='yes'&&form.querySelector('[name=waiver]').checked&&valid(name)){
    rememberName(form)
   }
  })
 }
 const act='https://www.bclaws.gov.bc.ca/civix/document/id/complete/statreg/96288_01#section'
 const answers={
  welcome:['Hi','Hi, I’m Gee 👋 I’m a guide on this device. I can explain your rights in a B.C. hospital or help you practise what to say. What’s on your mind?',['rights','advisor','hearing']],
  thanks:['Thanks','You’re welcome! Is there anything else I can help with?',['rights','advisor','hearing']],
  bye:['Goodbye','Take care. You can come back whenever you’re ready.',['rights','advisor','hearing']],
  support:['Can you help me?','If you need help now, use the call button or tell someone nearby. You could ask “Can you stay with me while I work out what to ask?”',['advisor','practice','rights']],
  language:['Can I get an interpreter?','You could ask “Could you arrange an interpreter for this conversation?”',['advisor','practice','rights']],
  rights:['What are my rights?','If you’re detained under section 22(1) in B.C., the director must give you notice both in writing and aloud. You can ask to go through it one point at a time.',['advisor','hearing','practice'],['Mental Health Act, s. 34(1)–(2)',act+'34','CCB3B40F','A notice under this section must be given in writing in the prescribed form and orally']],
  advisor:['How do I ask for a rights advisor?','When you receive your rights notice under section 34 or 34.1, you can ask aloud or in writing to be contacted by an independent rights advisor.',['practice','hearing','rights'],['Mental Health Act, s. 34.3(1)–(3)',act+'34.3','CCB3B40F','A request under subsection (2) (b) may be made orally or in writing.']],
  hearing:['How do I request a review hearing?','If you’re detained under section 22, you or someone acting for you can request a review panel hearing. Timing rules apply. Ask which dates apply to you.',['form','practice','advisor'],['Mental Health Act, s. 25(1)–(2)',act+'25','CCB3B40F','A patient detained under section 22 is entitled, at the request of the patient or a person on the patient’s behalf, to a hearing by a review panel']],
  form:['What is Form 7?','Form 7 is the application for a review panel hearing. Ask staff for a current copy and help with the form.',['practice','advisor','hearing'],['Mental Health Regulation, Form 7, printed page 16','https://www.bclaws.gov.bc.ca/civix/document/id/crbc/crbc/233_99#page=18','397F25A9','APPLICATION FOR REVIEW PANEL HEARING']],
  complaint:['Help me practise a complaint','You might say “I’d like to make a formal complaint about my care. Could you tell me who will review it and give me a file number and a written response?” Nothing has been filed.',['advisor','rights','hearing']],
  practice:['What can I say?','',['advisor','hearing','complaint']],
  help:['I need urgent help','Use the call button or tell someone nearby, “I need urgent help. Please stay with me and get help.” I can’t call anyone for you.',['help']],
  quiet:['I feel alone','That sounds hard. You can take this one step at a time. Would it help to practise asking someone to sit with you?',['practice','advisor','rights']]
 }
 const phrases={rights:'Could you read my rights notice with me and explain one part at a time?',advisor:'Please help me arrange a private meeting with a rights advisor.',hearing:'I’d like a review hearing. Could you explain which dates apply to me?',form:'Could you help me get and complete Form 7?',quiet:'Could you sit with me for a few minutes? I’d like someone to listen.'}
 let closePreview
 function open(trigger){
  if(closePreview)return
  const main=document.querySelector('body>main')
  const field=main.querySelector('#nickname')
  if(field?.form&&valid(field.value.trim()))rememberName(field.form)
  const root=document.createElement('section')
  root.className='gee-preview'
  root.setAttribute('aria-label','Gee Agent')
  root.innerHTML=`<div class="gp-bar"><b>Gee Agent</b><button type="button" class="gp-clear">Clear chat</button>
    <button type="button" class="gp-close" aria-label="Close" title="Close"><svg width="20" height="20" viewBox="0 0 20 20" aria-hidden="true"><path d="M4 4l12 12M16 4 4 16" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round"/></svg></button></div>
   <div class="gp-scroll" tabindex="0" aria-label="Conversation">
    <div class="gp-intro"><span>Local chat · ${liveLink.innerHTML}</span>
     <h1 tabindex="-1"></h1><p>I can explain your rights in B.C. and help you practise what to say. I’m not a doctor or lawyer. My answers never replace your care team’s instructions.</p>
     <details class="gp-stats" hidden>
      <summary>Gee counts each reply. Your words stay here.</summary>
      <p>To improve Gee, we count checks passed, missed matches and replies taking at least two seconds. Your browser checks replies against prepared wording and sources. Only the outcome is counted. You can also report a bug by category. We never send or log your questions or answers.</p>
      <p>AWS in Canada receives connection details. The site owner sees ten-second totals, which may reflect one reply. Older figures are combined and expire within 15 months.</p>
     </details>
     <button type="button" class="gp-forget">Forget nickname</button>
    </div>
    <div class="gp-log" role="log" aria-label="Gee’s replies" aria-live="polite"></div>
    <div class="gp-cue" role="status" aria-atomic="true"></div>
    <div class="gp-options" aria-label="Suggested questions" role="group"></div>
   </div>
   <button type="button" class="gp-jump" hidden>See questions</button>
   <div class="gp-compose"><div><textarea rows="2" aria-label="Ask Gee" enterkeyhint="enter" maxlength="240" autocomplete="off" spellcheck="false" autocorrect="off" placeholder="Ask a question…"></textarea><span id="gp-keys">Enter adds a line.</span>
    <button type="button" class="gp-send" disabled><svg aria-hidden="true" focusable="false" viewBox="0 0 24 24"><path d="M2 9.6 21 2Q23 1 22.5 3L17.5 21Q17 22.7 15.6 21.5L9 15.6 20 4 7 12.7 2 11.4Q0 10.6 2 9.6Z"/><path opacity=".55" d="M7 12.7 20 4 9 15.6 7 20Z"/><path opacity=".8" d="M7 20 9 15.6 11.4 17.8Z"/></svg><span>Send</span></button></div>
    <small id="gp-hint">AI can make mistakes.</small></div>`
  const q=s=>root.querySelector(s),log=q('.gp-log'),input=q('.gp-compose textarea'),options=q('.gp-options'),scroll=q('.gp-scroll')
  const badge=document.querySelector('.masthead .securityText span')
  const previousBadge=badge?.textContent
  if(badge)badge.textContent='Local chat without'
  const y=window.scrollY
  let topic='',timeout
  const production=['gabrielisntcrazy.com','www.gabrielisntcrazy.com'].includes(location.host)&&location.protocol==='https:'
  q('.gp-stats').hidden=!production
  // One numeric report per displayed reply. Never use chat text, account data or persistent storage.
  async function report(code){
   if(!production||!(/^(a[0-4][01][01][0-5]7(?:[1-6]{0,12}|[89])|b[0-3])$/).test(code))return false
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
    box.onclose=()=>{button.disabled=false;box.remove();if(button.isConnected)button.focus({preventScroll:true})}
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
  installBugReport(q('.gp-bar'),q('.gp-clear'))
  // Pinned public templates from the reviewed release. Keep independent of the live router.
  // Never put an input, reply, topic, digest or source in a report.
  const approved={"welcome":["Hi, I’m Gee 👋 I’m a guide on this device. I can explain your rights in a B.C. hospital or help you practise what to say. What’s on your mind?",null],"thanks":["You’re welcome! Is there anything else I can help with?",null],"bye":["Take care. You can come back whenever you’re ready.",null],"support":["If you need help now, use the call button or tell someone nearby. You could ask “Can you stay with me while I work out what to ask?”",null],"language":["You could ask “Could you arrange an interpreter for this conversation?”",null],"rights":["If you’re detained under section 22(1) in B.C., the director must give you notice both in writing and aloud. You can ask to go through it one point at a time.",["Mental Health Act, s. 34(1)–(2)","https://www.bclaws.gov.bc.ca/civix/document/id/complete/statreg/96288_01#section34","CCB3B40F","A notice under this section must be given in writing in the prescribed form and orally"]],"advisor":["When you receive your rights notice under section 34 or 34.1, you can ask aloud or in writing to be contacted by an independent rights advisor.",["Mental Health Act, s. 34.3(1)–(3)","https://www.bclaws.gov.bc.ca/civix/document/id/complete/statreg/96288_01#section34.3","CCB3B40F","A request under subsection (2) (b) may be made orally or in writing."]],"hearing":["If you’re detained under section 22, you or someone acting for you can request a review panel hearing. Timing rules apply. Ask which dates apply to you.",["Mental Health Act, s. 25(1)–(2)","https://www.bclaws.gov.bc.ca/civix/document/id/complete/statreg/96288_01#section25","CCB3B40F","A patient detained under section 22 is entitled, at the request of the patient or a person on the patient’s behalf, to a hearing by a review panel"]],"form":["Form 7 is the application for a review panel hearing. Ask staff for a current copy and help with the form.",["Mental Health Regulation, Form 7, printed page 16","https://www.bclaws.gov.bc.ca/civix/document/id/crbc/crbc/233_99#page=18","397F25A9","APPLICATION FOR REVIEW PANEL HEARING"]],"complaint":["You might say “I’d like to make a formal complaint about my care. Could you tell me who will review it and give me a file number and a written response?” Nothing has been filed.",null],"practice":["",null],"help":["Use the call button or tell someone nearby, “I need urgent help. Please stay with me and get help.” I can’t call anyone for you.",null],"quiet":["That sounds hard. You can take this one step at a time. Would it help to practise asking someone to sit with you?",null]}
  const wording={"rights":"Could you read my rights notice with me and explain one part at a time?","advisor":"Please help me arrange a private meeting with a rights advisor.","hearing":"I’d like a review hearing. Could you explain which dates apply to me?","form":"Could you help me get and complete Form 7?","quiet":"Could you sit with me for a few minutes? I’d like someone to listen."}
  // Accept only complete turns. The original question is still checked for
  // urgent requests, private content and exact matches to the practical guide.
  const rightsPrompt=/^(?:what (?:are|r) )?(?:(?:my|me|our|the) )?(?:basic )?(?:patient )?(?:rights|rigths|righst|rigts|rghts|rihgts|rigjts|rigjte|rigite|righrs|rightz)(?: (?:in bc|as a patient))?(?: please)? *[?!.]*$/
  const social=new Set(['welcome','thanks','bye'])
  function geeConversation(s,rightsPrompt,previous){
   const plain=s.replace(/👋\uFE0F?[🏻-🏿]?\uFE0F?|[🙂😊😀]/gu,' ')
   if(/[^a-z !?,.:;()“”"\-–—]/.test(plain))return
   const words=plain.replace(/[^a-z]+/g,' ').trim()
   if(!words)return s.includes('👋')?'welcome':null
   const rest=words.replace(/^(?:(?:hi+|hey+|hel+o+|hallo|hiya|howdy|yo|good (?:morning|afternoon|evening))(?: there| again)?(?: gee(?: agent)?)?(?: |$))+/,'')
   if(!rest)return 'welcome'
   const question=rest.replace(/ gee(?: agent)?$/,'')
   // Keep a greeting from obscuring a complete follow-up to an urgent turn.
   const requestHelp=/^(?:(?:how|where) (?:do|can|could|should) i (?:get|find|ask for)|(?:can|could) i (?:get|ask for)|please) (?:some )?help(?: please)?$|^help please$/
   if(previous==='help'&&requestHelp.test(question))return 'help'
   if(previous==='help'&&/^(?:whats next|what next|and then|what now|then what|what (?:should|can|do) i (?:say|do)(?: now| next)?|still|now what|what about now|it(?:s| is) (?:worse|still happening)|(?:(?:how )?(?:can|could) you |please )?help(?: me)?(?: please)?)$/.test(question))return 'help'
   if(/^(?:how (?:are|r) (?:you|u)(?: doing)?(?: today)?|hows it going|whats up|nice to meet you|is anyone there)$/.test(question))return 'welcome'
   if(/^(?:are you (?:there|online|real|(?:an? )?(?:ai|bot|human))|who are you|what are you|what(?: is|s) your name)$/.test(question)||/^what(?: is|s) gee$/.test(rest))return 'welcome'
   if(/^(?:how can you help(?: me)?|what (?:can you do(?: for me)?|can i ask(?: you)?|should i ask)|can i ask (?:you )?(?:a question|something))$/.test(question))return 'welcome'
   if(/^(?:thanks?|thank you|thx)(?: so much| a lot)?$/.test(question))return 'thanks'
   if(/^(?:(?:thanks|thank you) )?(?:bye(?: bye)?|goodbye|good night|see you(?: later)?|take care)$/.test(question))return 'bye'
   if(/^(?:(?:can|could) you |please )?help(?: me)?(?: please)?$/.test(rest))return words==='help'?'welcome':'support'
   if(rest!==words&&rightsPrompt.test(rest))return 'rights'
   if(rest!==words&&/^(?:(?:(?:can|could|may) i (?:have|get|request)|i need) (?:a |an )?)?(?:interpreter|translator|language support)(?: please)?$/.test(rest))return 'language'
  }
  function conversation(raw,previous){
   const s=clean(raw).replace(/\s+/g,' ').trim()
   const chat=geeConversation(s,rightsPrompt,previous)
   if(previous==='help'&&chat==='support')return 'help'
   return chat
  }
  // Additional general phrasing uses no personal fields, unknown vocabulary or partial matches.
  function generalRequest(s){
   if(/^(?:please )?(?:(?:can|could|may) i |how (?:do|can|could) i |i (?:want|would like) to )(?:ask for|request|get|have) (?:a )?(?:review (?:panel )?)?hearing(?: in bc)?$/.test(s))return 'hearing'
   if(/^(?:please )?(?:how (?:can|do) i |can i |could i )(?:meet|speak (?:to|with)|talk to|ask for|find|get) (?:an? )?(?:independent )?rights advis[eo]r(?: in bc)?$/.test(s))return 'advisor'
   if(/^(?:can you |please )?(?:explain|tell me about|help me understand) (?:my rights|my rights notice)(?: in bc)?$/.test(s))return 'rights'
   if(/^(?:can you |please )?(?:explain|tell me about|help me (?:find|understand|get)) form (?:7|seven)$/.test(s))return 'form'
  }
  function intent(raw,previous){
   const t=normal(raw)
   if(/\b(?:(?:trouble|difficulty) (?:in |with )?(?:breathing|taking (?:a |my )?breath)|(?:hard|difficult|unable|struggling) to breathe|(?:cant|cannot|can not|can barely|can hardly) (?:seem to |really |properly )?breathe|(?:shortness of|short of|gasping for|struggling for) breath|gasping for air|cant catch my breath|cannot catch my breath|struggling for air|heavy bleeding|bleeding (?:a lot|wont stop)|(?:i |im )?choking|(?:he|she|they|someone) (?:is |are )?(?:trying to |about to )?(?:kill|hurt|attack|hit|choke|stab)(?:s|ting|ing)? me|(?:i |im )?(?:dont feel|do not feel) safe (?:here|right now|tonight)|(?:took|taken|swallowed) too many (?:pills|tablets)|(?:i |im )?(?:might|may|want to|going to|about to) (?:end it all|take my (?:own )?life)|(?:cant|cannot) keep myself safe)\b|\b(emergency|urgent help|in danger|not safe|suicid\w*|overdos\w*|cant breathe|cannot breathe|chest pain|hurt myself|kill myself|want to die|hurt someone|being attacked)\b/.test(t))return 'help'
   if(previous==='help'&&/^(?:what now|then what|help me|what (?:should|can|do) i (?:say|do)(?: now| next)?|still|help|please help|now what|what about now|it(?:s| is) (?:worse|still happening))$/.test(t))return 'help'
   if(['and then','whats next','what next'].includes(t))
    return ({support:'advisor',language:'advisor',rights:'advisor',advisor:'practice',hearing:'form',form:'practice',complaint:'advisor',quiet:'practice',help:'help'})[previous]
   const chat=conversation(raw,previous)
   if(chat)return chat
   const rules=[
    ['rights',/^(?:(?:patient |my |what are my )?rights(?: in bc)?|(?:rights )?notice)$/],
    ['advisor',/^(?:how do i ask for a rights advisor|(?:independent )?(?:rights )?advis[oe]r)$/],
    ['hearing',/^(?:how do i request a review hearing|(?:review (?:panel )?)?hearing|challenge (?:my )?detention)$/],
    ['form',/^(?:(?:what is|show me) )?form (?:seven|7)$/],
    ['complaint',/^(?:help me practise a |(?:file|draft|make) a )?complaint$/],
    ['practice',/^(?:practi[cs]e|what should i say|what can i say)$/],
    ['quiet',/^(?:(?:im|i feel) )?(?:lonely|alone|scared|sad)$/]
   ]
   return rules.find(([,pattern])=>pattern.test(t))?.[0]||generalRequest(t)
  }
  function assess(t,previous,route,reply,audit){
   try{
    const wanted=intent(t,previous)
    if(!route&&!wanted)return reply.firstChild?.textContent==='I can’t answer that. Try a general question below or ask about a review hearing. Please leave out private details.'&&!reply.querySelector('a')?0:3
    if(route!==wanted)return 2
    const [text,source]=approved[wanted]
    const expected=wanted==='practice'?'Try saying “'+(wording[previous]||'Could you help me understand what happens next?')+'”':text
    if(reply.firstChild?.nodeType!==3||(!source&&reply.firstChild.textContent!==expected))return 3
    const links=reply.querySelectorAll('a')
    const details=reply.querySelectorAll('details:not(.gp-confidence)')
    if(!source)return links.length||details.length?4:0
    const [label,url,asset,passage]=source
    const kind=asset==='CCB3B40F'?'BC Mental Health Act':'BC Mental Health Form · BC Mental Health Regulation'
    if(links.length!==1||details.length!==1||!details[0].contains(links[0])||links[0].href!==url||
      links[0].textContent!==label||details[0].textContent!=='Source details'+kind+label+'Asset '+asset+' · SEQ 0“'+passage+'”')return 4
    const [key,part]=({rights:['rights','818D1C5F'],advisor:['founderAdvisor','A36030D4'],
     hearing:['hearing','FD607600'],form:['founderForm','46FCB668']})[route]
    const verdict=geeEvidence(key,reply.firstChild.textContent,[[asset,0,part,links[0].href]],audit)
    if(verdict!==1)return verdict||4
    if(reply.firstChild.textContent!==expected)return 3
    geeExplain(details[0],audit.proof)
    details[0].append(document.createElement('br'),'Part '+part+' · Source text checked against the B.C. reference edition.')
    return 1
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
  // Keep the verified answer intact and move only the supporting nodes.
  function groupSources(reply,level,opening){
   if(opening){
    const intro=document.createElement('p')
    intro.className='answer-opening'
    intro.textContent=opening
    reply.prepend(intro)
   }
   const sources=document.createElement('details'),summary=document.createElement('summary')
   sources.className='gp-sources'
   summary.textContent=reply.querySelector('a')?'See sources for this answer':'See how Gee checked this reply'
   const checked=reply.querySelectorAll(':scope > details,.gee-practical > .direct-source,.gee-practical > .practical-proof')
   sources.append(summary,...checked,geeFactChecker.meter(level))
   reply.append(sources)
  }
  function greet(){
   const name=saved()
   q('h1').textContent=name?'Hi '+name+', I’m Gee!':'Hi, I’m Gee!'
   q('.gp-forget').hidden=!name
  }
  const sendButton=q('.gp-send')
  const jump=q('.gp-jump'),composer=q('.gp-compose')
  function updateJump(){
   const last=options.lastElementChild
   // Measure against the composer so the shortcut cannot keep itself visible.
   jump.hidden=!log.childElementCount||!last||last.getBoundingClientRect().bottom<=composer.getBoundingClientRect().top+1||
    options.offsetTop<=scroll.scrollTop+1
  }
  scroll.addEventListener('scroll',updateJump,{passive:true})
  // Let even a short reply scroll to the top, leaving earlier replies within reach.
  function fitTurn(){
   const turn=log.lastElementChild
   if(turn)scroll.style.setProperty('--turn',options.offsetTop+options.offsetHeight-turn.offsetTop+'px')
  }
  const resize=typeof ResizeObserver==='undefined'?null:new ResizeObserver(()=>requestAnimationFrame(()=>{fitTurn();updateJump()}))
  for(const part of [scroll,log,options,q('.gp-intro'),q('.gp-cue')])resize?.observe(part)
  jump.onclick=()=>{
   scroll.scrollTop=options.offsetTop
   options.querySelector('button')?.focus({preventScroll:true})
  }
  function reveal(turn){
   jump.hidden=true
   q('.gp-cue').textContent='Your turn. Choose a suggestion or type a message.'
   input.focus({preventScroll:true})
   // A tall draft can scroll the whole welcome page behind the fixed header.
   if(window.scrollY&&root.getBoundingClientRect().bottom+window.scrollY<=innerHeight)window.scrollTo(0,0)
   fitTurn()
   scroll.scrollTop=Math.max(0,turn.offsetTop-6)
   updateJump()
  }
  function updateSend(){
   sendButton.disabled=!input.value.trim()
   if(!('fieldSizing' in input.style)){
    input.style.height='auto'
    input.style.height=input.scrollHeight+2+'px'
   }
  }
  function setDraft(value){
   input.value=value
   updateSend()
  }
  function choose(prompt){
   if(input.value){input.focus();return}
   setDraft(prompt);input.focus();input.select()
  }
  function suggest(keys){
   options.replaceChildren()
   for(const k of keys){
    const b=document.createElement('button')
    b.type='button'
    b.textContent=answers[k][0]
    b.onclick=()=>choose(answers[k][0])
    options.append(b)
   }
  }
  const practical=geePractical.chat(options,choose)
  function restart(){
   practical.clear()
   jump.hidden=true
   q('.gp-cue').textContent=''
   log.replaceChildren();setDraft('');topic=''
   greet();suggest(['rights','advisor','complaint'])
   scroll.scrollTop=0
  }
  function close(restore=true){
   clearTimeout(timeout)
   mobile.removeEventListener('change',syncShortcut)
   resize?.disconnect()
   root.remove();log.replaceChildren();input.value='';topic=''
   main.removeAttribute('inert')
   document.body.classList.remove('gee-open')
   if(badge)badge.textContent=previousBadge
   closePreview=null
   if(restore&&trigger.isConnected){trigger.focus({preventScroll:true});scrollTo(0,y)}
  }
  function activity(){clearTimeout(timeout);timeout=setTimeout(()=>close(),900000)}
  function clean(s){return s.normalize('NFKC').toLowerCase().replace(/[’'\u200b-\u200f\ufeff]/g,'')}
  function normal(s){return clean(s).replace(/[?.!,]/g,'').replace(/\s+/g,' ').trim()}
  function match(raw){
   const s=normal(raw)
   if(/\b(?:(?:trouble|difficulty) (?:in |with )?(?:breathing|taking (?:a |my )?breath)|(?:hard|difficult|unable|struggling) to breathe|(?:cant|cannot|can not|can barely|can hardly) (?:seem to |really |properly )?breathe|(?:shortness of|short of|gasping for|struggling for) breath|gasping for air|cant catch my breath|cannot catch my breath|struggling for air|heavy bleeding|bleeding (?:a lot|wont stop)|(?:i |im )?choking|(?:he|she|they|someone) (?:is |are )?(?:trying to |about to )?(?:kill|hurt|attack|hit|choke|stab)(?:s|ting|ing)? me|(?:i |im )?(?:dont feel|do not feel) safe (?:here|right now|tonight)|(?:took|taken|swallowed) too many (?:pills|tablets)|(?:i |im )?(?:might|may|want to|going to|about to) (?:end it all|take my (?:own )?life)|(?:cant|cannot) keep myself safe)\b|\b(emergency|urgent help|in danger|not safe|suicid\w*|overdos\w*|cant breathe|cannot breathe|chest pain|hurt myself|kill myself|want to die|hurt someone|being attacked)\b/.test(s))return 'help'
   if(topic==='help'&&/^(?:what now|then what|help me|what (?:should|can|do) i (?:say|do)(?: now| next)?|still|help|please help|now what|what about now|it(?:s| is) (?:worse|still happening))$/.test(s))return 'help'
   const chat=conversation(raw,topic)
   if(chat)return chat
   for(const [k,a] of Object.entries(answers))if(normal(a[0])===s)return k
   if(/^(?:my |patient |what are my )?rights(?: in bc)?$|^(?:rights )?notice$/.test(s))return 'rights'
   if(/^(?:independent )?(?:rights )?advis[oe]r$/.test(s))return 'advisor'
   if(/^(?:review |review panel )?hearing$|^challenge (?:my )?detention$/.test(s))return 'hearing'
   if(/^(?:show me |what is )?form (?:7|seven)$/.test(s))return 'form'
   if(/^(?:make a |file a |draft a )?complaint$/.test(s))return 'complaint'
   if(/^(?:im |i feel )?(?:lonely|sad|alone|scared)$/.test(s))return 'quiet'
   if(/^(?:practice|practise|what (?:should|can) i say)$/.test(s))return 'practice'
   if(/^(?:whats next|what next|and then)$/.test(s)&&topic)return answers[topic][2][0]
   return generalRequest(s)
  }
  function send(){
   const start=performance.now()
   const t=input.value
   if(!t.trim())return
   setDraft('')
   if(!normal(t))return
   const k=match(t),a=answers[k]
   const local=k!=='help'&&practical.get(t)
   if(local){
    topic=''
    const card=document.createElement('div'),content=document.createElement('div')
    const audit=[],ok=practical.reply(local,t,content,audit)
    groupSources(content,geeFactChecker.prepared(ok?1:4,audit),ok&&geeOpening.practical[local])
    card.append(content);log.append(card)
    reveal(card)
    void countAnswer(content,ok?4:0,!ok,performance.now()-start>=2000,ok?1:4,audit)
    return
   }
   practical.clear()
   const turn=document.createElement('div')
   const reply=document.createElement('div')
   reply.textContent=!a?'I can’t answer that. Try a general question below or ask about a review hearing. Please leave out private details.':k==='practice'?'Try saying “'+(phrases[topic]||'Could you help me understand what happens next?')+'”':a[1]
   if(a?.[3]){
    const [name,url,id,passage]=a[3],details=document.createElement('details'),title=document.createElement('summary'),link=document.createElement('a')
    title.textContent='Source details'
    link.href=url;link.target='_blank';link.rel='noopener noreferrer';link.textContent=name
    const sourceKind=document.createElement('small')
    sourceKind.textContent=({CCB3B40F:'BC Mental Health Act','397F25A9':'BC Mental Health Form · BC Mental Health Regulation'})[id]||'Unclassified'
    details.append(title,sourceKind,document.createElement('br'),link,document.createElement('br'),'Asset '+id+' · SEQ 0',document.createElement('br'),'“'+passage+'”')
    reply.append(details)
   }
   // Text and check details stay on device. Report only fixed numerical outcomes.
   const source=a?.[3],citation=reply.querySelector('details a')
   const direct=!!(source&&source[0]&&/^https:\/\/www\.bclaws\.gov\.bc\.ca\//.test(source[1])&&
    /^[A-F0-9]{8}$/.test(source[2])&&source[3]?.trim()&&citation?.href===source[1])
   const checks=[
    [!!reply.firstChild?.textContent.trim()&&reply.firstChild.textContent.length<=4000,'Answer within the length limit'],
    [!!a,'A specific topic matched'],
    [true,'Prepared wording used'],
    [direct,'A direct source and passage included']
   ]
   const confidence=document.createElement('details'),score=document.createElement('summary')
   confidence.className='gp-confidence'
   const passed=checks.filter(c=>c[0]).length
   score.textContent='Answer checks · '+passed+'/4 checks'
   confidence.append(score)
   const note=document.createElement('div')
   note.textContent='This score shows which checks passed. It cannot tell you whether an answer is true or applies to you.'
   confidence.append(note)
   for(const [ok,label] of checks){
    const row=document.createElement('div')
    row.textContent=(ok?'Yes · ':'No · ')+label
    confidence.append(row)
   }
   reply.append(confidence)
   const audit=[];audit.proof=[]
   const result=assess(t,topic,k,reply,audit)
   const blocked=result>1
   if(blocked){
    turn.replaceChildren()
    reply.textContent=k==='help'?'Tell someone nearby you need urgent help now. I can’t call for you.':'I couldn’t check that source. I can help you write a question to ask.'
    topic=''
   }else if(k!=='practice'&&!social.has(k))topic=k||''
   // Still check and count the reply, but keep grades off conversational turns.
   if(!blocked&&social.has(k))confidence.remove()
   else groupSources(reply,geeFactChecker.prepared(result,audit),!blocked&&a&&geeOpening.rights[k])
   if(k==='help'){topic='help';reply.setAttribute('role','alert')}
   turn.append(reply);log.append(turn)
   suggest(k==='help'?['help']:!blocked&&a?a[2]:['rights','hearing','advisor'])
   reveal(turn)
   void countAnswer(reply,passed,!a,performance.now()-start>=2000,result,audit)
  }
  q('.gp-forget').onclick=()=>{
   save('')
   const field=main.querySelector('#nickname')
   if(field){field.value='';main.querySelector('.remember-name').checked=false;main.querySelector('.forget-name').hidden=true}
   greet();q('h1').focus()
  }
  q('.gp-clear').onclick=()=>{restart();q('h1').focus()}
  q('.gp-close').onclick=()=>close()
  input.oninput=updateSend
  sendButton.onclick=send
  root.onkeydown=e=>{if(e.key==='Escape'){e.preventDefault();close()}}
  function sendShortcut(e){
   if(e.key==='Enter'&&e.ctrlKey&&!e.shiftKey&&!e.metaKey&&!e.altKey&&!e.isComposing&&e.keyCode!==229){
    e.preventDefault()
    if(!e.repeat)send()
   }
  }
  const mobile=matchMedia('(max-width:900px),(pointer:coarse)')
  function syncShortcut(){
   input.onkeydown=mobile.matches?null:sendShortcut
   input.setAttribute('aria-describedby',mobile.matches?'gp-keys gp-hint':'gp-hint')
   if(mobile.matches){
    input.removeAttribute('aria-keyshortcuts')
    input.removeAttribute('title')
   }else{
    input.setAttribute('aria-keyshortcuts','Control+Enter')
    input.title='Enter for a new line · Ctrl+Enter to send'
   }
  }
  syncShortcut()
  mobile.addEventListener('change',syncShortcut)
  for(const event of ['keydown','pointerdown','input'])root.addEventListener(event,activity)
  closePreview=close
  main.setAttribute('inert','')
  main.after(root)
  document.body.classList.add('gee-open')
  restart();activity();window.scrollTo(0,0);q('h1').focus({preventScroll:true})
 }
 document.addEventListener('click',event=>{
  const launch=event.target.closest('button.gee-launch')
  if(launch){
   if(location.hash==='#gee-preview'){
    history.replaceState(null,'',location.pathname+location.search)
    open(launch)
   }else window.open(liveLink.content.firstElementChild.href,'_blank','noopener,noreferrer')
  }
  else if(event.target.closest('.masthead a,#logout'))closePreview?.(false)
 },true)
 for(const e of ['pagehide','popstate'])window.addEventListener(e,()=>closePreview?.(false))
 return bind
}
const bindGeeNickname=installGeePreview()

const entryForm=document.getElementById('auth')
if(entryForm)bindGeeNickname(entryForm)
if(location.hash==='#gee-preview'){
 const trigger=document.querySelector('button.gee-launch')
 if(trigger)trigger.click()
}
