 // Private DEV features. The dialogue and complaint state never become model input.
 const btn=(title,click,cls='')=>{
  const b=elem('button',title,cls)
  b.type='button'
  b.onclick=click
  return b
 }
 function citation(key){
  const ref=dev.refs[key], box=elem('details','','dev-cite')
  box.append(elem('summary',ref.title))
  if(ref.review){
   box.append(elem('p','Source checked '+ref.review.checked+' · '+ref.review.professional,'av-review'))
   if(ref.review.flags.length)box.append(elem('p',ref.review.flags.join(' · '),'av-alert'))
  }
  box.append(elem('div','Asset '+ref.asset+' · SEQ '+ref.seq+' · Part '+ref.part,'gc-id'))
  box.append(elem('p',ref.location,'dev-location'))
  if(ref.directory)box.append(elem('p','Directory link only. Check the official page for current information.'))
  else box.append(elem('blockquote',ref.excerpt))
  const a=elem('a','Open original source')
  a.href=ref.url;a.target='_blank';a.rel='noopener noreferrer'
  // The standalone DEV chat has no public page observer.
  const ns='http://www.w3.org/2000/svg',icon=document.createElementNS(ns,'svg')
  icon.setAttribute('class','gee-external')
  icon.setAttribute('viewBox','0 0 16 16')
  icon.setAttribute('role','img')
  icon.setAttribute('aria-label','Opens in a new tab')
  icon.setAttribute('focusable','false')
  const arrow=document.createElementNS(ns,'path')
  arrow.setAttribute('d','M13 9V3H7 M13 3L7 9 M3 5V13H11')
  icon.append(arrow)
  a.append(icon)
  box.append(a)
  return box
 }
 async function request(path,body,type,signal){
  const reply=await fetch(path,{method:'POST',headers:{'Content-Type':type,'X-Gee':'dev'},body,signal,cache:'no-store'})
  if(!reply.ok)throw Error()
  return reply.json()
 }
 function sourced(card,key){
  const facts=dev.topics[key][1],text=card.querySelector('p')
  if(!verified(key)){
   return text.textContent='I can’t verify this source right now. Ask for help checking the original document.'
  }
  text.remove()
  const headings={notice:'Your rights notice',advisor:'Independent advice',hearing:'A review hearing',panel:'What the panel decides',form:'Form 7',board:'Where to apply'}
  for(const fact of facts){
   const group=elem('div','','dev-fact')
   if(facts.length>1)group.append(elem('h3',headings[fact]))
   group.append(elem('p',dev.facts[fact]),citation(fact==='panel'?'hearing':fact))
   card.append(group)
  }
  const step=elem('p','Try saying “'+dev.steps[key][0]+'”','dev-next')
  card.append(step)
  card.append(elem('div','This answer hasn’t been independently verified or reviewed by a lawyer, doctor or nurse.','gc-warning'))
  return facts.map(k=>dev.facts[k]).join(' ')+' '+step.textContent
 }
 let tool=null
 function closeTool(){
  if(!tool)return
  const old=tool
  tool=null
  old.stop?.()
  stopReading()
  old.box.close()
  old.box.remove()
 }
 function panel(title){
  closeTool();stopReading()
  const box=elem('dialog','','dev-panel'),body=elem('div','','dev-body')
  box.setAttribute('aria-labelledby','dev-title')
  const heading=elem('h2',title)
  heading.id='dev-title'
  const x=btn('×',closeTool,'dev-x')
  x.setAttribute('aria-label','Close '+title)
  const head=elem('header','')
  head.append(heading,x)
  box.append(head,body)
  dialog.append(box)
  const obj=tool={box,body}
  box.oncancel=e=>{e.preventDefault();closeTool()}
  box.showModal()
  return obj
 }
 get('#info').onclick=()=>{
  const {body}=panel('About Gee')
  body.append(elem('p',dev.status),elem('p','This DEV preview uses fictional examples and prepared answers. It cannot contact anyone or file a complaint.'),
   elem('p','Voice input recognizes short topics on this Mac. Your recording is processed in memory. Use fictional examples only.'),
   elem('p','Operating contract · '+dev.revision),btn('Back to chat',closeTool,'dev-main'))
 }
 function startDraft(){
  focusTopic=''
  const current=panel('Draft a complaint'),{body}=current
  if(!verified('complaint')){
   body.append(elem('p',actions.unsupported[1]),btn('Back to chat',closeTool,'dev-alt'))
   return
  }
  const questions=[
   ['What happened in this example?',[
    ['Unclear explanation','I asked for an explanation of a decision and left the conversation unsure why it was made.'],
    ['Missing information','I asked for a copy of a notice and did not receive one at the time.'],
    ['Difficulty getting help','I asked to speak with a rights advisor and did not know what to do next.']]],
   ['How did that affect you?',[
    ['I felt confused','I felt confused about the next step.'],
    ['I could not prepare','I found it difficult to prepare my questions.'],
    ['Leave this out','']]],
   ['What would you like the office to do?',[
    ['Explain the decision','Please explain who made the decision and what information they considered.'],
    ['Review what happened','Please review what happened and explain what could be done differently.'],
    ['Help me get support','Please explain how I can arrange to speak with a rights advisor.']]]]
  let page=0
  const answers=[]
  function draw(){
   stopReading()
   body.replaceChildren()
   const step=elem('div',page===3?'Review · Fictional example':'Step '+(page+1)+' of 3 · Fictional example','dev-kicker')
   const title=elem('h3',page===3?'Your draft':questions[page][0])
   title.tabIndex=-1
   body.append(step,title)
   if(page<3){
    const options=elem('div','','dev-options')
    for(const [label,text] of questions[page][1]){
     const option=btn(label,()=>{answers[page]=text;page++;draw()})
     if(answers[page]===text)option.setAttribute('aria-pressed','true')
     options.append(option)
    }
    body.append(options)
    readControl(body,title.textContent+' '+questions[page][1].map(a=>a[0]).join('. '))
   }else{
    const draft=['To the Fraser Health Patient Care Quality Office,','I’d like to make a formal complaint.',...answers,'Please give me a file number and a written response.','Thank you.'].filter(Boolean).join('\n\n')
    body.append(elem('p',draft,'dev-letter'),elem('p','Nothing has been sent or saved.'))
    readControl(body,draft)
    if(dev.refs.fraser)body.append(citation('fraser'))
   }
   const footer=elem('footer','')
   if(page>0)footer.append(btn('Back',()=>{page--;draw()},'dev-alt'))
   footer.append(btn(page===3?'Clear draft':'Cancel',closeTool,'dev-alt'))
   body.append(footer)
   current.box.scrollTop=0
   title.focus({preventScroll:true})
  }
  draw()
 }
 get('#draft').onclick=startDraft
 get('#voice').onclick=()=>{
  const active=panel('Voice input'),{body}=active
  const status=elem('p','Use a fictional example. Say one topic, then stop. This Mac listens for up to five seconds.')
  status.setAttribute('role','status')
  const labels={rights:'My rights',notice:'Rights notice',advisor:'Rights advisor',form:'Form seven',hearing:'Review hearing',panel:'Review panel',complaint:'Make a complaint'}
  const samples=elem('p',Object.values(labels).join(' · '),'dev-next')
  const record=btn('Start listening',start,'dev-main')
  body.append(status,samples,record,btn('Cancel',closeTool,'dev-alt'))
  const manual=elem('details','','dev-manual')
  manual.append(elem('summary','Choose a topic without the microphone'))
  const options=elem('div','','dev-options')
  for(const [key,label] of Object.entries(labels)){
   options.append(btn(label,()=>{
    if(waiting||stream||busy||record.disabled)return
    status.textContent='Selected “'+label+'”. Confirm before continuing.'
    record.textContent=key==='complaint'?'Start draft':'Ask Gee'
    record.onclick=()=>{closeTool();submit(key)}
    manual.open=false
    record.focus()
   }))
  }
  manual.append(options)
  body.append(manual)
  let stream,context,worklet,alarm,pcm,count,waiting=false
  const abort=new AbortController()
  function release(){
   clearTimeout(alarm)
   stream?.getTracks().forEach(t=>t.stop())
   worklet?.disconnect()
   if(context&&context.state!=='closed')context.close().catch(()=>{})
   stream=context=worklet=null
  }
  active.stop=()=>{abort.abort();release();pcm?.fill(0)}
  function retry(message){
   waiting=false
   status.textContent=message
   record.disabled=false;record.textContent='Try again';record.onclick=start
  }
  async function finish(){
   if(waiting||tool!==active)return
   waiting=true
   release()
   record.disabled=true
   status.textContent='Checking your topic…'
   try{
    if(count<3200)throw Error()
    const result=await request('/voice',pcm.subarray(0,count),'application/octet-stream',abort.signal)
    if(tool!==active)return
    const key=result.topic
    if(!Object.hasOwn(labels,key))throw Error()
    waiting=false
    status.textContent='Did you mean “'+labels[key]+'”?'
    record.disabled=false;record.textContent=key==='complaint'?'Start draft':'Ask Gee'
    record.onclick=()=>{closeTool();submit(key)}
    record.after(btn('Try again',()=>{get('#voice').onclick()},'dev-alt'))
    record.focus()
   }catch{if(tool===active)retry('I couldn’t match a topic. Choose a short phrase below or type it in chat.')}
   finally{pcm?.fill(0)}
  }
  async function start(){
   if(busy){status.textContent='Please wait for Gee’s reply.';return}
   record.disabled=true
   waiting=false;count=0
   try{
    const audio=new AudioContext({sampleRate:16000})
    context=audio
    await audio.resume()
    if(tool!==active)return
    await audio.audioWorklet.addModule('/capture.js')
    if(tool!==active)return
    const mic=await navigator.mediaDevices.getUserMedia({audio:{channelCount:1},video:false})
    if(tool!==active){mic.getTracks().forEach(t=>t.stop());return}
    stream=mic
    worklet=new AudioWorkletNode(audio,'local-voice')
    pcm=new Int16Array(80000)
    const node=worklet
    worklet.port.onmessage=e=>{
     if(node!==worklet||tool!==active)return
     for(const sample of e.data){
      pcm[count++]=Math.round(Math.max(-1,Math.min(1,sample))*32767)
      if(count===pcm.length){finish();break}
     }
    }
    audio.createMediaStreamSource(mic).connect(worklet)
    worklet.connect(audio.destination)
    status.textContent='Listening… Say one topic.'
    record.disabled=false;record.textContent='Stop listening';record.onclick=finish
    alarm=setTimeout(finish,5000)
   }catch{
    release()
    if(tool===active)retry('Microphone unavailable. Check permission or type a topic instead.')
   }
  }
 }
 document.addEventListener('visibilitychange',()=>{if(document.hidden){closeTool()}})

 get('#sonnet').onclick=()=>{
  const current=panel('Sonnet 5.5'),{body}=current
  const ctl=new AbortController()
  current.stop=()=>ctl.abort()
  const log=elem('div','','dev-library'),state=elem('p','')
  log.setAttribute('role','log')
  state.setAttribute('role','status')
  const choices=Object.entries(dev.library).map(([key,text])=>btn(text,()=>send(key),'dev-alt'))
  const refresh=btn('Check again',()=>send('status'),'dev-main')
  body.append(elem('p','Choose a fictional library question for Sonnet. Your typed messages, voice and chat history stay on this device.'),log,state,...choices,refresh)
  async function send(key){
   stopReading()
   choices.forEach(b=>b.disabled=true)
   refresh.hidden=true
   state.textContent=key==='status'?'Checking DEV access…':'Waiting for Sonnet…'
   try{
    const data=await request('/fiction',key,'text/plain',ctl.signal)
    if(ctl.signal.aborted)return
    if(data.state==='answered' && key!=='status' && typeof data.reply==='string'){
     const card=elem('section','')
     card.append(elem('strong',dev.library[key]),elem('p','Sonnet · '+data.reply))
     answerConfidence(card,data.reply,'fiction')
     log.append(card)
     readControl(card,data.reply)
     card.scrollIntoView({block:'nearest'})
    }else if(data.state!=='ready'){
     state.textContent=data.state==='pending'?'Waiting for AWS quota approval and a verified chatbot reply.':data.state==='cooldown'?'Please wait a minute before trying again.':'Sonnet is unavailable. Check again later.'
     refresh.hidden=false
     return
    }
    state.textContent=data.state==='ready'?'Ready · Choose a question.':'Allow a minute between questions.'
    choices.forEach(b=>b.disabled=false)
   }catch{
    if(!ctl.signal.aborted){
     state.textContent='Sonnet could not connect. Check DEV access and try again.'
     refresh.hidden=false
    }
   }
  }
  send('status')
 }

 // This is an in-memory DEV diagnostic. Never send a chat event to a server.
 function answerConfidence(card,text,key){
  const sourceTopic=key==='sources'?focusTopic:key
  const facts=dev.topics[sourceTopic]?.[1]||[]
  const direct=facts.length>0 && verified(sourceTopic) &&
   facts.every(id=>!dev.refs[topicFor(id)].directory) &&
   card.querySelectorAll('.dev-cite a').length===facts.length
  const prepared=Object.hasOwn(topics,key)
  const fallback=['unknown','clarify','unsupported','uncertain'].includes(key)
  const checks=[
   [typeof text==='string'&&!!text.trim()&&text.length<=4000,'Answer within length limit'],
   [(prepared&&!fallback)||key==='fiction','Specific route'],
   [prepared,'Prepared wording'],
   [direct,'Direct references for every item']
  ]
  const score=checks.filter(([pass])=>pass).length
  const badge=elem('details','','dev-confidence')
  const label=elem('summary','DEV confidence · '+score+'/4 checks')
  badge.append(label,elem('div','This measures checks passed. It cannot tell you whether the answer is true.'))
  for(const [pass,title] of checks)badge.append(elem('div',(pass?'✓ ':'– ')+title))
  card.append(badge)
 }
