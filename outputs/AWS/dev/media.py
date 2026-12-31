"""Bounded fictional DEV processors. Never use the original filename to select a decoder."""
import hashlib, io, re, subprocess, tempfile, textwrap
from pathlib import Path
import imageio_ffmpeg
from PIL import Image, ImageOps
from pypdf import PdfReader, PdfWriter, Transformation
from reportlab.pdfgen.canvas import Canvas
from reportlab.lib.utils import ImageReader

COLORS={'Involuntary Rights':'#006983','Contemporaneous Evidence':'#00695F','Personal Account':'#155D86','Legal Document':'#183461','Medical Record':'#286237'}
LIMIT=20_000_000_000
PART=16*1024**2

def valid_size(n):
    return type(n) is int and 0<n<=LIMIT

def detect(data):
    if not data: raise ValueError('empty')
    if data.startswith(b'%PDF-'): return 'text'
    if data.startswith((b'\xff\xd8\xff',b'\x89PNG\r\n\x1a\n')): return 'image'
    if data[4:8]==b'ftyp' and data[8:12] in (b'isom',b'iso2',b'mp41',b'mp42',b'qt  '): return 'video'
    if (data[:4]==b'RIFF' and data[8:12]==b'WAVE') or data.startswith((b'ID3',b'\xff\xfb',b'\xff\xf3',b'\xff\xf2')): return 'audio'
    if any(c<' ' and c not in '\n\r\t' for c in data.decode('utf-8-sig')): raise ValueError('binary')
    return 'text'

def page_uid(record,i):
    value=f"{record['id']}/{record['seq']}/{i}"
    return hashlib.sha256(value.encode()).hexdigest()[:16].upper()

def sheet(record,i,n):
    buf=io.BytesIO()
    c=Canvas(buf,pagesize=(612,792),invariant=1)
    color=COLORS[record['category']]
    c.drawImage(str(Path(__file__).with_name('mark.png')),23,758,23,26,preserveAspectRatio=True,mask='auto')
    c.setFillColor(color)
    c.setFont('Helvetica-Bold',9)
    c.drawString(52,774,record['category'].upper())
    if record.get('draft'):c.drawRightString(589,774,'DRAFT  /  OWNER REVIEW')
    else:c.drawRightString(589,774,f"ASSET ID: {record['id']}    /    SEQ: {record['seq']}")
    c.setFont('Helvetica',7.5)
    c.drawString(52,761,f"DATE CREATED: {record['created']}    /    DATE OF OCCURRENCE: {record['event'] or 'Unknown'}    /    LAST UPDATED: {record['updated']}")
    c.setStrokeColor(color); c.line(23,754,589,754)
    c.setFillColor('#A40E20'); c.rect(0,0,612,18,fill=1,stroke=0)
    c.setFillColor('white'); c.setFont('Helvetica-Bold',8)
    c.drawString(23,6,'PRIVATE & CONFIDENTIAL - DO NOT SHARE OR REDISTRIBUTE')
    if not record.get('draft'):c.drawString(360,6,'PAGE UID: '+page_uid(record,i))
    c.drawRightString(589,6,f'{i} of {n}')
    c.setFillColor('#102F46')
    return c,buf

def document(record,raw=None,image=None,lines=None):
    writer=PdfWriter()
    pages=None
    if raw:
        reader=PdfReader(io.BytesIO(raw),strict=True)
        if reader.is_encrypted: raise ValueError('locked')
        source_writer=PdfWriter()
        source_writer.append_pages_from_reader(reader)
        pages=source_writer.pages
        n=len(pages)
    else:
        n=1 if image else max(1,(len(lines)+44)//45)
    if not 1<=n<=300: raise ValueError('page limit')
    text=[]
    for i in range(n):
        c,buf=sheet(record,i+1,n)
        if image:
            c.drawImage(ImageReader(image),23,30,566,712,preserveAspectRatio=True,anchor='c')
        elif not pages:
            segment=lines[i*45:i*45+45]
            c.setFont('Courier',10)
            for j,line in enumerate(segment): c.drawString(32,724-15*j,line)
            text.append('\n'.join(segment))
        c.save()
        page=writer.add_page(PdfReader(io.BytesIO(buf.getvalue())).pages[0])
        if pages:
            src=pages[i]
            src.transfer_rotation_to_content()
            src.pop('/Annots',None)
            m=src.mediabox
            w,h=float(m.width),float(m.height)
            if min(w,h)<=0: raise ValueError('page bounds')
            k=min(566/w,712/h)
            page.merge_transformed_page(src,Transformation().translate(-float(m.left),-float(m.bottom)).scale(k).translate((612-k*w)/2,30+(712-k*h)/2))
            text.append(src.extract_text())

    out=io.BytesIO();writer.write(out)
    return {'copy.pdf':out.getvalue()}, {'pageCount':n,'pageUIDs':[] if record.get('draft') else [page_uid(record,i+1) for i in range(n)],'pages':text,'needsOCR':bool(image) or any(not s.strip() for s in text)}

def process(kind,data,record):
    if kind!=detect(data): raise ValueError('wrong queue')
    if kind=='text':
        if data.startswith(b'%PDF-'): return document(record,raw=data)
        lines=[part for line in data.decode('utf-8-sig').splitlines() for part in (textwrap.wrap(line,90) or [''])]
        return document(record,lines=lines)
    if kind=='image':
        with Image.open(io.BytesIO(data),formats=['PNG','JPEG']) as im:
            if im.width*im.height>25_000_000 or im.n_frames!=1: raise ValueError('image limits')
            clean=ImageOps.exif_transpose(im).convert('RGB')
            clean.info.clear()
            out,meta=document(record,image=clean)
            buf=io.BytesIO();clean.save(buf,'PNG');out['display.png']=buf.getvalue()
            return out,meta
    with tempfile.TemporaryDirectory() as tmp:
        # Feed the original through stdin. Only a derived poster is written to scratch.
        poster=Path(tmp)/'poster.jpg'
        args=[imageio_ffmpeg.get_ffmpeg_exe(),'-hide_banner','-nostats','-xerror','-protocol_whitelist','pipe','-i','pipe:0']
        args+=['-map','0:v:0','-frames:v','1','-vf','scale=480:-2',str(poster)] if kind=='video' else ['-map','0:a:0','-f','null','-']
        r=subprocess.run(args,input=data,capture_output=True,timeout=45)
        info=r.stderr.decode(errors='replace')
        duration=re.search(r'Duration: (\d+):(\d+):([\d.]+)',info)
        if r.returncode or (kind=='audio' and 'Video:' in info): raise ValueError('invalid media')
        if not duration:
            duration=re.search(r'time=(\d+):(\d+):([\d.]+)',info)
        if not duration: raise ValueError('duration unknown')
        h,m,s=map(float,duration.groups());seconds=3600*h+60*m+s
        if not 0<seconds<=86400: raise ValueError('duration limit')
        out,report=document(record,lines=[kind.upper()+'   /   Duration %.2f seconds'%seconds,'Original media retained unchanged.'])
        if kind=='video': out['poster.jpg']=poster.read_bytes()
        return out,{'pageUIDs':report['pageUIDs'],'duration':seconds,'references':list(range(0,int(seconds)+1,30))}
