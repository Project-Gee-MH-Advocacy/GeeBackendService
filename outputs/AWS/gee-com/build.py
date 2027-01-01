from pathlib import Path
import base64,sys
base=Path(__file__).parent
import runpy

public=runpy.run_path(str(base.parent/'prod/public.py'))

class StoryRecord(public['Check']):
 def handle_starttag(self,tag,attrs):
  if tag not in {'section','a','svg','path','div','small','h3','em','time','p','b','i','span','strong','br'}:
   raise ValueError('Unexpected tag in story record')
  for key,value in attrs:
   if tag=='a' and key=='href' and value in ('#december-22-messages','#christmas-eve'):continue
   if key in ('href','src','srcset','style','xlink:href'):raise ValueError(key)
   super().handle_starttag(tag,[(key,value)])

HOW = '<!--GEE_HOW_IT_WORKS-->'

def check_contract_link(page):
 link='href="https://gabrielisntcrazy.com/rights/operating-contract" rel="noreferrer" target="_blank"'
 if page.count(link)!=1 or 'https://gabrielisntcrazy.com' in page.replace(link,''):
  raise ValueError('Expected only the public operating contract link')

def story_document(frame, load_catalogue):
 # Use the approved public article and photographs, without a second copy of the text.
 root=base.parents[1]
 article=public['public_story']()
 article=article.replace('href="/landing"','href="/"')
 # Keep full records in the patient reader only. Both links work offline.
 for origin,target in [('december-22-messages','original-messages'),('christmas-eve','original-email')]:
  record=(base/(origin+'.html')).read_text()
  check=StoryRecord()
  check.feed(record)
  check.close()
  link='href="https://projectgee.com/my-story#'+target+'"'
  if (article.count(link)!=1 or article.count('</article>')!=1 or
      record.count('id="'+target+'"')!=1 or record.count('href="#'+origin+'"')!=2):
   raise ValueError('Broken story reference: '+origin)
  article=article.replace(link,'href="#'+target+'"').replace('</article>',record+'</article>')
 reading=(base.parent/'prod/reading.js').read_text()
 # Text size on the patient site lasts only as long as the page.
 reading='\n'.join(line for line in reading.splitlines() if 'localStorage.' not in line)
 # This site has no signed-in reader toolbar.
 start=reading.index(" if($('logout'))signedStoryNavigation")
 stop=reading.index('function prepareStoryShare(',start)
 reading=reading[:start]+""" if($('logout'))article.querySelectorAll('a[href="/"]').forEach(a=>a.textContent='← Back to my guide')
"""+reading[stop:]
 reading=reading.replace('href="/landing"','href="/"')
 styles=(root/'style.css').read_text()
 shared=styles.split('/* Shared story begins */')[1:]
 assert len(shared)==5 and all('/* Shared story ends */' in part for part in shared)
 css='\n'.join(part.split('/* Shared story ends */',1)[0] for part in shared)
 css=css.replace('href="/landing"','href="/"')+(base/'essay.css').read_text()
 if '</style' in css.lower() or '</script' in reading.lower():raise ValueError('Invalid story assets')
 before,_,_,_,after=frame.split('<!--GEE_PAGE-->')
 before=before.replace('<body id="top">','<body id="top" class="signedout reading">')
 before=before.replace('Project Gee | Help for involuntary patients in B.C.','My Story. My Mission. | Project Gee')
 before=before.replace('/* INSERT_STORY_STYLES */',css)
 # The story links to the guide and catalogue on separate routes.
 start='/* Shared source browser */'
 if any(after.count(x)!=1 for x in (HOW,start,load_catalogue)):
  raise ValueError('Unexpected story frame')
 after=after.replace(HOW,'')
 i=after.index(start)
 after=after[:i]+after[after.index(load_catalogue,i)+len(load_catalogue):]
 after=after.replace('</script>','\n;'+reading+'\n</script>')
 result=before+article+after
 assert result.count('GEE_NONCE')==2 and result.count('VISITORS')==1 and result.count('<h1')==1
 check_contract_link(result)
 assert all(x not in result for x in ['<form','auth/','href="/login','href="/admin','localStorage','sessionStorage','document.cookie'])
 return result

