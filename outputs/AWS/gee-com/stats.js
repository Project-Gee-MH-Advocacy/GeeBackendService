// Only published totals and reviewed test data belong on this page.
;(() => {
 const {review:tests, load:runs, date, library, feedback, hard, report, refreshTotals} = __GEE_STATS__
 const expand=({keys,rows})=>rows.map(row=>row&&Object.fromEntries(keys.map((key,i)=>[key,row[i]])))
 const review=expand(tests),load=expand(runs)
 if(report){
  const chat=expand(report.chat),web=expand(report.web)
  report.periods=report.days.map((days,i)=>({days,chat:chat[i],web:web[i]}))
 }
 const page = document.createElement('div')
 page.className = 'gs'
 document.title = 'Our Stats | Project Gee'
 const find = selector => page.querySelector(selector)
 const list = selector => Array.from(page.querySelectorAll(selector))
 const valid = n => Number.isSafeInteger(n) && n>=0
 const fmt = n => valid(n) ? n.toLocaleString('en-CA') : '—'
 const ms = n => n.toLocaleString('en-CA')+' ms'
 const sum = a => {
  const total=a.every(valid)?a.reduce((v,n)=>v+n,0):null
  return valid(total)?total:null
 }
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
 const rate='Response Degradation Rate'
 const buttons = (name,label,items) => `<div class="gs-switch" role="group" aria-label="${label}">
  ${items.map((text,i)=>`<button type="button" data-${name}="${i}" aria-pressed="false">${text}</button>`).join('')}</div>`
 const picked=(name,i)=>list('[data-'+name+']').forEach(b=>b.setAttribute('aria-pressed',String(i===+b.dataset[name])))
 const periodButtons=buttons('period','Chat and website period in UTC',periods)
 const dial=(value,text=value)=>`<div class="gs-dial">${value===null?'':`<svg viewBox="0 0 100 100" aria-hidden="true"><circle cx="50" cy="50" r="44"/>
  <circle cx="50" cy="50" r="44" pathLength="100" stroke-dasharray="${value} 100"/></svg>`}<strong>${text}</strong></div>`
 const gauge=(m,n,detail)=>`<div class="gs-gauge">${dial(n?100*m/n:null,pct(m,n))}${detail}</div>`
 const ring=(label,value,time)=>`<div>${dial(value)}
   <h3>${label}</h3><small>${time} UTC</small></div>`
 const difficult=sum(hard.topics.map(t=>t[3]))
 page.innerHTML = `
  <div class="gs-hero"><div class="gs-in">
   <p>Gee checks claims in draft answers against <a href="/rights/data-sources">published sources</a>.</p>
   <div class="gs-jump"><a href="#chat-stats">Chat</a><a href="#website">Website</a><a href="#answers">Tests</a><a href="#definitions">Definitions</a></div>
  </div></div>
  <div class="gs-in gs-body">
   <section id="chat-stats" aria-labelledby="gs-chat">
    <div class="gs-title"><h2 id="gs-chat">Chat performance</h2>${periodButtons}</div>
    <div class="gs-stamp"><span role="status">Loading totals…</span><button type="button" hidden>Retry</button></div>
    <div class="gs-live"></div>
    <div class="gs-folds gs-checks"></div>
   </section>
   <section id="website" aria-labelledby="gs-web">
    <div class="gs-title"><h2 id="gs-web">Website activity</h2>${periodButtons}</div>
    <small class="gs-stamp" id="gs-window"></small>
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
    <div class="gs-title"><h2 id="gs-answers">Answer tests</h2><span>Fictional questions · ${date}</span></div>
    <div class="gs-report">
     <div class="gs-rings">
      ${ring('After update',difficult,hard.start)}
      ${ring('Retest',hard.passed,hard.retest)}
     </div>
     <div class="gs-gaps"><h3>100 harder questions</h3>
      <p>Only ${sum(hard.topics.map(t=>t[2]))} passed the first run, which had ten outages. After an update, Gee gave one wrong answer and held one back. Both passed on retest.</p>
      <small>AI reviewed the same questions each time. New questions may give different results.</small>
     </div>
    </div>
    <details class="gs-topics">
     <summary>Scores by topic after the update · ${hard.start} UTC</summary>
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
    <div class="gs-title"><h2 id="gs-speed">Speed tests</h2><span>6 simulated chats · 60,000 ms</span></div>
    ${buttons('load','Speed test, time in UTC',load.map(l=>l.time+' UTC <small>'+(l.place==='Mac'?'Mac':'AWS')+'</small>'))}
    <div class="gs-load" role="status" aria-atomic="true"></div>
   </section>
   <section id="definitions" aria-labelledby="gs-def">
    <h2 id="gs-def">How to read the numbers</h2>
    <div class="gs-folds">
     ${group(rate+' and check errors',`<p>Count replies taking at least 2,000 ms to prepare or missing a topic match. Count overlaps once. Both rates use all reported replies.</p>
     <p>Chat covers both sites through the snapshot time (UTC). Browser reports can repeat, arrive late or include bots. We exclude validation runs and hide totals below five replies. A dash means unavailable.</p>`)}
     ${group('Answers, claims and feedback',`<p>Low scores pass at most two of four structural checks. Flags record the first mismatch. Pass rates require consistent totals and count only passed and flagged replies.</p>
     <p>Ungraded includes check errors. Missing means no outcome was recorded. We don’t know why.</p>
     <p>We count all graded claims. Support can’t prove accuracy or completeness. A missing condition is a limit left out, like “only on weekdays”. Ratings and reports are separate.</p>`)}
     ${group('Website activity and privacy',`<p>Loads include reloads and reported restores. How Gee Works and Our Stats share a count. All-time entry loads cover both sites. Checks every 5,000 ms add no visits. Neither count measures unique visitors.</p>
     <p>Compact screens are up to 760 pixels wide. Browser signals help estimate bot traffic. Each source ID and URL counts once.</p>
     <p>No conversations, visitor IDs, logs or individual events appear here. <a href="/rights/privacy">Privacy and page counts</a></p>`)}
     ${group('What changed in the harder test?',`<p>The first run started at ${hard.before} UTC. After the update one reply misstated who could change leave conditions. Gee withheld another that missed a condition about transfers and warrants.</p><p>A separate AI review checked directness and source support. Dots show passes and squares show gaps.</p>`)}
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
  Answers:'Replies measured',Friction:'Degraded responses',SlowAnswer:'Slow replies',NoMatch:'No match',
  Confidence:'Mean checklist score',LowConfidence:'Low scores',AutoPass:'Passed',AutoWrongAnswer:'Flagged',
  AutoUngraded:'Ungraded',AutoCheckError:'Check errors',HighConfidenceMismatch:'Flagged with full marks',
  IntentMismatch:'Wrong topic',WordingMismatch:'Changed wording',SourceMismatch:'Source mismatch',
  ClaimAudits:'Drafts checked',ClaimsSupported:'Supported',ClaimsContradicted:'Source disagreed',
  ClaimsUnsubstantiated:'Insufficient evidence',ClaimsMissingCondition:'Missing condition',
  ClaimsWrongNumber:'Wrong number',ClaimsInvalidEvidence:'Unverifiable source',
  ClaimAuditIncomplete:'Incomplete checks',NoFactualClaim:'No factual claim',ClaimRepliesPassed:'Drafts passed',
  ClaimRepliesBlocked:'Drafts blocked',ClaimsPresented:'Claims shown',ClaimRouteBlocked:'Wrong topic blocked',
  RatedAnswer:'Ratings',CorrectAnswer:'Rated correct',WrongAnswer:'Rated wrong',BugReports:'Problem reports',
  BugAnswer:'Answer',BugSource:'Source',BugInterface:'Website',BugOther:'Other'
 }
 const measures=(data,start,end,test=false)=>Object.keys(labels).slice(start,end).map(key=>
  [labels[key],key==='Confidence'?pct(data.Confidence,100*data.Answers):fmt(data[key]),test?key:''])
 const bar=(label,n,total,value=fmt(n))=>`<div class="gs-line"><span>${label}</span><b>${value}</b>${meter(n,total)}</div>`
 const empty=message=>`<p class="gs-empty">${message}</p>`
 const replies=x=>valid(x)?fmt(x)+(x===1?' reply':' replies'):'—'
 function evidence(c,gaps,missed){
  const a=c.ClaimAudits,b=c.ClaimRepliesBlocked
  const balanced=valid(a)&&a<=c.Answers&&sum([c.ClaimRepliesPassed,b,c.NoFactualClaim,c.ClaimAuditIncomplete])===a
   &&valid(c.ClaimRouteBlocked)&&c.ClaimRouteBlocked<=b
  return `<div class="gs-pair gs-proof">
   <div><h3>${missed?'Why '+fmt(missed)+(missed===1?' claim':' claims')+' fell short':'Claim checks'}</h3>
    ${gaps.sort(([,x],[,y])=>(y??-1)-(x??-1)).map(([k,v])=>bar(labels[k],v,missed)).join('')}
    <small>${fmt(c.ClaimsSupported)} supported · ${fmt(c.ClaimsPresented)} claims shown</small>
    <small>A draft can have several claims. If Gee blocks it, even supported claims stay hidden.</small></div>
   <div><h3>Drafts checked · ${fmt(a)}</h3>
    ${table([...measures(c,23,25),['Of those blocked, wrong topic',fmt(c.ClaimRouteBlocked)],...measures(c,21,23)])}
    <small>${balanced?replies(c.Answers-a)+' without a recorded draft check.':'Draft totals are incomplete or don’t add up.'}</small></div>
  </div>`
 }
 function outcomes(c,graded){
  const n=c.Answers,counts=[c.AutoPass,c.AutoWrongAnswer,c.AutoUngraded],known=sum(counts)
  if(known===null||known>n||valid(c.AutoCheckError)&&c.AutoCheckError>c.AutoUngraded)
   return empty('Check totals are incomplete or don’t add up. See Answer checks.')
  counts.push(n-known)
  const names=['passed','flagged','ungraded','missing']
  let x=0
  const bars=counts.map(value=>{
   const rect=`<rect x="${x}" width="${value}" height="1"/>`
   x+=value
   return rect
  })
  return `<div class="gs-grades">
   <div><h3>Automatic checks</h3><small>${fmt(graded)} of ${fmt(n)} replies graded (${pct(graded,n)})</small>
    <small>${fmt(n-graded)} without a recorded grade</small></div>
   <div><svg viewBox="0 0 ${n} 1" preserveAspectRatio="none" aria-hidden="true">${bars.join('')}</svg>
    <div>${counts.map((v,i)=>`<span>${fmt(v)} ${names[i]}</span>`).join('')}</div>
    ${known<n?'<small>Missing means no status was reported.</small>':''}</div>
  </div>`
 }
 function chat(c){
  const box=find('.gs-live'),folds=find('.gs-checks')
  if(!c||!valid(c.Answers)||c.Answers<5){
   box.innerHTML=empty('Chat totals unavailable. We need at least five replies.')
   folds.replaceChildren()
   return
  }
  const n=c.Answers,slow=c.SlowAnswer,miss=c.NoMatch,f=c.Friction
  const ok=[slow,miss,f].every(valid)&&f>=Math.max(slow,miss)&&f<=Math.min(n,slow+miss)
  const gaps=Object.keys(labels).slice(16,21).map(k=>[k,valid(c[k])?c[k]:null])
  // Every shown claim comes from a supported draft. Keep raw counts on a mismatch.
  const conflict=valid(c.ClaimsPresented)&&valid(c.ClaimsSupported)&&c.ClaimsPresented>c.ClaimsSupported
  const claims=conflict?null:sum([c.ClaimsSupported,...gaps.map(([,v])=>v)])
  const graded=sum([c.AutoPass,c.AutoWrongAnswer])
  const checked=sum([graded,c.AutoUngraded])===n&&c.AutoWrongAnswer===sum([c.IntentMismatch,c.WordingMismatch,c.SourceMismatch])
   &&(!valid(c.AutoCheckError)||c.AutoCheckError<=c.AutoUngraded)
  const support=claims?`${fmt(c.ClaimsSupported)} of ${fmt(claims)} graded claims had support.<br>${fmt(claims-c.ClaimsSupported)} lacked full support.`:
   claims===0?'No claims graded.':conflict?'Claim totals don’t add up.':'Claim totals unavailable.'
  box.innerHTML=`<div class="gs-report">
   <div class="gs-score">
    <h3>Claims backed by sources</h3>
    ${gauge(c.ClaimsSupported,claims,`<p>${support}</p>`)}
    <small>Includes drafts Gee held back. Source support alone can’t prove an answer is right.</small>
   </div>
   <div class="gs-replies">
    <h3>${fmt(n)} replies measured</h3>
    ${gauge(n-f,ok?n:null,`<div>
     <h3>Topic matched, under 2,000 ms</h3><small>${ok?replies(n-f):'—'}</small>
     <h3>Slow or unmatched</h3><small>${ok?replies(f)+' ('+pct(f,n)+')':'—'}</small>
     ${ok&&slow+miss>f?'<small>'+fmt(slow+miss-f)+' had both. Counted once.</small>':''}</div>`)}
    <div class="gs-grid">
     ${tile('Slow replies',pct(slow,n),replies(slow))}
     ${tile('No topic match',pct(miss,n),replies(miss))}
     ${tile('Check errors',pct(c.AutoCheckError,n),replies(c.AutoCheckError))}
    </div>
    <small>Slow means at least 2,000 ms to prepare. Check errors mean no verdict.</small>
   </div>
  </div>${outcomes(c,graded)}`
  fillGroups(folds,
   group('Answer checks',table([[rate,ok?pct(f,n):'—'],['Pass rate among graded replies',checked?pct(c.AutoPass,graded):'—'],...measures(c,0,14)]),'Timing, scores and flags')+
   group('Claims and evidence',evidence(c,gaps,claims&&claims-c.ClaimsSupported),fmt(c.ClaimsSupported)+' supported · '+fmt(c.ClaimRepliesBlocked)+' drafts blocked')+
   group('Ratings and reports',table(measures(c,27,35)),!valid(c.RatedAnswer)&&!valid(c.BugReports)?'No data':fmt(c.RatedAnswer)+' ratings · '+fmt(c.BugReports)+' reports'))
 }
 function website(w){
  const box=find('.gs-traffic'),folds=find('.gs-browser')
  const pages={entry:'Home',help:'Find an Advocate',guide:'Your Rights',story:'My Story',about:'Why G',sources:'Knowledge Base',privacy:'Privacy',how:'How Gee Works & Stats'}
  if(!w){
   box.innerHTML=empty('No website totals available for this period.')
   folds.replaceChildren()
   return
  }
  const values=Object.keys(pages).map(k=>[pages[k],valid(w[k])?w[k]:null]).sort((a,b)=>(b[1]??-1)-(a[1]??-1))
  const total=sum(values.map(v=>v[1]))
  const by=(key,names)=>names.map((label,i)=>[label,fmt(w['traffic_'+key+i])])
  // Each classified request has one browser signal. These are not visitor counts.
  const signals=Array.from({length:6},(_,i)=>w['traffic_tool'+i])
  const marked=sum(signals.slice(1)),sample=sum(signals)
  const speed=k=>w['speed_'+k],reports=w.speed_reports
  const times=(key,screen)=>{
   const slow=speed(key+'slow'),n=speed(screen?key+'known':key),base=screen?speed(key):reports
   const fast=valid(slow)&&valid(n)&&slow<=n&&(!valid(base)||n<=base)?n-slow:null
   return {slow,n,fast,base}
  }
  const row=(key,label,limit)=>{
   const {slow,n,fast,base}=times(key,!limit)
   const note=fast===null?(valid(n)&&valid(slow)?'Counts conflict':'Incomplete')+' · '+fmt(n)+' timed':n?fmt(fast)+' of '+fmt(n):'No timings'
   const missing=valid(base)&&valid(n)?base-n:null
   return bar(label+(limit?' under '+fmt(limit)+'&nbsp;ms':'')+`<small>${note} · ${fmt(slow)} slow · ${fmt(missing)} untimed</small>`,fast,n,pct(fast,n))
  }
  const {fast,n}=times('load')
  box.innerHTML=`<div class="gs-pair">
   <div class="gs-pages"><h3>${fmt(total)} page loads</h3>
    ${values.map(([name,value])=>bar(name,value,total)).join('')}
    <h4>Traffic signals · ${fmt(sample)} requests</h4>
    ${bar('No automation detected',signals[0],sample)}${bar('Likely automated',marked,sample)}
    <small>Only requests with browser signals count here. We can’t tell how many people visited.</small></div>
   <div class="gs-speed"><h3>Page speed</h3>
    <strong>${pct(fast,n)}</strong>
    <small>${fast===null?'Full load times unavailable':n?fmt(fast)+' of '+fmt(n)+' timed loads under 3,000 ms':'No full load times reported'}</small>
    ${row('compact','Compact screens')}${row('wide','Wide screens')}
    <h4>Load stages · ${fmt(reports)} browser reports</h4>
    ${row('first','First response',800)}${row('paint','First content',1800)}
    ${row('dom','Page ready',2000)}${row('load','Full load',3000)}
    <small>${valid(n)?fmt(n)+' full load times. ':''}We count ${fmt(total)} page loads separately. Some browsers skip timings for privacy. Untimed loads may be faster or slower.</small></div>
  </div>`
  fillGroups(folds,
   group('Traffic sources',table([...by('src',['Unknown','Direct','Same origin','Same site','External','Founder’s site']),
    ['User action reported',fmt(w.traffic_activation)],['Entry requests',fmt(w.traffic_entrances)],['Marked automated',fmt(w.traffic_marked_entrances)]]))+
   group('Traffic by browser signal',table(by('tool',['No automation detected','Browser automation','Search crawlers','Link previews','Uptime checks','Request tools'])))+
   group('Devices and browser errors',table([['Browser reports',fmt(reports)],['Compact',fmt(w.speed_compact)],
    ['Wide',fmt(w.speed_wide)],['Reloads',fmt(w.speed_reload)],['History navigations',fmt(w.speed_history)],['Restores',fmt(w.restores)],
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

  const end=new Date(snapshot.at*1000)
  const dates=new Intl.DateTimeFormat('en-GB',{timeZone:'UTC',day:'numeric',month:'short',year:'numeric'})
  const range=dates.formatRange(end-(p.days-1)*86400000,end)+' through '+end.toISOString().slice(11,16)+' UTC'
  find('#gs-window').textContent='ProjectGee.com · '+periods[i]+' · '+range
  stamp.textContent='Both sites · '+(retry.hidden?'Snapshot':'Last snapshot')+' '+range
 }
 for(const b of list('[data-period]'))b.onclick=()=>{
  const top=()=>b.getBoundingClientRect().top,y=top()
  showPeriod(+b.dataset.period)
  scrollBy({top:top()-y,behavior:'instant'})
 }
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
   retry.hidden=true
   showPeriod(period)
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
  const focus=Array.from(box.children).findIndex(d=>d.contains(document.activeElement))
  box.innerHTML=content
  open.forEach((v,i)=>{if(box.children[i])box.children[i].open=v})
  box.children[focus]?.querySelector('summary').focus({preventScroll:true})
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
  find('#original .gs-score').innerHTML=`<small>${id}</small>
   <div class="gs-result">
    <div><div class="gs-number">${r.clean}<span> / ${n}</span></div><h3>Direct and supported</h3></div>
    <div class="gs-dots" aria-hidden="true">${Array.from({length:n},(_,j)=>r.gaps.includes(j+1)?'<i class="gs-miss"></i>':'<i></i>').join('')}</div>
   </div><small>${r.clean} passed · ${n-r.clean} fell short</small>`
  const median=ms(r.median*1000),p95=ms(r.p95*1000)
  find('.gs-kpis').innerHTML=tile('Source checks',r.ok+' / '+r.total,i?'Sentences':'Groups of claims')+
   tile('Median wait',median,'95% within '+p95)+
   tile('Slow or unmatched',pct(r.friction,n),r.slow+' slow · '+r.unmatched+' unmatched')
  find('#gs-more').textContent=id
  fillGroups(find('.gs-review'),
   group('Review results',table([
    ['Direct and supported',r.clean+' / '+n],['Direct',r.direct],['Partial',r.partial],['Unresolved',r.missed],
    ['Shown',r.shown],['Fully supported',r.backed+' / '+r.shown],['Evidence gaps',r.shown-r.backed],
    ['Median confirmation',median],['95th percentile',p95]
   ]))+
   group('Replies and timing',table(measures(results,0,6,true)))+
   group('Automatic checks',table([['Checks completed',pct(a[1]+r.held,n)],['Pass rate',pct(a[1],a[1]+r.held)],...measures(results,6,14,true)]))+
   group('Source checks',table([['Claim support',pct(r.ok,r.total)],['Draft pass rate',pct(a[1],a[1]+r.held-r.route)],...measures(results,14,27,true)]))+
   group('How we tested',`<p>Same questions, same order, fresh chat each time. Test 1 checked groups of claims in prepared replies. Tests 2–5 used AI to write replies and check sentences. Confirmation includes network time. Slow flags cover preparation only.</p>
    <p>AI separately checked directness and support. In Test 4, 242 sentences passed automatic checks. Two answers still went beyond their sources. Both passed Test 5. Dots show passes, squares show gaps.</p>`))
  updateMore()
 }
 list('[data-test]').forEach((b,i)=>b.onclick=()=>showTest(i))
 showTest(review.length-1)
 function showLoad(i){
  const s=load[i]
  const bins=['Under 1,000 ms','1,000–1,500 ms','1,500–2,000 ms','2,000–2,500 ms','2,500 ms or more']
  const name=s.place+' · '+s.time+' UTC'
  picked('load',i)
  find('.gs-load').innerHTML=`
   <div><small>${name}</small><div class="gs-number">${s.responses}</div><h3>Replies per minute</h3>
    <p>${s.cited} with citations · ${ms(s.p50all)} median</p></div>
   <div>${s.bins.map((n,j)=>`<div class="gs-bin"><span>${bins[j]}</span>${meter(n,s.timed)}<b>${n}</b></div>`).join('')}</div>`
  find('#gs-load-name').textContent=name
  fillGroups(find('.gs-network'),
   group('Wait times and citations',table([
    ['Simultaneous chats',s.sessions],['Duration',ms(s.seconds*1000)],['With citations',s.cited],['Other responses',s.other],['Records questions',s.records],
    ['Cited records answers',s.recordsCited],['Cited median',ms(s.median)],['Cited 95th percentile',ms(s.p95)],
    ['Average total',ms(s.mean)],['Inside the service',ms(s.gateway)],['Outside the service',ms(s.outside)]
   ]))+
   group('Requests and errors',table([
    ['Requests per minute',s.responses],['Request errors (4xx)',s.client],['Service errors (5xx)',s.server],
    ['Error rate',pct(s.client+s.server,s.responses)],['Timed responses',s.timed],['At least 1,000 ms',s.slow],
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
