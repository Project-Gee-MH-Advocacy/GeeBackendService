;(()=>{
 // Failed loads of these two public assets get a single retry, even when diagnostics are off.
 let failure='resource'
 const tried=new Set()
 addEventListener('error',e=>{
  const node=e.target
  if(node===window)return
  failure='resource'
  if(!(node instanceof Element))return
  const css=node.matches('link[rel="stylesheet"][href="/style.css"]')
  const logo=node.matches('img[src="/Project-G.svg"]')
  failure=css?'r-css':logo?'r-logo':node.matches('link[rel~="icon"],link[rel="apple-touch-icon"]')?'r-icon':node.matches('img')?'r-image':'resource'
  if(!(css||logo)||tried.has(failure))return
  tried.add(failure)
  setTimeout(()=>{
   if(!node.isConnected)return
   if(css&&node.getAttribute('href')==='/style.css')node.href='/style.css?retry=1'
   if(logo&&node.getAttribute('src')==='/Project-G.svg'&&!node.naturalWidth)node.src='/Project-G.svg?retry=1'
  },200)
 },true)
})();
