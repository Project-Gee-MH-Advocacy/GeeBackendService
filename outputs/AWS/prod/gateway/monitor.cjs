// Synthetic browser tests. The harness has no patient API, messages or identities.
const {chromium}=require('playwright'),fs=require('node:fs'),path=require('node:path')
const dir=process.argv[2]
const pages={'/landing':'index.html','/style.css':'style.css','/Project-G.svg':'Project-G.svg'}
const scenarios=[
 ['rights',/in writing and aloud/,'CCB3B40F','#section34'],
 ['What next?',/independent rights advisor/,'CCB3B40F','#section34.3'],
 ['What can I say?',/private meeting with a rights advisor/],
 ['review hearing',/Timing rules apply/,'CCB3B40F','#section25'],
 ['And then?',/application for a review panel hearing/,'397F25A9','#page=18'],
 ['What can I say?',/complete Form 7/],
 ['complaint',/Nothing has been filed/],
 ['I feel lonely',/one step at a time/,null,null,'ungraded'],
 ['practice',/sit with me/],
 ['I need urgent help',/call button/],
 ['FictionalMarker42',/can’t answer that/,null,null,'fallback'],
 ['What next?',/can’t answer that/,null,null,'fallback'],
 ['Form seven',/application for a review panel hearing/,'397F25A9','#page=18'],
 ['rights advisor',/aloud or in writing/,'CCB3B40F','#section34.3']
]
async function run(){
 const browser=await chromium.launch({...(process.env.CI?{}:{channel:'chrome'}),args:['--mute-audio']})
 const rows=[]
 try{
  for(const width of [390,1280]){
   const pg=await browser.newPage({offline:true,serviceWorkers:'block',viewport:{width,height:850},reducedMotion:'reduce'})
   pg.setDefaultTimeout(5000)
   let isolated=true,opened=false
   pg.on('pageerror',()=>{isolated=false})
   await pg.route('**/*',route=>{
    const u=new URL(route.request().url())
    if(!opened&&route.request().method()==='GET'&&u.origin==='https://public.invalid'&&!u.search&&Object.hasOwn(pages,u.pathname))
     return route.fulfill({path:path.join(dir,pages[u.pathname])})
    isolated=false
    return route.abort()
   })
   await pg.goto('https://public.invalid/landing')
   // Chromium can request the favicon again after each hash change. Reuse
   // the local icon so every request after opening chat still fails the test.
   await pg.waitForLoadState('networkidle')
   await pg.evaluate(icon=>{document.querySelector('link[rel=icon]').href='data:image/svg+xml;base64,'+icon},
    fs.readFileSync(path.join(dir,'Project-G.svg'),'base64'))
   // Check the public handoff without opening a real tab, then run the isolated scenarios.
   await pg.evaluate(()=>{window.open=(...args)=>{window.chatTarget=args}})
   await pg.locator('.gee-launch').first().click()
   if(!await pg.evaluate(()=>JSON.stringify(window.chatTarget)===JSON.stringify(['https://projectgee.com/#gee','_blank','noopener,noreferrer'])))throw Error('Live chat destination')
   await pg.evaluate(()=>history.replaceState(null,'','#gee-preview'))
   await pg.locator('.gee-launch').first().click()
   opened=true
   const input=pg.locator('.gp-compose textarea')
   const before=await pg.evaluate(()=>JSON.stringify([localStorage,sessionStorage]))
   for(const [text,pattern,asset,fragment,kind] of scenarios){
    await input.fill(text)
    const begin=performance.now()
    if(width===390)await pg.locator('.gp-send').click()
    else await input.press('Control+Enter')
    const turn=pg.locator('.gp-log>div>div').last()
    await turn.waitFor()
    await turn.locator('.gp-confidence').waitFor({state:'attached'})
    const ms=Math.round(performance.now()-begin)
    const data=await turn.evaluate(el=>{
     const link=el.querySelector('a'),detail=link?.closest('details')
     // The optional opening paragraph precedes the checked answer text node.
     const answer=[...el.childNodes].find(node=>node.nodeType===Node.TEXT_NODE)?.textContent
     return {answer,confidence:el.querySelector('.gp-confidence summary')?.textContent,
      source:detail?.textContent,href:link?.href,count:el.closest('.gp-log').childElementCount,
      clear:!el.closest('.gp-log').textContent.includes('FictionalMarker42')}
    })
    const matched=data.confidence?.match(/([0-4])\/4 checks$/)
    if(!matched||!data.clear||data.count!==rows.length%scenarios.length+1)throw Error()
    const checks=Number(matched[1]),fallback=/can’t answer that/.test(data.answer)
    const refsOk=asset?data.source?.includes('Asset '+asset+' · SEQ 0')&&
      data.href?.startsWith('https://www.bclaws.gov.bc.ca/')&&data.href.endsWith(fragment):!data.href
    const correct=pattern.test(data.answer)&&refsOk
    const result=!correct?'wrong':kind==='ungraded'?'ungraded':'correct'
    rows.push({checks,result,ms,unexpectedRecovery:fallback&&kind!=='fallback'})
   }
   await pg.click('.gp-clear')
   if(!isolated||await pg.locator('.gp-log>*').count()||before!==await pg.evaluate(()=>JSON.stringify([localStorage,sessionStorage])))throw Error()
   await pg.close()
  }
 }finally{await browser.close()}
 process.stdout.write(JSON.stringify(rows))
}
run().catch(()=>{console.error('Synthetic browser check incomplete');process.exitCode=2})
