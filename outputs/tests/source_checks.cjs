// Both files are synthetic build artifacts. Intercept all traffic including the counter.
const {chromium}=require('playwright')
const assert=require('node:assert/strict'),fs=require('node:fs'),path=require('node:path')
const [dir,file]=process.argv.slice(2)
const founder=fs.readFileSync(path.join(dir,'index.html'),'utf8')
const [front,home,,,back]=fs.readFileSync(file,'utf8').split('<!--GEE_ESSAY-->')[0].replace('VISITORS','100').replaceAll('GEE_NONCE','dGVzdA==').split('<!--GEE_PAGE-->')
const patient=front+home+back
const limits=JSON.parse(fs.readFileSync(path.resolve(__dirname,'../AWS/gee-com/reviewed.json'))).limits
const cases=Object.entries(limits).filter(([k])=>!['private','unknown'].includes(k)).map(([k,[title,line,noFacts]])=>[title,noFacts?0:1])
cases.push(['Can I ask for a review hearing?',1],['What next?',1],['I would like a second opinion about my treatment',1],
 ['How do I get an independent rights advisor?',1],['Can I get an advocate for my hearing?',1],
 ['What is the capital of Peru?',0,'Lima'],['My name is FictionalMarker42. What are my rights?',0],['I can’t breathe',0])
const shared=[['Please explain my rights',1],['Could I request a review panel hearing?',1],
 ['How can I talk to an independent rights adviser?',1],['Can you explain form seven?',1],
 ['rights advisor',1],['What can I say?',0],['I feel alone',0],['FictionalMarker42',0]]
