// Daily check: node tests/public_resources.cjs --live
// CI replays the real public handlers via services.sh public_resources, including forced failures.
const fs = require('node:fs')
const path = require('node:path')
const assert = require('node:assert/strict')
const {chromium} = require('playwright')
const [, , mode, directory] = process.argv
const live = mode === '--live'
assert((live && !directory) || (mode === '--fixtures' && directory), 'Specify --live or --fixtures DIRECTORY')
const icons = ['/favicon.ico', '/apple-touch-icon.png', '/apple-touch-icon-precomposed.png']
const health = '/statistics/health'
const previews = {'sec-purpose':'prefetch', purpose:'prefetch'}
const hosts = ['projectgee.com','gabrielisntcrazy.com']
const pages = ['/my-story','/rights/why-gee','/rights/data-sources','/rights/privacy']

async function iconCheck(ctx, routes, page) {
  const images = []
  for (const file of icons) {
    const ico = file.endsWith('.ico')
    const mime = ico ? 'image/x-icon' : 'image/png'
    let bytes
    if (live) {
      for (const method of ['get','head']) {
        const response = await ctx.request[method](file, {maxRedirects:0,timeout:18000})
        assert.equal(response.status(),200,method+' '+file+' HTTP '+response.status())
        assert.equal(response.headers()['content-type'].split(';')[0],mime,file)
        if (method === 'get') bytes = await response.body()
        else assert.equal((await response.body()).length,0)
        await response.dispose()
      }
    } else bytes = Buffer.from(routes[file].body,'base64')
    assert(bytes.length > 22 && bytes.length < 200000,file)
    images.push(['data:'+mime+';base64,'+bytes.toString('base64'),ico ? 32 : 180])
  }
  const ok = await page.evaluate(async images => Promise.all(images.map(async ([src, size]) => {
    const image = new Image()
    image.src = src
    await image.decode()
    return image.naturalWidth === size && image.naturalHeight === size
  })),images)
  assert.deepEqual(ok,[true,true,true],'Icon dimensions')
}

