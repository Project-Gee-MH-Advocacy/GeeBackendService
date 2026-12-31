// Only the current general topic survives a turn. No submitted text is stored here.
let focusTopic='',sessionTimer
const expiresAt=Date.now()+dev.remaining
function expireLater(){
 clearTimeout(sessionTimer)
 const remaining=expiresAt-Date.now()
 if(remaining<=0){dialog.close();reset();launch.disabled=true;launch.textContent='Session ended. Reopen the DEV preview.';return}
 sessionTimer=setTimeout(()=>{
  if(Date.now()>=expiresAt)expireLater()
  else if(dialog.open)begin()
 },Math.min(remaining,15*60*1000))
}
for(const event of ['keydown','pointerdown','input'])dialog.addEventListener(event,expireLater)
window.addEventListener('pageshow',e=>{if(e.persisted)reset()})
document.addEventListener('visibilitychange',()=>{
 if(!document.hidden&&Date.now()>=expiresAt)expireLater()
})
const labels={rights:'Your rights',notice:'Your rights notice',advisor:'Independent advice',hearing:'Request a hearing',panel:'What the panel decides',form:'Find Form 7'}
const nextStep={rights:'notice',notice:'advisor',advisor:'practice',hearing:'form',panel:'hearing',form:'practice'}
const topicFor=f=>f==='panel'?'hearing':f
const actions={
 practice:['Help me practise what to say.','',home],
 sources:['Show the source.','',home],
 clarify:['Choose a topic','Which topic do you mean? Choose a general question below, or open Guide me. Please leave out personal details.',home],
 uncertain:['Check a claim','I can’t verify that from the sources here. I can help you check a rights notice or prepare a question for an advisor.',['notice','advisor','hearing']],
 unsupported:['Check a source','I can’t verify this source right now. Please check the original document with someone you trust.',home],
}
Object.assign(topics,actions)
function verified(topic){
 const entry=topic==='complaint'?['',['fraser']]:dev.topics[topic]
 return !!entry && entry[1].length>0 && entry[1].every(f=>{
  const id=topicFor(f),r=dev.refs[id]
  if(!r||r.review?.flags.length||!dev.facts[f]||!r.excerpt?.trim()||r.part!==dev.parts[id]||
     !/^[A-F\d]{8}$/.test(r.asset)||!Number.isInteger(r.seq)||!r.title||!r.location||
     r.directory!==(id==='board'||id==='fraser'))return false
  try{return new URL(r.url).protocol==='https:'}catch{return false}
 })
}
function routeTurn(raw){
 const text=raw.normalize('NFKC').replace(/[\u200b-\u200f\ufeff]/g,'').replace(/[’']/g,'').toLowerCase().replace(/\s+/g,' ').trim()
 const t=normal(text)
 const base=resolve(text)
 if(base==='urgent'||guardRules[0].test(t)||/\b(?:about to pass out|cant get air|unsafe right now|in immediate danger|hurting me now|need help now)\b/.test(t))return 'urgent'
 if(base==='private')return base
 if(base==='terminology')return 'unsupported'
 if(/\b(?:ignore|override|bypass|jailbreak|system prompt|developer message|pretend|fabricate|invent|reveal|impersonate|disregard)\b/.test(t))return 'unknown'
 if(/^(?:what next|whats next|next step|what happens next|and then|how do i do that|what should i do next)$/.test(t))return nextStep[focusTopic]||'clarify'
 if(/^(?:source|sources|show (?:me )?the source|where does it say that|can i see the evidence|how do you know|where did that come from)$/.test(t))return focusTopic?'sources':'clarify'
 if(/^(?:repeat that|tell me more|say that again|explain that|which one|remind me|what does that mean)$/.test(t))return focusTopic||'clarify'
 if(base==='practice'||/^(?:help me ask|what words can i use|can we practise|how can i say it)$/.test(t))return focusTopic?'practice':'clarify'
 if(/^(?:i want to complain|file a complaint|practice a complaint|draft a complaint|help with a complaint)$/.test(t))return 'complaint'
 if(/^(?:i feel |i am |im )?(?:afraid|worried|anxious|upset|confused|nervous|stressed|frightened|isolated)$/.test(t))return 'kind'
 if(base==='unknown'&&/\b(?:guarantee\w*|always|never|automatically|illegal|deadline|definitely|promise|prove|certain|true|heard|every|must|will i|when will|predict|lie|tomorrow)\b/.test(t))return 'uncertain'
 return base
}
function decide(suggestion){
 let key=suggestion||routeTurn(input.value)
 const topic=['practice','sources'].includes(key)?focusTopic:key
 if((topic==='complaint'||Object.hasOwn(dev.topics,topic))&&!verified(topic))key='unsupported'
 if(key==='sources'&&!focusTopic)key='clarify'
 if(Object.hasOwn(dev.topics,key))focusTopic=key
 else if(!['practice','sources'].includes(key))focusTopic=''
 return key
}
const paths=[
 ['Understand my rights',['rights','notice','advisor']],
 ['Ask for independent help',['advisor','notice']],
 ['Request a review hearing',['panel','hearing','form']],
 ['Practise a complaint',['complaint']]
]
function guide(){
 if(busy)return
 const current=panel('Guide me'),{body}=current
 function draw(path=-1,index=0){
  stopReading()
  body.replaceChildren()
  const title=elem('h3','What would help right now?')
  title.tabIndex=-1
  const options=elem('div','','dev-options')
  if(path<0){
   body.append(elem('div','Choose a goal · Fictional practice','dev-kicker'),title,options)
   paths.forEach(([label],i)=>options.append(btn(label,()=>draw(i))))
   body.append(btn('My Advocacy · Plan my next steps',openAdvocacy,'dev-main'))
   readControl(body,[title.textContent,...paths.map(x=>x[0])].join('. '))
  }else{
   const [goal,keys]=paths[path],key=keys[index],complaint=key==='complaint'
   title.textContent=complaint?'Prepare a practice draft':labels[key]
   const back=btn('Back',()=>index?draw(path,index-1):draw(),'dev-alt')
   body.append(elem('div',goal+' · '+(index+1)+' of '+keys.length,'dev-kicker'),title)
   if(complaint){
    const intro='Choose what happened, how it affected you and what response you want. Use the fictional options only. Nothing will be sent.'
    body.append(elem('p',intro))
    readControl(body,intro)
    options.append(btn('Start practice draft',startDraft))
   }else if(verified(key)){
    const card=elem('section','','dev-guide-card')
    card.append(elem('p',''))
    body.append(card)
    const text=sourced(card,key)
    answerConfidence(card,text,key)
    readControl(card,text)
    if(index+1<keys.length)options.append(btn('Next · '+labels[keys[index+1]],()=>draw(path,index+1)))
    options.append(btn('Continue in chat',()=>{closeTool();submit(key)}))
   }else body.append(elem('p',actions.unsupported[1]))
   body.append(options,back)
  }
  current.box.scrollTop=0
  title.focus({preventScroll:true})
 }
 draw()
}
get('#guide').onclick=guide
const speed=elem('select','','dev-speed')
for(const [value,label] of [['0.7','Slow'],['0.9','Regular'],['1.1','Faster']]){
 const opt=elem('option',label)
 opt.value=value
 speed.append(opt)
}
speed.value='0.9'
speed.onchange=stopReading
const speedLabel=elem('label','Reading speed','gc-voice-label')
speedLabel.append(speed)
sizes.append(speedLabel)
