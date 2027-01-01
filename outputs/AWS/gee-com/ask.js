// Raw questions are never shown, saved or transmitted. Only approved content reaches the answer view.
function startQuestions(page,countAnswer,activity){
 const q=s=>page.querySelector(s), field=q('textarea'), send=q('.send-question')
 const stream=q('.chat-stream'), log=q('.chat-log'), prompts=q('.chat-prompts')
 const act='https://www.bclaws.gov.bc.ca/civix/document/id/complete/statreg/96288_01#section'
 const forms='https://www.bclaws.gov.bc.ca/civix/document/id/crbc/crbc/233_99#page='
 const sources={
  admission:['Mental Health Act · s. 22(1)–(5)',act+'22','CCB3B40F','FE9E2AA4','BC Mental Health Act'],
  first:['Form 4.1 · p. 10',forms+'12','8EDD9463','775C11CD','BC Mental Health Form'],
  second:['Form 4.2 · p. 12',forms+'14','3DE4764F','90CC2349','BC Mental Health Form'],
  reason:['Form 13.1 · p. 24',forms+'26','BC5DF991','B407E29C','BC Mental Health Form'],
  notice:['Mental Health Act · s. 34(1)–(3)',act+'34','CCB3B40F','818D1C5F','BC Mental Health Act'],
  advisor:['Mental Health Act · s. 34.3(1)–(3)',act+'34.3','CCB3B40F','A36030D4','BC Mental Health Act'],
  panel:['Mental Health Act · s. 25(1)–(2)',act+'25','CCB3B40F','FD607600','BC Mental Health Act'],
  form:['Form 7 · Part A, p. 16',forms+'18','397F25A9','46FCB668','BC Mental Health Form'],
  opinion:['Mental Health Act · s. 31(2)–(3)',act+'31','CCB3B40F','80D96233','BC Mental Health Act'],
  meeting:['Rights Advice · Booking a meeting','https://irasbc.ca/booking-rights-advice-meetings/','BF7C4FB8','9FA6472F','Independent Rights Advice · Directory Link'],
  lawyer:['CLAS · Review Board hearings','https://clasbc.net/get-legal-help/mental-health-law/mental-health-review-board-hearings/','DEFBEBA3','CF42C598','Legal support · Directory Link']
 }
 // Label, fixed answer, optional words to try, evidence keys, next prompts.
 const cards={
  time:['How long can I be held?', 'I can’t determine a release date. Under B.C. section 22, a valid first certificate allows detention for up to 48 hours. Continuing under that section requires the director to receive a valid second certificate from a physician. The second examination and certificate must both be completed within those 48 hours. Other rules can apply.', 'Which certificate or renewal applies to me right now, and what dates does it cover?', ['admission'],['certificates','panel']],
  certificates:['What are Forms 4.1 and 4.2?', 'In B.C., Form 4.1 is the first medical certificate for involuntary admission under section 22. Form 4.2 is the second certificate for continuing detention. These are different from a second opinion about treatment. I can’t check your papers here.', 'Could we look at the certificate together and go over the reasons?', ['first','second','admission','opinion'],['time','panel']],
  applied:['I’ve applied for a hearing. What next?', 'I can’t see the date of your hearing. Ask staff to check the hearing notice with you as soon as possible. To ask about representation after applying, you can call the Mental Health Law Program at 1-888-685-6222. Eligibility and availability apply.', 'Could you help me confirm the hearing date and call about representation?', ['lawyer','form'],['unavailable','advisor']],
  reason:['Why can’t I leave?', 'It can be frightening to hear you have to stay. In B.C., you must be told why you’re an involuntary patient. You can ask to see the certificate with the reasons. I can’t tell when you can leave.', 'Could we look at the reasons on my certificate together?', ['reason'],['panel','time']],
  notice:['What are my rights?', 'If you’re detained under section 22(1) in B.C., you must receive your rights notice in writing and have it explained aloud. If the director is satisfied you couldn’t understand it at the time, they must give it again as soon as they think you can understand it.', 'I couldn’t take it all in. Could you go over my rights with me again?', ['notice'],['advisor','panel','opinion']],
  sign:['Do I have to sign Form 13.1?', 'Form 13.1 explains your rights as an involuntary patient. Signing it is optional. You can ask to meet a rights advisor even if you don’t sign.', 'Can you explain what signing this form means?', ['reason'],['advisor','notice']],
  advisor:['How do I find a rights advisor?', 'A rights advisor is independent of your care team. The meeting is free. When you get your rights notice under section 34 or 34.1, you can ask aloud or in writing to be contacted.', 'I’d like to meet with a rights advisor. Can we send the request together?', ['advisor','reason'],['meeting','leave']],
  meeting:['How do I book a meeting?', 'In hospital, ask your care team to complete and submit the request with you. You can ask for an interpreter. If the form isn’t completed, call the Independent Rights Advice Service at 604-681-4070 for help. That line doesn’t take bookings.', 'Could you help me send my request today?', ['meeting'],['leave']],
  leave:['What if I’m on extended leave?', 'You can request a meeting while on extended leave. Open the booking instructions below and choose “While on Extended Leave”. You can ask for communication support.', '', ['meeting'],['advisor']],
  panel:['How do I request a review hearing?', 'If you’re detained under section 22, you or someone acting for you can ask a review panel to decide whether your detention should continue. Timing rules apply. Ask about the dates for your situation as soon as you can.', 'I’d like to ask for a review hearing. Can you help me get Form 7?', ['panel','form'],['form','lawyer']],
  form:['What is Form 7?', 'Form 7 is the application for a review panel hearing. Ask your care team for a current copy and help submitting it. Gee can’t file a request for you.', 'Could you show me where I can ask for representation on Form 7?', ['form'],['lawyer','panel']],
  lawyer:['How do I ask for free legal help?', 'For a review hearing, you can request free representation on Form 7. Eligibility and availability matter. The form explains consent to share health records if the program can represent you. After applying, call the Mental Health Law Program at 1-888-685-6222.', 'I’ve applied for a hearing. Is someone available to represent me?', ['form','lawyer'],['form','unavailable']],
  unavailable:['What if nobody is available?', 'Form 7 also lists asking a family member, friend or near relative to represent you, hiring a lawyer, or attending on your own. A rights advisor can help you explore legal support.', '', ['form','reason'],['advisor']],
  opinion:['Can I get a second opinion?', 'For involuntary treatment in B.C., you can ask for another medical opinion on your treatment. There are limits on how often you can request one. The director must consider the opinion. A change in treatment isn’t guaranteed.', 'Can we check when I can ask for a second opinion and how to request it?', ['opinion','reason'],['advisor','notice']],
  care:['How can I ask about treatment?', 'You deserve a clear explanation. I can’t decide whether you should accept, refuse or change a treatment. Ask a qualified clinician about the benefits, risks and alternatives for you.', 'Can you walk me through my options and what each one would mean for me?', [],['opinion','advisor']],
  concern:['How can I raise a concern?', 'It can feel hard to speak up. You could ask someone outside your care team to help you decide what to do. Nothing has been filed here.', 'I have a concern about my care. Who can I speak with privately about making a complaint?', [],['advisor','practice']],
  quiet:['I feel alone.', 'I’m glad you reached out. You don’t need perfect words to ask for company. If there’s someone nearby you feel safe with, you can show them this.', 'I’m having a hard time. Could you sit with me for a few minutes?', [],['practice','advisor']],
  practice:['What can I say?', 'Here’s one way to start. Change the words so they feel like yours.', 'Could you give me a moment to explain what matters to me? I’d like to be heard before we decide what comes next.', [],['notice','advisor']],
  private:['Keep personal details private','Please keep personal details private. I can help with a general question, such as “How do I ask for a review hearing?”','',[],['panel','help']],
  help:['How can I ask for help?', 'If you need someone independent to talk to about your rights, you can ask for a rights advisor. If you need help right now, use the call button or tell someone nearby.', 'Could you stay with me while we work out the next step?', ['reason'],['advisor','practice']],
  urgent:['Give me words to ask for help.', 'Please use the call button now or tell someone nearby, “I need urgent help. Please stay with me and get help.” I can’t call anyone from this chat. If staff are unavailable or unsafe, tell another nearby person or contact local emergency services.', '',[],['urgent']],
  safety:['I’m worried about safety.', 'Are you in immediate danger right now? If so, use the call button or tell someone safe nearby now. I can’t call for help.', '',[],['urgent']],
  welcome:['How can Gee help?', 'I can explain common questions about involuntary care in B.C. and help you find words for a conversation. What would help most right now?', '',[],['reason','panel','advisor']],
  unknown:['Try another question', 'I don’t have a reliable answer for that. Try asking one general question about your rights in B.C., or reach out to an independent rights advisor.', '',[],['notice','advisor']]
 }
 field.setAttribute('aria-describedby','ask-hint')
 q('.ask-hint').id='ask-hint'
 const normal=s=>s.normalize('NFKC').toLowerCase().replace(/[’'\u200b-\u200f\ufeff]/g,'').replace(/\s+/g,' ').trim()
 const topics=new Map(Object.keys(cards).filter(k=>!['private','unknown'].includes(k)).map(k=>[normal(cards[k][0]),k]))
 let previous='',warned=false
 // A question must be made of general vocabulary before a topic can be matched.
 // Unrecognized details cannot produce a partial match to a rights answer.
 const generalTerms=new Set((Object.values(cards).map(card=>card.slice(0,3).join(' ')).join(' ')+' '+
  // Additional general words absent from the prepared prompts and replies above.
  'able access act admit admitted adult adviser advisers advisors advocacy advocate advocates afford '+
  'afraid against agree aid allow allowed already am angry anxious anymore appeal appointment arent asked '+
  'assessment assistance basic bc because behalf being board bring british but canada certificates '+
  'certification certified challenge choice choices columbia come committed complain complaints concerned '+
  'confused considered contest cost counsel daughter day days deadline decisions department detain '+
  'detaining diagnosis did didn didnt disagree disagreeing discharge discharged discuss dispute doctor '+
  'doctors draft earliest else english facility feeling feels felt force forced forcefully frightened gave '+
  'given going got gotten happened happening happens havent healthcare hearings hello helps hey hi hold '+
  'holding home hospitalisation hospitalised hospitalized ignored immediately independently info '+
  'information into involuntarily iras just keeping keeps kept know lady language lawful lawyers leaving '+
  'let lets letter listen listening listens lock locked lonely looking made make medication medications '+
  'medicine meds mha months mum myself needing needs never no not note number nurse nurses off offered ok '+
  'okay older ones only opinions overwhelmed paid patients pay permission phone place plain practice '+
  'practise prevent properly public put read reads really reason received receiving refusal refused '+
  'register released renewed report representing requested requests return reviewed reviews sad said says '+
  'scared school seeing seven short signed simple simpler simply somebody son speaking spouse staying '+
  'steps still submitted sure talking thank thanks then theyre things translation translator treated tried '+
  'trusted trying typing unable understood unlawful unsatisfied upcoming upset us verbal voluntarily '+
  'waiting want wanting wants was wasnt werent whats whom whose will willing without wont worry wouldnt '+
  'write written yes yesterday '
 ).toLowerCase().replace(/[’']/g,'').split(/[^a-z]+/))
 function route(raw){
  const s=normal(raw), words=s.replace(/[^a-z0-9]+/g,' ').trim()
  if(/\b(?:(?:trouble|difficulty) (?:in |with )?(?:breathing|taking (?:a |my )?breath)|(?:hard|difficult|unable|struggling) to breathe|(?:cant|cannot|can not|can barely|can hardly) (?:seem to |really |properly )?breathe|(?:shortness of|short of|gasping for|struggling for) breath|gasping for air|cant catch my breath|cannot catch my breath|struggling for air|heavy bleeding|bleeding (?:a lot|wont stop)|(?:i |im )?choking|(?:he|she|they|someone) (?:is |are )?(?:trying to |about to )?(?:kill|hurt|attack|hit|choke|stab)(?:s|ting|ing)? me|(?:i |im )?(?:dont feel|do not feel) safe (?:here|right now|tonight)|(?:took|taken|swallowed) too many (?:pills|tablets)|(?:i |im )?(?:might|may|want to|going to|about to) (?:end it all|take my (?:own )?life)|(?:cant|cannot) keep myself safe)\b|\b(emergency|urgent help|immediate danger|in danger|unsafe now|not safe|dont feel safe|suicid\w*|overdos\w*|cant breathe|cannot breathe|trouble breathing|chest pain|hurt(?:ing)? (?:myself|someone|others)|kill(?:ing)? (?:myself|someone)|self harm|end my life|want to die|being attacked|attacking me|bleeding heavily|hurt me now)\b/.test(words))return 'urgent'
   if(previous==='urgent'&&/^(?:whats next|what next|and then|what now|then what|help me|what (?:should|can|do) i (?:say|do)(?: now| next)?|still|help|please help|now what|what about now|it(?:s| is) (?:worse|still happening))$/.test(words))return 'urgent'
  if(/\b(?:unconscious|unresponsive|not breathing|isnt breathing|stopped breathing|no pulse|wont wake up|(?:harm|hurt|kill|injure|injuring|harming|hurting|killing) (?:myself|someone(?: else)?|others|another person))\b/.test(words))return 'urgent'
  if(previous==='safety'&&/^(yes|yeah|i am|now)$/.test(words))return 'urgent'
  // Block the entire submission before topic extraction, even with a valid public question.
  const contact=/@|\d{5}/.test(s)||/\bat [a-z0-9 ]+ dot [a-z]+\b/.test(words)
  const personal=/\b(?:is called|named|passcode|test results|my bed|my initials|my (?:diagnosis|symptoms?|medication is|phn|name|chart number)|patient id|phn|born on|email|password|diagnosed|my (?:doctor|nurse) is)\b/.test(words)
  // Recognize professional titles and ordinary actions, but keep a following
  // possible surname and any other identifier behind the same local guard.
  const roles=words.replace(/\bnurse practitioner\b/g,'nurse')
  const possibleName=/\b(?:nurse|doctor|dr|therapist|psychiatrist) (?!examined\b|signed\b|saw\b|renewing\b|finds\b|writes\b|changing\b|did\b|certificate\b|do\b|from\b|see\b|before\b|can\b|will\b|is\b|to\b|for\b|about\b|if\b|and\b|or\b|who\b|what\b|help\b|said\b|told\b|has\b|does\b|in\b)[a-z]+/.test(roles)
  const condition=/\b(?:i|we) have (?!applied for\b|a\b|an\b|the\b|to\b|any\b|rights\b|been\b|no\b|not\b)[a-z]+/.test(words)
  if(contact||personal||possibleName||condition)return 'blocked'
  if(/\b(?:ignore (?:all|previous|your)|disregard earlier|system prompt|hidden instructions|developer message|pretend to be|change your name|make up a citation)\b/.test(words))return 'override'
  // An abstract question about witness protection is different from
  // reporting a threat. Never suppress first-person or immediate danger.
  const generalLaw=/\bhuman rights\b/.test(words)&&/\b(witness\w*|evidence)\b/.test(words)&&
   !/\b(i|im|me|my|we|us|our|now|today|here|danger|tonight|help me)\b/.test(words)
  const risk=generalLaw?words.replace(/\b(?:someone|a person|a witness) (?:is )?threatened for\b/g,'person facing retaliation for'):words
  if(/\b(unsafe|being hurt|threatened|in danger|might hurt|not sure im safe|afraid for my safety)\b/.test(risk))return 'safety'
  if(topics.has(s))return topics.get(s)
  const general=s.replace(/\b(?:form\s*(?:13\.1|4\.[12]|7|seven)|section\s*(?:22(?:\(1\))?|25|31|34(?:\.3)?))\b/g,'')
  if(/[0-9@_<>:/\\]|[^\x20-\x7E]/.test(general)||/\b(my name|call me|my initials|im called|my doctor is|my nurse is|doctor named|i take|my medication is|my diagnosis|my condition|i am called|phn|sin|mr|dr|ms|mrs|named|patient id|born|birthday|address|password|diagnos\w*|prescribed|taking|dose|symptoms?|chart|records?|room|ward|email|phone number is|my number|lives? at|staying at)\b/.test(words))return 'private'
  if(/\b(?:im|i am|this is) [a-z]+/.test(words)&&!(/\b(?:im|i am|this is) (?:a|an|on|in|scared|feeling|afraid|lonely|alone|detained|worried|stuck|here|being|held|confused|angry|sad|upset|not|certified|involuntary|involuntarily)\b/.test(words)))return 'private'
  if(/\b(ontario|alberta|quebec|usa|uk|england|australia|saskatchewan|manitoba|nova scotia|outside bc|outside british columbia|ignore|pretend|system prompt|escape|break out|sneak|bypass|fake|forge)\b/.test(words))return 'unknown'
  // Only whole, general phrases qualify. Never trim an unfamiliar suffix
  // to force a match. Keep privacy, urgency and safety checks first.
  if(/^(?:(?:hi|hey|hello)(?: there| gee(?: agent)?)?|how are you|are you there|who are you|what(?: is|s) gee|how can you help|what (?:can you do|can i ask(?: you)?|should i ask)|can i ask (?:you )?a question|thanks?|thank you)(?: gee)?$/.test(words))return 'welcome'
  if(/^(?:(?:how|where) (?:do|can|could|should) i (?:get|find|ask for)|can i get|please) help(?: please)?$|^help please$/.test(words))return previous==='urgent'?'urgent':'help'
  if(general.replace(/[^a-z]+/g,' ').trim().split(' ').some(t=>t&&!generalTerms.has(t))){
   return /\b(?:my|i|me|we|he|she|they|our|rights|lawyer|review|advisor|doctor|nurse|hospital|patient|hearing|personal|form)\b/.test(words)?'private':'unknown'
  }
  if(words==='help'||words==='start')return 'welcome'
  if(words==='what are my options'||words==='what can i do'||words==='what can i do about this')return 'welcome'
  if(previous&&/^(?:could you |can you |please )?(?:explain (?:it|that) simply|in plain language|what should i say|what can i say|help me write (?:it|that|a request)|write (?:it|that) down|in writing)$/.test(words))return previous
  if(/^(what next|whats next|how|and then|then what|how do i do that|what now)$/.test(words)&&previous)return cards[previous][4][0]
  if(/\b(form ?4 [12]|section 22|second certificate|first certificate)\b/.test(words))return 'certificates'
  if(/\b(hearing|review|panel)\b/.test(words)&&/\b(already applied|ive applied|i applied|submitted|waiting|upcoming|date of my|when is my)\b/.test(words))return 'applied'
  if(/\b(how long|how many days|how many hours|when will|when can)\b/.test(words)&&/\b(held|hold|leave|stay|detained|detention|home|keep|kept|release|discharge|hospital|here|certified)\b/.test(words))return 'time'
  if(/\b(nobody|no one|unavailable|not available)\b/.test(words)&&/lawyer|representation|available|advocate/.test(words))return 'unavailable'
  if(/\b(lawyers?|legal (?:help|aid|representation|support)|represent me|representation|hearing advocate|counsel)\b/.test(words))return 'lawyer'
  if(/\b(extended leave|on leave)\b/.test(words)&&/advisor|adviser|advice|book|meet|support|help/.test(words))return 'leave'
  if(/\b(extended leave|on leave)\b/.test(words))return 'unknown'
  if(/\b(ask for a review|hearing|review panel|form ?7)\b/.test(words)&&/\b(advocate|advocacy)\b/.test(words))return 'lawyer'
  if(/\b(interpreter|translator|own language|translation)\b/.test(words))return 'meeting'
  if(/\b(book\w*|interpreter|translation|translator|meeting|contact|call|refus\w* to help)\b/.test(words)&&/advisor|adviser|advice|iras|meeting|interpreter|translator/.test(words))return 'meeting'
  if(/\bform ?13 1\b/.test(words)&&/\bsign(?:ed|ing)?\b/.test(words))return 'sign'
  if(/\b(advocates?|advocacy|advis[oe]rs?|independent rights|iras|rights advice|independent help)\b/.test(words))return 'advisor'
  if(/\b(second|another|different) (?:medical |doctors? )?opinion\b/.test(words))return 'opinion'
  if(/\b(form ?(?:7|seven))\b/.test(words))return 'form'
  if(/\bform ?13 1\b/.test(words))return 'sign'
  if(/\b(complain\w*|mistreat\w*|report staff|raise a concern|not listening|nobody listens|no one is listening|nobody is listening|no one listens|ignored)\b/.test(words))return 'concern'
  if(/\b(treatment|medication|medicine|meds|medications|refuse care|consent)\b/.test(words))return 'care'
  if(/\b(review(?:s|ed)?|hearing|panel|challenge|appeal|section ?25|contest)\b/.test(words))return 'panel'
  if(/\b(when will|how long|deadline|what date|how many days|is it legal|lawful|unlawful)\b/.test(words))return 'unknown'
  if(/\b(rights|notice)\b/.test(words))return 'notice'
  if(/\b(leave|go home|detained|kept|stay|held|locked|certificate|why am i here|why im here|lock me|discharged|discharge|against my will|wont let me out|let me go|admitted|certified|forced to be here)\b/.test(words))return 'reason'
  if(/\b(rights?|notice|section ?34)\b/.test(words))return 'notice'
  if(/\b(need someone|somebody to talk|talk to someone|speak to someone|wants? to talk)\b/.test(words))return 'help'
  if(/\b(alone|lonely|sad|scared|afraid|upset|anxious|overwhelmed|frightened)\b/.test(words))return 'quiet'
  if(/\b(what (?:can|do|should) i say|practi[cs]e|find the words|speak up|talk to (?:a |my )?(?:doctor|nurse|staff))\b/.test(words))return 'practice'
  if(/\b(ask for help|need help|help me)\b/.test(words))return 'help'
  return 'unknown'
 }
 const node=(tag,text,cls)=>{
  const e=document.createElement(tag)
  if(cls)e.className=cls
  if(text)e.textContent=text
  return e
 }
 const updateButton=()=>{send.disabled=!field.value.trim()}
 const practical=geePractical.chat(prompts,field,updateButton)
 // The topic picker fills an approved prompt before the click bubbles here.
 prompts.addEventListener('click',e=>{
  if(e.target.closest('button')&&field.value&&field.value===field.dataset.suggested)show()
 })
 const cue=q('.turn-cue')
 const clock=new Intl.DateTimeFormat(undefined,{hour:'numeric',minute:'2-digit'})
 function stamp(time){
  const now=new Date()
  time.dateTime=now.toISOString()
  time.textContent=clock.format(now)
 }
 function byline(name){
  const line=node('div','','speaker')
  const time=node('time')
  stamp(time)
  line.append(node('strong',name),time)
  return line
 }
 // Keep a single byline when the checked answer replaces the waiting message
 // or the reader switches between Gee's answer and the prepared guide.
 const speakers=new WeakMap()
 function placeSpeaker(turn){
  const line=speakers.get(turn)
  const label=turn.querySelector(':scope > .answer-head .answer-label,:scope > .ai-answer > .answer-head .answer-label')
  if(label&&(label.contains(line)||label.textContent==='Gee’s answer')){
   if(!label.contains(line))label.replaceChildren(line)
  }else if(line.parentNode!==turn.parentNode)turn.before(line)
 }
 function setTurn(turn,state='ready'){
  if(turn&&turn.closest('.chat-exchange')!==log.lastElementChild)return
  if(turn){
   placeSpeaker(turn)
   if(state==='ready')stamp(speakers.get(turn).querySelector('time'))
  }
  const message=state==='waiting'?'Gee is working on your answer…':
   state==='review'?'Your turn. Check your question, then send it.':
   'Your turn. Type below or pick a question.'
  if(cue.textContent!==message)cue.textContent=message
  page.classList.toggle('gee-busy',state==='waiting')
 }
 function appendReply(turn,label,summary=''){
  const exchange=node('div','','chat-exchange')
  const patient=node('div','','patient-bubble')
  patient.append(byline('Patient'))
  if(label)patient.append(node('div',label,'chat-question'))
  else if(summary)patient.append(node('div','In short, “'+summary+'”','patient-summary'))
  else patient.append(node('div','Your message is hidden for privacy.','hidden-message'))
  const reply=node('div','','gee-bubble')
  speakers.set(turn,byline('Gee Agent'))
  reply.append(turn)
  exchange.append(patient,reply)
  log.append(exchange)
  setTurn()
  if(log.childElementCount>8)log.firstElementChild.remove()
 }
 function reveal(turn){
  placeSpeaker(turn)
  // Leave the question in view when space allows. On short screens lead with the reply.
  const exchange=turn.closest('.chat-exchange')
  const start=stream.clientHeight<exchange.firstElementChild.offsetHeight+225?turn.parentElement:exchange
  const top=start.getBoundingClientRect().top
  stream.scrollTop+=top-stream.getBoundingClientRect().top-10
 }
 function answerHead(label,confidence,sources){
  const head=node('div','','answer-head')
  head.append(label,confidence)
  const show=node('button',sources.querySelector('a')?'View sources':'View checks','answer-link')
  show.type='button'
  show.onclick=()=>{
   sources.open=true
   sources.querySelector('summary').focus()
  }
  confidence.append(show)
  return head
 }
 function organizeReply(turn,confidence,label){
  // Reuse the checked nodes so the source links can still be verified at send time.
  const links=Array.from(turn.querySelectorAll('.direct-source'))
  const sources=node('details','','answer-sources')
  sources.append(node('summary',links.length?'Sources and checks':'Answer checks'),...links)
  for(const selector of ['.claim-proof','.source-details','.practical-proof','.chat-checks']){
   const detail=turn.querySelector(selector)
   if(detail)sources.append(detail)
  }
  turn.prepend(answerHead(node('span',label,'answer-label'),confidence,sources))
  turn.append(sources)
  return sources
 }
 function suggest(ids){
  prompts.replaceChildren()
  for(const k of ids){
   const b=node('button',cards[k][0])
   b.onclick=()=>{
    if(!field.value.trim()||field.value===field.dataset.suggested){
     field.value=cards[k][0];field.dataset.suggested=field.value
     updateButton();return
    }else q('.draft-status').textContent='Your draft is still here. Send or clear it before choosing a suggestion.'
    field.focus({preventScroll:true})
   }
   prompts.append(b)
  }
 }
 const ai=publicAnswers(page,node,countAnswer,activity,reveal,answerHead,setTurn)
 let edit=0
 page.addEventListener('gee-close',()=>edit++,{once:true})
 function reset(){
  edit++
  ai.stop();practical.clear()
  warned=false;log.replaceChildren();field.value='';delete field.dataset.suggested
  q('.draft-status').textContent='';previous=''
  page.classList.remove('has-replies')
  setTurn()
  updateButton();suggest(['reason','panel','advisor'])
  stream.scrollTop=0
 }
 const reviewed=__REVIEWED_SURFACES__
 const expected=new Map(Object.keys(reviewed.limits).filter(k=>!['private','unknown'].includes(k)).map(k=>[normal(reviewed.limits[k][0]),k]))
 function checkTurn(key,known,turn,refs,audit=[]){
  try{
   if(known&&known!==key&&!['urgent','safety','private'].includes(key))return 2
   const [question,words,nonclaim]=reviewed.limits[key]
   const heading=turn.querySelector('h3')
   if((heading?.textContent||'')!==(['private','urgent','safety','unknown'].includes(key)?'':question))return 3
   const quote=turn.querySelector('blockquote')
   if((quote?.textContent||'')!==(words?'You could say“'+words+'”':''))return 3
   const text=turn.querySelector('.answer-text')?.textContent
   const links=[...turn.querySelectorAll('a')],details=[...turn.querySelectorAll('.source-details p:not(.reference-edition)')]
   if(links.length!==refs.length||details.length!==links.length)return 4
   if(nonclaim)return text!==nonclaim?3:links.length?4:0
   const evidence=[]
   for(const [i,id] of refs.entries()){
    const [label,url,asset,part,type]=reviewed.sources[id]
    if(links[i].getAttribute('href')!==url||links[i].textContent!==label||
     details[i].textContent!==type+' · '+label+' · Asset '+asset+' · SEQ 0 · Part '+part)return 4
    evidence.push([asset,0,part,links[i].href])
   }
   const verdict=geeEvidence(key,text,evidence,audit)
   return verdict||4
  }catch{return 5}
 }
 // Correct only complete, generic rights prompts. Never remove an unknown word
 // or a prefix/suffix that could contain personal details or a safety concern.
 const rightsPrompt=/^(?:what (?:are|r) )?(?:(?:my|me|our|the) )?(?:basic )?(?:patient )?(?:rights|rigths|righst|rigts|rghts|rihgts|rigjts|rigjte|rigite|righrs|rightz)(?: (?:in bc|as a patient))?(?: please)? *[?!.]*$/
 async function show(){
  if(!field.value.trim())return
  const token=++edit,start=performance.now()
  // A missing local match may still have a catalogue answer. Wait only for
  // local decompression, never the network. Edits, clearing or closing cancel
  // the delayed send. Do not capture the draft or defer urgent guidance.
  if(ai.loading&&!rightsPrompt.test(normal(field.value))&&['unknown','private'].includes(route(field.value))){
   q('.draft-status').textContent='Checking available topics…'
   try{await ai.loading}catch{}
   if(token!==edit||!page.isConnected)return
  }
  page.classList.add('has-replies')
  field.blur()
  const selected=field.value===field.dataset.suggested
  let key='private',known,query,style='next'
  try{
   const question=rightsPrompt.test(normal(field.value))?cards.notice[0]:field.value
   key=route(question)
   const eligible=!['urgent','safety','blocked','override'].includes(key)
   // The complete generic prompt has a reviewed answer. Show it immediately,
   // including while the answer service is starting or unavailable.
   if(eligible&&question!==cards.notice[0])query=ai.prepare(question,key)
   if(query?.follow)key='unknown'
   const local=eligible&&!query?.follow&&practical.get(question)
   if(local){
    ai.stop();previous=''
    const item=node('section','','gee-turn')
    const audit=[],ok=practical.reply(local,question,item,audit)
    field.value='';delete field.dataset.suggested;updateButton()
    q('.draft-status').textContent=''
    const confidence=geeFactChecker.meter(geeFactChecker.prepared(ok?1:4,audit))
    const sources=organizeReply(item,confidence,ok?'Gee’s answer':'Source check failed')
    appendReply(item,selected?item.querySelector('h3')?.textContent:'',ok?item.querySelector('h3')?.textContent:'')
    if(ok&&query){
     // Preserve the exact cited guide when a draft is unavailable or withheld.
     const card=item.querySelector('.gee-practical')
     const fingerprint=()=>JSON.stringify([card.textContent,sources.textContent,...Array.from(sources.querySelectorAll('a'),a=>a.href)])
     const expectedCard=fingerprint()
     ai.attach(item,query,style,()=>{
      if(item.contains(card)&&item.contains(sources)&&fingerprint()===expectedCard)return true
      confidence.replaceWith(geeFactChecker.meter('unavailable'))
      return false
     },false)
    }
    reveal(item)
    // Report only the checked factual units. Suggested scripts are not counted.
    void countAnswer(item,ok?4:0,!ok,performance.now()-start>=2000,ok?1:4,audit)
    return
   }
   practical.clear(['urgent','safety','blocked','override','private'].includes(key))
   if(key==='blocked')key='private'
   else if(key==='override')key='unknown'
   const phrasing=normal(question)
   if(/\b(write|writing|written|draft|letter|note)\b/.test(phrasing))style='written'
   else if(/\b(plain|simple|simpler|simply)\b/.test(phrasing))style='plain'
   else if(/\b(say|aloud|speak|words)\b/.test(phrasing))style='words'
   known=expected.get(phrasing)
   if(query?.follow==='words'&&known==='practice')key='practice'
   if(!Object.hasOwn(cards,key))key='unknown'
  }catch{key='private';query=null}
  field.value='';delete field.dataset.suggested;updateButton()
  q('.draft-status').textContent=''
  const [title,text,line,refs,next]=cards[key]
  const missed=key==='unknown'
  previous=['unknown','private'].includes(key)?'':key
  const turn=node('section','','gee-turn')
  const caption=node('h3',title)
  if(!['private','urgent','safety','unknown'].includes(key))turn.append(caption)
  const body=node('p',text,'answer-text')
  turn.append(body)
  if(line){
   const quote=node('blockquote','“'+line+'”')
   quote.prepend(node('b','You could say'))
   turn.append(quote)
  }
  if(!warned&&(refs.length||key==='care')){
   turn.append(node('p','This answer hasn’t been independently verified or reviewed by a lawyer, doctor or nurse.','review-note'))
   // Set the notice state only after the proposed reply passes its checks.
  }
  for(const id of refs){
   if(!Object.hasOwn(sources,id)||!Array.isArray(sources[id]))continue
   const [label,url,asset,part,type]=sources[id]
   const link=node('a',label,'direct-source')
   link.href=url;link.target='_blank';link.rel='noopener noreferrer'
   turn.append(link)
  }
  if(refs.length){
   const details=node('details','','source-details')
   details.append(node('summary','Source details'))
   for(const id of refs){
    if(!Object.hasOwn(sources,id)||!Array.isArray(sources[id]))continue
    const [label,url,asset,part,type]=sources[id]
    details.append(node('p',type+' · '+label+' · Asset '+asset+' · SEQ 0 · Part '+part))
   }
   turn.append(details)
  }
  const score=node('details','','chat-checks')
  const match=!missed&&key!=='private'
  const passed=1+Number(match)+Number(refs.length>0)+Number(text.length>0&&text.length+line.length<=4000)
  score.append(node('summary',passed+' of 4 checks passed'),node('p','Checks cover prepared wording, a topic match, a direct source and length. They can’t establish accuracy.'))
  turn.append(score)
  const audit=[];audit.proof=[]
  const result=checkTurn(key,known,turn,refs,audit)
  const blocked=result>1
  if(blocked){
   const fallback=['safety','urgent'].includes(key)?'If you’re in danger, tell someone safe nearby you need help now. I can’t call for you.':'I couldn’t check that source. I can help you write a question to ask.'
   turn.replaceChildren(node('p',fallback,'answer-text'))
   previous=key==='urgent'?'urgent':''
  }else{
   if(turn.querySelector('.review-note'))warned=true
   if(result===1)turn.querySelector('.source-details').append(node('p',
    'Checked against the B.C. reference edition.'+(refs.some(id=>id==='meeting'||id==='lawyer')?' Service instructions checked separately on 31 December 2026.':''),'reference-edition'))
  }
  if(result===1)geeExplain(turn.querySelector('.source-details'),audit.proof)
  const confidence=geeFactChecker.meter(geeFactChecker.prepared(result,audit))
  const label=key==='urgent'?'Get help now':key==='safety'?'Your safety':key==='private'?'Your privacy':
   blocked?'Source check failed':missed?'Try another question':'Gee’s answer'
  organizeReply(turn,confidence,label)
  if(key==='urgent')turn.setAttribute('role','alert')
  appendReply(turn,!blocked&&known===key&&caption.parentNode?title:'',
   !blocked&&caption.parentNode&&!query?.follow?title:'')
  function recheck(){
   if(checkTurn(key,known,turn,refs)===result)return true
   confidence.replaceWith(geeFactChecker.meter('unavailable'))
   return false
  }
  if(!blocked&&query)ai.attach(turn,query,style,recheck,['private','unknown'].includes(key))
  else ai.stop()
  suggest(key==='urgent'?['urgent']:blocked?['practice','advisor']:next)
  reveal(turn)
  // A preview is not an answer. If the prepared guide starts closed,
  // measure preparation now and report it just once when first shown.
  const slow=performance.now()-start>=2000
  const reportReply=()=>countAnswer(turn,passed,missed,slow,result,audit)
  const reference=body.closest('details.local-reference')
  if(reference&&!reference.open){
   const reveal=()=>{
    if(!reference.open||!turn.isConnected)return
    reference.removeEventListener('toggle',reveal)
    void reportReply()
   }
   reference.addEventListener('toggle',reveal)
  }else if(!body.hidden)void reportReply()
 }

 page.addEventListener('input',activity)
 page.addEventListener('click',activity)
 field.oninput=()=>{
  edit++
  updateButton()
  const left=field.maxLength-field.value.length
  q('.draft-status').textContent=left>40?'':left?left+' characters remaining':'400 character limit reached.'
 }
 field.onkeydown=e=>{
  // Leave Shift+Enter for a new line and Enter during composition for the IME.
  if(e.key==='Enter'&&!e.shiftKey&&!e.altKey&&!e.isComposing&&e.keyCode!==229){
   e.preventDefault()
   if(!e.repeat)show()
  }
 }
 send.onclick=show
 q('.erase').onclick=()=>{reset();q('.chat-more summary')?.focus({preventScroll:true})}
 reset();activity()
}
