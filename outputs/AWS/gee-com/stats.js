// Only the reviewed test results and the existing public counter belong here.
;(() => {
 const {review, load, date, library, feedback, hard} = __GEE_STATS__
 const page = document.createElement('div')
 page.className = 'gs'
 document.title = 'Our Stats | Project Gee'
 const find = selector => page.querySelector(selector)
 const list = selector => Array.from(page.querySelectorAll(selector))
 const icon = d => `<svg viewBox="0 0 24 24" aria-hidden="true"><path d="${d}"/></svg>`
 const check = icon('M5 12l4 4L19 6')
 const clock = icon('M12 3a9 9 0 1 0 0 18 9 9 0 1 0 0-18M12 7v5l3 2')
 const book = icon('M12 6q-4-3-10-1v14q5-2 10 1 5-3 10-1V5q-6-2-10 1v14M6 9l2 .4M6 13l2 .4M16 9.4l2-.4M16 13.4l2-.4')
 const gauge = icon('M3 18a10 10 0 1 1 18 0M12 14l5-5M5 12h1M12 5v1M7 8l1 1M12 14a1 1 0 1 0 0 2 1 1 0 1 0 0-2')
 const calendar = icon('M5 5h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2M7 3v4M17 3v4M3 10h18')
 const secs = n => n.toFixed(2)+' s'
 const ms = n => n.toLocaleString('en-CA')+' ms'
 const pct = (m,n) => n ? +(100*m/n).toFixed(2)+'%' : 'No data'
 const sum = a => a.reduce((v,n)=>v+n,0)
 const meter = (n,max) => `<progress aria-hidden="true" max="${max}" value="${n}"></progress>`
 const row = ([label,value,about,key]) => `<div${key?' data-measure="'+key+'"':''}><dt>${label}</dt><dd><b>${value}</b><span>${about}</span></dd></div>`
 const table = rows => `<dl class="gs-list">${rows.map(row).join('')}</dl>`
 const group = (title,body) => `<details><summary>${title}</summary>${body}</details>`
 const metric = (symbol,number,title,text) => `<div><span class="gs-symbol">${symbol}</span><div><b>${number}</b><h3>${title}</h3><p>${text}</p></div></div>`
 const difficult=sum(hard.topics.map(t=>t[3]))
 const ring=(label,value,time)=>`<div>
  <div class="gs-dial"><svg aria-hidden="true" viewBox="0 0 100 100">
   <circle cx="50" cy="50" r="44"/><circle cx="50" cy="50" r="44" pathLength="100" stroke-dasharray="${value} 100"/>
  </svg><div><strong>${value}</strong><span>of 100</span></div></div>
  <h3>${label}</h3><small>${time} UTC</small></div>`
 page.innerHTML = `
  <div class="gs-hero"><div class="gs-in">
   <p>We checked Gee’s answers against their sources. See where Gee got it right, what it missed and how long it took.</p>
   <div class="gs-jump"><a href="#answers">Results</a><a href="#speed">Speed</a><a href="#website">Website</a></div>
  </div></div>
  <div class="gs-in gs-body">
   <section id="answers" aria-labelledby="gs-answers">
    <div class="gs-title"><h2 id="gs-answers">How did Gee do?</h2><span>${calendar} ${date}</span></div>
    <p>We tested 100 harder questions about fictional situations. A reply passed only if it answered the whole question and its sources backed it up.</p>
    <div class="gs-report">
     <div class="gs-rings">
      ${ring('Earlier test',difficult,hard.start)}
      ${ring('Retest',hard.passed,hard.retest)}
     </div>
     <div class="gs-gaps">
      <h3>What changed?</h3>
      <div><b>1 incorrect answer</b><p>Gee said a doctor had to put a change to leave conditions in writing. The source referred to the director’s permission.</p></div>
      <div><b>1 answer held back</b><p>Gee’s checker caught a missing condition in a reply about transfers and warrants.</p></div>
      <strong>Both answers passed on the retest.</strong>
     </div>
    </div>
    <details class="gs-topics">
     <summary>See the earlier score by topic</summary>
     <p>These are the earlier results. Each green dot is a question that passed. The two amber squares mark the questions that fell short in this run.</p>
     <ul>${hard.topics.map(([topic,n,,ok])=>`<li><span>${topic}</span><span aria-hidden="true">${'<i></i>'.repeat(ok)}${'<i class="gap"></i>'.repeat(n-ok)}</span><b>${ok} / ${n}</b></li>`).join('')}</ul>
     <p>In a first attempt at ${hard.before} UTC, only 8 of 100 passed. The service was offline for 10 questions. We updated Gee and repeated the set at ${hard.start} and ${hard.retest} UTC. The final run passed every topic.</p>
    </details>
    <p class="gs-caveat">A separate AI review checked each reply. These scores describe two test runs. They can’t predict whether your answer will be right.</p>
   </section>
   <section id="original" aria-labelledby="gs-original">
    <div class="gs-title"><h2 id="gs-original">How the original answers changed</h2></div>
    <p>We also tested a separate set of 100 questions five times. Gee passed 84 on the first run and all 100 on the fifth.</p>
    <div class="gs-pair">
     <div class="gs-score" role="status" aria-atomic="true"></div>
     <div class="gs-history">
      <h3>Compare the five runs</h3><p>Choose a test to update the chart and details.</p>
      <div role="group" aria-label="Direct answers supported by their sources">
       ${review.map((r,i)=>`<button type="button" aria-pressed="false" data-test="${i}" aria-label="Test ${i+1}, ${r.name}, ${r.clean} out of 100 direct and supported">
        <span class="gs-mark">${check}</span><span>Test ${i+1}</span>${meter(r.clean,100)}<strong>${r.clean}%</strong>
       </button>`).join('')}
      </div>
     </div>
    </div>
    <div class="gs-kpis"></div>
    <div class="gs-note">${icon('M12 3a9 9 0 1 0 0 18 9 9 0 1 0 0-18M12 11v5M12 7.5v.2')}
     <p><strong>Why we check twice</strong> In Test 4, Gee’s automatic checker accepted all 242 sentences. A separate review found two answers that went beyond their sources. Both passed review in Test 5. Even a perfect test score can’t guarantee your answer will be right.</p>
    </div>
    <div class="gs-sub"><h3 id="gs-more">Results in detail</h3><button type="button" class="gs-expand">Expand all</button></div>
    <div class="gs-folds gs-review"></div>
   </section>
   <section id="speed" aria-labelledby="gs-speed">
    <div class="gs-title"><h2 id="gs-speed">How fast was Gee?</h2><span>${clock} One minute per test</span></div>
    <p>Six simulated chats repeated ten questions on ${date}. Each bar counts replies by wait time. These tests checked for citations, without grading the answers.</p>
    <div class="gs-switch" role="group" aria-label="Speed test, time in UTC">
     ${load.map((l,i)=>`<button type="button" data-load="${i}" aria-pressed="false">${l.time} UTC <small>${l.place==='Mac'?'Mac':'AWS'}</small></button>`).join('')}
    </div>
    <div class="gs-load" role="status" aria-atomic="true"></div>
    <div class="gs-folds gs-network"></div>
   </section>
   <section id="website" aria-labelledby="gs-web">
    <div class="gs-title"><h2 id="gs-web">Website and sources</h2></div>
    <div class="gs-web">
     <div><h3>Entry page loads</h3><b id="gs-visits">—</b><small id="gs-status"></small>
      <p>This counts entry page loads on Project Gee and the founder’s site, including reloads. We check the total every five seconds while this page is open and visible. Checking adds no visits.</p></div>
     <div><h3>Source library</h3><div class="gs-library">
      <div><b>${library.entries}</b>entries</div><div><b>${library.assets}</b>source IDs</div><div><b>${library.links}</b>links</div></div>
      <p>Each entry covers part of a source. We count each ID and web address once. Some entries share a source and some have no ID.</p>
      <a href="/rights/data-sources">Browse the sources →</a></div>
    </div>
    <div class="gs-folds gs-feedback"></div>
    <p class="gs-tail">The charts use test questions only. This report shows no personal conversations or individual visits. <a href="/rights/privacy">Privacy and page counts</a></p>
   </section>
  </div>`
 const heading = document.createElement('h1')
 heading.textContent = 'Our Stats'
 find('.gs-hero .gs-in').prepend(heading)
 $('main').replaceChildren(page)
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
  open.forEach((v,i)=>{box.children[i].open=v})
 }
 function showTest(i){
  const r=review[i], n=r.receipts, auto=r.automatic, graded=auto[1]+r.held
  const checklist=sum(r.scores.map((count,j)=>count*j))
  const marks=Array.from({length:n},(_,j)=>r.gaps.includes(j+1)?'<i class="gs-miss"></i>':'<i></i>')
  const unit=i===0?'groups of claims':'sentences'
  list('[data-test]').forEach((b,j)=>b.setAttribute('aria-pressed',String(i===j)))
  find('.gs-score').innerHTML=`
    <div class="gs-id">Test ${i+1} · ${r.name} · ${r.time} UTC</div>
    <div class="gs-result">
     <div><div class="gs-number">${r.clean}<span> / ${n}</span></div>
     <h3>Direct and supported</h3><p>Each dot is a full answer backed by its sources. A square marks a question that fell short.</p></div>
     <div class="gs-dots" aria-hidden="true">${marks.join('')}</div>
    </div>
    <div class="gs-key"><span>${r.clean} met both checks</span><span>${n-r.clean} fell short</span></div>`
  find('.gs-kpis').innerHTML=
   metric(book,r.ok+' / '+r.total,'Source checks passed','Oracle, Gee’s automatic checker, compared these '+unit+' with the cited passages.')+
   metric(clock,secs(r.median),'Time to confirm a reply','About half the replies were confirmed within this time after we pressed Send.')+
   metric(gauge,r.slow+' / '+n,'Slow replies','Gee took at least two seconds to prepare these replies. This timer stops before confirmation.')
  find('#gs-more').textContent='Test '+(i+1)+' in detail'
  fillGroups(find('.gs-review'),
   group('What the review found',table([
    ['Direct and supported',r.clean+' / '+n,'We counted every question, even when no answer appeared.'],
    ['Direct answers',r.direct,'Gee addressed the whole question. We checked the evidence separately.'],
    ['Partial answers',r.partial,'The answer covered only part of what we asked.'],
    ['Questions left unresolved',r.missed,'Gee skipped the question or answered something else.'],
    ['Answers shown',r.shown,'The chat displayed an answer we could review.'],
    ['Fully supported answers',r.backed+' / '+r.shown,'The cited passages backed up the whole displayed answer, including its limits.'],
    ['Answers with evidence gaps',r.shown-r.backed,'At least one part went beyond what the cited material said. A partial answer can also have a gap.'],
    ['Confirmation time for 95 in 100',secs(r.p95),'About 95 in 100 confirmations arrived this quickly or sooner. We rounded the time to the nearest hundredth of a second.']
   ]))+
   group('Replies and timing',table([
    ['Reply reports',n,'The service confirmed these reports, including messages that a check could not finish.','Answers'],
    ['Historical checklist score',pct(checklist,4*n),'The old checklist gave three of four points for a completed check and zero for an incomplete one. This percentage shows points earned. It doesn’t measure accuracy.','Confidence'],
    ['Low checklist scores',sum(r.scores.slice(0,3)),'These replies earned two or fewer points.','LowConfidence'],
    ['No matching topic',r.unmatched,'Gee could not find a topic for the question.','NoMatch'],
    ['Slow replies',r.slow,'The wait to prepare a reply for display was at least two seconds.','SlowAnswer'],
    ['Slow or unmatched',r.friction,'A reply that was both slow and missing a topic counts once.','Friction'],
    ['Time to confirm a reply',secs(r.median),'The middle wait from pressing Send to receiving confirmation, including network time. We rounded to the nearest hundredth of a second.']
   ]))+
   group('Automatic answer checks',table([
    ['Checks completed',pct(graded,n),'The share of reply reports that got a pass or a flag.'],
    ['Pass rate',pct(auto[1],graded),'Of the replies with a verdict, this share passed the automatic check.'],
    ['Passed',auto[1],'The automatic checks accepted the reply. Review can still find mistakes.','AutoPass'],
    ['Flagged',r.held,'Gee found a mismatch. This includes drafts it held back.','AutoWrongAnswer'],
    ['No verdict',auto[0]+auto[5],'The check could not give a reliable pass or fail.','AutoUngraded'],
    ['Check errors',r.errors,'The check stopped before a decision. These are included in replies with no verdict.','AutoCheckError'],
    ['Wrong topic',auto[2],'The reply did not match the expected topic.','IntentMismatch'],
    ['Wording changed',auto[3],'The text differed from the approved wording.','WordingMismatch'],
    ['Source mismatch',auto[4],'A citation differed or the checker rejected a claim.','SourceMismatch'],
    ['Flagged with full points',r.highFlags,'The reply earned all four checklist points but failed another check.','HighConfidenceMismatch']
   ]))+
   group('What the sources supported',table([
    ['Replies checked',n,'Gee started a source check for each of these replies.','ClaimAudits'],
    ['Supported share',pct(r.ok,r.total),'Only completed verdicts on '+unit+' count here. We include drafts that never reached the screen.'],
    ['Supported',r.ok,'The checker found support in the cited passage.','ClaimsSupported'],
    ['Contradicted',r.claims[1],'The passage said something that conflicted with the draft.','ClaimsContradicted'],
    ['Insufficient evidence',r.claims[2],'The source did not establish what the draft said.','ClaimsUnsubstantiated'],
    ['Missing condition',r.claims[3],'The draft left out an important limit or exception.','ClaimsMissingCondition'],
    ['Wrong number',r.claims[4],'A number, deadline or reference differed from the source.','ClaimsWrongNumber'],
    ['Unverifiable source',r.claims[5],'Gee could not verify a quote or citation.','ClaimsInvalidEvidence'],
    ['Incomplete checks',r.incomplete,'The source check ended without a full result.','ClaimAuditIncomplete'],
    ['No factual claim',r.noClaim,'There was no statement of fact to check.','NoFactualClaim'],
    ['Draft pass rate',pct(auto[1],auto[1]+r.held-r.route),'Of drafts with a completed factual check, this share passed every part.'],
    ['Drafts that passed',auto[1],'Every checked part of the draft passed.','ClaimRepliesPassed'],
    ['Drafts held back',r.held,'A failed check prevented Gee from showing the draft.','ClaimRepliesBlocked'],
    ['Supported parts shown',r.presented,'These '+unit+' passed and appeared in the reply.','ClaimsPresented'],
    ['Blocked for wrong topic',r.route,'Gee stopped the draft because the question went to the wrong topic.','ClaimRouteBlocked']
   ]))+
   group('How we ran the tests',`<p>In each test we sent the questions once, in the same order, and cleared the chat between questions. Test 1 used prepared wording and checked groups of claims. In Tests 2 to 5, AI wrote the reply and a second call to the same model checked each sentence. One sentence can contain several facts.</p><p>A separate AI review compared the displayed answers with the questions and cited passages. We reused a review only when the wording, scope, follow-up and evidence matched exactly. The figures cover this particular set of questions and versions of Gee.</p>`)
  )
  updateMore()
 }
 list('[data-test]').forEach((b,i)=>b.onclick=()=>showTest(i))
 showTest(review.length-1)
 function showLoad(i){
  const s=load[i], errors=s.client+s.server
  const bins=['Under 1 s','1–1.5 s','1.5–2 s','2–2.5 s','2.5 s or more']
  list('[data-load]').forEach((b,j)=>b.setAttribute('aria-pressed',String(i===j)))
  find('.gs-load').innerHTML=`
   <div><div class="gs-id">${s.place} · ${s.time} UTC</div>
    <div class="gs-number">${s.responses}</div><h3>Responses in one minute</h3>
    <p class="gs-typical">Half arrived within about ${(s.p50all/1000).toFixed(2)} seconds.</p>
    <p>${s.cited} included a citation. ${s.other===0?'Gee held back no drafts.':'Gee held back '+s.other+' drafts.'} A citation alone doesn’t establish that an answer is right.</p>
   </div>
   <div><h3>How long replies took</h3>
    ${s.bins.map((n,j)=>`<div class="gs-bin"><span>${bins[j]}</span>${meter(n,s.timed)}<b>${n}</b></div>`).join('')}
   </div>`
  fillGroups(find('.gs-network'),
   group('Wait times and citations',table([
    ['Simultaneous chats',s.sessions,'This many simulated conversations ran side by side.'],
    ['Test duration',s.seconds+' s','Only responses completed inside this one-minute window count.'],
    ['Cited answers',s.cited+' / '+s.responses,'These responses contained both an answer and a citation.'],
    ['Other responses',s.other,'These requests finished without a cited answer.'],
    ['Records questions',s.records,'The test repeated a question about getting hospital records.'],
    ['Cited records answers',s.recordsCited,'Gee answered that question with a source this many times.'],
    ['Typical cited answer',ms(s.median),'Half the cited answers arrived within this time. One thousand milliseconds (ms) make one second.'],
    ['95% of cited answers',ms(s.p95),'At least 95 in every 100 cited answers arrived within this time.'],
    ['Average total wait',ms(s.mean),'All the waits added together and divided by the number of responses.'],
    ['Average service time',ms(s.gateway),'The time each request spent inside the service, on average.'],
    ['Average time outside the service',ms(s.outside),'The rest of the wait, including the network and the device running the test.']
   ]))+
   group('Requests, errors and slower responses',table([
    ['Requests per minute',s.responses,'Every completed request to the answer service, including any reply it held back.'],
    ['Request errors (4xx)',s.client,'The service could not accept a request, for example because it was incomplete.'],
    ['Service errors (5xx)',s.server,'The service failed while trying to handle a request.'],
    ['Error rate',pct(errors,s.responses),'The share of responses with either kind of error. This says nothing about answer quality.'],
    ['Timed responses',s.timed,'We recorded the full wait for these requests.'],
    ['One second or longer',s.slow,'This counts all waits of one second or more. The answer test above uses a different timer and a two-second cutoff.'],
    ...[50,95,99].map(p=>['P'+p,ms(s['p'+p+'all']),'At least '+p+'% of all responses arrived within this time, including responses without citations.'])
   ])+'<p>A wait on a boundary goes into the longer interval. For example, 1.5 seconds counts in the 1.5–2 second bar. We sorted the waits and took the first time that covered each share. We used the middle pair for the typical cited answer. The tests used different versions of Gee, so we can’t attribute a difference to the test location alone.</p>')
  )
 }
 list('[data-load]').forEach((b,i)=>b.onclick=()=>showLoad(i))
 showLoad(load.length-1)
 const {ratings,reports}=feedback
 find('.gs-feedback').innerHTML=group('Testing the feedback buttons',
  '<p>On '+date+' we sent six test ratings and four test reports to check that each button worked. These are test submissions only. We keep real reader totals private.</p>'+
  table([
   ['Test ratings',sum(ratings),'Each time we chose Correct or Wrong, the test added one rating.','RatedAnswer'],
   ['Correct',ratings[0],'We selected Correct this many times to test the button.','CorrectAnswer'],
   ['Wrong',ratings[1],'We selected Wrong this many times to test the button.','WrongAnswer'],
   ['Test reports',sum(reports),'We sent a sample report for each of the four types of problem below.','BugReports'],
   ['Answer problem',reports[0],'This button lets you report an issue with a reply.','BugAnswer'],
   ['Source problem',reports[1],'This button lets you report a problem with a reference.','BugSource'],
   ['Website problem',reports[2],'Use this if part of the page does not work.','BugInterface'],
   ['Other problem',reports[3],'Use this if none of the first three categories fit.','BugOther']
  ]))
})()
