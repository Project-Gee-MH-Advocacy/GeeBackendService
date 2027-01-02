// Use approved topics only. Never pass a draft, message or transcript here.
const geeOpening=(()=>{
 const rights={
  time:'Waiting without a date can be hard. You want to know how long a stay can last.',
  certificates:'The form numbers are easy to mix up. You want to know what each certificate means.',
  applied:'Waiting for a hearing can be stressful. You want to know what happens after applying.',
  reason:'It makes sense to ask why you have to stay.',
  notice:'There’s a lot to take in. You want your rights explained in plain words.',
  sign:'It’s reasonable to pause before signing. You want to know if you have a choice.',
  advisor:'It can help to talk things through. You want to reach an independent rights advisor.',
  meeting:'Finding the right person can be tricky. You want to book a rights meeting.',
  leave:'It makes sense to ask how to get advice while on leave.',
  panel:'The rules can be confusing. You want to know how to ask for a hearing.',
  form:'Forms can be confusing. You want to know what Form 7 is for.',
  lawyer:'Cost can be a real worry. You want to find free legal help.',
  unavailable:'It’s hard to be left without help. You want another way to get support.',
  opinion:'It’s understandable to want another view. You’re asking about a second opinion.',
  care:'It can be hard to speak up. You want to ask about your treatment.',
  concern:'It makes sense to want your concern heard.',
  language:'Being understood matters. You want help with language.',
  practice:'Finding the words can be hard. You want something you can say aloud.'
 }
 rights.rights=rights.notice
 rights.hearing=rights.panel
 rights.complaint=rights.concern
 const practical={
  filing:'Paperwork can be confusing. You want to get Form 7 to the Board.',
  interpreter:'It’s important to follow the hearing. You want help finding an interpreter.',
  access:'Taking part matters. You want to know what help you can ask for.',
  support:'It can help to have someone there. You’re asking who can come with you.',
  disclosure:'It makes sense to want to see the evidence before the hearing.',
  witness:'Plans can change. You’re asking how a witness can take part from a distance.',
  delay:'It’s worth taking care here. You want to compare postponing and withdrawing.',
  reasons:'Waiting can be hard. You want to know when to expect a decision and reasons.',
  challenge:'It’s tough to disagree with a decision. You want to know how to challenge it.',
  clarify:'Decisions can be hard to read. You want an explanation or a correction.',
  advisor:'It makes sense to want help with forms in private.',
  lawyer:rights.lawyer,
  hospital:'Speaking up can be hard. You want to know where to raise a concern about care.',
  escalation:'It’s frustrating to feel unheard. You want to know what to send next.',
  doctor:'Speaking up can be hard. You want to raise a concern about a doctor.',
  nurse:'Speaking up can be hard. You want to raise a concern about a nurse.',
  chart:'It makes sense to want a copy of your records.',
  missing:'Gaps in a record can be confusing. You want to know what to do about them.'
 }
 const topics={
  'the written reasons for detention':'It can be unsettling to hear you have to stay. You want to know why.',
  'understanding the rights notice':rights.notice,
  'whether signing Form 13.1 is optional':rights.sign,
  'the first and second medical certificates':rights.certificates,
  'applications for review hearings':rights.panel,
  'delivering a review hearing request':practical.filing,
  'preparing after applying for a review hearing':rights.applied,
  'an interpreter at a review hearing':practical.interpreter,
  'booking rights advice and getting help from intake':rights.advisor,
  'booking rights advice on extended leave':rights.leave,
  'help finding a lawyer':'Finding legal help can feel daunting. You want to know where to start.',
  'copies of your records':practical.chart,
  'general patient rights':rights.notice
 }
 const follow={
  words:rights.practice,
  written:'It can be hard to put this in writing. You’d like a short note.',
  plain:'There’s a lot to take in. You’d like the short version.',
  clarify:'Let me try again. You’d like that explained another way.',
  more:'It’s fair to want more than the short answer. You’d like more detail.',
  refused:'Hearing no can be discouraging. You want to know what else you can try.',
  waiting:'Waiting for an answer is hard. You want to know how to follow up.',
  other:'One approach won’t suit everyone. You’d like another option.',
  how:'Getting started can be the hardest part. You want the first step.',
  next:'It helps to take this one step at a time. You want to know what comes next.'
 }
 function checked(labels,move){
  if(move&&Object.hasOwn(follow,move))return follow[move]
  if(labels.length===1&&Object.hasOwn(topics,labels[0]))return topics[labels[0]]
  if(labels.length>2)return 'That’s a lot to sort through. Let’s start with '+labels[0]+' and '+labels[1]+'.'
  return 'It makes sense to ask. You want to understand '+labels.join(' and ')+'.'
 }
 return {rights,practical,checked}
})()
