;document.addEventListener('DOMContentLoaded',()=>{
 const form=document.querySelector('main.publicHome #auth')
 const nav=document.querySelector('body>.entry-info')
 if(!form||!nav||document.getElementById('zoom'))return
 const holder=document.createElement('div')
 holder.innerHTML='<button type="button" id="zoom" aria-label="Change text size" aria-expanded="false" aria-controls="sizes"><span aria-hidden="true">A<span>A</span></span><svg viewBox="0 0 24 24" aria-hidden="true"><path d="m6 9 6 6 6-6"/></svg></button><div id="sizes" hidden role="group" aria-label="Text size"><strong>Text size</strong></div>'
 const [zoom,sizes]=holder.children
 const landing=!!form.querySelector('.roleboxes')
 const header=document.querySelector('header.masthead')
 ;(landing?nav:header).append(zoom)
 nav.after(sizes)
 let percent=100,scaled=[],frame
 function resize(){
  scaled.forEach(el=>el.style.removeProperty('font-size'))
  scaled=[]
  if(percent===100)return
  const nodes=[...document.querySelectorAll('body>.entry-info>a,main.publicHome .login *,body>footer *')]
  scaled=nodes.filter(el=>el instanceof HTMLElement&&!el.closest('script,style,template,article,dialog,#sizes,#zoom')&&
   (el.matches('input,select')||[...el.childNodes].some(n=>n.nodeType===3&&n.data.trim())))
  const bases=scaled.map(el=>parseFloat(getComputedStyle(el).fontSize))
  scaled.forEach((el,i)=>el.style.setProperty('font-size',bases[i]*percent/100+'px','important'))
 }
 function toggle(open){
  sizes.hidden=!open
  zoom.setAttribute('aria-expanded',String(open))
 }
 zoom.onclick=()=>toggle(sizes.hidden)
 for(const [value,label] of [[100,'Standard'],[125,'Large'],[150,'Larger'],[200,'Largest']]){
  const btn=document.createElement('button')
  btn.type='button';btn.dataset.size=value;btn.textContent=label
  btn.setAttribute('aria-pressed',String(value===100))
  sizes.append(btn)
  btn.onclick=()=>{
   percent=value
   for(const item of sizes.querySelectorAll('button'))item.setAttribute('aria-pressed',String(item===btn))
   document.body.classList.toggle('entry-large',value!==100)
   resize();toggle(false);zoom.focus()
  }
 }
 addEventListener('keydown',e=>{
  if(e.key==='Escape'&&!sizes.hidden){e.preventDefault();toggle(false);zoom.focus()}
 })
 addEventListener('resize',()=>{if(percent!==100){cancelAnimationFrame(frame);frame=requestAnimationFrame(resize)}})
});
