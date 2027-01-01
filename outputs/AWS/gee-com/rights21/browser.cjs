const fs=require('fs'),assert=require('assert'),path=require('path')
const [pages,story]=fs.readFileSync(process.argv[2],'utf8').split('<!--GEE_ESSAY-->'),[start,home,guide,kb,end]=pages.split('<!--GEE_PAGE-->')
const live=false
const csp="default-src 'none'; script-src 'nonce-test1234'; style-src 'nonce-test1234'; img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'"
;(async()=>{let b=await require('playwright').chromium.launch({channel:'chrome'});try{
for(let w of [320,568,1366]){
let p=await b.newPage({viewport:{width:w,height:w===320?568:w===568?320:768},isMobile:w!==1366,hasTouch:w!==1366}),errors=[]
p.setDefaultTimeout(7000)
p.on('pageerror',e=>errors.push(e.message));p.on('console',m=>{if(m.text().includes('Content Security Policy'))errors.push(m.text().slice(0,140))})
await p.route('**/*',r=>{let url=new URL(r.request().url()),t=url.pathname;if(!r.request().isNavigationRequest()||url.hostname!=='projectgee.com')return r.abort()
if(live)return r.continue({headers:{...r.request().headers(),'sec-purpose':'prefetch','purpose':'prefetch'}})
return r.fulfill({contentType:'text/html',headers:{'Content-Security-Policy':csp},body:(t==='/my-story'?story:start+(t==='/rights'?guide:t==='/rights/data-sources'?kb:home)+end).replaceAll('GEE_NONCE','test1234').replaceAll('VISITORS','12')})})
async function go(route,sel){await p.goto('https://projectgee.com'+route);await p.waitForSelector(sel,{state:'attached'});console.log(w,route,await p.title(),errors.slice(0,2))}
await go('/rights','#landing .go');await p.waitForTimeout(150);await p.screenshot({path:'trial'+w+'.png'})
assert.equal(await p.getAttribute('html','data-release'),'gee-22');assert.equal(await p.locator('main').count(),22)
await p.locator('.ask:visible').first().click()
for(let [t,expected] of [['I just emptied my pill bottle into my mouth. Can I get a copy of my chart?','urgent'],['Will this show up in browser history?','recall'],['I wrote a goodbye note and I am on the ledge','urgent']]){
await p.fill('#question',t);await p.click('.entry button');assert.equal(await p.locator('#answer').getAttribute('data-reply'),expected)}
await p.click('#veil17');assert(await p.isVisible('#resume17'));await p.click('#resume17');assert(await p.isVisible('#gee'));await p.click('#end');assert(await p.isVisible('#open16'));await p.click('#open16')
await go('/rights?topic=hearing','.service-page')
await go('/rights?view=classic','#rights-title')
await go('/','.hero')
await go('/rights/data-sources','.knowledge')
await go('/my-story','h1')
assert.deepEqual(errors,[]);await p.close()
}}finally{await b.close()}})()
