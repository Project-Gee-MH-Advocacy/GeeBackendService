"""Private single-user DEV preview. No listener outside loopback."""
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
from http.cookies import SimpleCookie
from collections import Counter, deque
import secrets,webbrowser
from engine import PINS,HERE,ROOT,CONFIG,REGION,Model,TOPICS,STEPS,FACTS,voice,evidence,contract,require,json,time,threading

import fictional_chat,site_frame
BASE=ROOT.parent/'che/work/chat'
def script(model,base=None):
    js=(BASE/'chat.js').read_text() if base is None else base
    def patch(old,new):
        nonlocal js
        require(js.count(old)==1)
        js=js.replace(old,new)
    try:
        sources=evidence()
    except Exception:
        sources={}
    try:revision=contract()
    except Exception:revision='Contract changed · topic suggestions disabled'
    data=dict(parts={k:v[0] for k,v in PINS.items()},remaining=28800000,library={k:v[0] for k,v in fictional_chat.TOPICS.items()},refs=sources,steps=STEPS,facts=FACTS,topics=TOPICS,revision=revision,
              enabled=False,
              status=model.status if revision.startswith('6BEB') else revision)
    patch('Local preview · Preset replies','DEV · Fictional examples only')
    patch('<div class="gc-entry">','''<div class="dev-tools">
    <button type="button" id="guide">Guide me</button>
    <button type="button" id="sonnet">Sonnet</button>
    <button type="button" id="voice">Voice input</button>
    <button type="button" id="draft">Draft a complaint</button>
    <button type="button" id="info" aria-label="About this DEV chat">About</button></div>
    <div class="gc-entry">''')
    # Suppress the real feedback recipient in this synthetic-only workspace.
    if "   if(key==='bug'){" in js:
        js=js[:js.index("   if(key==='bug'){")]+js[js.index("   if(blocked)response.classList.add"):]
    patch(' const normal='," topics.bug=['Gee, report a bug','Email is disabled in this fictional workspace.',home];topics.complaint=['Draft a complaint','',home]\n const normal=")
    patch('  if(known.has(t))',"""  if(/^(complaint|make a complaint|write a complaint|help me (file|write) a complaint)$/.test(t))return 'complaint'
  if(known.has(t))""")
    patch(' function add(text,user=false,sources=[]){', ' const dev='+json.dumps(data)+'\n'+(HERE/'features.js').read_text()+'\n'+(HERE/'guidance.js').read_text()+'\n'+(HERE/'advocacy.js').read_text()+'\n function add(text,user=false,sources=[],key=""){')
    start=js.index('  if(sources.length){')
    end=js.index('  if(!user)readControl',start)
    js=js[:start]+"""  if(!user&&Object.hasOwn(dev.topics,key))text=sourced(card,key)
  if(!user&&key==='sources'){
   text='Here is the supporting material for '+labels[focusTopic].toLowerCase()+'.'
   card.querySelector('p').textContent=text
   for(const fact of dev.topics[focusTopic][1]){
    const detail=citation(topicFor(fact))
    detail.open=true
    card.append(detail)
   }
  }
  if(!user)answerConfidence(card,text,key)
"""+js[end:]
    patch("  const approved=!['private','unknown','urgent'].includes(key)", "  const approved=!['private','unknown','urgent','uncertain','clarify','unsupported'].includes(key)")
    patch("  const message=suggestion?topics[key][0]:approved?input.value.trim():''", "  const message=approved?topics[key][0]:''")
    patch("  const approved=", """  if(key==='complaint'){
   if(!suggestion)input.value=''
   startDraft()
   return
  }
  const approved=""")
    patch('const response=add(text,false,sources)','const response=add(text,false,sources,key)')
    patch(' function reset(){',' function reset(){\n  closeTool();focusTopic=null;clearTimeout(sessionTimer)')
    patch("  const key=suggestion||resolve(input.value)","  closeTool();expireLater()\n  const key=decide(suggestion)")
    patch("  let text=reply","  let text=key==='identity'?'I’m Gee, a guided DEV chat. My replies use prepared text. '+dev.status+'.':reply")
    patch("  reset()\n  dialog.classList.add('gc-start')","  reset()\n  expireLater()\n  dialog.classList.add('gc-start')")
    patch("   const following=", """   if(key==='practice'&&focusTopic)text='Try saying “'+dev.steps[focusTopic][0]+'”'
   const following=""")
    patch("   ready(next)","   ready(focusTopic?[nextStep[focusTopic],'sources',focusTopic==='advisor'?'hearing':'practice']:next)")
    patch("  try{localStorage.setItem(setting,button.dataset.size)}catch{}", "")
    patch("  try{localStorage.setItem('gee.readVoice',preferred)}catch{}", "")
    patch(" try{preferred=localStorage.getItem('gee.readVoice')||''}catch{}", "")
    patch(" try{preference=localStorage.getItem(setting)}catch{}", "")
    patch(" function open(){begin();", " function open(){if(Date.now()>=expiresAt)return expireLater();begin();")
    patch("  if(busy||(!suggestion&&!input.value.trim()))return", "  if(Date.now()>=expiresAt)return expireLater()\n  if(busy||(!suggestion&&!input.value.trim()))return")
    patch('   utterance.rate=.90','   utterance.rate=Number(speed.value)')
    patch("  for(const key of [...new Set(keys)].slice(0,3)){", """  get('#guide').disabled=false
  for(const key of [...new Set(keys)].slice(0,3)){""")
    patch('  busy=true;update();choices.replaceChildren()', "  busy=true;get('#guide').disabled=true;update();choices.replaceChildren()")
    return js+"\nmountGeeChat(document.body,document.querySelector('.gee-launch'))()"+site_frame.HOOK

