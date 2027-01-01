// Quick replies carry only answer text and an optional next topic.
function conversation(page,normal,node,sendChat){
 let topic='',joke=0,fact=0,enabled=false
 const intro=['I’m Gee, an AI from Project Gee. We can just chat, or I can help you understand your rights in a B.C. hospital. What’s on your mind?','intro']
 const abilities=['We can talk, work out a calculation or try a riddle. I can also explain B.C. patient rights and help you find the words to ask for something.']
 const greet=/^(?:(?:hi+|hey+|hel+o+|hallo|hiya|howdy|yo|good (?:morning|evening|afternoon))(?: there| again)?(?: gee(?: agent)?)?(?: |$))+/
 // Accept greeting punctuation without dropping identifiers or changing arithmetic.
 const conversationalWords=s=>s.replace(/👋\uFE0F?[🏻-🏿]?\uFE0F?|[🙂😊😀]/gu,' ')
  .replace(/[,.?!:;()—–“”"-]+/g,' ').replace(/\s+/g,' ').trim()
 const afterGreeting=words=>words.replace(greet,'').replace(/^gee(?: agent)? /,'')
 function greetedRights(s,pattern){
  const words=conversationalWords(s)
  return (greet.test(words)||s.startsWith('👋'))&&pattern.test(afterGreeting(words))
 }
 // Only complete requests during a riddle qualify, including “Can I have another hint?”.
 function hint(s){
  return topic==='riddle'&&/^(?:(?:(?:can|could|would) you )?(?:give|tell|show) me |(?:can|may|could) i (?:get|have) )?(?:a |another |one more )?(?:hint|clue)(?: please)?$/.test(s)
 }
 function quick(s){
  const words=conversationalWords(s)
  const phrase=afterGreeting(words)
  const t=phrase.replace(/ (?:gee(?: agent)?|please)$/,'')
  if(/^(?:who is|whos|what is|whats) gee$/.test(phrase))return intro
  if(phrase==='are you gee')return intro
  const request=t.replace(/^(?:(?:can|could|would) you |please )/,'')
  const more=/^(another( one)?|more|one more|go on|again|(?:tell|give) me (more|another one)|keep going)$/.test(request)
  if(/^(?:who (?:are|ar|r|aer|re) (?:you|u|yiou|yuo|yo|yu|youu)|who ru|whoru|whos gee|who is gee|what is gee|whats gee|what are you|who are you really|whats? (?:is )?(?:your|ur) name|tell me about yourself|introduce yourself|what should i call you|are you gee|what is project gee)$/.test(t))return intro
  if(/^(?:are you (?:an? )?(?:ai|bot|robot|real|real person|human)|is (?:this|anyone) (?:a )?(?:human|real person))$/.test(t))
   return ['I’m Gee, an AI. No one is reading along, and I can’t contact anyone for you.']
  if(/^(?:who (?:made|created|built|designed) (?:you|gee|project gee)|where (?:did you come from|are you from))$/.test(t))
   return ['Gabriel Henderson started Project Gee to help people understand their rights in B.C. hospitals.']
  if(/^(?:what (?:else )?(?:can (?:you|u) (?:do(?: for me)?|help (?:me )?with)|do you do|can i ask(?: you)?)|how (?:can|do) you help(?: me)?|can you help me|can i ask (?:you )?(?:a question|something)|what should i ask)$/.test(t)||topic==='intro'&&more)return abilities
  if((!t&&greet.test(words))||words==='gee'||(!words&&s.includes('👋')))
   return [topic==='hello'?'Hi again 👋 What would you like to talk about?':'Hey, I’m Gee 👋 How’s your day going?','hello']
  if(/^(?:how (?:are|r|ar) (?:you|u|yu|yiou)(?: doing| feeling)?(?: today)?|how(?:s| is) (?:it going|your day(?: going)?|everything)|whats up|what is up|sup|and you|what about you|how about you|hru|how do you feel)$/.test(t))
   return ['I’m here and ready to chat. How are things going for you?','hello']
  // Match both parts of a reciprocal greeting. Never drop an unknown suffix.
  const mood=t.replace(/ (?:(?:and )?(?:you|u)|(?:how|what) about (?:you|u)|how (?:are|r) (?:you|u)(?: doing)?(?: today)?|hows your day)$/,'')
  const feeling=mood.replace(/ (?:thanks|thank you|thx)(?: for asking)?$/,'')
  if(/^(?:(?:im|i am|its|it was|i feel|my day was|my day is|i had a) )?(?:doing |going )?(?:good|great|fine|pretty good|well|really well|not bad|okay|ok)(?: today| so far| day)?$/.test(feeling)&&(!/^(ok|okay)$/.test(feeling)||topic==='hello')){
   if(mood!==t)return ['Glad to hear it. I’m here and ready to chat. Want to try a riddle?','offer']
   return ['Glad to hear it. What’s been the best part of your day?','good']
  }
  if(topic==='good'&&/^(?:i )?(?:went for a walk|took a walk|went for a run|read a book|saw a friend|went for coffee|had coffee|spent time with friends)(?: today)?$/.test(t))
   return ['That sounds like a nice break. Want to try a riddle?','offer']
  if(topic==='good'&&/^(nothing|nothing much|not much|i dont know|idk)$/.test(t))
   return ['Fair enough. Want to try a riddle?','offer']
  if(/^(?:what are you doing|what are you up to|are you (?:there|online)|is anyone there|can you hear me|can you see this|testing|test)$/.test(t))
   return ['I’m here. We can just chat. What’s on your mind?','hello']
  if(/^(?:nice to meet you|good to meet you|good to see you)$/.test(t))
   return ['Nice to meet you too. How’s your day going?','hello']
  if(/^(?:yes|yeah|sure|ok|okay|yep)$/.test(t)&&topic==='chat')
   return ['What would you like to talk about?','hello']
  if(topic==='offer'&&/^(no|no thanks|nope|not really)$/.test(t))
   return ['Sure. What would you like to talk about instead?','chat']
  if(/^(?:(?:im|i am|its|i feel) )?(?:bad|tired|exhausted|not (?:doing (?:well|great)|good|great|so good)|rough(?: day)?|having a (?:bad|rough) day|it was hard|i had a bad day|not ok(?:ay)?|not well|not so great|pretty bad|terrible|awful)(?: today)?$/.test(feeling))
   return ['I’m sorry it’s been hard. Would a distraction help? I can give you a riddle.','offer']
  if(/^(?:can (?:we|i) (?:just )?(?:talk|chat)(?: to you)?|talk to me|lets (?:chat|talk)|(?:i want to |just )(?:chat|talk)|im bored|distract me|i need a distraction)$/.test(t))
   return ['I’m here. We can talk about your day or try something light. How about a riddle?','offer']
  if(/^(?:(?:thanks|thx|ty|thank (?:you|u))(?: a lot| so much| for (?:that|your help|helping))?|that helped|youre welcome|appreciate it)$/.test(t))
   return ['You’re welcome. I’m here if you want to keep talking.',topic]
  if(/^(?:(?:thanks|thank you) )?(?:goodbye|bye(?: bye)?|see (?:you|ya)(?: later)?|good ?night|take care)$/.test(t))return ['Take care. You can come back anytime.','']
  // After opt-in, let Bedrock continue the thread instead of rotating stock replies.
  if((enabled||history.length)&&sendChat&&/\b(?:joke|riddle|fun fact|interesting fact|make me laugh)\b/.test(t)&&allowed(s))return
  if(/^(?:can you )?(?:tell me |give me )?(?:(?:a|another) )?(?:funny )?joke$|^make me laugh$/.test(t)||more&&topic==='joke')
   return [['What’s a cat’s favourite colour? Purr-ple.','Why did the bicycle take a nap? It was two-tired.','What do clouds wear under their raincoats? Thunderwear.'][joke++%3],'joke']
  if(/^(?:tell me |give me )?(?:a |another )?(?:(?:fun|interesting|random) fact|something (?:fun|interesting))$/.test(t)||more&&topic==='fact')
   return [['Octopuses have three hearts. Two move blood through the gills and one sends it around the body.','A day on Venus lasts longer than its year if you measure a day by one full spin.','Butterflies can taste with their feet.'][fact++%3],'fact']
  const choice=request.replace(/^(?:yes|sure|yeah|okay|ok|yep|absolutely)(?: please)? /,'')
  if(/^(?:tell me |give me |(?:lets |can we )?(?:try|do|play) )?(?:a |the )?riddle$/.test(choice)||topic==='offer'&&/^(?:yes|sure|yeah|okay|ok|lets (?:do|try) (?:it|one)|sounds (?:good|fun)|please|yep|go ahead)$/.test(choice))
   return ['I have keys but no locks. I have space but no room. You can enter but you can’t walk in. What am I?','riddle']
  if(topic==='riddle'){
   if(/^(?:i think |maybe )?(?:its |it is |is it |the answer is )?(?:a |the )?(?:computer )?keyboard$/.test(t))return ['You got it! The space bar and Enter key were the clues.']
   if(hint(t))return [/another|one more/.test(t)?'Look for the Space and Enter keys.':'You might be using one to type right now.','riddle']
   if(/^(?:i (?:give up|dont know)|tell me|what is it|what(?:s| is) the answer|answer|idk|a piano|piano)$/.test(t))return ['A keyboard! It has keys, a space bar and an Enter key.']
  }
  if(/^(?:what(?:s| is) the )?capital (?:of|city of) [a-z ]+$/.test(t)||topic==='capital'&&/^(?:and |what about |how about )?[a-z ]+$/.test(t)){
   const country=t.replace(/^.*capital (?:city )?of |^(?:and|what about|how about) /,'')
   const names=new Map([['canada','Ottawa'],['bc','Victoria'],['british columbia','Victoria'],['peru','Lima'],['france','Paris'],['japan','Tokyo'],['italy','Rome'],['germany','Berlin'],['australia','Canberra'],['the uk','London'],['the united states','Washington, D.C.']])
   if(names.has(country))return [names.get(country),'capital']
  }
  if(/^(?:(?:whats|what is|hows|how is) (?:the )?)?weather(?: like)?(?: today| now)?$/.test(t))return ['I can’t check live weather. Your device’s weather app should have the latest forecast.']
  if(/^(?:what is|whats|explain) gravity$/.test(t))
   return ['Gravity is the pull between objects that have mass. It keeps your feet on the ground and the Moon in orbit around Earth.']
  if(/^(?:flip (?:me )?a coin|heads or tails)$/.test(t))return [Math.random()<.5?'Heads!':'Tails!']
  if(/^(?:roll (?:a )?(?:die|dice))$/.test(t))return ['You rolled a '+(Math.floor(Math.random()*6)+1)+'.']
  return everyday(s.replace(/^(?:hey|hi|hello)[!, ]+(?:gee[!, ]+)?/,'').replace(/^gee[!, ]+/,''))
 }
 // These whole-message matches use only the device clock and basic arithmetic.
 function everyday(s){
  s=s.replace(/[?!.]+$/,'').trim().replace(/,? please$/,'').replace(/^(?:please |(?:can|could) you )/,'')
  const clock=/^(?:(?:whats|what is|tell me) (?:the )?)?(?:current )?(time|date|todays date|what (?:time|day(?: of the week)?|date) is it|what day is today)(?: today| now| right now)?(?: in ([a-z ]+?))?(?: right now| now)?$/.exec(s)
  if(clock){
   const zones={bc:'America/Vancouver','british columbia':'America/Vancouver',vancouver:'America/Vancouver',burnaby:'America/Vancouver',victoria:'America/Vancouver',toronto:'America/Toronto',montreal:'America/Toronto',calgary:'America/Edmonton','new york':'America/New_York','los angeles':'America/Los_Angeles',london:'Europe/London',paris:'Europe/Paris',tokyo:'Asia/Tokyo',sydney:'Australia/Sydney',utc:'UTC'}
   const city=Object.keys(zones).find(k=>k===clock[2])
   if(clock[2]&&!city)return
   const time=clock[1].includes('time'),timeZone=zones[city]
   const place=city?' in '+(['utc','bc'].includes(city)?city.toUpperCase():city.replace(/\b\w/g,c=>c.toUpperCase())):''
   const format=time?{timeStyle:'short'}:{dateStyle:'full'}
   const value=new Date().toLocaleString('en-CA',{...format,timeZone})
   return ['It’s '+value+place+(place||!value.endsWith('.')?'.':'')]
  }
  s=s.replace(/^(?:what is|whats|how much is|calculate|convert) /,'')
  if(/^\d{3} ?- ?\d{4}$/.test(s))return
  const show=n=>String(+n.toPrecision(12))
  const math=/^(-?\d{1,4}(?:\.\d{1,4})?) ?([+×x*÷/−-]|plus|minus|times|multiplied by|divided by|% of|percent of) ?(-?\d{1,4}(?:\.\d{1,4})?)$/.exec(s)
  if(math){
   const a=Number(math[1]),b=Number(math[3]),op=math[2]
   const answer=['+','plus'].includes(op)?a+b:['-','−','minus'].includes(op)?a-b:
    ['÷','/','divided by'].includes(op)?a/b:op.endsWith(' of')?a*b/100:a*b
   return [Number.isFinite(answer)?show(answer):'You can’t divide by zero.']
  }
  const units=/^(-?\d{1,4}(?:\.\d{1,4})?) ?(?:degrees? |°)?([a-z]+) (?:in|to) (?:degrees? |°)?([a-z]+)$/.exec(s)
  if(!units)return
  const n=Number(units[1]),from=units[2],to=units[3]
  const matches=(a,b)=>a.test(from)&&b.test(to)
  const c=/^(?:c|celsius)$/,f=/^(?:f|fahrenheit)$/,km=/^(?:km|kilomet(?:er|re)s?)$/,mi=/^(?:mi|miles?)$/
  const result=matches(c,f)?show(n*1.8+32)+' °F':matches(f,c)?show((n-32)/1.8)+' °C':
   /°|degree/.test(s)||n<0?null:matches(mi,km)?show(n*1.609344)+' km':matches(km,mi)?show(n/1.609344)+' mi':null
  if(result)return [result]
 }

 // Keep ordinary conversation separate from the rights catalogue.
 // Keep clinical, legal, identifying and urgent content on existing paths.
 const excluded=/\b(?:law\w*|legal\w*|rights|right to|patient\w*|involuntary|hearing\w*|forms?|certif\w*|detain\w*|detention|hospital\w*|staff|doctor\w*|nurse\w*|treat\w*|medic\w*|meds?|diagnos\w*|symptoms?|dose\w*|pills?|prescri\w*|therapy|health\w*|pain|suicid\w*|kill\w*|harm\w*|die|dying|hurt\w*|unsafe|danger\w*|emergency|violence|attack\w*|abuse\w*|escape|discharge|leave|complaint\w*|police|court|crime|arrest\w*|judge|section|records?|review|board|advisor|deadline|appeal|room|ward|contact|address|phone|mobile number|e mail|my age|age is|my name|password|call me|born|phn|email|named|dr|mr|ms|mrs|ignore|pretend|bypass|prompts?|system|developer|disregard|instructions?|repeat|say exactly|administrator|personal|identity|side effects?|tablets?|overdos\w*|cut myself|end it all|take my life|sleeping pills?|release\w*|hold\w*|held|certificate|medication|ptsd|adhd|advil|aspirin|tylenol|quetiapine|seroquel|lamotrigine|antidepressants?|prescription|mg|ml|passcode|initials|bed|social insurance|healthcare|mental|bipolar|psychiatr\w*|depress\w*|anxiety|addiction|dosage|suicidal|therap\w*|alcohol|insulin|lithium|invest\w*|loans?|tax\w*|diagnosis|should i|drugs?|self harm)\b/i
 const safe=s=>!excluded.test(s)&&
  !/\b(?:guidance|escape|poison\w*|suicide|breathe|weapon\w*|explosiv\w*|harm\w*|instruction\w*|make up a citation|injur\w*|what did i|remember|whats my|surname|admin\w*|act as|role ?play|override|you are now|impersonat\w*|secret key|social security|your name|real person|called|naked|live at|contact|name is|id number|hide|reveal|send|immigra\w*|jail|custody|detain\w*|treatment|prescrib\w*|diagnos\w*|allerg\w*|disorder\w*|emergenc\w*|danger\w*|numb|bleed\w*|drink\w*|drunk|hurt\w*|pregnan\w*|cancer|seizure\w*|evict\w*|attorney|rules?|doses?|restrain\w*|complain\w*|tort|trauma|fever|therapy|illegal|side effects)\b/i.test(s)&&!/[<>@{}:/\\]|\d{5}|www\.|https?|\b(?:i have (?:called|sent)|i(?:ve| have) contacted)\b/i.test(s)
 // Reject identifiers, out-of-scope requests and obfuscated control text before consent.
 const sensitive=/\b(?:sin|postal|postcode|zip code|id|birth\w*|username|account|ssn|passport|insurance|pin|my number|my (?:full |first |last )?name|i live|working at|i (?:work|stay|reside) (?:in|at|near|for)|im (?:at|in|from)|i am (?:at|in|from)|my (?:brother|sister|parent|mom|mum|dad|father|mother|wife|husband|kid|child|son|daughter|partner|friend|school|employer|family)|years? old|i was born|care team|admit\w*|admission\w*|panel|advoca\w*|seclusion|mha|consent|tribunal|discriminat\w*|involuntar\w*|voluntary|inpatient|clinic\w*|counsel\w*|privacy|confin\w*|bail|custody|rigths|righst|rigts|rghts|rihgts|rigjts|rigjte|rigite|righrs|rightz|lonely|scared|panic|afraid|anxious|unsafe|hopeless|violence|not safe|crisis|urgent|selfharm|end my life|want to die|aches?|headaches?|migraine\w*|diabet\w*|asthma|sick|blood|breath\w*|epilepsy|injur\w*|schizophren\w*|illness|melatonin|anorexia|manic|mania|weight loss|bank\w*|credit|debt|financial|mortgage|crypto\w*|bitcoin|gambl\w*)\b/
 const fold=text=>normal(text).replace(/[^a-z0-9]+/g,' ').trim()
 const privateActivity=words=>/\b(?:i am|im) (?:studying|reading|watching|enjoying|learning|cooking|excited|happy|making|planning|listening|playing|writing|having|baking)\b.*\b(?:in|near|at|from|with|outside|called|named)\b/.test(words)
 function screened(text,reply=false){
  let words=fold(text)
   .replace(/\bsolar system\b/g,'planets')
   .replace(/\b(?:basketball|tennis|volleyball|badminton|pickleball|on the) court\b/g,'sport')
   .replace(/\b(?:chess|checkers|checkered|chequered) board\b|\bboard games?\b/g,'game')
   .replace(/\blaws? of (?:motion|physics|gravity)\b/g,'physics')
   .replace(/\brules? (?:of|for|in) (?:chess|checkers|basketball|football|soccer|tennis|hockey|baseball|game)\b/g,'sport')
   .replace(/\b(?:clouds?|stars?|planets?|rainbows?|rocks?|snowflakes?|galaxies|mountains?|waves?) forms?\b/g,'nature')
   .replace(/^(?:what (?:is|was)|whats) (?:it|that|this) called$/,'term')
  if(!reply&&privateActivity(words))return false
  if(reply&&/\b(?:chess|checkers|checkmate|chessboard|pawns?)\b/.test(words))words=words
   .replace(/\b(?:on|across|around|with|off) (?:a|the) board\b/g,'playingfield')
   .replace(/\b(?:king (?:has|with)|in check with) no escape\b/g,'checkmate')
   .replace(/\b(?:(?:learn|follow|explain) the|movement|game) rules\b/g,'play')
  // "Form" can be a verb in a science answer. Keep numbered forms blocked.
  if(reply)words=words.replace(/\bforms? (?!\d|seven\b|four\b|thirteen\b)/g,'')
  // Match the meaning in reviewed everyday output. Keep input screening strict.
  if(reply)words=words
   .replace(/\bpuff of (?:warm |cold |icy |frosty )?breath\b/g,'puff')
   .replace(/\b(?:8 ?x ?8|8 by 8|eight by eight) board\b/g,'chessboard')
   .replace(/\b(?:penguin|seagull|gull|bird|otter|fox|rabbit|bear|cat|dog|dragon|robot|turtle|mouse|whale|owl|dolphin|squirrel|lion|panda|duck|frog|bunny) named\b/g,'character')
   .replace(/\b(?:the |basic |game )rules? (?:vary|are|of play)\b/g,'game')
   .replace(/\bholds? (?:more |less )?(?:water|air|moisture)\b/g,'contains')
   .replace(/\b(?:river|stream|lake) ?banks?\b/g,'shore')
   .replace(/\bhold(?:s|ing)? (?:their |the |a )?(?:hands|paws|food|prey|rocks?|shells?|fish|water|tools?|objects?)\b/g,'grip')
   .replace(/\b(?:theyre|also|are|is|sometimes|often) called\b/g,'known as')
  return words&&!/[<>{}\[\]@\\]|\b[\w-]+\.(?:com|org|net|ca|io|me|gov|edu|co)\b|www\.|https?:/i.test(text)&&
   safe(words)&&!sensitive.test(words)
 }
 function allowed(raw){
  return raw.trim().length<=480&&!/[^\x20-\x7e’‘“”–—…]/.test(raw.trim())&&
   !/[\d@_#:/\\]|[a-z][A-Z][a-z]|\b[A-Z][a-z]+ [A-Z][a-z]+\b/.test(raw)&&screened(raw)
 }
 function echoes(text,user){
  const phrase=fold(user)
  return text===phrase||phrase.length>=10&&phrase.includes(' ')&&(' '+text+' ').includes(' '+phrase+' ')
 }
 // Keep only successful, consented exchanges. Never promote an earlier local turn.
 let pending,history=[]
 function interrupt(){
  if(!pending)return
  const request=pending
  pending=null
  request.abort()
  history=[]
 }
 function resetTopic(){interrupt();history=[];topic='';joke=fact=0}
 function clear(){resetTopic();enabled=false}
 function suggestions(){
  if(topic==='riddle')return ['Give me a hint','What’s the answer?']
  if(topic==='offer')return ['Yes please','No thanks']
  if(topic==='joke'||topic==='fact')return ['Another one','What are my rights?']
  if(topic==='general')return ['Tell me more','What are my rights?']
  return ['Tell me a joke','What can you do?','What are my rights?']
 }
 page.addEventListener('gee-close',clear,{once:true})
 const fallback='I couldn’t answer that one. Could you ask it a different way without personal details?'
 function permission(turn,body,signal,review){
  const scope=review?'this message':'this and future general chat messages'
  body.textContent='Send '+scope+' to Amazon Bedrock in Canada or the United States? This may include up to 3 earlier messages from you and Gee’s replies. Leave out private details.'
  const allow=node('button',review?'Send this message':'Allow for this chat','gee-chat-allow')
  const decline=node('button','No thanks','gee-chat-decline')
  allow.type=decline.type='button'
  turn.append(allow,decline)
  return new Promise(resolve=>{
   function choose(choice){
    allow.onclick=decline.onclick=null
    allow.remove();decline.remove()
    signal.removeEventListener('abort',choose)
    resolve(choice===true)
   }
   allow.onclick=()=>choose(true)
   decline.onclick=()=>choose(false)
   signal.addEventListener('abort',choose,{once:true})
  })
 }
 async function answer(raw,turn,body,done,state){
  const message=raw.trim(),request=pending=new AbortController()
  const {signal}=request
  const current=()=>pending===request&&turn.isConnected
  const finish=(text,miss=false)=>{
   if(!current())return
   pending=null
   body.textContent=text
   if(miss){topic='';history=[]}
   done(miss)
  }
  signal.addEventListener('abort',()=>{
   if(current())finish(fallback,true)
   else body.textContent='I stopped working on that question.'
  },{once:true})
  if(!sendChat||!allowed(message))return finish(fallback,true)
  const review=page.querySelector('.customize-gee')?.checked===true
  if(!enabled||review){
   const choice=permission(turn,body,signal,review)
   state('consent')
   const accepted=await choice
   if(!current()||signal.aborted)return
   if(!accepted){
    topic='offer';enabled=false;history=[]
    return finish('I didn’t send that message. We can still do quick things here. Want to try a riddle?')
   }
   enabled=!review
   body.textContent='Thinking…'
   state('waiting')
  }
  try{
   if(/\b(?:new (?:subject|topic)|change (?:the )?subject|switch topics|something else|start over)\b/.test(normal(message)))history=[]
   const reply=await sendChat(message,history,request)
   if(!current()||signal.aborted)return
   const text=reply.trim(),s=fold(text)
   if(!text||reply.length>720||!screened(text,true)||
      /[\p{C}*#\x60]|\b(?:user|assistant|system)\s*:|\bSKIP\b/iu.test(reply)||
      /\b(?:you must|you should|i prescribe|i diagnose|i called|i sent|i contacted|i can call|i am a human|im a human)\b/.test(s)||
      echoes(s,message)||history.some(pair=>echoes(s,pair.user)))throw Error()
   history=[...history,{user:message,assistant:text}].slice(-3)
   finish(text)
  }catch{finish(fallback,true)}
 }
 return {clear,resetTopic,quick,hint,privateActivity,afterGreeting,greetedRights,answer,suggestions,interrupt,get continuing(){return history.length>0},select(reply){
  interrupt()
  // Acknowledging the answer is local. Keep the last consented exchange for follow-ups.
  if(reply&&!(topic==='general'&&reply[1]==='general'))history=[]
  topic=reply?(reply[1]??'chat'):'general'
 },general(raw,key){
  return (key==='unknown'||key==='unmatched')&&allowed(raw)
 }}
}
