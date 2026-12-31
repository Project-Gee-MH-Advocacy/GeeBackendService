"""Guest sign-in and public information only. No private account data."""
import ast,base64,json,re
from pathlib import Path
import sys
from html.parser import HTMLParser
from zipfile import ZipFile, ZIP_DEFLATED
root=Path(__file__).resolve().parents[2]
guide='https://www2.gov.bc.ca/assets/gov/health/managing-your-health/mental-health-substance-use/one_pager_involuntary_patients_all_ages_print_readypdf.pdf'
class Check(HTMLParser):
    def handle_starttag(self,tag,attrs):
        if tag in ['script','iframe','embed','object']: raise ValueError(tag)
        if tag=='form' and (dict(attrs).get('method')!='post' or dict(attrs).get('action')!='/rights'): raise ValueError('form')
        if tag=='input':
            fields=dict(attrs)
            local='name' not in fields and (fields.get('id')=='nickname' or fields.get('class')=='remember-name')
            if not local and fields.get('name') not in ('nickname','rights','waiver','role'):raise ValueError('input')
        for k,v in attrs:
            if tag=='a' and k=='href' and v in ('https://www.psychiatry.org/getmedia/fd3dfaad-d409-4e94-8605-0350adec5b91/APA-DSM5TR-PersistentDepressive.pdf','https://www.pilotmd.ca/wp-content/uploads/2023/07/DEPRESSION-AND-ANTIDEPRESSANT-MEDICATIONS.pdf#page=5','https://www.cbc.ca/news/canada/british-columbia/plane-crash-mission-bc-1.5665679','https://tc.canada.ca/en/aviation/medical-fitness-aviation/apply-manage-aviation-medical-certificate/medical-certificate-categories'):continue
            if tag=='a' and k=='href' and v in ('https://988.ca/?oai_link_source=model_response_hotline','tel:988?oai_link_source=model_response_hotline','sms:988?oai_link_source=model_response_hotline'):continue
            if tag=='a' and k=='href' and v=='mailto:icareaboutyou@projectgee.com':continue
            if tag=='a' and k=='href' and v=='https://github.com/Project-Gee-MH-Advocacy':continue
            if tag=='a' and k=='href' and v in ('https://projectgee.com/my-story#original-messages','https://projectgee.com/my-story#original-email'):continue
            if k.startswith('on') or (k in ('href','src') and v not in ['#shape','/story-home.jpg','/story-wedding.jpg','/story-first-night.jpg','/story-harbour.jpg','/story-flight.jpg','/story-mug.jpg','/form-signed.png','/form-admission.png','/my-story','/rights/why-gee','/rights/operating-contract','/rights/data-sources','/rights/privacy','/landing','/style.css','/Project-G.svg','https://aws.amazon.com/bedrock/',guide]): raise ValueError(k)

class BookCheck(Check):
    def handle_starttag(self,tag,attrs):
        if tag in ('template','form','input','style','base','meta','link'):raise ValueError(tag)
        if tag=='a':
            href=dict(attrs).get('href','')
            if href in ('/rights/why-gee','/rights/operating-contract','/rights/data-sources','/rights/privacy'):return super().handle_starttag(tag,[(k,v) for k,v in attrs if k!='href'])
            if not re.fullmatch(r'https://[a-z0-9.-]+/[^\s]*|tel:\+1[0-9]{10}|mailto:[a-zA-Z0-9.@-]+',href):
                raise ValueError(href)
            attrs=[(k,v) for k,v in attrs if k!='href']
        super().handle_starttag(tag,attrs)

def enable_preview(markup):
    old='<button class="gee-launch" type="button" disabled>'
    if markup.count(old)!=1:raise ValueError('Missing preview launcher')
    return (markup.replace(old,'<button class="gee-launch" type="button">')
            .replace('AI Powered Chat Bot','Ask about your rights in B.C. Gee drafts an answer and checks it against public sources.<span class="gee-mode">Opens ProjectGee.com in a new tab</span>')
            .replace('>Coming Soon</span>','>Gee AI ↗</span>'))

