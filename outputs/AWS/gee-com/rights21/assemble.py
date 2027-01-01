"""Add the V22 rights guide to an existing verified Project Gee patient package."""
import base64, hashlib, sys, zlib
from pathlib import Path
def assemble(original):
    before, home, guide, sources, tail=original.split('<!--GEE_PAGE-->')
    assert 'geeRights21' not in original and original.count('GEE_NONCE')==4
    asset=Path(__file__).with_name('guide.html').read_bytes()
    if b"dataset.release='gee-22'" not in asset or b'Version 22' not in asset:
        raise ValueError('Missing V22 guide')
    digest=hashlib.sha256(asset).hexdigest()
    packed=base64.b64encode(zlib.compress(asset,9)).decode()
    if len(packed)>256*1024 or len(asset)>512*1024:raise ValueError('Guide exceeds monitor limits')
    overlay='<template id="geeRights21">'+packed+'</template>'
    start='<script nonce="GEE_NONCE">'
    prefix,script=tail.split(start,1)
    body,rest=script.split('</script>',1)
    # Existing topic, deep-link and classic routes retain the original application.
    loader="""if(location.pathname==='/rights'&&!location.search&&!location.hash&&window.DecompressionStream&&window.crypto?.subtle&&document.getElementById('geeRights21')){
(async(nonce)=>{
const binary=atob(document.getElementById('geeRights21').content.textContent)
const bytes=await new Response(new Blob([Uint8Array.from(binary,c=>c.charCodeAt(0))]).stream().pipeThrough(new DecompressionStream('deflate'))).arrayBuffer()
const hash=Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',bytes)),x=>x.toString(16).padStart(2,'0')).join('')
if(hash!=='DIGEST21')throw Error('Unexpected guide')
const page=new DOMParser().parseFromString(new TextDecoder().decode(bytes),'text/html')
const source=page.querySelector('script')
const run=document.createElement('script')
run.nonce=nonce;run.textContent=source.textContent;source.remove()
const styles=document.createElement('style')
styles.nonce=nonce;styles.textContent=[...page.querySelectorAll('style')].map(e=>e.textContent).join('\\n')
document.head.querySelectorAll('style').forEach(e=>e.remove())
document.head.append(styles)
document.title=page.title
document.body.replaceChildren(...page.body.childNodes)
document.body.append(run)
})(document.currentScript.nonce).catch(()=>location.replace('/rights?view=classic'))
}else{
""".replace('DIGEST21',digest)
    tail=prefix+start+loader+body+'\n}\n</script>'+rest
    out='<!--GEE_PAGE-->'.join([before,home,overlay+guide,sources,tail])
    assert out.count('GEE_NONCE')==4 and len(out.encode()) < 6000000
    assert out.split('<!--GEE_ESSAY-->')[1]==original.split('<!--GEE_ESSAY-->')[1]
    return out
if __name__=='__main__':
    Path(sys.argv[2]).write_text(assemble(Path(sys.argv[1]).read_text()))
