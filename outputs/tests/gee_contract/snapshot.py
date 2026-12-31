"""Export only synthetic test adapters and executable guard paths. Run on the project Mac."""
import ast, json, re, hashlib
from pathlib import Path
here = Path(__file__).resolve().parent
workspace = here.parents[3]
local = workspace/'be/outputs/Local'
preset = workspace/'che/outputs/Gee-Chat.html'
out = here/'fixture.json'

def snapshot():
    data = {}
    for mode, path in [('mac',local/'Gee.html'), ('preset',preset)]:
        page = path.read_text()
        start = page.index('function mountGeeChat(')
        js = page[start:page.index('</script>',start)]
        # No artwork, reference library, personal contacts, reader or info templates in CI.
        js = re.sub('<svg .*?</svg>', lambda m: '<svg class="gc-mark"></svg>' if 'class="gc-mark"' in m.group() else '<svg></svg>', js, flags=re.S)
        js = re.sub(r"const address='[\w.+-]+@[\w.-]+\.[a-z]+'", "const address='hello@example.invalid'", js)
        # Replace the directory data only. Keep the real complaint routing and
        # renderer under test and reject an unexpected schema before writing.
        if ' const colleges=' in js:
            a = js.index(' const colleges=')
            b = js.index(' function collegeSections(', a)
            if not all(k+':' in js[a:b] for k in ('physicianComplaint','nurseComplaint')):
                raise ValueError('Unexpected complaint directory')
            js = js[:a] + """ const colleges=Object.fromEntries(['physicianComplaint','nurseComplaint'].map(key=>[key,{
  title:key,label:'Fictional '+key,intro:'Synthetic directory',steps:['Read the fictional form.'],
  help:'Synthetic help',url:'https://example.invalid/'+key
 }]))
""" + js[b:]
        js = js[:js.index(' const act=')] + """ const refs=Object.fromEntries(
 ['notice','advisor','hearing','form','board','glossary','physicianComplaint','nurseComplaint'].map(k=>[k,[k,'https://example.invalid/'+k,'00000000','Synthetic reference']]))
""" + js[js.index(' const home='):]
        js = re.sub(r'const kind=\{(?:"[A-F0-9]{8}": "[^"]+"(?:, )?)+\}\[id\]', "const kind='Synthetic source'", js)
        if re.search(r'@(?!:|example\.invalid\b(?!\.))|/Users/|[A-F0-9]{8} · SEQ|<template|data:image|https?://(?!example\.invalid/)|\b\d{3}[-. ]\d{3}[-. ]\d{4}\b|\d{10,}|6BEB2BE4|__GEE_INFO__|BEGIN .* KEY',js):
            raise ValueError('Unexpected non-fixture content, inspect locally')
        data[mode] = js
    source = (local/'preview.py').read_text()
    funcs = {n.name:ast.get_source_segment(source,n) for n in ast.parse(source).body
             if isinstance(n,ast.FunctionDef) and n.name in ('allowed','signature','signed','chat')}
    assert len(funcs)==4
    guards='# Generated guard functions. Refresh with snapshot.py.\nimport json, re, hmac, unicodedata\n\n'+'\n\n'.join(funcs.values())+'\n'
    data['rules']=json.loads((local/'chat-rules.json').read_text())
    return guards,json.dumps(data,ensure_ascii=False,indent=2)+'\n'

if __name__=='__main__':
    import sys
    guards,data=snapshot()
    module=here/'guards.py'
    if '--write' in sys.argv:
        out.write_text(data)
        module.write_text(guards)
    elif data!=out.read_text() or module.read_text()!=guards:
        raise SystemExit('Stale Gee guard fixture. Refresh, inspect and rerun before CD.')
    print('Synthetic guard fixture',hashlib.sha256(data.encode()).hexdigest()[:12])
