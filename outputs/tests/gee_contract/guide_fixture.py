"""Assemble the DEV UI with synthetic references. No library, model or listener."""
from pathlib import Path
from unittest.mock import patch
import json, sys
here=Path(__file__).resolve().parent
sys.path.insert(0,str(here.parents[1]/'AWS/dev/chat'))
import server
source=json.loads((here/'fixture.json').read_text())['preset']
source=source[:source.index('mountGeeChat(document.body')]
refs={}
pins={}
for i,k in enumerate(server.PINS,1):
    part=f'{i:08X}'
    pins[k]=(part,None,None,None)
    refs[k]=dict(title='Fictional '+k,url='https://example.invalid/'+k,asset='00000000',
                 seq=0,location='Test page '+str(i),part=part,excerpt='Example passage '+k,
                 directory=k in ('board','fraser'))
with patch.object(server,'PINS',pins),patch.object(server,'contract',return_value='Synthetic'),patch.object(server,'evidence',return_value=refs):
    js=server.script(server.Model(),base=source)
assert 'example.invalid' in js and 'mailto:' not in js
print(js)