def build(*,offline=False):
 import hashlib
 folder=Path(__file__).resolve().parents[1]
 evidence=(folder/'evidence.json').read_bytes()
 if hashlib.sha256(evidence).hexdigest()!='47511d4cd214074bb587df211ff209a628e4991ca0a8ff491502a2e7203f534c':
  raise ValueError('Recheck source passages and conditions before changing the edition')
 policy=(folder/'check-evidence.js').read_bytes()
 if hashlib.sha256(policy).hexdigest()!='5ec68d45d732a8d55b7470f19b2bc0d8ba22c4c4574b07dcf0e2974028649a4f':
  raise ValueError('Check each rule against the evidence before approving a new policy')
 checker=policy.decode().replace('__APPROVED_PUBLIC_EVIDENCE__',evidence.decode())
 if '</script' in checker.lower():raise ValueError('Unexpected evidence markup')
 review=(base/'reviewed.json').read_bytes()
 if hashlib.sha256(review).hexdigest()!='dd2e3e44ec4b95b1fb89c3fec3fd64cf1ee03b8c9124f54330dd2f05822134e2':
  raise ValueError('Review all public suggestions and nonfactual replies')
 h=(base/'index.html').read_text()
 # Extract exactly the public catalogue. The other guide and account panels stay separate.
 app=(folder.parent/'app.js').read_text()
 styles=(folder.parent/'style.css').read_text()
 def public_piece(text,start,end):
  if text.count(start)!=1 or text.count(end)!=1:raise ValueError('Shared KB section missing or duplicated')
  return start+text.split(start,1)[1].split(end,1)[0]+end
 js=public_piece(app,' /* Shared source browser */',' /* End shared source browser */')
 css=public_piece(styles,'/* Project Gee public catalogue */','/* End Project Gee public catalogue */')
 data=public_piece(app,'<div id="kb-catalogue" hidden>[',']</div>\n<ul id="results"').split(' hidden>',1)[1].split('</div>',1)[0]
 if '<' in data or '</script' in js.lower() or '</style' in css.lower():raise ValueError('Unexpected KB markup')
 import json
 entries=json.loads(data)
 if len(entries)<250 or not all(row.get('note') for row in entries) or not all(row['url'].startswith('https://') for row in entries):raise ValueError('Incomplete public catalogue')
 if h.count('__PUBLIC_KB_INDEX__')!=1:raise ValueError('Missing KB placeholder')
 # Only the catalogue page needs these records. Use the browser's built-in streaming decoder.
 import zlib
 # Keep both the stylesheet and records as data. Never interpret packed content as script.
 assert chr(0) not in css+data
 bundle=css+chr(0)+data
 packed=zlib.compress(bundle.encode('utf-8'),9)
 assert zlib.decompress(packed).decode('utf-8')==bundle
 assert chr(96) not in js
 js='\n'.join(line.lstrip() for line in js.splitlines())
 h=h.replace('__PUBLIC_KB_INDEX__',base64.b64encode(packed).decode('ascii'))
 for key,fn in [('STYLES','style.css'),('WHY_GEE','story.html'),('SCRIPTS','site.js'),('SIGNATURE','signature.svg')]:
  assert h.count(key)==1
  text=(base/fn).read_text()
  if key=='STYLES':
   # Mirror the Java 21 builder. Both frames carry the conversation styles.
   import re
   text='\n'.join(line.lstrip() for line in text.splitlines()
                  if line.strip()=='/* INSERT_PUBLIC_STYLES */' or not re.fullmatch(r'/\* [^*]+ \*/\s*',line.lstrip()))
   text=re.sub(r'(?<=[{};,])\n+', '', text)
   # The admin stylesheet also contains the shared practical rules.
   shared=public['PRACTICAL_CSS']+public['ORACLE_CSS']
   if not offline:shared+=public['ADMIN_CSS'].removeprefix(public['PRACTICAL_CSS'])
   assert text.count('/* INSERT_PUBLIC_STYLES */')==1
   icons=public_piece(styles,'/* Shared new-tab icons */','/* End new-tab icons */')
   if '</style' in icons.lower():raise ValueError('Unexpected style terminator')
   text=text.replace('/* INSERT_PUBLIC_STYLES */',shared+'/* INSERT_STORY_STYLES */')+icons
  if key=='SCRIPTS':
   assert chr(96) not in text and chr(92)+chr(10) not in text
   text='\n'.join(line.lstrip() for line in text.splitlines() if not line.lstrip().startswith('//'))
   if text.count('/* INSERT_SHARED_KB */')!=1:raise ValueError('Unexpected KB script')
   text=text.replace('/* INSERT_SHARED_KB */',js)
   mount="if($('.knowledge'))mountKnowledgeBase($('#kb-browser'))"
   assert text.count(mount)==1
   load_catalogue='''if($('.knowledge')){
 const index=$('#kb-catalogue')
 const bytes=Uint8Array.from(atob(index.textContent),c=>c.charCodeAt(0))
 async function loadCatalogue(){
  const stream=new Blob([bytes]).stream().pipeThrough(new DecompressionStream('deflate'))
  const [css,records]=(await new Response(stream).text()).split(String.fromCharCode(0))
  document.querySelector('style').append(css)
  index.textContent=records
  mountKnowledgeBase($('#kb-browser'))
 }
 loadCatalogue().catch(()=>{index.hidden=false;index.textContent='The source list could not load. Please try a current browser.'})
}'''
   text=text.replace(mount,load_catalogue)
   import json
   conf=runpy.run_path(str(base/'ai/stack.py'))
   data=conf['PUBLIC']
   core=next(i for i,t in enumerate(data['terms']) if t[0].startswith('Mental Health Act section '))
   # The complete evidence digest already binds each focused source. Keep
   # the empty synonym array so ordinary multi-topic searches skip these IDs.
   data=dict(data,terms=data['terms'][:conf['START']]+[[label,[]] for label,_,_ in data['terms'][conf['START']:]])
   catalog=json.dumps(dict(**data,core=core,verified=conf["VERIFIED"],start=conf["START"],sources={k:v[:3] for k,v in conf['LAWS'].items()},procedure=conf["PROCEDURE"]),ensure_ascii=False,separators=(',',':'))
   # The browser expands these public lookup tables as JSON on readiness.
   # Keep the version in plain sight for old tabs and deployment monitoring.
   packed=zlib.compress(catalog.encode(),9)
   assert zlib.decompress(packed).decode()==catalog and len(catalog.encode())<=500000
   catalog=json.dumps(dict(version=conf['VERSION'],packed=base64.b64encode(packed).decode()),separators=(',',':'))
   assert '<' not in catalog
   bridge=(base/'ai/bridge.js').read_text().replace('GEE_PUBLIC_AI',catalog)
   # Strip only whole-line JS comments and leading indentation outside literals.
   assert chr(96) not in bridge.replace('\\x60','')
   bridge='\n'.join(line.lstrip() for line in bridge.splitlines() if not line.lstrip().startswith('//') or line.startswith('// Only a code'))
   # Check the pinned files above before removing formatting from the public copy.
   compact_review=json.dumps(json.loads(review),ensure_ascii=False,separators=(',',':'))
   assert '<' not in compact_review and json.loads(compact_review)==json.loads(review)
   ask=(base/'ask.js').read_text()
   assert chr(96) not in ask
   ask='\n'.join(line.lstrip() for line in ask.splitlines() if not line.lstrip().startswith('//') or line.startswith('// Questions are never'))+'\n'
   # Verify the pinned source first. Drop only indentation in the inline copy.
   practical=public['practical_script']()
   # Match the Java build by removing only JSON formatting from the pinned guide.
   for name in ('items','sources','checks'):
    marker='const '+name+'='
    start=practical.index(marker)+len(marker)
    obj,end=json.JSONDecoder().raw_decode(practical,start)
    compacted=json.dumps(obj,ensure_ascii=False,separators=(',',':'))
    assert json.loads(compacted)==obj and '<' not in compacted
    practical=practical[:start]+compacted+practical[end:]
   assert chr(96) not in practical and chr(92)+chr(10) not in practical
   practical='\n'.join(line.lstrip() for line in practical.splitlines())
   # Verify the original edition above before inlining its compact JSON.
   compact=json.dumps(json.loads(evidence),ensure_ascii=False,separators=(',',':'))
   assert '<' not in compact and json.loads(compact)==json.loads(evidence)
   checker="\n".join(line.lstrip() for line in policy.decode().splitlines() if not line.lstrip().startswith("//")).replace('__APPROVED_PUBLIC_EVIDENCE__',compact+'\n')
   assert '</script' not in checker.lower()
   text=checker+'\n;'+public['ORACLE_JS']+'\n;'+bridge+'\n;'+practical+'\n;'+ask.replace('__REVIEWED_SURFACES__',compact_review)+'\n;'+text
   text+=public['new_tab_icons'](app)
  h=h.replace(key,text)
 # Site.yml serves its own icons. Keep just one inline shield for the masthead.
 icon='<link rel="icon" href="SHIELD">'
 assert h.count(icon)==1
 h=h.replace(icon,'<link rel="icon" href="/favicon.ico">' if not offline else '')
 for old,fn,m in [('PAINTING','inlet.webp','image/webp'),('SHIELD','Project-G.svg','image/svg+xml')]:
  h=h.replace(old,'data:'+m+';base64,'+base64.b64encode((base/fn).read_bytes()).decode())
 assert h.count("<!--GEE_PAGE-->")==4 and "PAINTING" not in h
 assert len(h)<900000 and h.count('GEE_NONCE')==2 and h.count('VISITORS')==1
 check_contract_link(h)
 assert all(x not in h for x in ['<form','auth/','/login','/admin','localStorage','sessionStorage','document.cookie'])
 if not offline:
  h=public['admin_footer'](h)
 # The statistics view shares the How Gee works route. It needs no new API or tracking.
 # Do not send the charts or measurements in the separate My Story document.
 marker='/* INSERT_STATS */'
 assert h.count(marker)==1
 # The essay needs the navigation link but has no stats view or data.
 essay=story_document(h,load_catalogue)
 for block in (
  "const isStats=servicePath==='/rights/how-it-works'&&new URLSearchParams(location.search).get('view')==='stats'\n",
  "isStats?null:", "isStats?nav.querySelector('.stats-link'):",
  'if(isStats){\n'+marker+'\n}else '):
  assert essay.count(block)==1
  essay=essay.replace(block,'')
 h=h.replace('/* INSERT_STORY_STYLES */','')
 guide=(base/'how-it-works.html').read_text()
 if h.count(HOW)!=1 or guide.count('<article id="how-it-works">')!=1:
  raise ValueError('Unexpected guide frame')
 if any(x in guide.lower() for x in ('<script','<style','<form','auth/','/login','/admin','localstorage',
                                     'sessionstorage','document.cookie','https://gabrielisntcrazy.com')):
  raise ValueError('Unexpected guide content')
 if any(x in guide for x in ('<!--GEE_PAGE-->','<!--GEE_ESSAY-->',marker,HOW,'PAINTING','SHIELD')):
  raise ValueError('Unexpected guide marker')
 h=h.replace(HOW,guide)
 stats=json.loads((base/'stats.json').read_text())
 stats['library']={'entries':len(entries),'links':len({item['url'] for item in entries}),
                   'assets':len({item['id'] for item in entries if item.get('id')})}
 script=(base/'stats.js').read_text()
 css=(base/'stats.css').read_text()
 assert script.count('__GEE_STATS__')==1
 # Keep the fixed-size charts, labels and denominators in sync with the test evidence.
 assert len(stats['review'])==5 and len(stats['load'])==3
 for r in stats['review']:
  assert r['receipts']==100==sum(r['scores'])==r['direct']+r['partial']+r['missed']
  assert r['clean']==100-len(set(r['gaps'])) and all(1<=j<=100 for j in r['gaps'])
  assert r['ok']==r['claims'][0] and sum(r['claims'])==r['total']
 for r in stats['load']:
  assert r['seconds']==60 and r['sessions']==6 and len(r['bins'])==5
  assert sum(r['bins'])==r['timed']==r['responses']==r['cited']+r['other']
 # Match the dated hard-set summary and the two reviewed exceptions in the copy.
 assert stats['hard']['passed']==100 and stats['hard']['retest']=='17:01'
 topics=stats['hard']['topics']
 assert len({name for name,_,_,_ in topics})==len(topics)==9
 assert all(0<=i<=n and 0<=j<=n for _,n,i,j in topics)
 assert [sum(t[idx] for t in topics) for idx in (1,2,3)]==[100,8,98]
 assert [(label,count-current) for label,count,_,current in topics if count!=current]==[('Leave and recall',1),('Transfers and warrants',1)]
 assert sum(stats['feedback']['ratings'])==6 and sum(stats['feedback']['reports'])==4
 payload=json.dumps(stats,ensure_ascii=False,separators=(',',':'),allow_nan=False)
 if '<' in payload or '&' in payload:
  raise ValueError('Stats labels must be plain text')
 script=script.replace('__GEE_STATS__',payload)
 assert '</script' not in script.lower() and '</style' not in css.lower()
 assert len((script+css).encode())<42000
 h=h.replace(marker,script).replace('</style>',css+'</style>',1)
 assert len(h.encode())<960000 and len((h+essay).encode())<4000000
 assert h.count("<!--GEE_PAGE-->")==4 and h.count('GEE_NONCE')==2 and h.count('VISITORS')==1
 assert all(x not in script for x in ('/admin','/live-answers','/site-logs','/site-totals','localStorage','sessionStorage','document.cookie'))
 output=h+'<!--GEE_ESSAY-->'+essay
 if len(output.encode())>=4000000:raise ValueError('Website package exceeds the size limit')
 return output