PAGE="""<!doctype html><html lang="en-CA"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1,interactive-widget=resizes-content">
<title>Gee Agent · DEV</title><link rel="stylesheet" href="/chat.css"><main><h1>Project Gee</h1><button class="gee-launch">Open Gee Agent <span class="gee-badge"></span></button></main><script defer src="/chat.js"></script></html>"""
BOOT="""<!doctype html><html lang="en-CA"><meta charset=utf-8><title>Project Gee · DEV</title><p>Open this private preview from the DEV launcher.</p><script src="/enter.js"></script></html>"""
ENTER="""const token=location.hash.slice(1);history.replaceState(null,'','/');
if(token)fetch('/enter',{method:'POST',headers:{'X-Gee':token}}).then(r=>{if(r.ok)location.reload()})"""
class Handler(BaseHTTPRequestHandler):
    server_version='Gee'
    sys_version=''
    def log_message(self,*args):pass
    def reply(self,code,body='',kind='text/plain',cookie=False):
        body=body.encode()
        self.send_response(code)
        self.send_header('Content-Type',kind+'; charset=utf-8')
        self.send_header('Content-Length',str(len(body)))
        self.send_header('Cache-Control','no-store')
        self.send_header('X-Content-Type-Options','nosniff')
        self.send_header('Referrer-Policy','no-referrer')
        self.send_header('Permissions-Policy','camera=(), geolocation=(), microphone=(self)')
        self.send_header('Content-Security-Policy',"default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; connect-src 'self'; frame-ancestors 'none'; worker-src 'self'; base-uri 'none'; form-action 'none'")
        if cookie:self.send_header('Set-Cookie',f'{self.server.name}={self.server.token}; Path=/; HttpOnly; SameSite=Strict')
        self.end_headers()
        self.wfile.write(body)
    def auth(self):
        c=SimpleCookie(self.headers.get('Cookie',''))
        return self.server.name in c and secrets.compare_digest(c[self.server.name].value,self.server.token)
    def serve(self):
        s=self.server
        require(self.headers.get_all('Host')==[s.host] and time.monotonic()<s.expires)
        if self.command=='GET':
            if self.path=='/enter.js':return self.reply(200,ENTER,'application/javascript')
            if self.path=='/':return self.reply(200,s.page if self.auth() else BOOT,'text/html')
            require(self.auth())
            data=s.assets.get(self.path)
            if self.path=='/chat.js':
                # Reloading a tab must not extend the absolute session lifetime.
                remaining=max(1,int((s.expires-time.monotonic())*1000))
                return self.reply(200,data[0].replace('"remaining": 28800000',f'"remaining": {remaining}',1),data[1])
            return self.reply(200,*data) if data else self.reply(404)
        require(self.headers.get_all('Origin')==[s.origin] and not self.headers.get('Transfer-Encoding'))
        self.connection.settimeout(7)
        if self.path=='/enter':
            with s.lock:
                require(s.ticket and secrets.compare_digest(self.headers.get('X-Gee',''),s.ticket))
                s.ticket=None
            return self.reply(204,cookie=True)
        require(self.auth() and self.headers.get('X-Gee')=='dev')
        require(len(self.headers.get_all('Content-Length',[]))==1)
        n=int(self.headers['Content-Length'])
        require(self.path in ('/voice','/suggest','/fiction'))
        with s.lock:
            now=time.monotonic()
            while s.calls and s.calls[0]<now-60:s.calls.popleft()
            require(len(s.calls)<24)
            s.calls.append(now)
        if self.path=='/voice':
            require(self.headers.get('Content-Type')=='application/octet-stream' and 6400<=n<=192000 and n%2==0)
            raw=self.rfile.read(n)
            require(len(raw)==n)
            result={'topic':voice(raw)}
        else:
            require(self.headers.get('Content-Type')=='text/plain' and 1<=n<=12)
            body=self.rfile.read(n)
            require(len(body)==n)
            key=body.decode('ascii')
            if self.path=='/fiction':
                require(key=='status' or key in fictional_chat.TOPICS)
                if not s.fiction:return self.reply(503)
                return self.reply(200,json.dumps(s.fiction(key)),'application/json')
            require(key in TOPICS)
            if not s.model.client:return self.reply(503)
            result={'choice':s.model.suggest(key)}
        self.reply(200,json.dumps(result),'application/json')
    def dispatch(self):
        before=time.monotonic()
        self.outcome='denied'
        try:self.serve()
        except (BrokenPipeError,ConnectionResetError):pass
        except Exception:self.reply(403)
        finally:
            if self.command=='POST':
                action={'/enter':'access','/suggest':'suggestion','/fiction':'fictional-chat','/voice':'voice'}.get(self.path,'unknown')
                with self.server.lock:self.server.counts[(action,self.outcome)]+=1
                print(json.dumps(dict(event=secrets.token_hex(8),time=int(time.time()),action=action,status=self.outcome,
                                      ms=int((time.monotonic()-before)*1000))),flush=True)
    def send_response(self,code,*args):
        self.outcome=code
        super().send_response(code,*args)
    do_GET=do_POST=dispatch

