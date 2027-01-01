;(()=>{
 // This site embeds the stylesheet and shield. Fall back to a separate PNG if the shield cannot decode.
 let failure='resource'
 let retried=false
 addEventListener('error',e=>{
  const node=e.target
  if(node===window)return
  failure='resource'
  if(!(node instanceof Element))return
  const logo=node.matches('.brand img')
  failure=logo?'r-logo':node.matches('link[rel~="icon"],link[rel="apple-touch-icon"]')?'r-icon':node.matches('link[rel="stylesheet"]')?'r-css':node.matches('img')?'r-image':'resource'
  if(!logo||retried||!node.isConnected)return
  retried=true
  node.src='/apple-touch-icon.png'
 },true)
})();
