// Only published totals and reviewed test data belong on this page.
;(() => {
 const {review, load, date, library, feedback, hard, report, refreshTotals} = __GEE_STATS__
 const page = document.createElement('div')
 page.className = 'gs'
 document.title = 'Our Stats | Project Gee'
 const find = selector => page.querySelector(selector)
 const list = selector => Array.from(page.querySelectorAll(selector))
 const valid = n => Number.isSafeInteger(n) && n>=0
 const fmt = n => valid(n) ? n.toLocaleString('en-CA') : '—'
 const sum = a => a.every(valid) ? a.reduce((v,n)=>v+n,0) : null
 const pct = (m,n) => {
  if(!valid(m)||!valid(n)||!n||m>n)return '—'
  const value=100*m/n
  return value>0&&value<.1?'<0.1%':value>99.9&&value<100?'>99.9%':+value.toFixed(1)+'%'
 }
 const meter = (n,max) => max&&valid(n)&&n<=max?`<progress aria-hidden="true" max="${max}" value="${n}"></progress>`:''
 const group = (title,body,stat='') => `<details><summary>${title}${stat?'<small>'+stat+'</small>':''}</summary>${body}</details>`
 const table = rows => `<dl class="gs-list">${rows.map(([label,value,key])=>`<div${key?' data-measure="'+key+'"':''}><dt>${label}</dt><dd>${value}</dd></div>`).join('')}</dl>`
 const tile = (label,value,note='') => `<div><h3>${label}</h3><b>${value}</b><small>${note}</small></div>`
 const periods=['1 day','7 days','30 days']
 const degradationRateLabel='Response Degradation Rate'
 const buttons = (name,label,items) => `<div class="gs-switch" role="group" aria-label="${label}">
  ${items.map((text,i)=>`<button type="button" data-${name}="${i}" aria-pressed="false">${text}</button>`).join('')}</div>`
 const picked=(name,i)=>list('[data-'+name+']').forEach((b,j)=>b.setAttribute('aria-pressed',String(i===j)))
 const dial = value => `<svg viewBox="0 0 100 100" aria-hidden="true"><circle cx="50" cy="50" r="44"/>
  <circle cx="50" cy="50" r="44" pathLength="100" stroke-dasharray="${value} 100"/></svg>`
 const ring=(label,value,time)=>`<div><div class="gs-dial">${dial(value)}<strong>${value}</strong></div>
   <h3>${label}</h3><small>${time} UTC</small></div>`
 const difficult=sum(hard.topics.map(t=>t[3]))
 page.innerHTML = `
  <div class="gs-hero"><div class="gs-in">
   <div class="gs-jump"><a href="#chat-stats">Chat</a><a href="#website">Website</a><a href="#answers">Tests</a><a href="#definitions">Definitions</a></div>
  </div></div>
  <div class="gs-in gs-body">
   <section id="chat-stats" aria-labelledby="gs-chat">
    <div class="gs-title"><h2 id="gs-chat">Chat performance</h2>
     ${buttons('period','Chat and website period in UTC',periods)}</div>
    <div class="gs-stamp"><span role="status">Loading totals…</span><button type="button" hidden>Retry</button></div>
    <div class="gs-live"></div>
    <div class="gs-folds gs-checks"></div>
   </section>
   <section id="website" aria-labelledby="gs-web">
    <div class="gs-title"><h2 id="gs-web">Website activity</h2><span id="gs-window"></span></div>
    <div class="gs-traffic"></div>
    <div class="gs-folds gs-browser"></div>
    <div class="gs-web">
     <div><h3>Entry page loads · Both sites</h3><b id="gs-visits">—</b><small id="gs-status"></small></div>
     <div><h3>Source library</h3><div class="gs-library">
      <div><b>${library.entries}</b>entries</div><div><b>${library.assets}</b>source IDs</div><div><b>${library.links}</b>links</div></div>
      <a href="/rights/data-sources">Browse sources →</a></div>
    </div>
   </section>
   <section id="answers" aria-labelledby="gs-answers">
    <div class="gs-title"><h2 id="gs-answers">Answer tests</h2><span>${date}</span></div>
    <div class="gs-report">
     <div class="gs-rings">
      ${ring('Earlier test',difficult,hard.start)}
      ${ring('Retest',hard.passed,hard.retest)}
     </div>
     <div class="gs-gaps"><h3>100 harder questions</h3>
      <p>One incorrect answer. One withheld. Both passed on the retest.</p>
      <small>AI review of fictional cases. Your results may differ.</small>
     </div>
    </div>
    <details class="gs-topics">
     <summary>Earlier scores by topic</summary>
     <ul>${hard.topics.map(([topic,n,,ok])=>`<li><span>${topic}</span><span aria-hidden="true">${'<i></i>'.repeat(ok)}${'<i class="gap"></i>'.repeat(n-ok)}</span><b>${ok} / ${n}</b></li>`).join('')}</ul>
    </details>
   </section>
   <section id="original" aria-labelledby="gs-original">
    <h2 id="gs-original">Original 100 questions</h2>
    <div class="gs-pair">
     <div class="gs-score" role="status" aria-atomic="true"></div>
     <div class="gs-history">
      <h3>Compare test runs</h3>
      <div role="group" aria-label="Direct answers supported by their sources">
       ${review.map((r,i)=>`<button type="button" aria-pressed="false" data-test="${i}" aria-label="Test ${i+1}, ${r.name}, ${r.clean} out of 100 direct and supported">
        <span>Test ${i+1}</span>${meter(r.clean,100)}<strong>${r.clean}%</strong>
       </button>`).join('')}
      </div>
     </div>
    </div>
    <div class="gs-kpis"></div>
   </section>
   <section id="speed" aria-labelledby="gs-speed">
    <div class="gs-title"><h2 id="gs-speed">Speed tests</h2><span>6 simulated chats · 1 minute</span></div>
    ${buttons('load','Speed test, time in UTC',load.map(l=>l.time+' UTC <small>'+(l.place==='Mac'?'Mac':'AWS')+'</small>'))}
    <div class="gs-load" role="status" aria-atomic="true"></div>
   </section>
   <section id="definitions" aria-labelledby="gs-def">
    <h2 id="gs-def">How to read the numbers</h2>
    <div class="gs-folds">
     ${group(degradationRateLabel+' and check errors',`<p>This rate is the percentage of reported replies that took at least two seconds to prepare or had no matching topic. A reply that meets both conditions counts once.</p>
     <p>Check errors count automatic checks that stopped without a verdict. Both percentages use all reported replies.</p>
     <p>Chat totals combine ProjectGee.com and the founder’s site. Browser reports can arrive late, repeat or include automated traffic. Separate validation runs are excluded. Periods end at the time shown and include that partial UTC day. A dash means a measurement is missing or a rate can’t be calculated. Chat totals need at least five replies.</p>`)}
     ${group('Answers, claims and feedback',`<p>The average score measures four structural checks. A low score means two or fewer passed. A flag records the first mismatch. The pass rate uses only answers with a verdict. We hide it when reported totals disagree. Ungraded replies include checker errors.</p>
     <p>Each proposed answer can contain several claims. Claim support counts claims backed by sources out of all graded claims, including those in drafts held back. Source support alone can’t tell you whether an answer is correct or complete. Readers can send ratings or report a problem separately.</p>`)}
     ${group('Website activity and privacy',`<p>Page loads count ProjectGee.com, including reloads and reported restores. How Gee Works and Our Stats share a route. Entry page loads combine both sites over all time and refresh every five seconds. Neither count measures unique visitors. Checking the counter adds no visit.</p>
     <p>Browser reports cover participating page loads. A compact screen is at most 760 pixels wide. Automated traffic is estimated from browser signals. Each source ID and address counts once, even if several entries use it.</p>
     <p>These totals contain no conversations, visitor identifiers, logs or individual events. <a href="/rights/privacy">Privacy and page counts</a></p>`)}
     ${group('What changed in the harder test?',`<p>At ${hard.before} UTC, 8 of 100 passed, with ten service outages. After an update, ${difficult} passed. One reply misstated who could change leave conditions. Another missed a condition about transfers and warrants, so Gee withheld it. Both passed on the final run.</p><p>The topic chart marks a pass with a dot and a missed question with a square. A separate AI review checked directness and support against the sources.</p>`)}
    </div>
    <div class="gs-sub"><h3 id="gs-more"></h3><button type="button" class="gs-expand">Expand all</button></div>
    <div class="gs-folds gs-review"></div>
    <div class="gs-sub"><h3 id="gs-load-name"></h3></div>
    <div class="gs-folds gs-network"></div>
    <div class="gs-folds gs-feedback"></div>
   </section>
  </div>`
 const heading=document.createElement('h1')
 heading.textContent='Our Stats'
 find('.gs-hero .gs-in').prepend(heading)
 $('main').replaceChildren(page)

 // Only names from this dictionary and nonnegative integer values can enter the report.
 const labels={
  Answers:'Reported replies',Friction:'Degraded responses',SlowAnswer:'Slow replies',NoMatch:'No match',
  Confidence:'Mean checklist score',LowConfidence:'Low scores',AutoPass:'Passed',AutoWrongAnswer:'Flagged',
  AutoUngraded:'Ungraded',AutoCheckError:'Check errors',HighConfidenceMismatch:'Flagged with full marks',
  IntentMismatch:'Wrong topic',WordingMismatch:'Changed wording',SourceMismatch:'Source mismatch',
  ClaimAudits:'Drafts checked',ClaimsSupported:'Supported',ClaimsContradicted:'Contradicted',
  ClaimsUnsubstantiated:'Insufficient evidence',ClaimsMissingCondition:'Missing condition',
  ClaimsWrongNumber:'Wrong number',ClaimsInvalidEvidence:'Unverifiable source',
  ClaimAuditIncomplete:'Incomplete checks',NoFactualClaim:'No factual claim',ClaimRepliesPassed:'Drafts passed',
  ClaimRepliesBlocked:'Drafts blocked',ClaimsPresented:'Claims shown',ClaimRouteBlocked:'Wrong topic blocked',
  RatedAnswer:'Ratings',CorrectAnswer:'Rated correct',WrongAnswer:'Rated wrong',BugReports:'Problem reports',
  BugAnswer:'Answer',BugSource:'Source',BugInterface:'Website',BugOther:'Other'
 }
 const measures=(data,start,end,test=false)=>Object.keys(labels).slice(start,end).map(key=>
  [labels[key],key==='Confidence'?pct(data.Confidence,100*data.Answers):fmt(data[key]),test?key:''])
 const bar=(label,n,total)=>`<div class="gs-line"><span>${label}</span><b>${fmt(n)}</b>${meter(n,total)}</div>`
 const empty=message=>`<p class="gs-empty">${message}</p>`
 function chat(c){
  const box=find('.gs-live'),folds=find('.gs-checks')
  if(!c||!valid(c.Answers)||c.Answers<5){
   box.innerHTML=empty('No chat totals available for this period.')
   folds.replaceChildren()
   return
  }
  const n=c.Answers,slow=c.SlowAnswer,miss=c.NoMatch,f=c.Friction
  const ok=[slow,miss,f].every(valid)&&f>=Math.max(slow,miss)&&f<=Math.min(n,slow+miss)
  const claims=sum([c.ClaimsSupported,c.ClaimsContradicted,c.ClaimsUnsubstantiated,c.ClaimsMissingCondition,c.ClaimsWrongNumber,c.ClaimsInvalidEvidence])
  const graded=sum([c.AutoPass,c.AutoWrongAnswer])
  const checked=sum([graded,c.AutoUngraded])===n&&c.AutoWrongAnswer===sum([c.IntentMismatch,c.WordingMismatch,c.SourceMismatch])
  const ratio=(x,y)=>valid(x)&&valid(y)&&x<=y?fmt(x)+' / '+fmt(y):''
  box.innerHTML=`<div class="gs-report">
   <div class="gs-degraded">
    <div class="gs-dial">${ok?dial(100*f/n):''}<strong>${ok?pct(f,n):'—'}</strong></div>
    <div><h3>${degradationRateLabel}</h3><b>${ok?fmt(f)+' of ':''}${fmt(n)} replies</b><small>Slow or unmatched</small></div>
   </div>
   <div class="gs-grid">
    ${tile('Claims supported',pct(c.ClaimsSupported,claims),ratio(c.ClaimsSupported,claims))}
    ${tile('Slow replies',pct(slow,n),fmt(slow)+' at 2 s or more')}
    ${tile('No match',pct(miss,n),ratio(miss,n))}
    ${tile('Check errors',pct(c.AutoCheckError,n),ratio(c.AutoCheckError,n))}
   </div>
  </div>`
  fillGroups(folds,
   group('Answer checks',table([['Pass rate',checked?pct(c.AutoPass,graded):'—'],...measures(c,0,14)]),fmt(c.AutoPass)+' passed · '+fmt(c.AutoWrongAnswer)+' flagged')+
   group('Claims and evidence',table(measures(c,14,27)),fmt(c.ClaimsSupported)+' supported · '+fmt(c.ClaimRepliesBlocked)+' drafts blocked')+
   group('Ratings and reports',table(measures(c,27,35)),!valid(c.RatedAnswer)&&!valid(c.BugReports)?'No data':fmt(c.RatedAnswer)+' ratings · '+fmt(c.BugReports)+' reports'))
 }
 function website(w){
  const box=find('.gs-traffic'),folds=find('.gs-browser')
  const pages={entry:'Home',help:'Find an Advocate',guide:'Your Rights',story:'My Story',about:'Why G',sources:'Knowledge Base',privacy:'Privacy',how:'How Gee Works & Stats'}
  const values=Object.keys(pages).map(k=>[pages[k],w?.[k]]).sort((a,b)=>b[1]-a[1])
  const total=sum(values.map(v=>v[1]))
  if(total===null){
   box.innerHTML=empty('No website totals available for this period.')
   folds.replaceChildren()
   return
  }
  const by=(key,names)=>names.map((label,i)=>[label,fmt(w['traffic_'+key+i])])
  const timing=(label,key)=>{
   const n=w['speed_'+key+'slow'],t=w['speed_'+key+(['compact','wide'].includes(key)?'known':'')]
   return [label,valid(n)&&valid(t)&&n<=t?fmt(n)+' / '+fmt(t):'—']
  }
  box.innerHTML=`<div class="gs-pair">
   <div class="gs-pages"><h3>${fmt(total)} page loads</h3>
    ${values.map(([name,value])=>bar(name,value,total)).join('')}</div>
   <div class="gs-speed"><h3>Page speed</h3>
    <strong>${valid(w.speed_loadslow)&&valid(w.speed_load)?pct(w.speed_load-w.speed_loadslow,w.speed_load):'—'}</strong>
    <small>under 3 seconds · ${fmt(w.speed_load)} timed loads</small>
    ${table([timing('First byte ≥ 0.8 s','first'),timing('First paint ≥ 1.8 s','paint'),timing('Page ready ≥ 2 s','dom'),timing('Full load ≥ 3 s','load')])}</div>
  </div>`
  fillGroups(folds,
   group('Traffic sources',table([...by('src',['Unknown','Direct','Same origin','Same site','External','Founder’s site']),
    ['User action reported',fmt(w.traffic_activation)],['Entry requests',fmt(w.traffic_entrances)],['Marked automated',fmt(w.traffic_marked_entrances)]]))+
   group('Traffic by browser signal',table(by('tool',['No automation detected','Browser automation','Search crawlers','Link previews','Uptime checks','Request tools'])))+
   group('Devices and browser errors',table([['Browser reports',fmt(w.speed_reports)],['Compact',fmt(w.speed_compact)],timing('Compact ≥ 3 s','compact'),
    ['Wide',fmt(w.speed_wide)],timing('Wide ≥ 3 s','wide'),['Reloads',fmt(w.speed_reload)],['History navigations',fmt(w.speed_history)],['Restores',fmt(w.restores)],
    ['Script errors',fmt(w.speed_script)],['Resource errors',fmt(w.speed_resource)],['Promise errors',fmt(w.speed_promise)]])))
 }
 let snapshot=report,period=1,pending
 const stamp=find('.gs-stamp span'),retry=find('.gs-stamp button')
 function showPeriod(i){
  period=i
  picked('period',i)
  if(!snapshot)return
  const p=snapshot.periods[i]
  chat(p.chat)
  website(p.web)

  const time=new Date(snapshot.at*1000).toISOString()
  const dates=new Date(snapshot.at*1000).toLocaleDateString('en-GB',{timeZone:'UTC',day:'numeric',month:'short',year:'numeric'})
  find('#gs-window').textContent='ProjectGee.com · '+periods[i]+' · '+dates+' at '+time.slice(11,16)+' UTC'
  stamp.textContent='Both sites · Snapshot '+dates+' at '+time.slice(11,16)+' UTC'
 }
 list('[data-period]').forEach((button,i)=>button.onclick=()=>showPeriod(i))
 showPeriod(period)
 async function refresh(){
  if(pending||document.hidden)return
  pending=new AbortController()
  const timeout=setTimeout(()=>pending.abort(),12000)
  try{
   const r=await fetch('/statistics/summary',{credentials:'omit',mode:'same-origin',redirect:'error',cache:'no-store',referrerPolicy:'no-referrer',signal:pending.signal})
   if(!r.ok)throw Error()
   const data=await r.json()
   if(data?.version!==1||!valid(data.at)||data.at>1e11||data.at<snapshot?.at||data.periods?.length!==3||
    ![1,7,30].every((days,i)=>data.periods[i]?.days===days))throw Error()
   snapshot=data
   showPeriod(period)
   retry.hidden=true
  }catch{
   stamp.textContent=snapshot?stamp.textContent.replace('Snapshot','Last snapshot'):'Chat and website totals unavailable.'
   retry.hidden=false
  }finally{clearTimeout(timeout);pending=null}
 }
 if(refreshTotals&&location.protocol==='https:'&&['projectgee.com','www.projectgee.com'].includes(location.hostname)){
  retry.onclick=refresh
  addEventListener('online',refresh)
  document.addEventListener('visibilitychange',()=>{if(!snapshot||Date.now()-1000*snapshot.at>=300000)refresh()})
  setInterval(refresh,300000)
  refresh()
 }else if(!snapshot)stamp.textContent='Chat and website totals are available on ProjectGee.com.'
 function visits(){
  const n=count&&!count.parentNode.hidden?count.textContent:''
  const checked=count?.dataset.checked
  find('#gs-visits').textContent=n||'—'
  find('#gs-status').textContent=n?(checked?'Checked at '+checked:'Both sites · at page load'):
   location.protocol==='file:'?'Available on the live site':'Count unavailable'
 }
 visits()
 if(count)new MutationObserver(visits).observe(count,{childList:true,attributes:true,attributeFilter:['data-checked']})

 const more=find('.gs-expand')
 const panels=()=>list('.gs-review details')
 function updateMore(){
  more.textContent=panels().every(d=>d.open)?'Collapse all':'Expand all'
 }
 more.onclick=()=>{
  const open=panels().some(d=>!d.open)
  for(const d of panels())d.open=open
  updateMore()
 }
 find('.gs-review').addEventListener('toggle',updateMore,true)
 function fillGroups(box,content){
  const open=Array.from(box.children,d=>d.open)
  box.innerHTML=content
  open.forEach((v,i)=>{if(box.children[i])box.children[i].open=v})
 }

 function showTest(i){
  const r=review[i],n=r.receipts,a=r.automatic
  const [supported,contradicted,unknown,condition,wrong,invalid]=r.claims
  const results={
   Answers:n,Friction:r.friction,SlowAnswer:r.slow,NoMatch:r.unmatched,
   Confidence:sum(r.scores.map((count,j)=>count*j*25)),LowConfidence:sum(r.scores.slice(0,3)),
   AutoPass:a[1],AutoWrongAnswer:r.held,AutoUngraded:a[0]+a[5],AutoCheckError:r.errors,
   HighConfidenceMismatch:r.highFlags,IntentMismatch:a[2],WordingMismatch:a[3],SourceMismatch:a[4],
   ClaimAudits:n,ClaimsSupported:supported,ClaimsContradicted:contradicted,ClaimsUnsubstantiated:unknown,
   ClaimsMissingCondition:condition,ClaimsWrongNumber:wrong,ClaimsInvalidEvidence:invalid,
   ClaimAuditIncomplete:r.incomplete,NoFactualClaim:r.noClaim,ClaimRepliesPassed:a[1],
   ClaimRepliesBlocked:r.held,ClaimsPresented:r.presented,ClaimRouteBlocked:r.route
  }
  const id=`Test ${i+1} · ${r.name} · ${r.time} UTC`
  picked('test',i)
  find('.gs-score').innerHTML=`<small>${id}</small>
   <div class="gs-result">
    <div><div class="gs-number">${r.clean}<span> / ${n}</span></div><h3>Direct and supported</h3></div>
    <div class="gs-dots" aria-hidden="true">${Array.from({length:n},(_,j)=>r.gaps.includes(j+1)?'<i class="gs-miss"></i>':'<i></i>').join('')}</div>
   </div><small>${r.clean} passed · ${n-r.clean} fell short</small>`
  find('.gs-kpis').innerHTML=tile(degradationRateLabel,pct(r.friction,n),r.slow+' slow · '+r.unmatched+' unmatched')+
   tile('Source checks',r.ok+' / '+r.total,i?'Sentences':'Groups of claims')+
   tile('Median wait',r.median+' s','95% within '+r.p95+' s')
  find('#gs-more').textContent=id
  fillGroups(find('.gs-review'),
   group('Review results',table([
    ['Direct and supported',r.clean+' / '+n],['Direct',r.direct],['Partial',r.partial],['Unresolved',r.missed],
    ['Shown',r.shown],['Fully supported',r.backed+' / '+r.shown],['Evidence gaps',r.shown-r.backed],
    ['Median confirmation',r.median+' s'],['95th percentile',r.p95+' s']
   ]))+
   group('Replies and timing',table(measures(results,0,6,true)))+
   group('Automatic checks',table([['Checks completed',pct(a[1]+r.held,n)],['Pass rate',pct(a[1],a[1]+r.held)],...measures(results,6,14,true)]))+
   group('Source checks',table([['Claim support',pct(r.ok,r.total)],['Draft pass rate',pct(a[1],a[1]+r.held-r.route)],...measures(results,14,27,true)]))+
   group('How we tested',`<p>We cleared the chat between questions and repeated the same set in order. Test 1 checked groups of claims in prepared replies. Tests 2 to 5 used AI to write replies and check sentences. Confirmation time includes the network. The slow flag measures preparation only.</p>
    <p>A separate AI review assessed directness and source support. In Test 4 the automatic checker passed 242 sentences, but two answers went beyond their sources. Both passed review in Test 5. The dots mark passes and squares mark gaps.</p>`))
  updateMore()
 }
 list('[data-test]').forEach((b,i)=>b.onclick=()=>showTest(i))
 showTest(review.length-1)
 function showLoad(i){
  const s=load[i],ms=n=>n.toLocaleString('en-CA')+' ms'
  const bins=['Under 1 s','1–1.5 s','1.5–2 s','2–2.5 s','2.5 s or more']
  const name=s.place+' · '+s.time+' UTC'
  picked('load',i)
  find('.gs-load').innerHTML=`
   <div><small>${name}</small><div class="gs-number">${s.responses}</div><h3>Replies per minute</h3>
    <p>${s.cited} with citations · ${(s.p50all/1000).toFixed(2)} s median</p></div>
   <div>${s.bins.map((n,j)=>`<div class="gs-bin"><span>${bins[j]}</span>${meter(n,s.timed)}<b>${n}</b></div>`).join('')}</div>`
  find('#gs-load-name').textContent=name
  fillGroups(find('.gs-network'),
   group('Wait times and citations',table([
    ['Simultaneous chats',s.sessions],['Duration',s.seconds+' s'],['With citations',s.cited],['Other responses',s.other],['Records questions',s.records],
    ['Cited records answers',s.recordsCited],['Cited median',ms(s.median)],['Cited 95th percentile',ms(s.p95)],
    ['Average total',ms(s.mean)],['Inside the service',ms(s.gateway)],['Outside the service',ms(s.outside)]
   ]))+
   group('Requests and errors',table([
    ['Requests per minute',s.responses],['Request errors (4xx)',s.client],['Service errors (5xx)',s.server],
    ['Error rate',pct(s.client+s.server,s.responses)],['Timed responses',s.timed],['At least 1 second',s.slow],
    ...[50,95,99].map(p=>['P'+p,ms(s['p'+p+'all'])])
   ])+'<p>Six chats repeated ten questions. Each bar includes its lower limit. P95 means 95% arrived within that time. These runs used different builds and checked for citations only.</p>'))
 }
 list('[data-load]').forEach((b,i)=>b.onclick=()=>showLoad(i))
 showLoad(load.length-1)
 const {ratings,reports}=feedback
 find('.gs-feedback').innerHTML=group('Feedback button test · '+date,
  '<p>We tested each feedback option with fictional submissions.</p>'+table(measures({
   RatedAnswer:sum(ratings),CorrectAnswer:ratings[0],WrongAnswer:ratings[1],BugReports:sum(reports),
   BugAnswer:reports[0],BugSource:reports[1],BugInterface:reports[2],BugOther:reports[3]
  },27,35,true)))
})()
