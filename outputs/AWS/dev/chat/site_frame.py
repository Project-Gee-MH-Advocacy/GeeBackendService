"""Offline copies of the site masthead and footer, with no network dependencies."""
from pathlib import Path
import json,re

ROOT=Path(__file__).resolve().parents[3]
def parts():
    source=(ROOT/'index.html').read_text()
    css=(ROOT/'style.css').read_text().split('/* Illustrated patient guide */')[0]
    # Isolate the site's cascade from the reader and transcript styles.
    css=css.replace(':root',':host').replace('body','.pg-root').replace('.brand img','.brand .pg-shield')
    css+='.pg-root{display:block;min-height:0;background:none}.masthead svg{min-width:0}.pg-root>footer{margin:0}'
    if 'url(' in css or '</style' in css or '@import' in css:raise ValueError('External styles forbidden')
    header=source[source.index('<header'):source.index('</header>')+9]
    shield=(ROOT/'Project-G.svg').read_text().replace('<svg ', '<svg class="pg-shield" ',1)
    header=re.sub('<img src="/Project-G.svg"[^>]*>',lambda _:shield,header,count=1)
    footer=source[source.index('<footer>'):source.index('</footer>')+9]
    footer=re.sub('<nav id="adminTools".*?</nav>|<a id=adminlogin.*?</a>','',footer)
    def frame(tag,html):
        html=html.replace('href="/','referrerpolicy="no-referrer" href="https://gabrielisntcrazy.com/')
        return f'<gee-{tag}><template shadowrootmode="open"><style>{css}</style><div class="pg-root">{html}</div></template></gee-{tag}>'
    return dict(top=frame('banner',header),bottom=frame('footer',footer),style=STYLE)

STYLE="""gee-banner,gee-footer{display:block;width:100%;max-width:100%;min-width:0}
gee-banner{position:sticky;top:0;z-index:10}
.gee-chat[open]:has(>gee-banner){display:grid;grid-template-rows:auto auto minmax(145px,1fr) auto auto;overflow:auto}
@media(max-width:650px),(max-height:480px) and (max-width:960px){
 .gee-chat[open]>:is(gee-banner,gee-footer){display:none}
 .gee-chat[open]:has(>gee-banner){grid-template-rows:auto minmax(0,1fr) auto}
}"""

# Native dialogs make the rest of the page inert. Move the same two elements
# inside the open chat so navigation remains keyboard and pointer accessible.
HOOK="""
;(()=>{
 const chat=document.querySelector('dialog.gee-chat'),top=document.querySelector('gee-banner'),bottom=document.querySelector('gee-footer')
 if(!chat||!top||!bottom)return
 const sync=()=>{
  if(chat.open){chat.prepend(top);chat.append(bottom)}
  else{document.body.prepend(top);document.body.append(bottom)}
 }
 new MutationObserver(sync).observe(chat,{attributes:true,attributeFilter:['open']})
 sync()
})()
"""
def wrap(page,chat=True):
    if '<gee-banner>' in page:return page
    data=parts()
    head='<style>'+data['style']+'</style>'+data['top']
    page=page.replace('<main>',head+'<main>',1).replace('</main>','</main>'+data['bottom'],1)
    if chat and '</script>' in page:
        i=page.rindex('</script>')
        page=page[:i]+HOOK+page[i:]
    return page
if __name__=='__main__':print(json.dumps(parts()))