def practical_script():
    import hashlib
    raw=(root/'AWS/practical.js').read_bytes()
    if hashlib.sha256(raw).hexdigest()!='1bdad33e48a1bd024b068a0e417a32b3ffc884948518188f1ef207de580e9fdf' or b'</script' in raw.lower():
        raise ValueError('Check the practical answers against the cited source edition')
    return raw.decode()

ORACLE_JS=(root/'AWS/oracle.js').read_text()
ORACLE_CSS=(root/'AWS/oracle.css').read_text()
if '</script' in ORACLE_JS.lower() or '</style' in ORACLE_CSS.lower():raise ValueError('Unexpected Oracle markup')
PRACTICAL_CSS=(root/'AWS/practical.css').read_text()

def preview_script():
    import hashlib
    folder=Path(__file__).resolve().parents[1]
    evidence=(folder/'evidence.json').read_bytes()
    if hashlib.sha256(evidence).hexdigest()!='47511d4cd214074bb587df211ff209a628e4991ca0a8ff491502a2e7203f534c':
     raise ValueError('Recheck source passages and conditions before changing the edition')
    policy=(folder/'check-evidence.js').read_bytes()
    if hashlib.sha256(policy).hexdigest()!='5ec68d45d732a8d55b7470f19b2bc0d8ba22c4c4574b07dcf0e2974028649a4f':
     raise ValueError('Check each rule against the evidence before approving a new policy')
    checker=policy.decode().replace('__APPROVED_PUBLIC_EVIDENCE__',evidence.decode())
    import json
    # The original founder checker covers four rights topics. The practical cards are pinned separately. Keep patient-specific language off other routes.
    approved=json.loads(evidence)
    subset={k:approved[k] for k in ('notice','advisor','panel','form')}
    checker=checker.replace(evidence.decode(),json.dumps(subset,ensure_ascii=False))
    for group in ('claims','admission','opinion','directory'):
        start,end='// Patient '+group+' only','// End patient '+group
        if checker.count(start)!=1 or checker.count(end)!=1:raise ValueError('Evidence section missing')
        checker=checker[:checker.index(start)]+checker[checker.index(end)+len(end):]
    if '</script' in checker.lower():raise ValueError('Unexpected evidence markup')
    js=checker+'\n;'+ORACLE_JS+'\n;'+practical_script()+';'+"document.addEventListener('DOMContentLoaded',()=>{\n const chapters=document.querySelectorAll('.book-pages > details.chapter')\n if(chapters.length===6&&location.pathname==='/rights')geePractical.guide(chapters,true)\n})\n"+';'+Path(__file__).with_name('gee-preview.js').read_text()
    if '</script' in js.lower():raise ValueError('Unexpected script terminator')
    return '(function(){'+js+'})();\n'

