import hashlib,json,zipfile,sys
from pathlib import Path
root=Path(__file__).resolve().parent
deps=Path(sys.argv[1])
out=Path(sys.argv[2])
with zipfile.ZipFile(out,'w',compression=zipfile.ZIP_DEFLATED,compresslevel=5) as z:
    for p in sorted(deps.rglob('*')):
        if p.is_file() and '__pycache__' not in p.parts and p.suffix!='.pyc':z.write(p,p.relative_to(deps))
    for name in ('mark.png','media.py','speech.py','pipeline.py','fixtures.json'):z.write(root/name,name)
    for sha,name in json.loads((root/'fixtures.json').read_text()).items():
        p=root.parent.parent/'tests'/('' if name.endswith('pdf') else 'fictional')/name
        if hashlib.sha256(p.read_bytes()).hexdigest()!=sha: raise ValueError(name)
        z.write(p,'samples/'+name)
print('build/'+hashlib.sha256(out.read_bytes()).hexdigest()+'.zip')
