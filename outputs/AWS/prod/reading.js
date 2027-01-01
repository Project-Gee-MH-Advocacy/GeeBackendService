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
 const heading=article.querySelector('h1')
 const byline=article.querySelector('.byline')
 const cover=document.createElement('div')
 cover.className='essay-cover'
 byline.nextElementSibling.classList.add('essay-opening')
 heading.before(cover)
 cover.append(heading,byline)

 // The shoreline stays at the same height across the full spread.
 const forest=(offset,scale)=>{
  let trees=''
  for(let i=0;i<42;i++){
   const x=i*5, y=100+32*Math.sin(i/27), h=(1-i/47)*(22+(i*23%39))
   trees+=`<path transform="translate(${x} ${y}) scale(${h/100})" d="M0-100 9-67 5-69 14-47 9-50 19-24 13-27 23 1H-23L-13-27-19-24-9-50-14-47-5-69-9-67Z"/>`
  }
  return `<g transform="translate(${offset} 0) scale(${scale} 1)" fill="#104554"><path d="M0 95Q108 123 212 131L247 137H0Z"/>${trees}</g>`
 }
 cover.insertAdjacentHTML('beforeend',`<svg aria-hidden="true" viewBox="0 0 900 170" fill="none" preserveAspectRatio="none">
 <defs>
  <linearGradient id="essay-water" x2="0" y2="1"><stop stop-color="#7fbbb9"/><stop offset="1" stop-color="#c5e1d8"/></linearGradient>
 </defs>
 <circle cx="660" cy="72" r="57" fill="#fff7d5"/><circle cx="660" cy="72" r="40" fill="#ffd18a"/>
 <path fill="#fffdf4" d="m532 54 54-2 20-5 19 1 11 4 53 2zm-368-23 58-3 23-5 28 3 9 3 63 2z"/>
 <path d="M302 58q10 0 16 7 4-7 14-9m-61-11q7 0 11 5 4-6 10-6m49 1q5 0 8 4 3-5 8-5" stroke="#3a676d" stroke-width="2.5" stroke-linecap="round"/>
 <path fill="#b1cecb" d="M0 60 160 52 232 74 269 71 326 98 344 91 378 97 410 108 453 96 476 104 520 87 536 88 564 72 591 77 620 57 668 87 800 61 900 43V130H0Z"/>
 <path fill="#78a8af" d="M0 52 35 57 89 32 107 36 134 14 161 38 175 37 222 73 238 72 260 78 301 100 355 100 385 111 416 115 448 122 495 115 535 104 578 94 615 99 659 80 694 78 737 50 750 52 789 27 812 44 824 41 858 70 900 62V127H0Z"/>
 <path fill="#fffdf2" d="m60 47 29-15 18 4 27-22 27 24 14-1 32 24-29-12-12 6-29-26-9 18-4-9-14 9-19-7zm642 28 35-25 13 2 39-25 23 17 12-3 34 29-34-19-7 6-20-14 5 11-14-14-28 24 1-8-18 8-6-4Z"/>
 <path fill="#4d8792" d="M0 55 95 66 144 53 198 77 258 83 333 114 397 123H0Zm520 68 96-16 52-19 37-2 59-24 46 6 90-16v71Z"/>
 <path fill="#28636a" d="m0 68 110 8 51 16 58 10 81 21H0ZM900 69 847 83 771 91 725 106 673 112 594 123H900Z"/>
 <path fill="url(#essay-water)" d="M0 123h900v47H0z"/>
 <path d="M260 131h63m74-3h33m-38 12h52m93-11h45m-257 24h32m125-4h64m45 9h73m-194 5h37" stroke="#fffcec" stroke-width="2" stroke-linecap="round" opacity=".8"/>
 ${forest(0,1)}${forest(900,-.82)}
 <path fill="#4c9191" opacity=".7" d="m0 137 247 1-84 6 18 3-130 11 27 3-78 9Zm900 0-207 1 112 9-32 3 127 15Z"/>
 </svg>`)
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
 article.querySelector('.essay-cover svg').setAttribute('preserveAspectRatio','xMidYMid slice');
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