def guest_book(app,notice):
    start='<section class="advocacy guest-home book">'
    book=start+app.split(start,1)[1].split('`',1)[0]
    # The reflection is served only on its own route.
    book,count=re.subn(r'<div class="personal-account">.*?</div>','',book,flags=re.S)
    warning=app.split('const rightsWarning=`',1)[1].split('`',1)[0]
    origin=app.split('function geeOrigin(){',1)[1].split('`',2)[1]
    book=book.replace('${geeOrigin()}',origin)
    book=book.replace('${notice}',notice).replace('${rightsWarning}',warning)
    if count!=1 or '${' in book or 'Gabriel says' in book or book.count('class="rights-warning"')!=9:
        raise ValueError('Unexpected guide content')
    book=enable_preview(book)
    book=book.replace('<a href="/rights/', '<a target="_blank" rel="noopener noreferrer" href="/rights/')
    BookCheck().feed(book)
    css=(root/'style.css').read_text().split('/* Illustrated patient guide */',1)[1]
    # Keep local Activity styles and the location-sharing controls outside the public guide.
    start,marker,tail=css.partition('\n/* Owner activity */')
    if marker:
        _,end,remainder=tail.partition('/* End owner activity */\n')
        if not end:raise ValueError('Unclosed owner-only styles')
        css=start+remainder
    for name in ('scenes','phone','forms','advisor'):
        filename='rights-'+name+'.jpg'
        image=base64.b64encode((root/filename).read_bytes()).decode()
        css=css.replace('url(/'+filename+')','url(data:image/jpeg;base64,'+image+')')
    if 'url(' in css.lower().replace('url(data:image/jpeg;base64,','') or '@import' in css.lower() or '</style' in css.lower():
        raise ValueError('Unexpected style')
    start='function setupRightsBook(book){'
    js=preview_script()+start+re.split(r'(?m)^}$',app.split(start,1)[1],maxsplit=1)[0].rstrip()+'\n}\ndocument.addEventListener("DOMContentLoaded",()=>setupRightsBook(document.querySelector(".book")))'
    if '</script' in js.lower():raise ValueError('Unexpected controls')
    return f'<template id="rightsGuide"><style nonce="BOOK_NONCE">{css}{PRACTICAL_CSS}{ORACLE_CSS}</style>{book}<script nonce="BOOK_NONCE">{js}</script></template>'

def public_story():
    story=(root/'index.html').read_text().split('<template id="myStory">',1)[1].split('</template>',1)[0]
    Check().feed(story)
    for filename in ('story-home.jpg','story-wedding.jpg','story-first-night.jpg','story-harbour.jpg','story-flight.jpg','story-mug.jpg','form-signed.png','form-admission.png'):
        mime,magic=('image/png',bytes.fromhex('89504e470d0a1a0a')) if filename.endswith('.png') else ('image/jpeg',bytes.fromhex('ffd8ff'))
        photo=(root/filename).read_bytes()
        src=f'src="/{filename}"'
        if not photo.startswith(magic) or len(photo)>500000 or story.count(src)!=1:
            raise ValueError('Unexpected story photo')
        story=story.replace(src,f'src="data:{mime};base64,'+base64.b64encode(photo).decode()+'"')
    return story

# A deliberate new-tab navigation to the owner's Mac. Never probe the local
# server, include a return URL, or put credentials on either public origin.
ADMIN_CSS=PRACTICAL_CSS+"""
body>footer:has(a.mac-admin){padding-inline:clamp(14px,2vw,32px);color:#415e67}
body>footer .release-meta{display:inline-flex;align-items:center;gap:12px;white-space:nowrap}
body>footer .release-meta code{font:500 11px/1.3 ui-monospace,monospace;color:#536b74;background:none;padding:0}
body>footer:has(a.mac-admin) .release-meta a.mac-admin{
 position:relative;inset:auto;display:inline-flex;align-items:center;min-height:44px;
 padding:0;background:none;border:0;box-shadow:none;border-radius:0;color:#225e61;
 font:500 12px/1.3 system-ui,sans-serif;text-decoration:underline;text-underline-offset:3px;
 text-decoration-color:#80a7a7;white-space:nowrap
}
body>footer .release-meta a.mac-admin:hover{color:#003d39;text-decoration-color:currentColor}
body>footer .release-meta a.mac-admin:focus-visible{outline:2px solid #1471aa;outline-offset:2px}
body>footer:has(.release-meta)>span>small{display:flex;align-items:center;flex-wrap:wrap;gap:0 14px}
@media(min-width:961px){
 body>footer:has(.release-meta)>span{width:100%;text-align:right}
 body>footer:has(.release-meta)>span>small{justify-content:flex-end;margin:0;border:0;padding:0}
 body>footer:has(.release-meta) .release-meta{position:relative;padding-left:14px}
}
@media(min-width:961px){body>footer .release-meta:before{content:"";position:absolute;inset:14px auto 14px 0;border-left:1px solid #b7cecd}}
@media(min-width:961px) and (max-width:1399px){body>footer:has(.release-meta)>span{text-align:center}body>footer:has(.release-meta)>span>small{justify-content:center;position:relative;padding-inline:155px;min-height:44px}body>footer:has(.release-meta) .release-meta{position:absolute;right:0;bottom:0}}
@media(max-width:960px){
 body>footer:has(.release-meta)>span>small{justify-content:space-between}
 body>footer .release-meta{margin-left:auto}
 body>footer:has(a.mac-admin) .release-meta a.mac-admin{display:none}
}
@media(min-width:761px) and (max-width:1399px){
 body>footer:has(.release-meta)>span{display:block;width:100%;text-align:center}
 body>footer:has(.release-meta)>span>small{width:100%;box-sizing:border-box}
}
body dialog.gp-issue[open]{position:static;inset:auto;box-sizing:border-box;width:100%;max-width:720px;max-height:none;margin:12px auto;box-shadow:none}
body dialog.gp-issue[open]{max-width:440px;margin:0 auto;overflow:auto;min-height:0}
:is(.gp-bar,.chat-tools):has(+.gp-issue[open])~:not(.gp-issue){display:none!important}
body a.mac-admin[target="_blank"]::after,header a.hosting[target="_blank"]::after,
body :is(.gee-story,.service-page[data-panel="story"]) a[target="_blank"]:not(.direct-source):not([href*="one_pager_involuntary_patients"])::after{
 content:"↗" / "opens in a new tab";display:inline-block;font:600 .9em/1 system-ui;margin-inline-start:.23em
}
@media print{body>footer .release-meta{display:none}}
"""

