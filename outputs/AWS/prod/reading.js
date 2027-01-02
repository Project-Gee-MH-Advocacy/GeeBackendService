// Navigation for the public story. No member API or additional session requests.
(function(){
 const $=id=>document.getElementById(id)
 const article=document.querySelector('main article.gee-story')
 if(!article)return
 prepareStory(article)
 prepareStoryShare(article)
 // The original messages and email have independent, bookmarkable views.
 // Hash navigation works with the browser's own Back and Forward controls.
 if(article.querySelector('.story-source')){
  const storyTitle=document.title
  const back=article.querySelector('.essay-tools > a')
  const home=back.getAttribute('href')
  const homeText=back.lastChild.textContent
  let previous=null
  function syncSource(){
   if(!article.isConnected){removeEventListener('hashchange',syncSource);return}
   const target=document.getElementById(location.hash.slice(1))
   const source=target?.matches('.story-source')&&article.contains(target)?target:null
   const from=previous
   previous=source
   // Keep one return action next to the text-size control, even on a narrow phone.
   const returnTo=source?.querySelector('.source-back')
   back.setAttribute('href',returnTo?.getAttribute('href')||home)
   back.lastChild.textContent=returnTo?'Back to story':homeText
   article.classList.toggle('reading-source',Boolean(returnTo))
   document.title=source?source.dataset.title+' | Project Gee':storyTitle
   const link=from&&article.querySelector('.source-link[href="#'+from.id+'"]')
   const origin=target?.closest('.source-origin')||link?.closest('.source-origin')
   const focus=source||origin?.querySelector('.source-link')
   if(!focus)return
   requestAnimationFrame(()=>{
    if(!focus.isConnected||!focus.getClientRects().length)return
    focus.focus({preventScroll:true})
    if(source)window.scrollTo({top:0,behavior:'instant'})
    else origin.scrollIntoView({block:'start',behavior:'instant'})
   })
  }
  addEventListener('hashchange',syncSource)
  syncSource()
 }
 if($('logout'))signedStoryNavigation(article,true)
function signedStoryNavigation(art,guest){
 const icon=d=>'<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.85" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="'+d+'"/></svg>'
  const out=document.querySelector('header #logout')
  if(!out||art.classList.contains('signed-reader'))return
  const link=art.querySelector('.essay-tools a'),last=art.querySelector(':scope > a[href="/landing"]')
  if(!link||!last)return
  art.classList.add('signed-reader')
  out.insertAdjacentHTML('afterbegin',icon('M10 4H4v16h6m-1-8h12m-5-5 5 5-5 5'))
  const backIcon=icon('M20 12H4m7-7-7 7 7 7')
  const target=guest?'/rights':'/landing',name=guest?'Back to my guide':'Back to Project Gee'
  for(const a of [link,last]){
   a.href=target
   a.setAttribute('aria-label',name)
   a.innerHTML=backIcon+'<span><span class="return-prefix">Back to </span>'+(guest?'my guide':'Project Gee')+'</span>'
  }
  const bar=document.createElement('nav')
  bar.className='story-exit'
  bar.setAttribute('aria-label','After the story')
  last.before(bar)
  bar.append(last)
  bar.insertAdjacentHTML('beforeend','<a class="up" href="#chapters">Chapters'+icon('M12 20V4m-7 7 7-7 7 7')+'</a>')
  bar.querySelector('.up').onclick=e=>{
   e.preventDefault()
   art.querySelector('.essay-tools').scrollIntoView({block:'center',behavior:'instant'})
   document.getElementById('chapter').focus({preventScroll:true})
  }
  const pdf=art.querySelector('p.official a')
  pdf.innerHTML='Official B.C. rights guide (PDF)'+icon('M10 5H5v14h14v-5M11 13l9-9m-7 0h7v7')
}
function prepareStoryShare(article){
 const share=article.querySelector('.story-share')
 if(!share)return
 const button=share.querySelector('button'),status=share.querySelector('[role=status]')
 button.hidden=location.protocol!=='https:'
 button.onclick=async()=>{
  const url=new URL('/my-story',location.origin).href
  try{
   await navigator.clipboard.writeText(url)
   status.textContent='Story link copied.'
  }catch{
   status.textContent=url
  }
 }
 function connect(){
  const count=document.getElementById('visitorCount')
  if(!count)return
  const update=()=>{
   const value=count.textContent.trim()
   const visits=share.querySelector('.share-visits')
   visits.hidden=!/^\d{1,3}(,\d{3})*$/.test(value)
   share.querySelector('.share-intro').hidden=!visits.hidden
   visits.querySelector('strong').textContent=value
  }
  update()
  new MutationObserver(update).observe(count,{childList:true,characterData:true,subtree:true})
 }
 if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',connect,{once:true})
 else connect()
}
 function prepareStory(article){
 const chapters=[...article.querySelectorAll('h2')]
 const tools=document.createElement('nav')
 tools.className='essay-tools'
 tools.setAttribute('aria-label','Story navigation')
 tools.innerHTML='<a href="/landing">← Project Gee</a><select aria-label="Jump to a section"><option value="">Jump to section</option></select>'
 const menu=tools.querySelector('select')
 chapters.forEach((chapter,i)=>menu.add(new Option(chapter.textContent,String(i))))
 menu.onchange=()=>{
  const chapter=chapters[menu.value]
  if(!chapter)return
  chapter.tabIndex=-1
  chapter.focus({preventScroll:true})
  chapter.scrollIntoView({block:'start'})
  menu.value=''
 }
 article.prepend(tools)
 const nav=article.querySelector('.essay-tools');
 nav.id='chapters';menu.id='chapter';menu.options[0].textContent='Chapters';
 nav.querySelector('a').innerHTML='<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M20 12H4m7-7-7 7 7 7"/></svg>Project Gee';
 const jump=document.createElement('label');jump.textContent='Chapters';jump.append(menu);nav.append(jump);
 nav.insertAdjacentHTML('beforeend','<label><span>Text size</span><select aria-label="Text size" id="size"><option value="100">Regular</option><option value="135">Large</option><option value="200">Extra large</option></select></label>');
 article.querySelectorAll('h2').forEach((head,i)=>{
   head.dataset.chapterNumber=String(i+1).padStart(2,'0')
   const a=document.createElement('a');a.href='#chapters';a.className='chapter-return';a.textContent='Chapter '+(i+1)+' of '+chapters.length+' · Chapters ↑';head.before(a);
   a.onclick=e=>{e.preventDefault();nav.scrollIntoView({block:'center'});menu.focus({preventScroll:true})}
 });
 const text=[...article.querySelectorAll('p,figcaption,h2,.chapter-return,.letter-subject,.source-link,.source-back')].filter(el=>!el.closest('.essay-cover'));
 const size=article.querySelector('#size');
 const key='projectG.textPercent'
 try{const saved=Number(localStorage.getItem(key));size.value=saved>=168?'200':saved>=118?'135':'100'}catch{}
 function resizeEssay(){
  const zoom=Number(size.value)/100;
  text.forEach(t=>t.style.fontSize='');
  const bases=text.map(t=>parseFloat(getComputedStyle(t).fontSize));
  text.forEach((el,i)=>{
   const scaled=(bases[i]*zoom)+'px';
   el.style.fontSize=zoom===1?'':el.matches('h2')?'min(15vw,'+scaled+')':scaled;
  });
  size.previousElementSibling.textContent=zoom===1?'Text size':zoom===1.35?'Large':'Extra large';
 };
 size.onchange=()=>{
  try{localStorage.setItem(key,size.value)}catch{}
  resizeEssay()
 }
 resizeEssay()
 let width=article.clientWidth
 const observer=new ResizeObserver(()=>{
  if(!article.isConnected){observer.disconnect();return}
  if(width===article.clientWidth)return
  width=article.clientWidth
  // Wait for layout to settle before enlarged text changes the article height.
  if(size.value!=='100')requestAnimationFrame(()=>{
   if(article.isConnected)resizeEssay()
  })
 })
 observer.observe(article)
}
})()
