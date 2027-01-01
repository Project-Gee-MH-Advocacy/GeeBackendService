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

 function meter(level,kind='prepared'){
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
  line.append(el('span','fact-checker-label','Fact Checker confidence'),el('span','fact-checker-grade',rating))
  const track=el('span','fact-checker-track')
  if(high||moderate){
   track.setAttribute('role','meter')
   track.setAttribute('aria-label','Fact Checker confidence in source support')
   track.setAttribute('aria-valuemin','0')
   track.setAttribute('aria-valuemax','3')
   track.setAttribute('aria-valuenow',high?'3':'2')
   track.setAttribute('aria-valuetext',rating)
  }else track.setAttribute('aria-hidden','true')
  for(let i=0;i<3;i++)track.append(el('span','fact-checker-step'))
  header.append(line,track)
  let reason
  if(high)reason=kind==='generated'
   ?'Gee checked every claim against the cited sources and found support for each one. The wording may differ from the sources.'
   :'The reply matches the prepared wording. The Fact Checker found support for every checked claim in the listed sources.'
  else if(moderate)reason='The Fact Checker found support for the factual claims. The answer also includes a suggestion without a cited passage.'
  else if(level==='none')reason='There are no factual claims to score in this reply.'
  else if(level==='missing')reason='The source check returned no confidence rating.'
  else reason='The Fact Checker could not complete the evidence check for this answer.'
  if(high||moderate)reason+=' This checks source support. It can’t establish accuracy or how the information applies to you.'
  info.append(header,el('span','fact-checker-reason',reason))
  return info
 }
 return {prepared,generated,meter}
})()