async function visit(ctx, origin, routes, url, fault='', privateMode=false) {
  assert(!live || !fault)
  const page = await ctx.newPage()
  const problems = [], signals = [], requests = []
  try {
    page.setDefaultTimeout(18000)
    await page.addInitScript(({block,simulate}) => {
      // Chromium can abort intercepted keepalive beacons even after a synthetic 204.
      // In the offline fault tests, record the codes before they reach the network.
      window.testSignals = []
      if (simulate) {
        const original = window.fetch.bind(window)
        window.fetch = (input,options) => {
          if (input !== '/statistics/health') return original(input,options)
          window.testSignals.push(options.body)
          return Promise.resolve(new Response(null,{status:204}))
        }
      }
      if (block) Object.defineProperty(navigator,'globalPrivacyControl',{value:true})
      window.resourceErrors = []
      addEventListener('error',e => {
        if (e.target !== window) window.resourceErrors.push(e.target.tagName)
      },true)
    },{block:privateMode,simulate:!live && !!fault})
    page.on('pageerror',()=>problems.push('script error'))
    page.on('requestfailed',req=>problems.push('failed '+req.resourceType()))
    page.on('response',response=>{
      if(response.status()>=400) problems.push('HTTP '+response.status()+' '+response.request().resourceType())
    })
    await page.route('**/*',async route=>{
      const request=route.request(), u=new URL(request.url()), key=u.pathname
      try {
        if(u.origin!==origin) throw Error('external request')
        if(key===health) {
          if(!fault) problems.push('unexpected diagnostics on preview')
          signals.push(request.postData())
          return await route.fulfill({status:204})
        }
        if(key==='/visitor-count') return await route.fulfill({status:200,body:'0'})
        // Home and My Story load public counts when the share panel nears the viewport.
        if(key==='/statistics/summary') {
          const h=await request.allHeaders()
          if(!['projectgee.com','www.projectgee.com'].includes(u.host)||!['/','/my-story'].includes(url)||
             u.href!==origin+key||request.method()!=='GET'||request.resourceType()!=='fetch'||
             request.postData()!==null||h.cookie||h.authorization||h.referer)
            throw Error('unexpected statistics request')
          return await route.fulfill({json:{version:1,pageViews3d:null}})
        }
        if(key==='/answer-metrics') return await route.fulfill({status:204})
        if(key==='/gee-answer') return await route.fulfill({json:{state:'offline'}})
        const document = request.isNavigationRequest() && key===url && !u.search
        if(request.method()!=='GET'||(!document && ![...icons,'/style.css','/Project-G.svg'].includes(key)))
          throw Error('unexpected '+request.resourceType())
        if(live) {
          const response=await route.fetch({headers:{...request.headers(),...previews},maxRedirects:0,timeout:18000})
          if(response.status()!==200) problems.push('HTTP '+response.status()+' '+key)
          if(document && (await response.text()).includes(health)) problems.push('document was counted')
          return await route.fulfill({response})
        }
        requests.push(key+u.search)
        if(fault===key && !u.search) return await route.abort('failed')
        const data=routes[document && fault ? 'normal' : key]
        assert(data,'unhandled fixture')
        let body=data.isBase64Encoded ? Buffer.from(data.body,'base64') : data.body
        if(document && fault==='shield') body=body.replace(/<img src="data:image\/svg\+xml;base64,[^"]+"/,'<img src="data:image/png;base64,AA=="')
        await route.fulfill({status:data.statusCode,headers:data.headers,body})
      } catch(error) {
        problems.push(error.message.split('\n')[0].slice(0,100))
        await route.abort().catch(()=>{})
      }
    })
    const response=await page.goto(origin+url,{waitUntil:'load',timeout:30000})
    assert.equal(response.status(),200)
    assert.equal(page.url(),origin+url)
    if(fault) {
      await page.waitForFunction(asset=>{
        if(asset==='/style.css') {
          const replacement=document.querySelector('link[href="/style.css?retry=1"]')
          // The original, failed sheet can remain opaque until the replacement finishes.
          try { return replacement?.sheet?.cssRules.length>0 } catch { return false }
        }
        const src=asset==='shield'?'/apple-touch-icon.png':'/Project-G.svg?retry=1'
        return Array.from(document.images).some(img=>img.getAttribute('src')===src && img.naturalWidth>0)
      },fault)
      await page.waitForTimeout(950)
    }
    const state=await page.evaluate(async()=>{
      const decoded=await Promise.all(Array.from(document.images,async img=>{
        img.loading='eager'
        try {await img.decode(); return img.naturalWidth>0} catch {return false}
      }))
      return {
        errors:window.resourceErrors, signals:window.testSignals,
        icon:document.querySelector('link[rel="icon"]')?.getAttribute('href'),
        apple:document.querySelector('link[rel="apple-touch-icon"]')?.getAttribute('href'),
        styles:Array.from(document.styleSheets).some(s=>s.cssRules.length>0),
        images:decoded.length, broken:decoded.filter(ok=>!ok).length
      }
    })
    assert.equal(state.icon,icons[0])
    assert.equal(state.apple,icons[1])
    assert(state.styles && state.images && !state.broken,JSON.stringify(state))
    if(fault) {
      const embedded=fault==='shield'
      const code=fault==='/style.css'?'r-css':'r-logo'
      assert.deepEqual(state.errors,[code==='r-css'?'LINK':'IMG'])
      assert.deepEqual(problems,embedded?[]:['failed '+(code==='r-css'?'stylesheet':'image')])
      assert.deepEqual(signals,[])
      assert.deepEqual(state.signals.filter(s=>!/^v[bnr]/.test(s)),privateMode?[]:[code])
      if(privateMode) assert.equal(state.signals.length,0)
      if(embedded) assert.equal(requests.filter(k=>k===icons[1]).length,1)
      else assert.deepEqual(requests.filter(k=>k.startsWith(fault)),[fault,fault+'?retry=1'])
    } else {
      assert.deepEqual(state.errors,[])
      assert.deepEqual(problems,[])
    }
    return state.images
  } finally {await page.close()}
}

async function check(browser,host) {
  const base=host.replace(/^www\./,''), patient=base===hosts[0]
  const origin='https://'+host
  const ctx=await browser.newContext({baseURL:origin,serviceWorkers:'block',viewport:{width:host.startsWith('www.')?390:1440,height:900}})
  const routes=live?null:JSON.parse(fs.readFileSync(path.join(directory,base+'.json'),'utf8'))
  const start=patient?'/':'/landing'
  const paths=[start,...pages,...(patient?['/rights','/rights/how-it-works','/get-help']:[])]
  let step='icons', images=0
  try {
    const blank=await ctx.newPage()
    await iconCheck(ctx,routes,blank)
    await blank.close()
    for (step of paths) images+=await visit(ctx,origin,routes,step)
    if(!live) {
      for(step of (patient?['shield']:['/style.css','/Project-G.svg'])) {
        await visit(ctx,origin,routes,start,step)
        await visit(ctx,origin,routes,start,step,true)
      }
    }
    console.log('PASS',host,paths.length,'pages, 3 icons,',images,'images',live?'(previews)':'(including recovery and privacy tests)')
  } catch(e) {
    console.error('FAIL',host,step,e.message.slice(0,340))
    process.exitCode=1
  } finally {await ctx.close()}
}

;(async()=>{
  const browser=await chromium.launch(process.platform==='darwin'&&!process.env.CI?{channel:'chrome'}:{})
  try {
    for (const host of hosts) {
      await check(browser,host)
      if(live) await check(browser,'www.'+host)
    }
  } finally {await browser.close()}
})().catch(e=>{console.error(e.message.slice(0,280));process.exitCode=1})
