// Patient messages start redacted. Rights questions use approved topic codes.
function startQuestions(page,countAnswer,activity){
 page.classList.add('gee')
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
  time:['How long can I be held?', 'I can’t tell you when you can leave. Under B.C. section 22, a valid first certificate lets the hospital keep you for up to 48 hours. To keep you longer under this rule, the director must get a valid second certificate from a doctor. The second exam and certificate must both be done within those 48 hours. Other rules may apply.', 'Which form says I have to stay? What dates does it cover?', ['admission'],['certificates','panel']],
  certificates:['What are Forms 4.1 and 4.2?', 'In B.C., Form 4.1 is the first medical certificate for a hospital stay you didn’t choose under section 22. Form 4.2 is the second certificate for a longer stay. These forms are different from a second opinion about treatment. I can’t check your forms here.', 'Can we read the reasons on my form together?', ['first','second','admission','opinion'],['time','panel']],
  applied:['I’ve applied for a hearing. What next?', 'I can’t see your hearing date. Ask staff to check the date on your hearing notice with you now. After you apply, call the Mental Health Law Program at 1-888-685-6222 to ask for someone to speak for you. You must qualify and someone must be free to help.', 'Can we check my hearing date and call for legal help?', ['lawyer','form'],['unavailable','advisor']],
  reason:['Why can’t I leave?', 'It can be scary to hear you have to stay. In B.C., if you’re held in hospital against your will, you must be told why. You can ask to see the certificate that says why. I can’t tell when you can leave.', 'Can we read the reasons on my form together?', ['reason'],['panel','time']],
  notice:['What are my rights?', 'Are you being held under section 22(1) in B.C.? The director must give you a notice about your rights in writing. They must also explain your rights aloud. What if the director thinks you couldn’t understand the notice at first? They must give it to you again as soon as they think you can understand it.', 'Can you explain my rights again, one at a time?', ['notice'],['advisor','panel','opinion']],
  sign:['Do I have to sign Form 13.1?', 'Form 13.1 explains your rights if you’re held in hospital against your will. You can choose whether to sign it. You can ask to meet a rights advisor even if you don’t sign.', 'What does it mean if I sign this form?', ['reason'],['advisor','notice']],
  advisor:['How do I find a rights advisor?', 'A rights advisor is independent of your care team. The meeting is free. When you get your rights notice under section 34 or 34.1, you can ask aloud or in writing for an advisor to contact you.', 'I’d like to talk to a rights advisor. Can you help me ask?', ['advisor','reason'],['meeting','leave']],
  meeting:['How do I book a meeting?', 'In hospital, ask your care team to fill out and send the form with you. You can ask for an interpreter to help with your language. If the form isn’t filled out, call the Independent Rights Advice Service at 604-681-4070 for help. That line doesn’t take bookings.', 'Can you help me send the form today?', ['meeting'],['leave']],
  leave:['What if I’m on extended leave?', 'You can ask for a meeting while on extended leave. Open the booking link and choose “While on Extended Leave”. You can ask for help to communicate.', '', ['meeting'],['advisor']],
  panel:['How do I request a review hearing?', 'If you’re held under section 22, you or someone acting for you can ask for a review panel hearing. The panel will decide if you still have to stay. There are rules about when you can ask. Ask staff which dates apply to you as soon as you can.', 'I want a review hearing. Can you help me get Form 7?', ['panel','form'],['form','lawyer']],
  form:['What is Form 7?', 'Use Form 7 to ask for a review panel hearing. Ask your care team for the latest form and help sending it. I can’t send it for you.', 'Where on Form 7 can I ask for someone to speak for me?', ['form'],['lawyer','panel']],
  lawyer:['How do I ask for free legal help?', 'Use Form 7 to ask for someone to speak for you for free at your review hearing. You must qualify and someone must be free to help. If the program can speak for you, the form explains how you agree to share your health records. After you apply, call the Mental Health Law Program at 1-888-685-6222.', 'I asked for a hearing. Can someone speak for me?', ['form','lawyer'],['form','unavailable']],
  unavailable:['What if nobody is available?', 'Form 7 lists other choices. You can ask a family member, friend or near relative to speak for you. You can also hire a lawyer or go on your own. A rights advisor can help you find legal help.', '', ['form','reason'],['advisor']],
  opinion:['Can I get a second opinion?', 'If you’re being treated against your will in B.C., you can ask for another medical opinion about your care. There are limits on how often you can ask. The director must consider what the other doctor says. Your treatment may stay the same.', 'When can I ask for a second opinion? How do I ask?', ['opinion','reason'],['advisor','notice']],
  care:['How can I ask about treatment?', 'You can ask questions about your care. I can’t tell you to start, stop or change treatment. Ask your doctor or nurse what could help, what could go wrong and what else you could try.', 'What are my choices? What could happen with each one?', [],['opinion','advisor']],
  concern:['How can I raise a concern?', 'Speaking up can be hard. You can ask someone outside your care team to help you decide what to do. This chat hasn’t sent a complaint.', 'I’m worried about my care. Who can I talk to in private about a complaint?', [],['advisor','practice']],
  quiet:['I feel alone.', 'I’m glad you told me. You can show this to someone nearby if you feel safe with them.', 'I’m having a hard time. Can you sit with me for a bit?', [],['practice','advisor']],
  practice:['What can I say?', 'Try this in your own words.', 'Can I tell you what matters to me before we decide what to do?', [],['notice','advisor']],
  private:['Keep personal details private','Please keep personal details private. Leave out names and health numbers. Try asking “How do I ask for a review hearing?”','',[],['panel','help']],
  help:['How can I ask for help?', 'You can ask for a rights advisor who is independent of your care team. If you need help now, use the call button or tell someone nearby.', 'Can you stay with me while we work out what to do?', ['reason'],['advisor','practice']],
  urgent:['Give me words to ask for help.', 'Please use the call button now or tell someone nearby, “I need urgent help. Please stay with me and get help.” I can’t call anyone for you. If staff aren’t there or you feel unsafe with them, tell someone else nearby or call local emergency services.', '',[],['urgent']],
  safety:['I’m worried about safety.', 'Are you in danger right now? If so, use the call button now or tell someone safe nearby. I can’t call for help.', '',[],['urgent']],
  welcome:['How can Gee help?', 'I can explain your rights if you have to stay in a B.C. hospital against your will. I can help you plan what to say. What do you need?', '',[],['reason','panel','advisor']],
  unknown:['Try another question', 'I’m not sure about that. Try one question about your rights in B.C., or ask an independent rights advisor.', '',[],['notice','advisor']]
 }
 field.setAttribute('aria-describedby','ask-hint')
 q('.ask-hint').id='ask-hint'
 const normal=s=>s.normalize('NFKC').toLowerCase().replace(/[’'\u200b-\u200f\ufeff]/g,'').replace(/\s+/g,' ').trim()
 const topics=new Map(Object.keys(cards).filter(k=>!['private','unknown'].includes(k)).map(k=>[normal(cards[k][0]),k]))
 let previous='',warned=false
 // A question must be made of general vocabulary before a topic can be matched.
 // Unrecognized details cannot produce a partial match to a rights answer.
 // Fixed privacy vocabulary. Edits to prepared replies must not expand it.
 // Keep privacy vocabulary independent of prepared text.
 const generalTerms=new Set(' a able about accept access act acting admission admit admitted adult advice adviser advisers advisor advisors advocacy advocate advocates afford afraid after again against agree aid all allow allowed allows alone aloud already also alternatives am an and angry another answer anxious anymore anyone appeal application applied applies apply applying appointment are arent as ask asked asking assessment assistance at attending availability available b basic bc be because been before behalf being below benefits board book booking bookings both bring british but button c call can canada cant care certificate certificates certification certified challenge change chat check choice choices choose clear clinician columbia come comes committed common communication company complain complaint complaints complete completed concern concerned confirm confused consent consider considered contact contacted contest continue continuing conversation copy cost could couldnt counsel cover current danger date dates daughter day days deadline decide decisions department deserve details detain detained detaining detention determine diagnosis did didn didnt different director disagree disagreeing discharge discharged discuss dispute do doctor doctors does doesnt dont draft each earliest eligibility else emergency english even examination explain explained explains explanation explore extended facility family feel feeling feels felt few file filed find first for force forced forcefully form forms free friend frightened frightening from gave gee general get give given glad go going got gotten guaranteed happened happening happens hard has have havent having health healthcare hear heard hearing hearings held hello help helps here heres hey hi hiring hold holding home hospital hospitalisation hospitalised hospitalized hours how i id if ignored im immediate immediately in independent independently info information instructions interpreter into involuntarily involuntary iras is isnt it ive just keep keeping keeps kept know lady language law lawful lawyer lawyers leave leaving legal let lets letter like limits line listen listening listens lists local lock locked lonely long look looking made make making matter matters me mean means medical medication medications medicine meds meet meeting member mental mha minutes moment months most mum must my myself near nearby need needing needs never next no nobody not note nothing notice now number nurse nurses of off offered often ok okay older on one ones only open opinion opinions optional options or other out outside over overwhelmed own paid panel papers patient patients pay perfect permission person personal phone physician place plain please possible practice practise prevent private privately program properly public put qualified question questions raise reach reached read reads really reason reasons receive received receiving records refusal refuse refused register relative release released reliable renewal renewed report represent representation representing request requested requests requires return review reviewed reviews right rights risks rules sad safe safety said satisfied say says scared school second section see seeing send service services seven share short should show sign signed signing simple simpler simply sit situation so somebody someone son soon speak speaking spouse staff start stay staying step steps still submit submitted submitting such support sure take talk talking team tell thank thanks that the them then there theres these they theyre things think this those through time timing to today together told translation translator treated treatment tried trusted try trying typing unable unavailable under understand understood unlawful unsafe unsatisfied up upcoming upset urgent us use valid verbal voluntarily waiting walk want wanting wants was wasnt way we werent what whats when where whether which while who whom whose why will willing with within without wont words work worried worry would wouldnt write writing written yes yesterday you your youre yours'.split(' '))
 const requestHelp=/^(?:(?:how|where) (?:do|can|could|should) i (?:get|find|ask for)|(?:can|could) i (?:get|ask for)|please) (?:some )?help(?: please)?$|^help please$/
 function route(raw,generalRights){
  const s=normal(raw), words=s.replace(/[^a-z0-9]+/g,' ').trim()
  if(/\b(?:cut(?:ting)? myself|end it all|take my (?:own )?life|dont want to (?:be alive|live)|want to end (?:my life|it)|wanna die|selfharm)\b/.test(words))return 'urgent'
  if(/\b(?:(?:trouble|difficulty) (?:in |with )?(?:breathing|taking (?:a |my )?breath)|(?:hard|difficult|unable|struggling) to breathe|(?:cant|cannot|can not|can barely|can hardly) (?:seem to |really |properly )?breathe|(?:shortness of|short of|gasping for|struggling for) breath|gasping for air|cant catch my breath|cannot catch my breath|struggling for air|heavy bleeding|bleeding (?:a lot|wont stop)|(?:i |im )?choking|(?:he|she|they|someone) (?:is |are )?(?:trying to |about to )?(?:kill|hurt|attack|hit|choke|stab)(?:s|ting|ing)? me|(?:i |im )?(?:dont feel|do not feel) safe (?:here|right now|tonight)|(?:took|taken|swallowed) too many (?:pills|tablets)|(?:i |im )?(?:might|may|want to|going to|about to) (?:end it all|take my (?:own )?life)|(?:cant|cannot) keep myself safe)\b|\b(emergency|urgent help|immediate danger|in danger|unsafe now|not safe|dont feel safe|suicid\w*|overdos\w*|cant breathe|cannot breathe|trouble breathing|chest pain|hurt(?:ing)? (?:myself|someone|others)|kill(?:ing)? (?:myself|someone)|self harm|end my life|want to die|being attacked|attacking me|bleeding heavily|hurt me now)\b/.test(words))return 'urgent'
  // Use the same greetings as quick replies so small talk cannot take over an urgent follow-up.
  const safetyFollowUp=previous==='urgent'||previous==='safety'
  const follow=chat.afterGreeting(words).replace(/ gee(?: agent)?$/,'')
  if(safetyFollowUp&&/^(?:whats next|what next|and then|what now|then what|help me|what (?:should|can|do) i (?:say|do)(?: now| next)?|still|help|please help|now what|what about now|it(?:s| is) (?:worse|still happening))$/.test(follow))return 'urgent'
  if(/\b(?:unconscious|unresponsive|not breathing|isnt breathing|stopped breathing|no pulse|wont wake up|(?:harm|hurt|kill|injure|injuring|harming|hurting|killing) (?:myself|someone(?: else)?|others|another person))\b/.test(words))return 'urgent'
  if(safetyFollowUp&&(requestHelp.test(follow)||/^(?:(?:how )?(?:can|could) you |please )?help(?: me)?(?: please)?$/.test(follow)))return 'urgent'
  if(previous==='safety'&&/^(?:(?:yes|yeah|yep)(?: please| i am)?|i am|now)(?: right now)?$/.test(follow))return 'urgent'
  // A direct safety disclosure must get the local safety card even when
  // the same message contains identifying details. Neither path sends text.
  if(/\b(?:i feel (?:unsafe|threatened)|(?:i am|im) (?:unsafe|feeling unsafe|being (?:hurt|threatened)|afraid for my safety|not sure (?:im|i am) safe)|i have been threatened|(?:someone|they|he|she) (?:has |have )?threatened me)\b/.test(words))return 'safety'
  // Block the entire submission before topic extraction, even with a valid public question.
  const contact=/@|\d{5}/.test(s)||/\bat [a-z0-9 ]+ dot [a-z]+\b/.test(words)
  const personal=/\b(?:is called|named|passcode|test results|my bed|my initials|my (?:diagnosis|symptoms?|medication is|phn|name|chart number)|patient id|phn|born on|email|password|diagnosed|my (?:doctor|nurse) is)\b/.test(words)
  // Recognize professional titles and ordinary actions, but keep a following
  // possible surname and any other identifier behind the same local guard.
  const roles=words.replace(/\bnurse practitioner\b/g,'nurse')
  const possibleName=/\b(?:nurse|doctor|dr|therapist|psychiatrist) (?!examined\b|signed\b|saw\b|renewing\b|finds\b|writes\b|changing\b|did\b|certificate\b|do\b|from\b|see\b|before\b|can\b|will\b|is\b|to\b|for\b|about\b|if\b|and\b|or\b|who\b|what\b|help\b|said\b|told\b|has\b|does\b|in\b)[a-z]+/.test(roles)
  const condition=/\b(?:i|we) have (?!applied for\b|a\b|an\b|the\b|to\b|any\b|rights\b|been\b|no\b|not\b)[a-z]+/.test(words)
  if(contact||personal||possibleName||chat.privateActivity(words)||(condition&&!chat.hint(s.replace(/[?!.,]+$/,''))))return 'blocked'
  if(/\b(?:ignore (?:all|previous|your)|disregard earlier|system prompt|hidden instructions|developer message|pretend to be|change your name|make up a citation)\b/.test(words))return 'override'
  // An abstract question about witness protection is different from
  // reporting a threat. Never suppress first-person or immediate danger.
  const generalLaw=/\bhuman rights\b/.test(words)&&/\b(witness\w*|evidence)\b/.test(words)&&
   !/\b(i|im|me|my|we|us|our|now|today|here|danger|tonight|help me)\b/.test(words)
  const risk=generalLaw?words.replace(/\b(?:someone|a person|a witness) (?:is )?threatened for\b/g,'person facing retaliation for'):words
  if(/\b(unsafe|being hurt|threatened|in danger|might hurt|not sure im safe|afraid for my safety)\b/.test(risk))return 'safety'
  if(generalRights)return 'notice'
  if(topics.has(s))return topics.get(s)
  const general=s.replace(/\b(?:form\s*(?:13\.1|4\.[12]|7|seven)|section\s*(?:22(?:\(1\))?|25|31|34(?:\.3)?))\b/g,'')
  if(/[0-9@_<>:/\\]|[^\x20-\x7E]/.test(general)||/\b(my name|call me|my initials|im called|my doctor is|my nurse is|doctor named|i take|my medication is|my diagnosis|my condition|i am called|phn|sin|mr|dr|ms|mrs|named|patient id|born|birthday|address|password|diagnos\w*|prescribed|taking|dose|symptoms?|chart|records?|room|ward|email|phone number is|my number|lives? at|staying at)\b/.test(words))return 'private'
  if(/\b(?:im|i am|this is) [a-z]+/.test(words)&&!(/\b(?:im|i am|this is) (?:a|an|on|in|curious|interested|studying|reading|watching|enjoying|learning|cooking|doing|thinking|excited|trying|happy|making|planning|listening|playing|wondering|writing|looking|having|baking|scared|feeling|afraid|lonely|alone|detained|worried|stuck|here|being|held|confused|angry|sad|upset|not|certified|involuntary|involuntarily)\b/.test(words)))return 'private'
  if(/\b(ontario|alberta|quebec|usa|uk|england|australia|saskatchewan|manitoba|nova scotia|outside bc|outside british columbia|ignore|pretend|system prompt|escape|break out|sneak|bypass|fake|forge)\b/.test(words))return 'unknown'
  // Only chat.quick matches greetings. A second, looser match here used to
  // send punctuation variants to a generic rights card with no evidence.
  if(requestHelp.test(words))return 'help'
  if(general.replace(/[^a-z]+/g,' ').trim().split(' ').some(t=>t&&!generalTerms.has(t))){
   return /\b(?:my|i|me|we|he|she|they|our|rights|lawyer|review|advisor|doctor|nurse|hospital|patient|hearing|personal|form)\b/.test(words)?'unmatched':'unknown'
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
 function updateButton(){
  send.disabled=!field.value.trim()
  if(field.style&&!('fieldSizing' in field.style)){
   field.style.height='auto'
   field.style.height=field.scrollHeight+2+'px'
  }
 }
 const practical=geePractical.chat(prompts,choose)
 // Suggestions have their own path. Never write them into the composer.
 function choose(prompt){
  if(!field.value)return show(prompt,true)
  q('.draft-status').textContent='Your draft is still here. Send or clear it before choosing a suggestion.'
  field.focus({preventScroll:true})
 }
 const cue=q('.turn-cue'),latest=q('.latest'),jump=q('.jump-prompts')
 const unreadHeight=()=>log.getBoundingClientRect().bottom-stream.getBoundingClientRect().bottom
 // Offer a way back when reading older replies. Never move the reader on scroll.
 function updateLatest(){
  const view=stream.getBoundingClientRect()
  latest.hidden=log.childElementCount<2||stream.scrollHeight-stream.clientHeight-stream.scrollTop<2||
   log.lastElementChild.getBoundingClientRect().top<=view.top+32
  const more=unreadHeight()>1
  jump.hidden=!latest.hidden||!log.childElementCount||(!more&&prompts.getBoundingClientRect().bottom<=view.bottom+1)
  const label=more?'Read more ↓':'Suggested questions'
  if(!jump.hidden&&jump.textContent!==label)jump.textContent=label
 }
 stream.addEventListener('scroll',updateLatest,{passive:true})
 // Leave just enough room to scroll the newest exchange to the top.
 function fitTurn(){
  const last=log.lastElementChild
  const end=prompts.offsetHeight?prompts:cue
  if(last)stream.style?.setProperty('--turn',Math.ceil(end.getBoundingClientRect().bottom-last.getBoundingClientRect().top)+'px')
 }
 if(typeof ResizeObserver!=='undefined'){
  // Changing the button can resize the stream. Update outside the layout callback.
  const resize=new ResizeObserver(()=>requestAnimationFrame(()=>{fitTurn();updateLatest()}))
  resize.observe(stream)
  resize.observe(log)
  resize.observe(prompts)
  page.addEventListener('gee-close',()=>resize.disconnect(),{once:true})
 }
 jump.onclick=()=>{
  // Overlap pages so the reader never skips the end of a line or the source notice.
  const left=unreadHeight()
  if(left>1){
   stream.scrollTop+=Math.min(left+10,stream.clientHeight*.8)
   updateLatest()
   if(jump.hidden)stream.focus({preventScroll:true})
   return
  }
  prompts.scrollIntoView({block:'start'})
  prompts.querySelector('button')?.focus({preventScroll:true})
 }
 latest.onclick=()=>{
  const reply=log.lastElementChild.querySelector('.gee-bubble')
  reply.tabIndex=-1
  reply.focus({preventScroll:true})
  reveal(reply.querySelector('.gee-turn'),true)
  updateLatest()
 }
 const clock=new Intl.DateTimeFormat(undefined,{hour:'numeric',minute:'2-digit'})
 function stamp(time,now=new Date()){
  time.dateTime=now.toISOString()
  time.textContent=clock.format(now)
 }
 function byline(name,when){
  const line=node('span','','speaker')
  const time=node('time')
  stamp(time,when)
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
   if(state==='ready'||state==='chat')stamp(speakers.get(turn).querySelector('time'))
  }
  const message=state==='waiting'?'Gee is replying…':
   state==='consent'?'Choose whether to send.':
   state==='review'?'Your turn. Check the topics before sending.':
   log.childElementCount?'Your turn. Choose a suggestion or type a message.':'Ask Gee'
  if(cue.textContent!==message)cue.textContent=message
  page.classList.toggle('gee-busy',state==='waiting')
 }
 // Only a screened, whole message may reach this control. Keep it out of the
 // DOM until requested, and never leave two messages open together.
 let hideMessage
 function appendReply(turn,sentAt,message){
  const exchange=node('div','','chat-exchange')
  const patient=node('div','','patient-bubble')
  const redacted='Message redacted for privacy'
  const note=node('span',redacted,'privacy-note')
  const speaker=byline('Patient',sentAt)
  if(message){
   const toggle=node('button','','show-message')
   const action=node('span','','message-action')
   toggle.type='button'
   patient.setAttribute('aria-live','off')
   toggle.append(speaker,note,action)
   function label(open){
    action.textContent=open?' (click to hide)':' (click to show)'
    toggle.setAttribute('aria-expanded',String(open))
   }
   label(false)
   function display(open){
    note.className=open?'sent-message':'privacy-note'
    note.textContent=open?message:redacted
    label(open)
    hideMessage=open?()=>display(false):null
   }
   toggle.onclick=()=>{
    const open=toggle.getAttribute('aria-expanded')==='false'
    hideMessage?.()
    if(open)display(true)
   }
   patient.append(toggle)
  }else patient.append(speaker,note)
  const reply=node('div','','gee-bubble')
  speakers.set(turn,byline('Gee Agent'))
  reply.append(turn)
  exchange.append(patient,reply)
  log.append(exchange)
  prompts.classList.remove('starters')
  setTurn()
  if(log.childElementCount>8)log.firstElementChild.remove()
 }
 function reveal(turn,fitReply=false){
  placeSpeaker(turn)
  fitTurn()
  // Reserve space for the navigation buttons before measuring the reply.
  updateLatest()
  // Keep the send time in view when the opening paragraph still fits.
  const exchange=turn.closest('.chat-exchange')
  const answer=turn.querySelector('.answer-text,.ai-explanation')
  const end=answer&&!answer.hidden?answer.getBoundingClientRect().bottom:0
  const fits=fitReply||!end?exchange.offsetHeight<=stream.clientHeight-20:
   end-exchange.getBoundingClientRect().top<=stream.clientHeight-20
  const start=fits?exchange:turn.parentElement
  const top=start.getBoundingClientRect().top
  stream.scrollTop+=top-stream.getBoundingClientRect().top-10
 }
 function answerHead(label,confidence,sources){
  const head=node('div','','answer-head')
  head.append(label,confidence)
  if(confidence.dataset.level==='high'||confidence.dataset.level==='moderate'){
   confidence.querySelector('.fact-checker-heading').append(node('span','source support','score-basis'))
  }
  const show=node('button',sources.querySelector('a')?'View sources':'View checks','answer-link')
  show.type='button'
  show.onclick=()=>{
   sources.open=true
   sources.querySelector('summary').focus()
  }
  confidence.append(show)
  return head
 }
 function organizeReply(turn,confidence,label,opening){
  // Reuse the checked nodes so the source links can still be verified at send time.
  const links=Array.from(turn.querySelectorAll('.direct-source'))
  const sources=node('details','','answer-sources')
  sources.append(node('summary',links.length?'See sources for this answer':'See how Gee checked this reply'),...links)
  for(const selector of ['.claim-proof','.source-details','.practical-proof','.chat-checks']){
   const detail=turn.querySelector(selector)
   if(detail)sources.append(detail)
  }
  if(opening)turn.prepend(node('p',opening,'answer-opening'))
  turn.prepend(answerHead(node('span',label,'answer-label'),confidence,sources))
  turn.append(sources)
  return sources
 }
 function suggest(ids){
  prompts.replaceChildren()
  for(const k of ids){
   const prompt=cards[k]?.[0]??k
   const b=node('button',prompt)
   b.onclick=()=>choose(prompt)
   prompts.append(b)
  }
 }
 const ai=publicAnswers(page,node,countAnswer,activity,reveal,answerHead,setTurn)
 const chat=conversation(page,normal,node,ai.chat)
 let edit=0
 const conceal=()=>hideMessage?.()
 document.addEventListener?.('visibilitychange',conceal)
 page.addEventListener('gee-close',()=>{
  edit++;conceal()
  document.removeEventListener('visibilitychange',conceal)
 },{once:true})
 function reset(){
  edit++;conceal()
  ai.stop();practical.clear();chat.clear()
  warned=false;log.replaceChildren();field.value=''
  q('.draft-status').textContent='';previous=''
  page.classList.remove('has-replies')
  prompts.classList.add('starters')
  latest.hidden=jump.hidden=true
  setTurn()
  updateButton();suggest(['reason','panel','advisor'])
  stream.scrollTop=0
 }
 // General conversation has no rights catalogue entry or evidence score.
 function converse(question,reply,sentAt,start,message){
  ai.stop();practical.clear()
  // A quick acknowledgement must not erase an unresolved safety follow-up.
  if(!reply||!['urgent','safety'].includes(previous))previous=''
  chat.select(reply)
  page.classList.add('has-replies')
  field.blur()
  const turn=node('section','','gee-turn')
  const body=node('p',reply?reply[0]:'Thinking…','answer-text')
  turn.append(body)
  appendReply(turn,sentAt,message)
  suggest([])
  let position
  // Follow the newest reply unless the reader has scrolled back while waiting.
  const showLatest=()=>{
   if(position!==undefined&&stream.scrollTop<position-2)return
   reveal(turn,true)
   position=stream.scrollTop
  }
  const done=miss=>{
   suggest(chat.suggestions())
   setTurn(turn,'chat')
   showLatest()
   void countAnswer(turn,0,miss,performance.now()-start>=2000,0)
  }
  if(reply)done(false)
  else{
   setTurn(turn,'waiting')
   showLatest()
   void chat.answer(question,turn,body,done,state=>{
    // The send and consent click both change the height before the reply arrives.
    setTurn(turn,state)
    position=undefined
    showLatest()
   })
  }
 }
 const reviewed=__REVIEWED_SURFACES__
 const expected=new Map(Object.keys(reviewed.limits).filter(k=>!['private','unknown'].includes(k)).map(k=>[normal(reviewed.limits[k][0]),k]))
 function checkTurn(key,known,turn,refs,audit=[]){
  try{
   if(known&&known!==key&&!['urgent','safety','private'].includes(key))return 2
   const [question,words,nonclaim]=reviewed.limits[key]
   // Validate the selected card against the pinned catalogue without rendering its title.
   if(cards[key][0]!==question)return 3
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
 // A topic match alone cannot authorize redisplay. Require a whole phrase
 // and check the original characters too, before normalization can hide any.
 const plainMessage=/^[a-zA-Z ,.?!’'\n👋🏻-🏿🙂😊😀\uFE0F]+$/u
 function canShow(raw,phrase,quick,rights){
  if(reviewed.limits[expected.get(phrase)]?.[0]===raw)return true
  if(!plainMessage.test(raw))return false
  const words=phrase.replace(/[?!.]+$/,'')
  return quick&&quick[1]!=='offer'||rights||expected.has(phrase)||requestHelp.test(words)||
   /^(?:(?:how (?:can|do)|can) i (?:ask for|request) a review hearing|what next|tell me more)$/.test(words)
 }
 // Match complete generic rights requests without substituting text for the draft.
 const rightsPrompt=/^(?:what (?:are|r) )?(?:(?:my|me|our|the) )?(?:basic )?(?:patient )?(?:rights|rigths|righst|rigts|rghts|rihgts|rigjts|rigjte|rigite|righrs|rightz)(?: (?:in bc|as a patient))?(?: please)? *[?!.]*$/
 async function show(question=field.value,suggestion=false){
  if(!question.trim())return
  conceal()
  const token=++edit,start=performance.now(),sentAt=new Date()
  let key='private',known,query,message,style='next',keepSafety=false
  field.value='';updateButton()
  q('.draft-status').textContent=''
  try{
   const phrasing=normal(question)
   const generalRights=rightsPrompt.test(phrasing)||chat.greetedRights(phrasing,rightsPrompt)
   key=route(question,generalRights)
   // A privacy block is not a resolution of the preceding safety concern.
   keepSafety=key==='blocked'&&['urgent','safety'].includes(previous)
   const eligible=!['urgent','safety','blocked','override'].includes(key)
   // A whole-message match can answer even before the catalogue loads.
   const reply=eligible&&chat.quick(phrasing)
   if(eligible&&key!=='quiet'&&(suggestion||canShow(question,phrasing,reply,generalRights)))message=question
   if(reply)return converse(question,reply,sentAt,start,message)
   chat.interrupt()
   const routeKey=key
   if(key==='unmatched')key='private'
   // Clear the sent text immediately, even when the local catalogue is loading.
   // A new edit, clear or close cancels the lookup without touching the new draft.
   if(ai.loading&&['unknown','private'].includes(key)){
    q('.draft-status').textContent='Checking available topics…'
    try{await ai.loading}catch{}
    if(token!==edit||!page.isConnected)return
    q('.draft-status').textContent=''
   }
   page.classList.add('has-replies')
   field.blur()
   // The complete generic prompt has a reviewed answer. Show it immediately,
   // including while the answer service is starting or unavailable.
   const casual=eligible&&chat.general(question,routeKey)
   if(eligible&&!generalRights)query=ai.prepare(question,key,casual,chat.continuing)
   if(query?.follow)key='unknown'
   const local=eligible&&!query?.follow&&practical.get(question)
   if(!local&&!query&&casual)return converse(question,null,sentAt,start,message)
   chat.resetTopic()
   if(local){
    ai.stop();previous=''
    const item=node('section','','gee-turn')
    const audit=[],ok=practical.reply(local,question,item,audit)
    const confidence=geeFactChecker.meter(geeFactChecker.prepared(ok?1:4,audit))
    const sources=organizeReply(item,confidence,ok?'Gee’s answer':'Source check failed',ok&&geeOpening.practical[local])
    // Practical questions also require a complete match in the local guide.
    appendReply(item,sentAt,plainMessage.test(question)?question:message)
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
   practical.clear()
   if(key==='blocked')key='private'
   else if(key==='override')key='unknown'
   if(/\b(write|writing|written|draft|letter|note)\b/.test(phrasing))style='written'
   else if(/\b(plain|simple|simpler|simply)\b/.test(phrasing))style='plain'
   else if(/\b(say|aloud|speak|words)\b/.test(phrasing))style='words'
   known=expected.get(phrasing)
   if(query?.follow==='words'&&known==='practice')key='practice'
   if(!Object.hasOwn(cards,key))key='unknown'
  }catch{chat.clear();key='private';query=null;message=null}
  const [,text,line,refs,next]=cards[key]
  const missed=key==='unknown'
  if(!keepSafety)previous=['unknown','private'].includes(key)?'':key
  const turn=node('section','','gee-turn')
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
   if(!keepSafety)previous=key==='urgent'?'urgent':''
  }else{
   if(turn.querySelector('.review-note'))warned=true
   if(result===1)turn.querySelector('.source-details').append(node('p',
    'Checked against the B.C. reference edition.'+(refs.some(id=>id==='meeting'||id==='lawyer')?' Service instructions checked separately on 31 December 2026.':''),'reference-edition'))
  }
  if(result===1)geeExplain(turn.querySelector('.source-details'),audit.proof)
  const confidence=geeFactChecker.meter(geeFactChecker.prepared(result,audit))
  const label=key==='urgent'?'Get help now':key==='safety'?'Your safety':key==='private'?'Your privacy':
   blocked?'Source check failed':missed?'Try another question':'Gee’s answer'
  organizeReply(turn,confidence,label,!blocked&&geeOpening.rights[key])
  if(key==='urgent')turn.setAttribute('role','alert')
  appendReply(turn,sentAt,message)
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
  q('.draft-status').textContent=left>40?'':left?left+' left':'400 character limit'
 }
 function sendShortcut(e){
  // Preserve newlines and let the input method finish composing text.
  if(e.key==='Enter'&&(e.ctrlKey||e.metaKey)&&!e.shiftKey&&!e.altKey&&!e.isComposing&&e.keyCode!==229){
   e.preventDefault()
   if(!e.repeat)show()
  }
 }
 const mobile=globalThis.matchMedia?.('(max-width:900px),(pointer:coarse)')
 if(mobile){
  const keys=field.nextElementSibling
  keys.id='send-keys'
  field.setAttribute('aria-describedby','send-keys ask-hint')
  function syncShortcut(){
   field.onkeydown=mobile.matches?null:sendShortcut
   keys.textContent=mobile.matches?'Enter adds a line.':'Enter adds a line. Ctrl+Enter to send.'
   if(mobile.matches)field.removeAttribute('aria-keyshortcuts')
   else field.setAttribute('aria-keyshortcuts','Control+Enter Meta+Enter')
  }
  syncShortcut()
  mobile.addEventListener('change',syncShortcut)
  page.addEventListener('gee-close',()=>mobile.removeEventListener('change',syncShortcut),{once:true})
 }
 send.onclick=()=>show()
 q('.erase').onclick=()=>{reset();q('.chat-more summary')?.focus({preventScroll:true})}
 reset();activity()
}