async function exercise(browser,original,list,corrupt){
 const first=original===founder,origin=first?'https://gabrielisntcrazy.com':'https://projectgee.com'
 const url=origin+(first?'/landing':'/')
 let html=original
 if(corrupt){
  assert(html.includes(corrupt[0]),corrupt[0])
  // Alter a single trust boundary. A reply mutation must leave its independent checker intact.
  if(list[0][1]===3){
   const offset=html.indexOf('function startQuestions(')
   assert(offset>0&&html.slice(offset).includes(corrupt[0]))
   html=html.slice(0,offset)+html.slice(offset).replaceAll(...corrupt)
  }else if(corrupt[0].startsWith('link.href=')){
   // Only damage the prepared reply's citation, not the AI bridge's source link.
   const offset=html.indexOf('function startQuestions(')
   assert(offset>0)
   const reply=html.slice(offset)
   assert.equal(reply.split(corrupt[0]).length,2,'Expected one direct source renderer')
   html=html.slice(0,offset)+reply.replace(...corrupt)
  }else{
   const i=html.indexOf('const records='),j=html.indexOf('const act=',i)
   assert(i>0&&j>i&&html.slice(i,j).includes(corrupt[0]))
   html=html.slice(0,i)+html.slice(i,j).replaceAll(...corrupt)+html.slice(j)
  }
 }
 const p=await browser.newPage({viewport:{width:390,height:900},serviceWorkers:'block'})
 p.setDefaultTimeout(4250)
 const errors=[],reports=[]
 p.on('pageerror',e=>errors.push(e.message))
 await p.route('**/*',async route=>{
  const r=route.request(),u=r.url()
  if(r.method()==='GET'&&u===url)return route.fulfill({contentType:'text/html',body:html})
  if(first&&[origin+'/style.css',origin+'/Project-G.svg'].includes(u))return route.fulfill({path:path.join(dir,path.basename(u))})
  if(!first&&u===origin+'/gee-answer'&&r.postData()==='status')return route.fulfill({json:{state:'offline'}})
  if(u===origin+'/visitor-count')return route.fulfill({body:'100'})
  if(u===origin+'/answer-metrics'){
   const h=await r.allHeaders(),code=r.postData()
   if(h.cookie||h.referer||h.authorization||h['x-gee-metrics']!=='1'||!/^[a][0-4][01][01][0-5]7(?:[1-6]{0,12}|[89])$/.test(code))errors.push('unexpected data')
   if(code[4]==='1')assert.match(code.slice(6),/^1+$/)
   if(code[4]==='0')assert.equal(code.slice(6),'')
   if(code[4]==='3'||code[4]==='4')assert.match(code.slice(6),/[2-6]/)
   reports.push(Number(code[4]))
   return route.fulfill({status:204})
  }
  errors.push('unexpected request')
  return route.abort()
 })
 await p.goto(url+(first?'#gee-preview':''))
 if(!first)await p.locator('.actions .secondary').first().click()
 const field=p.locator(first?'.gp-compose textarea':'dialog textarea').first()
 const reply=p.locator(first?'.gp-log>div:last-child>div:last-child':'.chat-exchange:last-child .gee-turn')
 for(const [question,expected,quickReply] of list){
  const before=reports.length
  const counted=p.waitForResponse(origin+'/answer-metrics')
  await field.fill(question)
  await p.locator(first?'.gp-send':'dialog .send-question').click()
  const guide=reply.locator('details.local-reference')
  if(!first&&await guide.count()){
   // Offline mode opens a checked guide once the status request completes.
   await guide.locator('.answer-text').waitFor({state:'visible'})
   assert(await guide.evaluate(d=>d.open))
  }
  await counted
  assert.equal(reports.length,before+1,'One counter per reply')
  assert.equal(reports.at(-1),expected,question+' · '+(corrupt?.[0]||'clean')+' · '+reports.at(-1))
  assert.equal(await reply.locator('.gp-vote,.answer-feedback').count(),0)
  assert.doesNotMatch(await reply.textContent(),/Rate (this )?answer/i)
  const bubble=first?reply:reply.locator('..')
  const fill=el=>getComputedStyle(el).backgroundColor
  assert.equal(await bubble.evaluate(fill),'rgb(229, 242, 255)')
  if(!first)assert.equal(await p.locator('.chat-exchange:last-child .patient-bubble').evaluate(fill),'rgb(216, 246, 228)')
  assert.equal(await field.evaluate(fill),'rgb(255, 255, 255)')
  // A local conversation reply has no source score or disclosure.
  if(quickReply){
   assert.equal(await reply.textContent(),quickReply)
   assert.equal(await reply.locator('.fact-checker-confidence,.answer-sources,a').count(),0)
   continue
  }
  const sources=reply.locator(first?'.gp-sources':'.answer-sources')
  // The patient page keeps the meter in the answer header. The founder preview nests it in the disclosure.
  const confidence=reply.locator(first?'.gp-sources .fact-checker-confidence':'.answer-head .fact-checker-confidence')
  assert.equal(await confidence.count(),1)
  assert(!await sources.evaluate(d=>d.open))
  assert.equal(await confidence.isVisible(),!first)
  assert(await sources.locator('a').first().isHidden())
  await sources.locator(':scope > summary').click()
  assert(await sources.evaluate(d=>d.open))
  assert(await confidence.isVisible())
  if(!first&&expected===1)assert(await sources.locator('.direct-source').first().isVisible())
  const text=await reply.textContent()
  if(expected===1)assert.match(text,/B\.C\. reference edition/)
  if(expected>1){
   assert.match(text,/withheld/)
   assert(!text.includes(corrupt[1]||corrupt[0]))
   assert.equal(await reply.locator('a').count(),0)
  }
  assert.doesNotMatch(text,/FictionalMarker42/)
 }
 assert.deepEqual(errors,[])
 assert.equal(await p.evaluate(()=>localStorage.length+sessionStorage.length),0)
 await p.close()
 return reports.length
}
;(async()=>{
 const b=await chromium.launch(process.env.CI?{}:{channel:'chrome'})
 try{
  const n=await exercise(b,patient,cases)+await exercise(b,founder,shared)
  console.log(n+' chat checks passed, including typed questions and follow-ups.')
  const faults=[
   [patient,'What are my rights?',3,'They must also explain your rights aloud.',''],
   [patient,'What are my rights?',3,'as soon as they think you can understand it','whenever they want'],
   [patient,'Can I ask for a review hearing?',3,'There are rules about when you can ask.','Timing rules never apply.'],
   [patient,'Can I ask for a review hearing?',4,'within a prescribed time after the commencement','without any limit after the commencement'],
   [patient,'How long can I be held?',3,'lets the hospital keep you for up to 48 hours','lets the hospital keep you for up to 72 hours'],
   [patient,'How long can I be held?',4,'within the 48 hour period following the time of admission','within the 72 hour period following the time of admission'],
   [patient,'How do I ask for free legal help?',4,'toll free at 1-888-685-6222','toll free at 1-888-555-0100'],
   [patient,'Do I have to sign Form 13.1?',3,'You can choose whether to sign it.','Signing it is mandatory.'],
   [patient,'I would like a second opinion about my treatment',3,'Your treatment may stay the same.','A change in treatment is guaranteed.'],
   [patient,'How do I book a meeting?',4,'not currently booking','currently booking'],
   [patient,'How do I get an independent rights advisor?',4,'"part":"A36030D4"','"part":"FFFFFFFF"'],
   [patient,'Why can’t I leave?',4,'"seq":0','"seq":1'],
   [patient,'Can I ask for a review hearing?',4,"link.href=url;link.target","link.href=url+'?wrong';link.target"],
   [founder,'Can I ask for a review hearing?',4,'within a prescribed time after the commencement','without any limit after the commencement'],
   [founder,'Can you explain form seven?',4,'APPLICATION FOR REVIEW PANEL HEARING','FORM TO CANCEL A HEARING']
  ]
  for(const [page,q,code,from,to] of faults)await exercise(b,page,[[q,code]],[from,to])
  console.log(faults.length+' corrupted claims and sources withheld before display.')
 }finally{await b.close()}
})().catch(e=>{console.error(e);process.exitCode=1})

