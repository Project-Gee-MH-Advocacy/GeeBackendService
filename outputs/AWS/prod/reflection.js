(()=>{
 const article=document.getElementById('reflection')
 if(!article||article.querySelector('.reflection-tools'))return
 const heading=article.querySelector('h1'),author=article.querySelector('small')
 const row=document.createElement('div')
 row.className='reflection-tools'
 author.before(row)
 row.append(author)
 row.insertAdjacentHTML('beforeend','<span aria-hidden="true"></span><label><span aria-hidden="true">Aa <svg width="13" height="13" viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="m3 6 5 5 5-5"/></svg></span><select aria-label="Text size"><option value="100">Regular</option><option value="135">Large</option><option value="200">Extra large</option></select></label>')
 const s=row.querySelector('select')
 const resize=()=>article.style.setProperty('--reading-scale',s.value/100)
 try{const saved=Number(localStorage.getItem('projectG.textPercent'));s.value=saved>=168?'200':saved>=118?'135':'100'}catch{}
 s.onchange=()=>{try{localStorage.setItem('projectG.textPercent',s.value)}catch{}resize()}
 resize()
 if(heading.textContent==='The Things We Remember')heading.innerHTML='The Things <em>We Remember</em>'
 const why=article.querySelector('nav a:first-child')
 why.insertAdjacentHTML('beforeend','<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M3 12h17m-7-7 7 7-7 7"/></svg>')
})()