if __name__=='__main__':
 data=build(offline='--offline' in sys.argv)
 dest=Path(sys.argv[1])
 if '--offline' in sys.argv:
  data=data.replace('VISITORS','').replace(' nonce="GEE_NONCE"','')
  data,essay=data.split('<!--GEE_ESSAY-->')
  before,home,guide,kb,after=data.split('<!--GEE_PAGE-->')
  pages={
   '/':(dest.name,home,''), '/my-story':('Project-Gee-Story.html',essay,None),
   '/rights':('Project-Gee-Rights.html',guide,'Know your rights'),
   '/rights/data-sources':('Project-Gee-Sources.html',kb,'Data Sources (KB)'),
   '/rights/how-it-works?view=stats':('Our-Stats.html',home,'Our Stats'),
   '/rights/how-it-works':('How-Gee-works.html',home,'How Gee works'),
   '/rights/privacy':('Privacy.html',home,'Privacy'), '/rights/why-gee':('Why-G.html',home,'Why "G"?'),
   '/get-help':('Find-an-advocate.html',home,'Find an advocate')}
  for route,(name,body,title) in pages.items():
   page=body if title is None else before+body+after
   if title:page=page.replace('Project Gee | Help for involuntary patients in B.C.',title+' | Project Gee')
   for old,(new,_,_) in pages.items():
    for suffix in ('"','#','?'):
     page=page.replace('href="'+old+suffix,'href="'+new+suffix)
   page=page.replace("rightsURL='/rights'","rightsURL='Project-Gee-Rights.html'")
   page=page.replace("const servicePath=location.pathname", "const servicePath="+repr(route.split('?')[0]))
   if route.endswith('?view=stats'):
    page=page.replace("new URLSearchParams(location.search).get('view')==='stats'","true")
   page=page.replace("back.href='/rights/how-it-works'", "back.href='How-Gee-works.html'").replace("single?rightsURL:'/'","single?rightsURL:"+repr(dest.name))
   page=page.replace("parentPage?'/rights/how-it-works':servicePath","parentPage?'How-Gee-works.html':"+repr(name))
   (dest.parent/name).write_text(page)
 else:dest.write_text(data)