def admin_footer(page):
    end='</small></span></footer>'
    if page.count(end)!=1:raise ValueError('Expected one shared public footer')
    # Temporary release UID. Display only its last seven characters.
    release_uid='a6f2776f-b27f-4180-ab54-d1e2b8e8e45c'
    link=(f'<span class="release-meta"><code>v{release_uid[-7:]}</code>'
          '<a class="mac-admin" href="http://127.0.0.1:46921/admin#prod-telemetry" '
          'target="_blank" rel="noopener noreferrer" referrerpolicy="no-referrer">Admin Login</a></span>')
    return page.replace(end,link+end)

def package():
    html=(root/'index.html').read_text()
    story=html.split('<template id="myStory">',1)[1].split('</template>',1)[0]
    reflection=html.split('<template id="personalReflection">',1)[1].split('</template>',1)[0]
    header=html[html.index('<header'):html.index('</header>')+9].replace('/landing#my-story','/my-story')
    footer=html[html.index('<footer>'):html.index('</footer>')+9]
    support=footer[footer.index('<aside class="crisis-help"'):footer.index('</aside>')+8]
    copyright=footer[footer.index('<span>'):footer.index('</span>')+7]
    app=(root/'app.js').read_text()
    pictures=ast.literal_eval(app.split('const pictures=',1)[1].split('const legalFields=',1)[0].strip())
    scene=app.split('const entranceArt=`',1)[1].split('`',1)[0]
    launch_start='<button class="gee-launch" type="button" disabled>'
    launch_button=enable_preview(launch_start+app.split(launch_start,1)[1].split('</button>',1)[0]+'</button>')
    roles=ast.literal_eval(app.split('const roleLabels=',1)[1].splitlines()[0])+['Involuntarily Committed Patient']
    notice=app.split('const notice=`',1)[1].split('`',1)[0]
    def tile(i):
        checked='checked' if i==3 else ''
        return f'<label><input type="radio" name="role" value="{i}" {checked} required><span><svg aria-hidden="true" viewBox="0 0 48 48"><path d="{pictures[i]}"/></svg><b>{roles[i]}</b></span></label>'
    html=f'''<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="robots" content="noindex,nofollow"><link rel="icon" href="/Project-G.svg"><link rel="privacy-policy" href="/rights/privacy"><link rel="stylesheet" href="/style.css"><title>Project Gee</title></head>
<body class="signedout">{header}<div class="entry-info" role="navigation" aria-label="About Gee"><a href="/rights/why-gee"><svg aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round" stroke-linecap="round"><circle cx="12" cy="12" r="9.5"/><path d="m16.5 7.5-3 6-6 3 3-6z" fill="#b4e4db"/></svg>Why Gee?</a><a href="/rights/operating-contract"><svg aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round" stroke-linecap="round"><path d="M13 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V9zM13 2v7h7M8 14h8M8 18h5"/></svg>AI contract</a><a href="/rights/data-sources"><svg aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round" stroke-linecap="round"><path d="M12 6Q8 3 2 4v15q6-1 10 2 4-3 10-2V4q-6-1-10 2v15"/></svg>Data Sources (KB)</a><a href="/rights/privacy"><svg aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round" stroke-linecap="round"><path d="M12 2Q7 5 3.5 5.5V11q0 7 8.5 11 8.5-4 8.5-11V5.5Q17 5 12 2Z" fill="#d8f1eb"/><path d="m8.5 12 2.5 2.5 5-5"/></svg>Privacy</a></div><main class="publicHome"><section class="pad login">
<!--entry--><div class="entry-sky"><a class="story-link" href="/my-story" target="_blank" rel="noopener noreferrer" aria-label="My Story. My Mission. (opens in a new tab)"><span>My Story. My Mission.</span></a><h1>Sign in</h1>{scene}</div>
<a class="guide-strip" tabindex="0" href="{guide}" target="_blank" rel="noopener noreferrer"><svg class="symbol" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round" stroke-linecap="round" aria-hidden="true"><path d="M5 2h9l5 5v15H5z M14 2v6h5 M9 12h6 M9 16h6"></path></svg><span><b>Official B.C. rights guide</b><span>No sign-in required · PDF</span></span><svg class="symbol" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round" stroke-linecap="round" aria-hidden="true"><path d="M5 19 19 5M6 5h13v13"></path></svg></a>

{launch_button}
<form id="auth" method="post" action="/rights" autocomplete="off">
<fieldset class="roleboxes"><legend>Choose your role</legend><div class="roleGroups">
<div class="privateRoles"><small>Gabriel’s private records</small><div>{''.join(tile(i) for i in range(3))}</div></div>
<div class="advocacyRole"><small>Advocacy</small>{tile(3)}</div></div></fieldset>
<p class="unavailable" role="status">Private account sign-in is not available yet. Choose Involuntarily Committed Patient to view public resources.</p>
<template id="patient-layout"><div class="nickline"><label for="nickname">Nickname</label></div>
<p class="nickhelp" id="nickhelp"><strong>You don’t need to use your real name.</strong> No password needed.</p></template>
<div class="advocacy" id="advocacy">
<p>Choose any nickname. It can be made up.<br><strong>You don’t need to use your real name.</strong> No password needed.</p>
<label for="nickname">Nickname</label><input type="hidden" name="nickname" value="Guest"><input id="nickname" maxlength="32" autocomplete="off" required pattern="[\\p{{L}}\\p{{M}}0-9_’\\x2D]{{1,32}}" title="One nickname, up to 32 characters without spaces">
<div class="remember-row"><label><input type="checkbox" class="remember-name" checked>Remember my nickname on this device</label><button type="button" class="forget-name" hidden>Forget nickname</button></div>
<fieldset class="rights" tabindex="-1"><legend>Would you like to learn more about your rights?</legend>
<div><label><input type="radio" name="rights" value="yes" required>Yes</label><label><input type="radio" name="rights" value="no" required>No</label></div>
</fieldset>
<div class="alternative">
 <p role="status">You can still read the official guide without signing in.</p>
 <a class="open-pdf" tabindex="0" href="{guide}" target="_blank" rel="noopener noreferrer">Open the official PDF <svg class="symbol" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round" stroke-linecap="round" aria-hidden="true"><path d="M5 19 19 5M6 5h13v13"></path></svg></a>
 <button class="change" type="button" tabindex="0" hidden>Change my answer</button></div>
<details><summary>Important information and liability waiver</summary>{notice}</details>
<label class="waiver"><input type="checkbox" name="waiver" value="2026-12-30.1" required>I have read and agree to the liability waiver above.</label>
<button class="wide primary" type="submit">Continue</button></div></form><!--end-entry-->
<p class="official"><a href="{guide}" rel="noreferrer">Open the official B.C. rights guide without signing in (PDF) ↗</a></p>
{reflection}
<template id="storyPage">{story}</template>
</section></main><footer>{support}{copyright}</footer></body></html>'''
    css=(root/'style.css').read_text().split('/* Illustrated patient guide */')[0]+"""
body.signedout main.publicHome{width:min(94%,920px);margin:clamp(18px,4vh,42px) auto;display:block}
.publicHome .login{max-width:none;width:100%;padding:clamp(18px,4vw,42px)}
.publicHome h1{font-size:clamp(32px,4vw,42px);margin:0 0 20px}
.publicHome .reflection{font-size:18px;max-width:62ch}
.publicHome .advocacy{margin-top:18px;font-size:17px}
.publicHome .rights legend{font-size:17px}
.publicHome details{margin:20px 0}
.publicHome summary,.publicHome a{cursor:pointer;color:#00635a;font-weight:600}
.masthead a#logout{display:flex;align-items:center;padding:6px 10px;border:1px solid #81abbc;font-size:13px} .publicHome .official{margin-top:24px;line-height:1.5}
.publicHome .unavailable,.publicHome .declined,.publicHome #auth:has(.privateRoles :checked) #advocacy,.publicHome #auth:has([value=no]:checked) button{display:none}
.publicHome #auth:has(.privateRoles :checked) .unavailable,.publicHome #auth:has([value=no]:checked) .declined{display:block;padding:14px;background:#e9f4f6;line-height:1.55}
.publicHome #advocacy .waiver{display:flex;gap:12px}
.publicHome #advocacy .waiver input{width:22px;min-height:22px;height:22px}
"""
    svg=(root/'Project-G.svg').read_text()
    for data in [html,svg]: Check().feed(data)
    html=admin_footer(html.replace(story,public_story(),1))
    css+=Path(__file__).with_name('entry.css').read_text()+ADMIN_CSS+ORACLE_CSS
    if 'url(' in css.lower() or '@import' in css.lower():raise ValueError('external stylesheet reference')
    # Keep the reader script inside the article that the route handler extracts.
    essay=Path(__file__).with_name('reflection.js').read_text()
    if '</script' in essay.lower() or reflection.count('</article>')!=1 or html.count(reflection)!=1:
        raise ValueError('Unexpected reflection markup')
    html=html.replace(reflection,reflection.replace('</article>','<script nonce="ENTRY_NONCE">'+essay+'</script></article>'),1)
    reading=Path(__file__).with_name('reading.js').read_text()
    if '</script' in reading.lower():raise ValueError('Unexpected story script')
    html=html.replace('</article></template>','</article><script nonce="ENTRY_NONCE">'+reading+'</script></template>',1)
    html=html.replace('</body>',guest_book(app,notice)+'</body>')
    entry=Path(__file__).with_name('entry.js').read_text()
    # Reuse the existing illustration in the separate patient sign-in view.
    entry=entry.replace('"__PATIENT_INLET__"',json.dumps(scene).replace('<',r'\u003c'))
    if '</script' in entry.lower():raise ValueError('Unexpected entry script')
    entry=r''';document.addEventListener('DOMContentLoaded',()=>{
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
'''+entry
    html=html.replace('<!--end-entry-->', '<script nonce="ENTRY_NONCE">'+entry+'\n'+preview_script()+'</script><!--end-entry-->')
    return {'index.html':html.encode(),'style.css':css.encode(),'Project-G.svg':svg.encode()}
if __name__=='__main__':
    with ZipFile(sys.argv[1],'w',ZIP_DEFLATED) as z:
        for name,data in package().items():z.writestr(name,data)
