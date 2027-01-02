// Grounding in the checked evidence, independent of structural metrics and ratings.
// No model-supplied scores, stored questions, identifiers or extra requests.
const geeFactChecker=(()=>{
 function prepared(verdict,audit){
  if(verdict===0)return 'none'
  if(verdict!==1||!audit.length||audit.some(code=>code!==1))return 'unavailable'
  if(audit.proof&&audit.proof.length!==audit.length)return 'unavailable'
  return 'high'
 }

 // Match the service rule only after the normal claim and citation checks.
 function generated(segments,proof){
  if(!segments.length||!proof.length)return 'unavailable'
  const covered=segments.every((_,i)=>proof.some(([n,,q])=>n===i+1&&q.trim()))
  return covered?'high':'moderate'
 }

 function meter(level,kind='prepared',proof=[],sentences=[]){
  const el=(tag,name,text='')=>{
   const e=document.createElement(tag)
   e.className=name
   e.textContent=text
   return e
  }
  const high=level==='high',moderate=level==='moderate'
  const rating=high?'High':moderate?'Moderate':'Not scored'
  const info=el('details','fact-checker-confidence')
  info.dataset.level=level
  const header=el('summary','fact-checker-heading')
  const line=el('span','fact-checker-line')
  line.append(el('span','fact-checker-label','Answer Quality'),el('span','fact-checker-grade',rating))
  const track=el('span','fact-checker-track')
  if(high||moderate){
   track.setAttribute('role','meter')
   track.setAttribute('aria-label','Answer Quality')
   track.setAttribute('aria-valuemin','0')
   track.setAttribute('aria-valuemax','3')
   track.setAttribute('aria-valuenow',high?'3':'2')
   track.setAttribute('aria-valuetext',rating)
  }else track.setAttribute('aria-hidden','true')
  for(let i=0;i<3;i++)track.append(el('span','fact-checker-step'))
  header.append(line,track)
  let reason
  if(high)reason=kind==='generated'
   ?'Gee checked every claim and found support for each one.'
   :'This reply matches the guide. The sources support each checked claim.'
  else if(moderate){
   const missing=sentences.flatMap((_,i)=>proof.some(([n])=>n===i+1)?[]:[i+1])
   if(!proof.length)reason='This reply offers suggested wording. It has no direct citation.'
   else if(!missing.length)reason='The answer uses different wording from the cited sources.'
   else reason=(missing.length===1?'Sentence '+missing[0]+' is':'Sentences '+missing.join(', ')+' are')+' suggested wording without a direct citation.'
  }
  else if(level==='none')reason='This reply has no facts to check.'
  else if(level==='missing')reason='The source check gave no score.'
  else reason='Gee could not finish checking the sources.'
  if(high||moderate)reason='This score shows how well the sources support the answer. '+reason+' The answer can still be wrong or may not fit your situation.'
  info.append(header,el('span','fact-checker-reason',reason))
  return info
 }
 function sourceSummary(hasLinks){
  const summary=document.createElement('summary')
  if(hasLinks){
   summary.textContent='📖'
   summary.title='See sources for this answer'
   summary.setAttribute('aria-label',summary.title)
  }else summary.textContent='See how Gee checked this reply'
  return summary
 }
 return {prepared,generated,meter,sourceSummary}
})()
