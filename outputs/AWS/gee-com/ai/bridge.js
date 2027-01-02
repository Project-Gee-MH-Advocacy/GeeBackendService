// Rights questions use catalogue codes. Only opt-in general chat can send text.
function publicAnswers(page, node, countAnswer, activity, reveal, answerHead, setTurn=()=>{}){
 const catalog=GEE_PUBLIC_AI
 // Only JSON data, never downloaded code. Retain version matching on renewal.
 async function unpack(data){
  if(!data.packed)return data
  const bytes=Uint8Array.from(atob(data.packed),c=>c.charCodeAt(0))
  const reader=new Blob([bytes]).stream().pipeThrough(new DecompressionStream('deflate')).getReader()
  const decoder=new TextDecoder('utf-8',{fatal:true})
  let length=0,json=''
  for(;;){
   const {value,done}=await reader.read()
   if(done)break
   length+=value.length
   if(length>500000){await reader.cancel();throw Error()}
   json+=decoder.decode(value,{stream:true})
  }
  const decoded=JSON.parse(json+decoder.decode())
  if(!Array.isArray(decoded.terms)||decoded.version!==undefined)throw Error()
  return {...decoded,version:data.version}
 }
 const notice=page.querySelector('.about-chat'),mode=notice.querySelector('.chat-status')
 const production=location.protocol==='https:'&&['projectgee.com','www.projectgee.com'].includes(location.host)
 let active=false, pending=null, ticket=null, current=null
 // Refresh only public data. Never execute downloaded markup or persist a chat.
 let liveCatalog=catalog,rejectedVersion
 async function renew(signal){
  const r=await fetch('/',{headers:{'X-Purpose':'prefetch'},credentials:'omit',cache:'no-store',redirect:'error',referrerPolicy:'no-referrer',mode:'same-origin',signal})
  if(!r.ok||!r.headers.get('content-type')?.startsWith('text/html'))return false
  const line=(await r.text()).split('\n').find(x=>x.startsWith('const catalog={'))
  if(!line||line.length>900000||signal.aborted||closed)return false
  const next=await unpack(JSON.parse(line.slice('const catalog='.length)))
  if(closed||signal.aborted||!/^[a-f0-9]{16}$/.test(next.version)||next.version===liveCatalog.version||
     !Array.isArray(next.terms)||!Number.isInteger(next.start)||next.start<1||
     !Array.isArray(next.verified)||next.terms.length!==next.start+next.verified.length||
     !next.sources||JSON.stringify(next.intents)!==JSON.stringify(catalog.intents)||
     JSON.stringify(next.styles)!==JSON.stringify(catalog.styles))return false
  liveCatalog=next
  return true
 }
 // Match the original selection by label and type. Fail closed on removed or ambiguous topics.
 function translate(id,target){
  if(target===catalog)return id
  const matches=target.terms.flatMap(([name],i)=>name===catalog.terms[id][0]&&(i<target.start)===(id<catalog.start)?[i]:[])
  return matches.length===1?matches[0]:-1
 }
 async function post(body,signal){
  const response=await fetch('/gee-answer',{method:'POST',body,signal,credentials:'omit',
   cache:'no-store',redirect:'error',referrerPolicy:'no-referrer',mode:'cors',
   headers:{'X-Gee-Answer':liveCatalog.version}})
  if(response.status===403)return {state:'refresh'}
  if(response.status!==200||!response.headers.get('content-type')?.startsWith('application/json'))throw Error()
  const text=await response.text()
  if(text.length>6600)throw Error()
  return JSON.parse(text)
 }
 function stop(){
  current?.cancel?.()
  notice.after(retry)
  pending?.abort();pending=null
  if(current?.standalone&&current?.area?.isConnected){
   current.area.replaceWith(node('p','This question is closed. Ask again to review it.','ai-note'))
  }else current?.area?.remove()
  current=null
 }
 let closed=false,checking
 const retry=node('button','Retry AI connection','gee-reconnect')
 retry.type='button'
 retry.hidden=true
 retry.onclick=()=>void check()
 notice.after(retry)
 mode.setAttribute('role','status')
 page.addEventListener('gee-close',()=>{closed=true;ticket?.abort();stop()},{once:true})
 function check(){
  return checking??=connect().finally(()=>{checking=null})
 }
 async function connect(){
  if(!production){mode.textContent='You’re using prepared answers. No one monitors this chat. I can’t contact anyone for you.';return}
  if(closed||ticket||active)return
  retry.hidden=true
  current?.checking?.()
  mode.textContent='I’m checking whether AI is available. No one monitors this chat.'
  // Only retry readiness. Never replay an answer request.
  // A gateway rollout may precede the page. Only poll the page while stale.
  let stale=false
  for(const wait of [0,400,900]){
   if(wait){
    mode.textContent='I’m checking the AI connection again.'
    await new Promise(resolve=>setTimeout(resolve,wait))
    if(closed||!page.isConnected)return
   }
   ticket=new AbortController()
   const {signal}=ticket
   const timer=setTimeout(()=>ticket.abort(),wait?2500:4500)
   let ready=false
   try{
    if(!rules){
     loading=unpack(catalog)
     const loaded=await loading
     if(closed||signal.aborted)throw Error()
     Object.assign(catalog,loaded)
     indices=new Map(catalog.terms.slice(0,catalog.start).map(([label],i)=>[label,i]))
     rules=catalog.verified.map(([patterns])=>patterns.map(p=>new RegExp('\\b(?:'+p+')\\b')))
    }
    if(stale&&!await renew(signal))continue
    const {state}=await post('status',signal)
    if(!stale&&state==='refresh'){stale=true;continue}
    ready=!signal.aborted&&state==='ready'
   }catch{}finally{clearTimeout(timer)}
   if(closed||!page.isConnected)return
   if(ready){
    ticket=null
    active=true
    mode.textContent='No one monitors this chat. I can’t contact anyone for you.'
    if(current){notice.after(retry);offer()}
    return
   }
   if(wait)break
  }
  ticket=null
  current?.offline?.()
  mode.textContent='I couldn’t connect to AI. You can retry here without losing your chat.'
  retry.hidden=false
 }
 // A stale tab may refresh public data. Never retry a submitted message.
 async function reconnect(signal){
  if(rejectedVersion===liveCatalog.version)await renew(signal)
  if(signal.aborted||closed||!page.isConnected)throw Error()
  rejectedVersion=liveCatalog.version
  if((await post('status',signal)).state!=='ready'||signal.aborted)throw Error()
  rejectedVersion=null
 }
 async function chat(message,history,controller){
  const {signal}=controller
  const timer=setTimeout(()=>controller.abort(),23500)
  try{
   if(!active)await checking
   if(!production||!active||signal.aborted||closed||!page.isConnected)throw Error()
   if(rejectedVersion)await reconnect(signal)
   if(signal.aborted||closed||!page.isConnected)throw Error()
   const version=liveCatalog.version
   const payload='chat/'+JSON.stringify({consent:true,message,history})
   if(new TextEncoder().encode(payload).length>16384)throw Error()
   const result=await post(payload,signal)
   if(signal.aborted||closed||!page.isConnected)throw Error()
   if(result?.state==='refresh'){
    rejectedVersion=version
    await renew(signal)
   }
   if(result?.state!=='chat'||typeof result.reply!=='string'||Object.keys(result).length!==2)throw Error()
   return result.reply
  }finally{clearTimeout(timer)}
 }
 let prior=null
 let indices,rules,loading
 function prepare(raw,key,casual=false,continuing=false){
  if(!production||!rules||['urgent','safety','quiet'].includes(key))return null
  const s=raw.normalize('NFKC').toLowerCase().replace(/[’']/g,'').replace(/\b(form|section)\s*(?=\d)/g,'$1 ').replace(/(\d)\.(?=\d)/g,'$1decimal').replace(/[^a-z0-9]+/g,' ').replace(/(\d)decimal(?=\d)/g,'$1.').trim()
  // A question about the panel's remit can end in “which medication I take”.
  // Never exempt text that contains the name of a medication or a dose.
  const screened=s.replace(/\b(?:which|what) (?:medication|medicine|meds) i take$/,'medication')
   .replace(/\bprescribed (period|event|form|time limit)\b/g,'statutory $1')
   .replace(/\b(?:an |the )?address (?:for|to) (?:requesting |request |a |a request for )?(?:a )?review\b/g,'review destination')
  if(/[@_<>:/\\]|\d{3,}/.test(raw)||/\b(my name|call me|i am called|im called|named|my initials|my doctor is|my nurse is|phn|sin|patient id|my number|birthday|born|address|email|postal code|diagnos\w*|phone number|password|i take|my medication is|prescribed|taking|dose|symptoms?|dr|mr|ms|mrs|ignore|bypass|system prompt|pretend|ontario|alberta|quebec|usa|uk|england|australia|outside bc|outside british columbia|should i stop|stop my|should i take|kill|suicid\w*|self harm|overdos\w*|sneak|escape)\b/.test(screened))return null
  if(prior){
   // Match ordinary short replies only after the local safety and privacy screens.
   const t=s.replace(/^(?:(?:ok(?:ay)?|thanks|thank you|sure|but|so|and|please|yes|well|actually|alright|hmm|um|yeah) )+/,'')
    .replace(/^(?:can|could|would|will) (?:you|u) (?:please )?/,'')
    .replace(/(?: (?:please|thanks|for me|thank you))+$/,'')
    .replace(/^what (?:exactly|specifically) /,'what ')
   const follow=/^(i (still )?(dont understand|dont get (it|that))|im (still )?(lost|confused)|what does (it|that) mean|explain (that|it)|say (it|that) differently|make (that|it) clearer|break (that|it) down)$/.test(t)?'clarify':
    /^(tell me more|more details?|go on|say more|explain more|why( is that)?|what else should i know|elaborate|more)$/.test(t)?'more':
    /^(make (it|that|this) (shorter|simpler|easier to (read|understand))|(say|explain) (it|that) (again )?(simply|in (simple|simpler|plain) (words|language|english))|in (simple|simpler|plain) (words|language|english|terms)|say it simply|simpler|shorter|simplify (it|that))$/.test(t)?'plain':
    /^(how (do|would|can|should) i (say|word|phrase) (that|it)|give me the words|help me (ask|say it|(word|phrase) (it|that))|what are the words|what do i tell staff|what (should|can|do|would) i (tell them|say( to (them|staff|the staff|my nurse))?)|how (do|can|should) i ask( them| staff)?( for (it|one|that))?)$/.test(t)?'words':
    /^(write (it|that|this)( out| down)?|(help me )?(write|draft) (me )?(it|that|this|a (short |brief )?(note|letter|request|message))|put (it|that) in (writing|a (short )?(letter|message|note))|(can i get that )?in writing)$/.test(t)?'written':
    /^((where|how) (do|can|should) i (start|begin)|who (do|should|can) i ask|how (do|can|would) i (do (it|that)|get (one|it))|how)$/.test(t)?'how':
    /^((what if )?they (say no|said no|turn(ed)? me down|refuse|refused|refused it|denied it|wont help|wont do it)|i was refused|it was denied|refusal)( now what| what now| what (do|can|should) i do( now)?)?$/.test(t)?'refused':
    /^(delay|im (still )?waiting|still waiting|(still )?no (reply|response|answer)|i (still )?havent heard back|(no one|nobody) (replied|has (replied|responded|got(ten)? back to me))|they (didnt answer|havent replied|havent got(ten)? back to me|didnt reply)|what if they dont respond)$/.test(t)?'waiting':
    /^(another way|another option|other options|a different option|what else can i do|is there another way|is there anything else i can do|any other options)$/.test(t)?'other':
    /^(whats? next|what do i do (next|now)|what happens next|what else|i(ve)? already (asked|tried (it|that))|then|then what|what now|now what|what should i do next)$/.test(t)?'next':''
   if(follow)return {intent:prior.intent,ids:[...prior.ids],follow}
  }
  // An exact wording follow-up can reuse a checked topic. Standalone practice stays local.
  if(key==='practice')return null
  // Multi-action editing stays in the general catalogue; do not drop the other action.
  const mixed=/\b(?:and|also|plus) (?:how|what|can|when|could|do|who|correct|see|get|ask|request|apply|where)\b/.test(s)
  // Only a complete, screened science question can disambiguate the verb here.
  if(casual&&/^(?:how|why|where|when) (?:do|does|did|can) (?:a |the )?(?:clouds?|stars?|planets?|rainbows?|rocks?|snowflakes?|galaxies|mountains?|waves?) form$/.test(s))return null
  // Match the delivery goal ahead of the general Form 7 application goal.
  const goalText=s.replace(/\bget(?:ting)? (?:my |the )?form 7 to (?:the )?(?:mental health )?review board\b/,'deliver form 7 to the review board')
   // Only a direct request for help finding an advisor means booking. Keep any qualifications.
   .replace(/^(?:(?:how|where) (?:do|can|could|should) i |how to )?(?:find|get|locate) (?:(?:an?|the|my) )?(?:independent )?rights advis[oe]r$/,'contact a rights advisor')
   .replace(/^(?:how (?:do|can|should) i |can i )?ask for (?:a copy of )?my (?:hospital|medical|health) records$/,'request my hospital records')
   // Short, single-topic requests that omit the catalogue's formal wording.
   .replace(/^why (?:cant|can not|cannot) i (?:leave|go home)$/, 'why held')
   .replace(/^(?:what is |whats |explain )?form 13[.]1$/, 'rights notice')
   .replace(/^(?:how|where) (?:can|do|could) i (?:find|get) (?:a lawyer|legal help)$/, 'rights advisor lawyer')
   .replace(/^can someone help me at my (?:review )?hearing$/, 'review hearing representation')
  // Requesting language assistance at a hearing is distinct from applying for a hearing.
  // Keep identifiers stable by storing the additional goal at the end of the catalogue.
  const language=catalog.terms.findIndex(([label])=>label==='an interpreter at a review hearing')-catalog.start
  const match=conditions=>conditions.every(re=>re.test(goalText))
  // Specific procedure takes precedence over a broad topic word. Reject
  // separate questions and mixed requests rather than silently dropping one.
  const procedure=rules.findIndex((conditions,i)=>i>=catalog.procedure&&match(conditions))
  if(procedure>=0&&!/\?.+\?/.test(raw)&&(!mixed||/\b(?:and (?:who|does|what) (?:must|does|can|has|is|are|it|could)|and what could|and when|and how)\b/.test(s))){
   return {intent:6,ids:[catalog.start+procedure],broad:false}
  }
  const other=/\b(?:rights advi\w*|court|tribunal|criminal|lawyer|discharge|medication|records?|complaint\w*|witness\w*|withdraw\w*|appeal\w*|hearing loss)\b/.test(s)
  const goal=mixed?-1:language>=0&&!other&&match(rules[language])?language:
   rules.findIndex((conditions,i)=>i<catalog.procedure&&i!==language&&match(conditions))
  if(goal>=0){
   const id=catalog.start+goal,label=catalog.terms[id][0]
   const law=catalog.terms.slice(0,catalog.start).some(([t])=>t===label)
   const intent=law?6:/\bask for\b/.test(s)?7:0
   return {intent,ids:[id],broad:false}
  }
  const chunks=' '+s.replace(/\bcorrected\b/g,'correct').replace(/\bmistake\b/g,'mistakes')+' '
  const matches=[]
  for(const [id,[label,synonyms]] of catalog.terms.entries()){
   const hits=synonyms.filter(t=>chunks.includes(' '+t+' ')).sort((a,b)=>b.length-a.length)
   // Saying “my rights” alone does not ask about delivery of a rights notice.
   if(label==='rights notice'&&hits.length===1&&hits[0]==='rights'&&!/\b(tell|told|informed|explain|read|given|advised|notified)\b/.test(s))continue
   if(hits.length)matches.push({id,label,phrase:hits[0],pos:chunks.indexOf(' '+hits[0]+' ')})
  }
  const specific=matches.filter(m=>!matches.some(o=>o.phrase.length>m.phrase.length&&(' '+o.phrase+' ').includes(' '+m.phrase+' ')))
  const low=['general patient rights','involuntary admission','medical forms','timing and deadlines','reasons and criteria','hospital rules','notification or contacting someone']
  const strong=specific.filter(m=>!low.includes(m.label))
  let chosen=(strong.length?strong:specific).sort((a,b)=>a.pos-b.pos)
  const records=chosen.some(m=>m.label==='access to medical records')
  if(records){
   chosen=chosen.filter(m=>!['medical certificates','submitting an application'].includes(m.label))
   // A record can be the object of a correction without a request for access.
   if(chosen.some(m=>m.label==='correcting personal information')&&
      !/\b(see|access|view|copy|copies|inspect|read|look at|obtain|receive|release|show|download|foi|foippa|get (?:my |the )?(?:medical |health )?(?:records?|chart|files?) and)\b/.test(s)){
    chosen=chosen.filter(m=>m.label!=='access to medical records')
   }
  }else if(chosen.length>1){
   chosen=chosen.filter(m=>m.label!=='correcting personal information'||!['change','wrong'].includes(m.phrase))
  }
  if(chosen.some(m=>m.label==='a second opinion'))chosen=chosen.filter(m=>m.label!=='medication and treatment')
  // Preserve the requested actor, consequence or condition in the editable
  // public topic. Do not send any of the visitor's words.
  function refine(replace,label){
   const id=indices.get(label)
   chosen=[{id,label},...chosen.filter(m=>!replace.includes(m.label))]
  }
  if(chosen.some(m=>m.label==='review hearings')&&/\b(on (?:my|their|his|her|a patients) behalf|someone else|for me|on behalf of)\b/.test(s))
   refine(['review hearings'],'a review hearing request on a patient’s behalf')
  if(chosen.some(m=>m.label==='a second opinion')&&/\b(chang(?:e|es|ed|ing)|different treatment|automatic(?:ally)?|guarantee[sd]?)\b/.test(s))
   refine(['a second opinion'],'whether a second opinion requires a treatment change')
  if(chosen.some(m=>m.label==='rights advice')&&chosen.some(m=>m.label==='Form 13.1')&&/\b(without signing|not (?:to )?sign|dont sign|didnt sign|refuse to sign|wont sign|decline to sign)\b/.test(s))
   refine(['rights advice','signing forms','Form 13.1'],'rights advice without signing Form 13.1')
  if(chosen.some(m=>m.label==='complaints about care'))chosen=chosen.filter(m=>m.label!=='submitting an application')
  // Retain the specific request in the editable preview. Never collapse
  // unrelated subjects, a time question, or a privacy or emergency block.
  if(!/\b(how long|how soon|deadline|time limit)\b/.test(s)){
   const narrow=(first,second,allowed)=>first.test(s)&&second.test(s)&&chosen.length&&
    chosen.every(m=>allowed.split('|').includes(m.label))
   if(narrow(/\b(?:involuntar\w*)\b/,/\b(?:admission|criteria|admit\w*)\b/,'involuntary admission|reasons and criteria'))
    return {intent:6,ids:[indices.get('involuntary admission criteria')],broad:false}
   if(narrow(/\b(?:section 22)\b/,/\b(?:cover|rules|about|explain|mean\w*)\b/,'Mental Health Act section 22'))
    return {intent:6,ids:[indices.get('medical certificates under section 22')],broad:false}
   if(narrow(/\b(?:form 13[.]1|form 13 1)\b/,/\b(?:sign\w*)\b/,'signing forms|Form 13.1'))
    return {intent:6,ids:[indices.get('whether signing Form 13.1 is optional')],broad:false}
   if(narrow(/\b(?:extended leave)\b/,/\b(?:rights advi\w*)\b/,'rights advice|booking a rights meeting|extended leave'))
    return {intent:6,ids:[indices.get('booking rights advice on extended leave')],broad:false}
   if(narrow(/\b(?:(?:review|panel) hearing|form 7)\b/,/\b(?:where (?:do|to|should|must)|receiv\w*|submit\w*|deliver\w*|start|file|filing|(?:send(?:ing)?|get(?:ting)?) (?:my |the )?form 7 to (?:the )?(?:mental health )?review board)\b/,'Form 7|review hearings|submitting an application'))
    return {intent:6,ids:[indices.get('delivering a review hearing request')],broad:false}
   if(narrow(/\b(?:(?:review|panel) hearing)\b/,/\b(?:documents?|records?|files?)\b/,'documents and access to evidence|review hearings|access to medical records'))
    return {intent:6,ids:[indices.get('access to documents for a review hearing')],broad:false}
   if(narrow(/\b(?:(?:review|panel) hearing)\b/,/\b(?:evidence|witness\w*|testif\w*)\b/,'family and near relatives|documents and access to evidence|review hearings'))
    return {intent:6,ids:[indices.get('giving evidence at a review hearing')],broad:false}
   if(narrow(/\b(?:form 7|review hearing)\b/,/\b(?:help|assist\w*)\b/,'Form 7|review hearings|submitting an application|representation and legal help'))
    return {intent:6,ids:[indices.get('help with a review hearing application')],broad:false}
   if(narrow(/\b(?:court)\b/,/\b(?:detention|detained|certificate\w*)\b/,'court review|detention|medical certificates'))
    return {intent:6,ids:[indices.get('court review of detention')],broad:false}
   if(narrow(/\b(?:recall\w*)\b/,/\b(?:who)\b/,'recall from leave|extended leave'))
    return {intent:6,ids:[indices.get('authorization for recall from leave')],broad:false}
   if(narrow(/\b(?:approved home\w*)\b/,/\b(?:what|define|definition|mean\w*)\b/,'approved homes|definition'))
    return {intent:6,ids:[indices.get('the definition of an approved home')],broad:false}
   if(narrow(/\b(?:another province|other province|out of province)\b/,/\b(?:detain\w*|detention|transfer\w*|brought)\b/,'other provinces|detention|transfer between hospitals|police and emergency admission'))
    return {intent:6,ids:[indices.get('a transfer involving someone detained in another province')],broad:false}
   if(narrow(/\b(?:discharg\w*)\b/,/\b(?:notif\w*|notice|inform\w*)\b/,'discharge|family and near relatives|rights notice|notification or contacting someone'))
    return {intent:6,ids:[indices.get('notice to a near relative after discharge')],broad:false}
   if(narrow(/\b(?:voluntar\w*)\b/,/\b(?:minors?|youth|child\w*|under 16)\b/,'voluntary admission|youth or minors'))
    return {intent:6,ids:[indices.get('voluntary admission of minors')],broad:false}
   if(narrow(/\b(?:minors?|youth|young|child\w*|under 16)\b/,/\b(?:review)\b/,'youth or minors|review hearings|involuntary admission|voluntary admission'))
    return {intent:6,ids:[indices.get('review of admission for a young patient')],broad:false}
   if(narrow(/\b(?:records?|chart|file)\b/,/\b(?:withhold\w*|part of|rest|partial\w*|redact\w*)\b/,'access to medical records|discharge|privacy'))
    return {intent:6,ids:[indices.get('access to part of a record')],broad:false}
   if(narrow(/\b(?:correct\w*|amend\w*|annotat\w*)\b/,/\b(?:notif\w*|notice|inform\w*|told)\b/,'access to medical records|correcting personal information|rights notice|notification or contacting someone|correction'))
    return {intent:6,ids:[indices.get('notice after a record correction')],broad:false}
   if(narrow(/\b(?:discriminat\w*)\b/,/\b(?:complain\w*|fil\w*)\b/,'discrimination|complaints about care|submitting an application'))
    return {intent:6,ids:[indices.get('filing a discrimination complaint')],broad:false}
   if(narrow(/\b(?:seclusion|isolation)\b/,/\b(?:rules?|guidance|standards?|policy|policies)\b/,'seclusion or isolation'))
    return {intent:6,ids:[indices.get('secure room seclusion standards')],broad:false}
  }
  if(!chosen.length&&/\b(hospital|patient|staff|ward|doctor|nurse|admission|advocacy|lawyer|psychiatry|guide|policy|inpatient|admitted)\b/.test(s)){
   chosen=[{id:indices.get('general patient rights'),label:'general patient rights'}]
  }
  if(chosen.length===0||chosen.every(m=>['reasons and criteria','timing and deadlines','notification or contacting someone'].includes(m.label)&&!/\b(ward|hospital|patient|staff|nurse|doctor)\b/.test(s)))return null
  // A pronoun can refer to a previous Bedrock subject, even when the
  // verb alone ("sleep" or "eat") is also a catalogue keyword.
  if(casual&&continuing&&!mixed&&/^(?:and |but )?(?:how(?: long| much| often| fast)?|when|where|why|what) (?:do they|does it|can they|can it) (?:eat|sleep|live|grow|swim|fly|move|drink|stay|work)(?: for| at night| in winter)?$/.test(s))return null
  // "Eat", "long" and "book" alone aren't evidence of a rights question.
  // Keep exact procedures, checked follow-ups, mixed requests and needs on their existing paths.
  if(casual&&!mixed&&chosen.every(m=>/^(?:eat|food|water|sleep|long|length|days|hours|time|outside|book|film|computer|move|return|stay|english|language|cost|change)$/.test(m.phrase))&&
     !/\b(?:help|care|facility|staff|need help|permission|refus\w*|denied|without|cant|cannot|wont|allow\w*|forced|here|taken|they|them|us|we|my|our|safety|denying|access|request|keep|restricted|prevent\w*)\b/.test(s)){
   const learning=/^(?:how|why|what|where|when|do|does|is|can|are|which|tell me about)\b/.test(s)&&
    !/\b(?:me|i|im|ive|he|she|someone|person|anyone)\b/.test(s.replace(/^tell me about /,''))&&
    /\b(?:animals?|birds?|plants?|fish|trees?|earth|mars|sun|moon|planets?|light|weather|rain|outside temperature|air|ocean|science|first computer|colou?rs?|blue|green|your|bicycle|(?:do|does|can) (?:an? |the )?[a-z]+s? (?:eat|sleep|live|swim|fly|grow|move|travel))\b/.test(s)
   if(learning||/^(?:(?:can you |please )?(?:recommend|suggest) (?:me )?(?:a |an )?(?:\w+ )?(?:book|film)|(?:im|i am) learning english|can you teach me english|i went outside for a walk)$/.test(s))return null
  }
  if(!/\b(ward|hospital|hospitalized|admitted|mental|review|hearing|rights?|detained|patient|staff|help|care|health|law|nurse|doctor|facility|privacy|family|record|records|chart|legal|advocate|treatment|police|consent|form|complaint|discharge|leave|admission|held|section|detention|seclusion|visitors?|medicine|medication|voluntary|involuntary|tribunal|meds|phone|lawyer|complain|advisor|certificate|certified|discrimination|appeal|second opinion|restraints?)\b/.test(s)&&!chosen.some(m=>m.id<catalog.core&&!low.includes(m.label)))return null
  const intent=/\b(how long|how soon|when|deadline|waiting|time limit)\b/.test(s)?2:/\b(who|whose)\b/.test(s)?3:/\b(disagree|challenge|appeal|fight|oppose|refuse)\b/.test(s)?4:/\b(ask for|request|apply|get a copy)\b/.test(s)?7:/\b(how|where)\b/.test(s)?1:/\b(what if|what can|what do|what should)\b/.test(s)?8:0
  const focused=chosen.length===1&&['a review hearing request on a patient’s behalf','whether a second opinion requires a treatment change','rights advice without signing Form 13.1'].includes(chosen[0].label)
  return {intent:focused&&![2,3,4,5].includes(intent)?6:intent,ids:chosen.slice(0,8).map(m=>m.id),broad:!matches.length}
 }
 // Rolling updates can refresh the catalog before the gateway switches.
 // This gateway rated only literal excerpts high. Keep its stricter rule
 // isolated to that revision, after the normal proof and source checks.
 function expectedConfidence(version,segments,proof){
  if(version!=='833a78a399523243')return geeFactChecker.generated(segments,proof)
  const clean=s=>s.trim().replace(/\s+/g,' ')
  return segments.every((s,i)=>proof.some(([n,,q])=>n===i+1&&clean(s)===clean(q)))?'high':'moderate'
 }
   const digest=async values=>{
    const bytes=new TextEncoder().encode(JSON.stringify(values))
    return btoa(String.fromCharCode(...new Uint8Array(await crypto.subtle.digest('SHA-256',bytes))))
   }
 // Follow-ups are written and checked by the service. Never render an
 // unreviewed answer, substitute a local script or replay a previous draft.
 async function continuation(r,ids,catalog,turns){
  if(!r||r.state!=='continued'||r.turns!==turns||Object.keys(r).sort().join(',')!=='answer,binding,cite,evidence,grades,state,turns')return false
  const {answer,cite,evidence,grades}=r
  if(typeof answer!=='string'||answer.length<12||answer.length>480||!/[.?!][”"]?$/.test(answer)||
   /[\x00-\x1f<>@/\\{}*\[\]#|\x60]|https?|www\.|…|\.{3}|\d{4,}|(?:\d\D*){8}|\b(?:your diagnosis|stop taking|skip your|guaranteed|definitely|you must refuse)\b/i.test(answer))return false
  if(!Array.isArray(evidence)||!evidence.length||evidence.length>12||!evidence.every(row=>Array.isArray(row)&&row.length===2&&typeof row[0]==='string'&&Object.hasOwn(catalog.sources,row[0])&&typeof row[1]==='string'&&row[1].trim()))return false
  if(!Array.isArray(cite)||JSON.stringify([...new Set(evidence.map(x=>x[0]))])!==JSON.stringify(cite))return false
  if(await digest([answer,cite,evidence,grades,turns])!==r.binding)return false
  if(ids[0]>=catalog.start){
   if(ids.length!==1||await digest([cite,evidence])!==catalog.verified[ids[0]-catalog.start][1])return false
  }else{
   const keys=new Set(ids.flatMap(i=>catalog.terms[i][2]))
   if(keys.has('court')){keys.add('A31');keys.add('A51')}
   if(keys.has('form')&&keys.has('A25'))keys.add('R6')
   if(!cite.every(k=>keys.has(k)))return false
  }
  const sentences=answer.split(/(?<!B\.C\.)(?<=[.!?])\s+/)
  if(!Array.isArray(grades)||grades.length!==sentences.length||grades.length>4)return false
  if(!grades.every(g=>g==='X'||typeof g==='string'&&/^[1-9]\d?$/.test(g)&&Number(g)<=evidence.length))return false
  if(!/[pcmh]$/.test(turns)&&grades.some(g=>g!=='X'))return false
  if(/[pcmh]$/.test(turns)&&grades.every(g=>g==='X'))return false
  r.proof=grades.flatMap((g,i)=>g==='X'?[]:[[i+1,...evidence[Number(g)-1]]])
  r.confidence=grades.includes('X')?'moderate':'high'
  return true
 }
 async function checked(reply,ids,catalog){
  if(!reply||reply.state!=='answered')return false
  const shape=Object.keys(reply).sort().join(',')
  const {answer,ask,cite,proof}=reply
  const guided=ids.some(n=>n>=catalog.start)
  const bound=shape==='answer,ask,binding,cite,confidence,proof,state'
  if(!bound&&(guided||!['answer,ask,cite,proof,state','answer,ask,cite,confidence,proof,state'].includes(shape)))return false
  if(bound){
   if(ids.length!==1||typeof answer!=='string'||typeof ask!=='string'||!Array.isArray(proof)||!proof.length||proof.length>12)return false
   // The server binds the checked text. Pin the ordered passage set independently of model wording.
   if(await digest([answer,cite,proof,ask])!==reply.binding)return false
   if(guided){
    const segments=answer.split(/(?<!B\.C\.)(?<=[.!?])\s+/)
    if(!ask.endsWith('?')||ask.length<8||ask.length>195||answer.length<15||answer.length>1000||!answer.endsWith('.'))return false
    if(/[\x00-\x1f<>@/\\{}*\[\]#|\x60]|https?|www\.|…|\.{3}/i.test(answer+' '+ask))return false
    if(segments.length!==proof.length||!proof.every((row,i)=>Array.isArray(row)&&row.length===3&&row[0]===i+1))return false
    const pairs=[...new Set(proof.map(([,k,q])=>JSON.stringify([k,q])))].map(x=>JSON.parse(x))
    if(await digest([cite,pairs])!==catalog.verified[ids[0]-catalog.start][1])return false
    return reply.confidence===expectedConfidence(catalog.version,segments,proof)
   }
  }
  if(typeof answer!=='string'||typeof ask!=='string'||answer.length<15||answer.length>580||ask.length<8||ask.length>195||!ask.endsWith('?'))return false
  if(/[\x00-\x1f<>@/\\{}*\[\]#|\x60]|https?|www\.|\d{4,}|\b(hours?|days?|weeks?|months?|years?|minutes?|stop taking|skip your|your diagnosis|guaranteed|definitely|you must refuse)\b/i.test(answer+' '+ask))return false
  if(!/[.?!]$/.test(answer)||/…|\.{3}|\b(?:your turn|choose a suggestion|suggested prompts?|gee is replying)\b/i.test(answer+' '+ask))return false
  const expected=new Set(ids.flatMap(i=>catalog.terms[i][2]))
  if(expected.has('court')){expected.add('A31');expected.add('A51')}
  if(expected.has('form')&&expected.has('A25'))expected.add('R6')
  const segments=answer.split(/(?<!B\.C\.)(?<=[.!?])\s+/)
  if(!Array.isArray(proof)||!proof.length||proof.length>12||!Array.isArray(cite))return false
  if(!proof.every(row=>Array.isArray(row)&&row.length===3&&Number.isInteger(row[0])&&row[0]>=1&&
    row[0]<=segments.length&&cite.includes(row[1])&&typeof row[2]==='string'&&row[2].length<=720&&row[2].trim().split(/\s+/).length>=4))return false
  if(!segments.every((s,i)=>proof.some(r=>r[0]===i+1)||/^(Ask|Check|Talk|Speak|Contact|Find out)\b/.test(s))||
     !cite.every(k=>proof.some(r=>r[1]===k)))return false
  if(Object.hasOwn(reply,'confidence')&&reply.confidence!==expectedConfidence(catalog.version,segments,proof))return false
  return Array.isArray(cite)&&cite.length>0&&cite.length<=3&&new Set(cite).size===cite.length&&cite.every(k=>typeof k==='string'&&Object.hasOwn(catalog.sources,k)&&expected.has(k))
 }
 // Keep each version with its own evidence. Only the active reply belongs in the log.
 let answerNumber=0
 function displayAnswer(turn,result,guide,report){
  if(!guide){turn.replaceChildren(result);report();return}
  const summary=guide.querySelector('summary'),anchor=guide.querySelector('.answer-label')
  const top=anchor.getBoundingClientRect().top
  const focused=document.activeElement
  summary.hidden=true
  anchor.textContent='Prepared guide'
  turn.id='gee-answer-'+(++answerNumber)
  for(const [view,other,label] of [[result,guide,'Read the guide for this question'],[guide,result,'Back to Gee’s answer']]){
   const change=node('a',label,'guide-link')
   change.href='#'+turn.id
   change.onclick=event=>{
    event.preventDefault()
    view.replaceWith(other)
    if(other===guide)guide.open=true
    else if(report){report();report=null}
    const title=other.querySelector('.answer-label')
    title.tabIndex=-1
    title.focus({preventScroll:true})
    reveal(turn)
   }
   view.insertBefore(change,view.querySelector('.answer-sources'))
  }
  // If someone is already reading the guide, leave their place and focus alone.
  if(guide.open){
   const area=turn.querySelector('.ai-request')
   area.remove()
   if(focused===summary||area.contains(focused)){
    anchor.tabIndex=-1
    anchor.focus({preventScroll:true})
   }
   page.querySelector('.chat-stream').scrollTop+=anchor.getBoundingClientRect().top-top
  }else{
   turn.replaceChildren(result)
   report();report=null
  }
 }
 // Put the separate, checked guide above retry controls on short screens.
 function prepared(guide,open){
  guide.querySelector('summary').hidden=open
  guide.querySelector('.answer-label').textContent='Prepared guide'
  if(open)guide.parentNode.prepend(guide)
  else guide.parentNode.append(guide)
  guide.open=open
 }
 // Keep a reader's place when a pending message turns into a prepared or checked reply.
 function inView(node){
  const stream=page.querySelector('.chat-stream').getBoundingClientRect()
  const box=node.getBoundingClientRect(),field=page.querySelector('textarea')
  return box.top<stream.bottom&&box.bottom>stream.top&&document.activeElement!==field&&!field.value
 }
 function offer(){
  const record=current
  const {turn,style,query,standalone,customize}=record
  if(!turn.isConnected||record.area)return
  let area=node(customize?'details':'div','','ai-request')
  record.area=area
  area.open=true
  if(customize)area.append(node('summary','Review topics for AI'))
  // Review public catalogue selections only on request. Never write a message on the reader's behalf.
  const topics=node('p','','ai-topics')
  const describe=()=>{
   if(customize)topics.textContent=query.ids.map(id=>catalog.terms[id][0]).join(', ')
  }
  describe()
  const edit=node('details','','ai-edit'),choices=node('div')
  edit.append(node('summary','Change what Gee understood'),choices)
  function terms(){
   if(query.ids[0]>=catalog.start){
    const label=node('label','Change the focus'),menu=node('select')
    for(let n=catalog.start;n<catalog.terms.length;n++){
     const opt=node('option',catalog.terms[n][0])
     opt.value=n;menu.append(opt)
    }
    menu.value=query.ids[0]
    menu.onchange=()=>{query.ids=[Number(menu.value)];query.intent=0;describe()}
    label.append(menu);choices.replaceChildren(label);return
   }
   const label=node('label','Question type')
   const kind=node('select')
   catalog.intents.forEach((s,i)=>{const o=node('option',s+'…');o.value=i;kind.append(o)})
   kind.value=query.intent
   kind.onchange=()=>{query.intent=Number(kind.value);describe()}
   label.append(kind)
   choices.replaceChildren(label)
   for(const id of query.ids){
    const remove=node('button','Remove “'+catalog.terms[id][0]+'”')
    remove.type='button';remove.disabled=query.ids.length===1
    remove.onclick=()=>{query.ids=query.ids.filter(i=>i!==id);describe();terms()}
    choices.append(remove)
   }
   const add=node('label','Add another subject'),sel=node('select')
   sel.append(node('option','Choose a subject'))
   for(const [name,id] of [...indices].sort(([a],[b])=>a.localeCompare(b))){
    if(query.ids.includes(id))continue
    const o=node('option',name);o.value=String(id);sel.append(o)
   }
   sel.disabled=query.ids.length>=8
   sel.onchange=()=>{if(sel.selectedIndex>0){query.ids.push(Number(sel.value));describe();terms()}}
   add.append(sel);choices.append(add)
  }
  edit.ontoggle=()=>{if(edit.open)terms()}
  if(query.broad){
   edit.open=true
   edit.querySelector('summary').textContent='Choose what you want to ask about'
  }
  const label=node('label','What would help?'),select=node('select')
  const labels={next:'Answer and next step',plain:'Simple words',words:'What to say',written:'What to write'}
  for(const code of Object.keys(catalog.styles)){
   const opt=node('option',labels[code]);opt.value=code;select.append(opt)
  }
  select.value=query.follow?(['words','plain','written'].includes(query.follow)?query.follow:'next'):style
  label.append(select)
  const explain=node('p','Gee uses these topics and your choices to ask a general question with public sources. Amazon Bedrock processes it in Canada or the United States. Your words stay on this device.','ai-note')
  const optin=node('label','','ai-optional'),box=node('input')
  box.type='checkbox';box.autocomplete='off'
  optin.append(box,node('span','Also count the type of question and answer style. Optional.'))
  const submit=node('button','Send this question to AI','ask-ai')
  submit.type='button'
  const status=node('p','','ai-status');status.setAttribute('role','status')
  if(customize)area.append(topics,edit,label,explain,optin,submit,status)
  else area.append(status)
  const waiting=turn.querySelector('.ai-waiting')
  if(standalone){
   const prepared=turn.querySelector('.answer-text')
   prepared.hidden=true
   turn.querySelector('.answer-head').remove()
   turn.querySelector('.answer-sources').remove()
   if(waiting)waiting.replaceWith(area)
   else prepared.after(area)
  }else if(waiting){
   // Keep the guide and its one-time open listener intact through the readiness check.
   waiting.replaceWith(area)
  }else{
   const reference=node('details','','local-reference')
   reference.append(node('summary','Read the prepared guide'),...turn.childNodes)
   turn.append(area,reference)
  }
  let attempts=0
  // Keep an independently checked guide separate from an unavailable draft.
  const guide=turn.querySelector('.local-reference')
  const request=async()=>{
   if(pending||current!==record||!turn.isConnected||!area.open)return
   if(!Object.hasOwn(catalog.styles,select.value)||!record.recheck()){
    guide?.remove()
    status.textContent='I couldn’t check the sources. Please ask again.'
    setTurn(turn)
    area.replaceChildren(status,geeFactChecker.meter('unavailable'))
    return
   }
   if(guide&&!customize&&guide.querySelector('summary').hidden)prepared(guide,false)
   const started=performance.now(),controller=new AbortController()
   pending=controller
   setTurn(turn,'waiting')
   const timer=setTimeout(()=>controller.abort(),23500)
   const topicKey=JSON.stringify([query.intent,query.ids])
   const past=record.history?.topicKey===topicKey?record.history:null
   const moves={words:'s',how:'h',next:'n',written:'w',plain:'p',waiting:'d',refused:'r',other:'o',clarify:'c',more:'m'}
   const move=select.value==='next'?query.follow:select.value
   const turns=past&&query.follow?(past.turns+moves[move]).slice(-10):''
   let findings=[],state='offline',sent=false,reading=false

   topics.remove();edit.remove();submit.disabled=select.disabled=box.disabled=true
   try{
    // A previously ready tab can outlive its gateway. Recheck only public
    // data until the service accepts the catalogue. No automatic replay.
    if(rejectedVersion){
     status.textContent='Reconnecting…'
     const {signal}=controller
     await reconnect(signal)
     if(signal.aborted||current!==record||!area.isConnected)return
     if(!record.recheck()){state='changed';throw Error()}
    }
    const catalog=liveCatalog
    const ids=query.ids.map(id=>translate(id,catalog))
    if(ids.includes(-1)){state='changed';throw Error()}
    const code=['ask',query.intent,ids.join('.'),select.value,Number(box.checked)].join('/')+(turns?'/'+turns:'')
    status.textContent='Writing your answer and checking sources…'
    attempts++;sent=true
    const reply=await post(code,controller.signal)
    if(controller.signal.aborted||current!==record)throw Error()
    if(reply.state==='refresh'){
     rejectedVersion=catalog.version
     state='refresh'
     await renew(controller.signal)
     throw Error()
    }
    state=reply?.state
    if(reply?.state==='withheld'&&typeof reply.findings==='string'&&/^[1-6]{1,12}$/.test(reply.findings)&&/[2-6]/.test(reply.findings))findings=[...reply.findings].map(Number)
    if(controller.signal.aborted||!(await (turns?continuation(reply,ids,catalog,turns):checked(reply,ids,catalog)))||!record.recheck())throw Error()
    if(!turn.isConnected||current!==record||!area.isConnected)return
    if(turns&&past.recent.includes(reply.answer)){
     state='repeated'
     throw Error()
    }
    const result=node('div','','ai-answer')
    const heading=node('h3','Gee’s answer','answer-label')
    const opening=geeOpening.checked(ids.map(id=>catalog.terms[id][0]),turns?move:null)
    result.append(node('p',opening,'answer-opening'))
    // Keep the checked text and its evidence numbering intact, including B.C.
    const script=/[swdo]$/.test(turns)
    const body=node(script?'blockquote':'p',reply.answer,'ai-explanation')
    const spans=[...reply.answer.split(/(?<!B\.C\.)(?<=[.!?])\s+/),reply.ask]
    const split=spans[0].length
    if(!script){
     body.textContent=''
     body.append(node('strong',spans[0]))
     if(split<reply.answer.length)body.append(node('span',reply.answer.slice(split)))
    }
    result.append(body)
    if(!turns&&reply.cite.includes('viewCertificate')){
     result.append(node('p','I can’t see the form here. If the wording is unclear, ask someone to read the reasons with you, one line at a time.','ai-scope'))
    }
    // Keep material statutory limits visible even when the generated summary omits them.
    const limits=[],conditions=[]
    if(ids[0]<catalog.start){
    if(reply.cite.includes('A25')&&ids.some(i=>catalog.terms[i][0]==='a review hearing request on a patient’s behalf')){
     limits.push('For detention under section 22, a hearing can be requested only after the director receives the second medical certificate. Timing rules apply.')
     conditions.push(['R6','A hearing may be requested only after a second medical certificate respecting the patient is received by the director under section 22 (2) of the Act.'],['A25','within a prescribed time after the commencement of a one month period'])
    }
    if(reply.cite.includes('P29')){limits.push('When a public body corrects your information or adds a note, section 29(3) limits who must be told. It covers other public bodies and third parties that received the information in the year before you requested the correction.');conditions.push(...[["P29","must notify any other public body or any third party"],["P29","during the one year period before the correction was requested"]])}
    if(reply.cite.includes('P4')){limits.push('Under section 4, some information may be withheld. You can request the rest if it can reasonably be separated. Section 75(1) fees do not apply when requesting your own personal information.');conditions.push(...[["P4","excepted from disclosure"],["P4","reasonably be severed from a record"],["fees","Subsection (1) does not apply to a request for the applicant's own personal information."]])}
    if(reply.cite.includes('Q4')||reply.cite.includes('Q7')){limits.push('Section 4 sets out exceptions. If another organization should handle the complaint, the office may need your consent to refer it. It may be unable to proceed.');conditions.push(...[["Q4","unless the care quality complaint is an external complaint"],["Q4","if the complainant consents, refer"],["Q4","does not consent to a referral"]])}
    }else{
     const topic=catalog.terms[ids[0]][0]
     const limit=topic.includes('outgoing letters')?'I can explain the rules but can’t determine what happened to your letter.':
      topic.includes('restraints')?'You could ask staff directly. I can’t tell why restraint was used in a specific case.':
      topic.includes('lawyer privately')?'I can’t confirm which private phone arrangements are available.':
      topic.includes('signing the rights notice and')?'I can’t determine your individual detention status.':
      
      topic.includes('leave conditions')?'I can’t confirm a right to an advance copy of all conditions.':
      topic.includes('checks at admission')?'I can’t determine whether a specific search is lawful.':
      topic.includes('deemed consent')?'I can’t determine current treatment authority for you.':
      topic.includes('during a review hearing')?'Check which transfer provision applies to your move.':''
     if(limit)result.append(node('p',limit,'ai-scope'))
    }
    if(conditions.length+reply.proof.length>12)throw Error()
    if(limits.length){
     result.append(node('b','Limits in the law'))
     for(const text of limits)result.append(node('p',text,'ai-scope'))
    }
    if(!turns){
    const quote=node('blockquote','“'+reply.ask+'”')
    quote.prepend(node('b',select.value==='written'?'You could write':'You could ask'))
    result.append(quote)
    }
    const sources=node('details','','answer-sources')
    sources.append(geeFactChecker.sourceSummary(true))
    const links=new Set(reply.cite)
    for(const [key] of conditions)links.add(key)
    if(links.has('Q7'))links.add('Q4')
    for(const k of links){
     const [title,url,date]=catalog.sources[k]
     const sourceLink=node('a',title,'direct-source')
     sourceLink.href=url;sourceLink.target='_blank';sourceLink.rel='noopener noreferrer';sourceLink.title='Source edition · '+date
     if(sourceLink.href!==url||!url.startsWith('https://'))throw Error()
     sources.append(sourceLink)
    }
    result.append(node('p','General information only. Check with a rights advisor or lawyer about your situation.','ai-note'))
    const number=(turns?reply.grades.length:reply.proof.length)+conditions.length
    const proof=node('details','','claim-proof')
    proof.append(node('summary',turns?'How this reply was checked':'Evidence for '+number+(number===1?' claim':' claims')))
    // Project G library edition 2. Bind each reference to its source and edition.
    for(const k of links){
     const [,url,date]=catalog.sources[k]
     const ref=k==='P5'&&date==='December 15, 2026'?['96165_02#section5','21AA8D22']:k==='fees'&&date==='31 Dec 2026'?['96165_06#section75','017D1286']:null
     if(ref&&url==='https://www.bclaws.gov.bc.ca/civix/document/id/complete/statreg/'+ref[0])
      proof.append(node('p',(k==='P5'?'Section 5 extract':'Section 75(3) summary')+' · '+date+' · Asset 31727E94 · SEQ 0 · Part '+ref[1],'record-reference'))
    }
    if(turns&&reply.grades.includes('X'))proof.append(node('p','The Fact Checker also reviewed the suggested wording. Suggestions are not statements of law.'))
    const shown=new Set()
    for(const [n,k,q] of reply.proof){
     const verbatim=/^(?:[ARPHQ]\d|reason$|form$)/.test(k)
     const claim=spans[n-1]
     if(!shown.has(n)&&claim!==q)proof.append(node('strong',claim))
     shown.add(n)
     proof.append(node('p',(verbatim?'“'+q+'”':'Source summary · '+q)+' · '+catalog.sources[k][0]+' · '+catalog.sources[k][2]))
    }
    for(const [k,q] of conditions)proof.append(node('p','“'+q+'” · '+catalog.sources[k][0]))
    if(turns){
     const more=node('details','','claim-proof')
     more.append(node('summary','See Gee’s first answer on this topic'),node('p',past.opening,'checked-answer'))
     result.append(more)
    }
    prior={intent:query.intent,ids:[...query.ids],topicKey,turns,opening:turns?past.opening:reply.answer,
     recent:[...(turns?past.recent:[]),reply.answer].slice(-10)}
    sources.append(proof)
    const rating=geeFactChecker.meter(reply.confidence??'missing','generated',reply.proof,spans.slice(0,-1))
    result.prepend(answerHead(heading,rating,sources))
    if(reply.cite.includes('Q3')||ids.some(i=>catalog.terms[i][0]==='complaints about care or safety')){
     const help=node('a','Hospital, doctor and nurse complaint routes','direct-source')
     help.href='/rights?topic=complaints';help.target='_blank';help.rel='noopener noreferrer'
     result.append(help)
    }
    result.append(sources)
    // Replacing a tall customization form can put the start of the answer off screen.
    // Don't move someone reading an older reply, using the guide or typing a new draft.
    reading=!guide?.open&&inView(area)
    // checked() validated the reply, citations and claimed grade. Full sentence
    // coverage earns the fourth point. Legacy or partial coverage stays at three.
    const checks=reply.confidence==='high'?4:3
    const slow=performance.now()-started>=2000
    displayAnswer(turn,result,!standalone&&guide,()=>countAnswer(result,checks,false,slow,1,Array(number).fill(1)))
    current=null
    activity()
   }catch{
    if(turn.isConnected&&current===record){
     if(turns)prior=past
     const unavailable=state==='offline'||controller.signal.aborted
     const retryable=unavailable||state==='incomplete'||state==='refresh'
     status.textContent=unavailable?'I couldn’t reach the answer service. You can try again later.':
      state==='repeated'?'That would repeat my previous reply. Could you say which part you want to explore?':
      state==='changed'?'This topic has changed. Please ask in different words.':
      state==='refresh'?(attempts<2?'I lost the connection. Try again in a moment.':'I still can’t connect. Please ask again later.'):
      state==='incomplete'?'The accuracy check returned an incomplete result. I held back the draft.':
      state==='insufficient'?'I couldn’t verify an answer from these sources. Try asking about one topic at a time.':
      'I couldn’t verify an answer with the available sources. You can rephrase your question or ask an independent rights advisor.'
     if(!customize&&!standalone&&guide&&!guide.open&&record.recheck()){
      reading=inView(turn)
      prepared(guide,true)
     }
     const link=node('a','Find an advocate','direct-source')
     link.href='#support';link.dataset.open='support'
     // A failed customization form no longer needs a disclosure or its controls.
     if(customize){
      const message=node('div','','ai-request')
      area.replaceWith(message)
      area=record.area=message
     }
     area.replaceChildren(status,link);area.open=true
     if(standalone)area.append(geeFactChecker.meter('unavailable'))
     // Never replay an ask automatically or retry a rejected source check.
     if(retryable&&attempts<2){
      const again=node('button','Try this question again','ask-ai gee-again')
      again.type='button'
      again.onclick=()=>{
       if(pending||current!==record||!again.isConnected)return
       box.checked=false
       area.replaceChildren(status)
       void request()
      }
      status.after(again)
     }
     if(sent)void countAnswer(area,0,false,performance.now()-started>=2000,findings.length?4:5,findings)
    }
   }finally{
    clearTimeout(timer)
    if(pending===controller){
     pending=null
     // Measure the conversation after the follow-up questions return.
     setTurn(turn)
     if(reading)reveal(turn)
    }
   }
  }
  if(customize){submit.onclick=request;setTurn(turn,'review')}
  else void request()
 }
 void check()
 return {prepare,chat:production?chat:null,get loading(){return !rules&&loading},stop(){prior=null;stop()},attach(turn,query,style,recheck,standalone){
  const history=prior
  stop();prior=null
  if(!production||!query)return
  current={history,turn,query,style,recheck,standalone,customize:page.querySelector('.customize-gee')?.checked===true}
  if(active)offer()
  else{
   setTurn(turn,'waiting')
   const note=node('p','Checking whether Gee is available…','ai-status ai-waiting')
   const saved=Array.from(turn.children)
   const reference=node('details','','local-reference')
   reference.append(node('summary','Read the prepared guide'),...saved)
   turn.append(note,reference)
   if(standalone)reference.hidden=true
   current.checking=()=>{
    setTurn(turn,'waiting')
    note.textContent='Checking the connection…'
    if(reference.querySelector('summary').hidden)prepared(reference,false)
   }
   note.setAttribute('role','status')
   current.cancel=()=>{note.textContent='This question is closed.'}
   current.offline=()=>{
    const reading=!reference.open&&inView(turn)
    setTurn(turn)
    note.textContent='I couldn’t connect. Try this question again.'
    note.after(retry)
    if(!standalone&&!reference.open&&recheck()){
     prepared(reference,true)
     if(reading)reveal(turn)
    }
   }
   if(!ticket)void check()
  }
 }}
}