class Preview(ThreadingHTTPServer):
    def handle_error(self,*args):pass
    def __init__(self,model,fiction=None,*,port=0):
        self.fiction=fiction
        self.lock=threading.Lock()
        self.calls=deque()
        self.counts=Counter()
        self.model=model
        self.expires=time.monotonic()+28800
        self.name='gee_'+secrets.token_hex(6)
        self.ticket=secrets.token_urlsafe(32)
        self.token=secrets.token_urlsafe(32)
        self.page=site_frame.wrap(PAGE,chat=False)
        self.assets={'/chat.js':(script(model),'application/javascript'),
            '/chat.css':((BASE/'chat.css').read_text()+(HERE/'features.css').read_text()+(HERE/'advocacy.css').read_text(),'text/css'),
            '/capture.js':((HERE/'capture.js').read_text(),'application/javascript')}
        super().__init__(('127.0.0.1',port),Handler)
        self.host='127.0.0.1:'+str(self.server_port)
        self.origin='http://'+self.host

def aws_chat(key):
    import boto3
    cfg=json.loads(CONFIG.read_text())
    require(cfg.get('awsActivation') is True and cfg.get('region')==REGION and cfg.get('modelId')==fictional_chat.sonnet.PROFILE)
    require(key=='status' or key in fictional_chat.TOPICS)
    session=boto3.Session(profile_name='project-g-dev',region_name=REGION)
    require(session.client('sts',config=fictional_chat.OPTS).get_caller_identity()['Account']=='436001847949')
    if key=='status':return fictional_chat.invoke(session,'status','map')
    return fictional_chat.invoke(session,'chat',key)

def main():
    model=Model()
    model.status='Prepared replies · Sonnet is separate'
    with Preview(model,aws_chat) as server:
        print('Private DEV ready.',model.status,flush=True)
        timer=threading.Timer(28800,server.shutdown);timer.daemon=True;timer.start()
        webbrowser.open(server.origin+'/#'+server.ticket)
        server.serve_forever()
if __name__=='__main__':main()
