// My Advocacy is a separate, fictional-only dialog. No chat input enters this module.
const advocacyButton=btn('My Advocacy',openAdvocacy,'av-trigger')
get('#guide').after(advocacyButton)
if(document.documentElement.hasAttribute('data-advocacy'))queueMicrotask(openAdvocacy)
function openAdvocacy(){
 if(busy||Date.now()>=expiresAt)return
 focusTopic=''
 const current=panel('My Advocacy'),{body,box}=current
 box.classList.add('av')
 const paths=[
  ['I’ve just arrived','Start with one conversation.',['welcome','notice','support']],
  ['I want to understand my rights','Read the notice and ask for help.',['notice','advisor','questions']],
  ['I want to challenge my detention','Prepare for a review hearing.',['hearing','panel','form','board']],
  ['I want to make a complaint','Put events in order and practise a request.',['record','fraser','letter']],
  ['I’m preparing to leave','Plan the conversation before you go.',['leave','follow','home']]
 ]
 const steps={
  welcome:['Who can help me today?','Ask who you can speak to on the unit.','Could you tell me your name and what you can help me with?'],
  notice:['Ask for your rights notice',null,dev.steps.notice[0],'notice'],
  support:['Ask for support','Pick a question to ask the next person you speak with.','Could someone sit with me while I go through this?'],
  advisor:['Speak to a rights advisor',null,dev.steps.advisor[0],'advisor'],
  questions:['Check your understanding','Choose one point you want to go over again.','Can I tell you what I understood and check if I got it right?'],
  hearing:['Ask about a hearing',null,dev.steps.hearing[0],'hearing'],
  panel:['Prepare your questions',null,dev.steps.panel[0],'hearing'],
  form:['Ask for Form 7',null,dev.steps.form[0],'form'],
  board:['Check how to apply',null,'Who can help me check the current form and dates?','board'],
  record:['Put events in order','Start with what you saw or heard. Keep your feelings and requests separate.','Could we go through what happened, one event at a time?'],
  fraser:['Find the right office',null,'Who can review an unresolved concern about my care?','fraser'],
  letter:['Prepare your practice letter','Choose a fictional situation and decide what you want the office to do.','Could you give me a file number and a written response?'],
  leave:['Ask about leaving','Start with a conversation about what has been decided.','Could we go through my plan for leaving, including any conditions?'],
  follow:['Plan your follow-up','Ask who to contact and when to meet.','Could you write down the next appointment and who to call if plans change?'],
  home:['Plan the first day back','Think about travel, support and questions for your care team.','Could we go through the first day together, including how I’ll get home?']
 }
 const events=[
  ['I asked for a written explanation.','I left without a written explanation.','A copy of my fictional request'],
  ['I asked for help contacting an advisor.','I did not know who would help me.','My fictional conversation notes'],
  ['I asked for a quieter place to talk.','Our conversation ended before I could ask my questions.','My fictional meeting schedule']
 ]
 const prompts=[
  ['What happened?',['I asked for an explanation','I asked for an advisor','I asked for privacy']],
  ['What happened next?',['I asked again that afternoon.','I raised it the next morning.','I made no further request.']],
  ['What could support this account?',['A related document','A note I made afterwards','Nothing to add']],
  ['How did it affect you?',['I felt confused.','I could not prepare my questions.','Leave this out']],
  ['What would you like to happen?',['Please explain how the decision was made.','Please review what happened and share any changes.','Please help me arrange a follow-up conversation.']]
 ]
 const stepIds=Object.keys(steps)
 const storageKey='projectGee.dev.advocacy.v1'
 let simple=false,plan=empty(),draft=[],closed=false,epoch=0,dirty=false,resume=null
 function empty(){return {items:[],practice:[]}}
 // Only indexes into fictional options are accepted. No names, free text, notes or transcripts.
 function valid(p){
  const index=(v,n)=>Number.isInteger(v)&&v>=0&&v<n
  return p&&Object.keys(p).sort().join()==='items,practice'&&Array.isArray(p.items)&&p.items.length<=stepIds.length*3&&
   p.items.every(a=>Array.isArray(a)&&a.length===4&&index(a[0],stepIds.length)&&index(a[1],3)&&index(a[2],32)&&typeof a[3]==='boolean')&&
   Array.isArray(p.practice)&&[0,5].includes(p.practice.length)&&p.practice.every(v=>index(v,3))
 }
 const live=()=>!closed&&tool===current&&box.open&&Date.now()<expiresAt
 function forget(){
  ++epoch;plan=empty();draft=[];dirty=false;resume=null;stopReading()
  body.replaceChildren()
 }
 const onHide=()=>{if(document.hidden&&live()){forget();home()}}
 const exit=()=>{if(live())closeTool()}
 document.addEventListener('visibilitychange',onHide)
 window.addEventListener('pagehide',exit)
 current.stop=()=>{closed=true;forget();document.removeEventListener('visibilitychange',onHide);window.removeEventListener('pagehide',exit)}
 function stored(){try{return localStorage.getItem(storageKey)}catch{return null}}
 function page(tag,title,redraw){
  ++epoch;stopReading();body.replaceChildren();box.scrollTop=0
  box.classList.toggle('simple',simple)
  const top=elem('div','','av-top')
  top.append(elem('span',tag,'av-tag'))
  const toggle=btn(simple?'Standard view':'Simple reading',()=>{simple=!simple;redraw()},'av-link')
  toggle.setAttribute('aria-pressed',String(simple))
  top.append(toggle)
  const h=elem('h3',title)
  h.tabIndex=-1
  body.append(top,h)
  h.focus({preventScroll:true})
 }
 function note(text){body.append(elem('p',text,'av-note'))}
 function actions(...items){
  const row=elem('div','','av-actions')
  row.append(...items);body.append(row)
 }
 const primary=(label,fn)=>btn(label,fn,'dev-main')
 const back=(label,fn)=>btn(label,fn,'dev-alt')
 function speak(text){readControl(body,text)}
 function home(){
  page('Fictional practice','What would help today?',home)
  note('Use the examples only. Nothing here is sent or filed.')
  const list=elem('div','','av-journeys')
  paths.forEach(([label,desc],i)=>{
   const b=btn('',()=>step(i,0),'av-path')
   b.append(elem('span',String(i+1).padStart(2,'0'),'av-number'))
   const copy=elem('span','')
   copy.append(elem('strong',label))
   if(!simple)copy.append(elem('span',desc))
   b.append(copy,elem('span','›','av-arrow'));list.append(b)
  })
  body.append(list)
  actions(primary('My plan'+(plan.items.length?' · '+plan.items.length:''),workspace),back('Review sources',sources))
  if(stored())actions(back('Unlock saved plan',()=>vault(true)))
  if(dirty)note('Unsaved choices clear when you close or hide this window.')
  speak('What would help today? '+paths.map(x=>x[0]).join('. '))
 }
 function available(key){
  return verified(({board:'form',fraser:'complaint'})[key]||key)
 }
 function sources(){
  page('Source checks','What supports these answers?',sources)
  note('The local copies are checked against saved references. This does not verify current law. Directory links are for finding help.')
  for(const k of ['notice','advisor','hearing','form','board','fraser']){
   if(available(k))body.append(citation(k))
   else body.append(elem('p',steps[k][0]+' · Review required. Answer unavailable.','av-alert'))
  }
  actions(back('All journeys',home))
 }
 function step(i,j){
  const [goal,,ids]=paths[i],id=ids[j],[title,description,ask,source]=steps[id]
  const again=()=>step(i,j)
  page('Step '+(j+1)+' of '+ids.length,title,again)
  const bar=elem('progress','')
  bar.max=ids.length;bar.value=j+1;bar.setAttribute('aria-label',goal);body.append(bar)
  if(source&&!available(source)){
   note('This source needs review. I can’t show that guidance right now.')
   actions(back('Back',()=>j?step(i,j-1):home()),back('Review sources',sources));return
  }
  const text=description||dev.facts[id]
  body.append(elem('p',text),elem('blockquote','“'+ask+'”','av-ask'))
  if(source)body.append(citation(source))
  if(source)note('For reference only. No professional review recorded.')
  speak(title+'. '+text+' '+ask+(source?' For reference only. No professional review recorded.':''))
  actions(primary(id==='letter'?'Build a practice letter':j+1===ids.length?'Finish journey':'Next step',()=>{
   if(id==='letter'){draft=[];practice(0)}
   else if(j+1<ids.length)step(i,j+1)
   else finish(i)
  }),back('Back',()=>j?step(i,j-1):home()))
  actions(back('Add to my plan',()=>add(id,again)),back('All journeys',home))
 }
 function finish(i){
  page('Journey complete','Choose what happens next',()=>finish(i))
  note('You practised these steps. No one has been contacted.')
  for(const id of paths[i][2])body.append(btn(steps[id][0]+' · Add to plan',()=>add(id,()=>finish(i)),'av-path'))
  actions(primary('My plan',workspace),back('All journeys',home))
 }
 function practice(n){
  if(!available('fraser'))return sources()
  if(n===5)return letter()
  const [title,options]=prompts[n]
  page('Practice letter · '+(n+1)+' of 5',title,()=>practice(n))
  note('Fictional Fraser Health example · Nothing will be filed.')
  const list=elem('div','','av-journeys')
  options.forEach((t,i)=>{
   const b=btn(t,()=>{draft[n]=i;practice(n+1)},'av-path')
   b.setAttribute('aria-pressed',String(draft[n]===i));list.append(b)
  })
  body.append(list);speak(title+' '+options.join('. '))
  actions(back('Back',()=>n?practice(n-1):step(3,2)),back('Clear letter',clearLetter))
 }
 function clearLetter(){draft=[];step(3,2)}
 function letter(){
  if(!available('fraser'))return sources()
  page('Fictional draft · Not sent','Review your practice letter',letter)
  const [a,b,c,d,e]=draft
  const [first,second,record]=events[a]
  const text=['To the Fraser Health Patient Care Quality Office,','I would like to make a formal complaint about my care.',
   '4 May 2030, 9 am — '+first,'4 May 2030, 10 am — '+second,
   b===2?prompts[1][1][b]:(b===0?'4 May 2030, 2 pm':'5 May 2030, 9 am')+' — '+prompts[1][1][b],
   c===2?'':'Supporting information — '+(c===0?record:'My fictional follow-up note')+'. No document is attached.',
   d===2?'':prompts[3][1][d],prompts[4][1][e],'Please give me a file number and a written response.'].filter(Boolean).join('\n\n')
  body.append(elem('article',text,'av-letter'),citation('fraser'))
  note('Practice only. No message, file or personal information will be sent.')
  speak('Fictional practice draft. '+text)
  actions(primary('Keep choices in my plan',()=>{plan.practice=draft.slice();draft=[];dirty=true;workspace()}),back('Edit choices',()=>practice(0)),back('Clear letter',clearLetter))
 }
 const types=['Next step','Question','Conversation']
 function add(id,previous){
  page('My plan','What would you like to keep?',()=>add(id,previous))
  const day=elem('select',''),month=elem('label','Fictional date · May 2030')
  day.append(new Option('No date','0'))
  for(let i=1;i<=31;i++)day.append(new Option(i+' May',String(i)))
  month.append(day);body.append(month)
  const list=elem('div','','av-journeys')
  types.forEach((type,i)=>{
   const label=type+' · '+(i===0?steps[id][0]:i===1?steps[id][2]:'Discuss '+steps[id][0].toLowerCase())
   list.append(btn(label,()=>{
    const k=stepIds.indexOf(id)
    plan.items=plan.items.filter(row=>row[0]!==k||row[1]!==i)
    plan.items.push([k,i,Number(day.value),false])
    dirty=true;resume=previous;workspace()
   },'av-path'))
  })
  body.append(list);actions(back('Back',previous))
 }
 function workspace(){
  page('Fictional examples','My plan',workspace)
  note(dirty?'Changes are only in memory. Save to keep them after closing.':'Keep next steps, questions and conversations here. No account needed.')
  if(!plan.items.length&&!plan.practice.length)note('Your working plan is empty. Choose a journey to add your first step.')
  plan.items.sort((a,b)=>(a[2]||32)-(b[2]||32))
  for(const item of plan.items){
   const [k,i,date,done]=item, [title,,ask]=steps[stepIds[k]]
   const card=elem('section','','av-item')
   card.append(elem('strong',types[i]+(date?' · '+date+' May 2030':'')),elem('p',i===0?title:i===1?ask:'Discuss with my care team — '+title))
   card.append(back(done?'Reopen':'Mark done',()=>{item[3]=!done;dirty=true;workspace()}),back('Remove',()=>{plan.items.splice(plan.items.indexOf(item),1);dirty=true;workspace()}))
   if(done)card.classList.add('done')
   body.append(card)
  }
  if(plan.practice.length)actions(primary('Review practice letter',()=>{draft=plan.practice.slice();letter()}),back('Remove saved choices',()=>{plan.practice=[];dirty=true;workspace()}))
  if(resume)actions(primary('Return to my step',resume))
  actions(back('Choose a journey',home))
  if(dirty||plan.items.length||plan.practice.length)actions(primary('Save encrypted plan',()=>vault(false)),back('Lock and clear memory',()=>{forget();home()}))
  if(stored())actions(back('Unlock saved plan',()=>vault(true)),back('Delete saved plan',remove))
 }
 function remove(){
  page('This browser only','Delete the encrypted plan?',remove)
  note('This also clears the working plan. This cannot be undone.')
  actions(primary('Delete permanently',()=>{
   try{localStorage.removeItem(storageKey);forget();workspace()}catch{note('The browser could not delete this plan.')}
  }),back('Cancel',workspace))
 }
 function vault(unlock){
  page('On this device',unlock?'Unlock your saved plan':'Protect your plan',()=>vault(unlock))
  const old=stored(),turn=epoch
  note(unlock?'Opening a saved plan replaces any unsaved choices.':'Only fictional selections and dates will be saved in this browser. No chat, files or letter text. There is no password recovery.')
  if(!unlock&&old)note('Use your existing passphrase to replace the saved plan.')
  if(!unlock)note('Use a made-up passphrase only. Save before switching tabs. Hiding this window clears unsaved work.')
  const field=(text)=>{
   const label=elem('label',text),input=elem('input','')
   input.type='password';input.autocomplete='off';input.maxLength=128
   label.append(input);body.append(label);return input
  }
  const password=field('Practice passphrase · 15 or more characters')
  const confirm=!unlock&&!old?field('Repeat passphrase'):null
  const status=elem('p','','av-note');status.setAttribute('role','status');body.append(status)
  const go=primary(unlock?'Unlock':old?'Replace encrypted plan':'Save on this device',async()=>{
   const pass=password.value
   if(pass.trim().length<15){status.textContent='Choose at least 15 characters.';return}
   if(confirm&&pass!==confirm.value){status.textContent='The passphrases do not match.';return}
   password.value='';if(confirm)confirm.value=''
   go.disabled=true;status.textContent='Working…'
   const currentPage=()=>live()&&turn===epoch
   try{
    const bytes=new TextEncoder(),aad=bytes.encode(storageKey)
    const material=await crypto.subtle.importKey('raw',bytes.encode(pass),'PBKDF2',false,['deriveKey'])
    const derive=salt=>crypto.subtle.deriveKey({name:'PBKDF2',hash:'SHA-256',salt,iterations:600000},material,{name:'AES-GCM',length:256},false,['encrypt','decrypt'])
    const random=n=>crypto.getRandomValues(new Uint8Array(n))
    const decode=s=>Uint8Array.from(atob(s),c=>c.charCodeAt(0))
    const encode=a=>btoa(String.fromCharCode(...new Uint8Array(a)))
    let restored
    if(old){
     if(old.length>10000)throw Error()
     const [salt,iv,cipher]=JSON.parse(old)
     const plain=await crypto.subtle.decrypt({name:'AES-GCM',iv:decode(iv),additionalData:aad},await derive(decode(salt)),decode(cipher))
     restored=JSON.parse(new TextDecoder().decode(plain))
     if(!valid(restored))throw Error()
    }
    if(!currentPage())return
    if(unlock){
     if(!restored||stored()!==old)throw Error()
     plan=restored
    }else{
     if(!valid(plan))throw Error()
     const salt=random(16),iv=random(12),key=await derive(salt)
     if(!currentPage())return
     const cipher=await crypto.subtle.encrypt({name:'AES-GCM',iv,additionalData:aad},key,bytes.encode(JSON.stringify(plan)))
     if(!currentPage())return
     if(localStorage.getItem(storageKey)!==old)throw Error()
     localStorage.setItem(storageKey,JSON.stringify([encode(salt),encode(iv),encode(cipher)]))
    }
    dirty=false;resume=null;workspace();note(unlock?'Plan unlocked.':'Saved in this browser.')
   }catch{
    if(currentPage()){go.disabled=false;status.textContent='Could not open or save this plan. Check your passphrase and browser storage.'}
   }
  })
  actions(go,back('Cancel',workspace))
 }
 home()
}
