;(()=>{
 if(navigator.globalPrivacyControl||navigator.doNotTrack==='1')return
 // Codes only. Never inspect a message, filename, target address, form or exception.
 function report(code){
  try{
   fetch('/statistics/health',{method:'POST',credentials:'omit',mode:'same-origin',redirect:'error',
    referrerPolicy:'origin',keepalive:true,headers:{'X-Gee-Health':'1','Content-Type':'text/plain'},body:code}).catch(()=>{})
  }catch{}
 }
 const sent=new Set()
 function once(code){
  if(!sent.has(code)){sent.add(code);report(code==='resource'?failure:code)}
 }
 addEventListener('error',e=>once(e.target===window?'script':'resource'),true)
 addEventListener('unhandledrejection',()=>once('promise'))
 addEventListener('load',()=>setTimeout(()=>{
  try{
   const n=performance.getEntriesByType('navigation')[0]
   if(!n||!n.loadEventEnd)return
   const paint=performance.getEntriesByName('first-contentful-paint')[0]
   const kind=n.type==='reload'?'r':n.type==='back_forward'?'b':'n'
   const flag=(ms,limit)=>ms>0?(ms>=limit?'1':'0'):'x'
   report('v'+kind+flag(n.responseStart,800)+flag(n.domContentLoadedEventEnd,2000)+flag(n.loadEventEnd,3000)+flag(paint?.startTime,1800)+(matchMedia('(max-width: 760px)').matches?'c':'w'))
  }catch{}
 },650),{once:true})
})();
