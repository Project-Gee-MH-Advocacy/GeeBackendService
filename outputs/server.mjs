const questions=[
 "Where did Gabriel attend university the second time around? Enter the acronym in lowercase.",
 "What is Gabriel’s favourite way to cook?",
 "What new car did Gabriel buy in 2017? Enter the model only.",
 "Which neurodevelopmental disorder did Gabriel think he had?",
 "What colour is Gabriel’s wedding ring?",
 "In what year did Gabriel get married?",
 "What is Gabriel’s favourite colour?",
 "What is Gabriel’s dream career?",
 "What size is Gabriel’s bed at Riviera?",
 "What specific diet did Gabriel try repeatedly with some success?"
]
const clean=s=>s.normalize('NFKC').trim().toLowerCase().replace(/\s+/gu,' ')
import http from 'node:http'
import {DatabaseSync} from 'node:sqlite'
import {randomInt,randomBytes,createHash,scrypt,timingSafeEqual} from 'node:crypto'
import {promisify} from 'node:util'
import {readFileSync,mkdirSync} from 'node:fs'
import {fileURLToPath} from 'node:url'
process.chdir(fileURLToPath(new URL('.',import.meta.url)))
process.umask(0o077)
const identity=process.env.GEE_ISOLATED_DEV==='1'?await import('./AWS/dev/private.mjs'):null
mkdirSync('private',{recursive:true})
const db=new DatabaseSync('private/g.sqlite'),port=identity?(process.env.GEE_LOGIN_TEST==='1'?47922:47921):46921,host='127.0.0.1:'+port
const one=(q,...args)=>db.prepare(q).get(...args),run=(q,...args)=>db.prepare(q).run(...args),all=(q,...args)=>db.prepare(q).all(...args)
db.exec(`CREATE TABLE IF NOT EXISTS users(email TEXT PRIMARY KEY,name TEXT,salt TEXT,pw TEXT,owner INTEGER,active INTEGER);
CREATE TABLE IF NOT EXISTS invites(email TEXT PRIMARY KEY,hash TEXT,expires INTEGER);
CREATE TABLE IF NOT EXISTS answers(id INTEGER PRIMARY KEY,salt TEXT,digest TEXT);
CREATE TABLE IF NOT EXISTS agreements(email TEXT PRIMARY KEY,wording TEXT,accepted TEXT);
CREATE TABLE IF NOT EXISTS verify(token TEXT PRIMARY KEY,digest TEXT,sent INTEGER,tries INTEGER,verified INTEGER);
CREATE TABLE IF NOT EXISTS activity(n INTEGER PRIMARY KEY,stamp TEXT,actor TEXT,action TEXT,target TEXT,source TEXT,result TEXT);
CREATE TABLE IF NOT EXISTS records(id TEXT,seq INTEGER,data TEXT,PRIMARY KEY(id,seq));`)
const agreement='Do you agree that all information contained in Project Gee is private and confidential and must not be shared except where lawfully permitted?'
const roles=['Friend or Family Member','Medical Treatment Provider','Retained Legal Counsel']
for(const table of ['users','invites']){
 if(!all('PRAGMA table_info('+table+')').some(c=>c.name==='role'))db.exec('ALTER TABLE '+table+' ADD COLUMN role TEXT')
}
if(!all('PRAGMA table_info(users)').some(c=>c.name==='username'))db.exec('ALTER TABLE users ADD COLUMN username TEXT')
db.exec("CREATE UNIQUE INDEX IF NOT EXISTS user_names ON users(username COLLATE NOCASE)")
run("UPDATE users SET username='admin' WHERE owner=1 AND email='admin' AND username IS NULL")
const userName=b=>typeof b.username==='string'?b.username.trim().toLowerCase():''
const accountFor=(path,b)=>path==='/login'?(one('SELECT email FROM users WHERE username=? COLLATE NOCASE',userName(b))?.email||''):String(b.email||'').trim().toLowerCase()
const matters=['Divorce','Criminal','Medical']
const scopes=new Map([[roles[0],['Medical','Divorce']],[roles[1],['Medical']],[roles[2],matters]])
const tags=r=>Array.isArray(r.matters)?r.matters:r.matter?[r.matter]:[]
const canonicalRole=role=>role==='Legal Counsel'?roles[2]:role
for(const table of ['users','invites'])run('UPDATE '+table+' SET role=? WHERE role=?',roles[2],'Legal Counsel')
const canRead=(u,r)=>u.owner||(tags(r).length>0&&tags(r).every(m=>scopes.get(u.role)?.includes(m))&&Array.isArray(r.roles)&&r.roles.map(canonicalRole).includes(u.role))
db.exec('CREATE TABLE IF NOT EXISTS persons (key TEXT PRIMARY KEY,name TEXT NOT NULL,kind TEXT NOT NULL,icon TEXT NOT NULL)')
const kinds=['Self','Doctor','Lawyer','Friend','Family','Other']
run("INSERT OR IGNORE INTO persons VALUES('00000000','Me','Self','U')")
for(const {data} of all('SELECT data FROM records ORDER BY seq DESC')){
 for(const p of JSON.parse(data).people||[])run('INSERT OR IGNORE INTO persons VALUES(?,?,?,?)',p.key,p.name,p.kind||(p.name.startsWith('Dr. ')?'Doctor':'Other'),p.icon)
}
if(!all('PRAGMA table_info(invites)').some(c=>c.name==='bar'))db.exec('ALTER TABLE invites ADD COLUMN bar TEXT')
function barData(b){
 check(field(b.lsbc,32)&&/^\d{4}$/.test(b.year)&&Number(b.year)>=1800&&Number(b.year)<=new Date().getFullYear(),'Enter the LSBC number and four-digit year of call.')
 return JSON.stringify([clean(b.lsbc),b.year])
}
const storage=!!(process.env.FILES&&process.env.FILE_KEY)
async function object(op,file,body){
 check(storage,'S3 storage is unavailable.',503)
 const aws=await import('@aws-sdk/client-s3')
 const s3=new aws.S3Client({region:'ca-central-1'})
 const base={Bucket:process.env.FILES,Key:file.key,ExpectedBucketOwner:'436001847949'}
 const params=op==='Put'?{...base,Body:body,ServerSideEncryption:'aws:kms',SSEKMSKeyId:process.env.FILE_KEY,StorageClass:'STANDARD',ContentType:'application/octet-stream',ChecksumAlgorithm:'SHA256'}:op==='Get'?{...base,VersionId:file.version}:base
 const result=await s3.send(new aws[op+'ObjectCommand'](params))
 if(op==='Delete'){check(result.DeleteMarker===true,'File deletion failed.');return}
 check(result.ServerSideEncryption==='aws:kms'&&result.SSEKMSKeyId===process.env.FILE_KEY&&result.VersionId&&result.VersionId!=='null','File encryption or version check failed.')
 return op==='Put'?result.VersionId:Buffer.from(await result.Body.transformToByteArray())
}
function displayFile(r){
 const {deleted,file,...rest}=r
 return {...rest,...(rest.roles?{roles:rest.roles.map(canonicalRole)}:{}),deleted:!!deleted,file:file?{name:file.name,inline:!!file.fixture}:null}
}
function filename(n){check(field(n,180)&&!/[\x00-\x1f\x7f\\/:]/.test(n)&&n!=='.'&&n!=='..','Check the file name.');return n.trim()}
const random=(n=32)=>randomBytes(n).toString('hex'),hash=s=>createHash('sha256').update(s).digest('hex')
const derive=(s,salt)=>promisify(scrypt)(s,salt,64,{N:131072,r:8,p:1,maxmem:200*1024**2})
const cats=['Contemporaneous Evidence','Personal Account','Legal Document','Medical Record','Involuntary Rights']
const sessions=new Map(),attempts=new Map(),hour=3600000
let busy=false
const check=(ok,msg='Request rejected',status=400)=>{if(!ok)throw {status,msg}}
const day=s=>/^\d{4}-\d\d-\d\d$/.test(s)&&Number.isFinite(Date.parse(s))&&new Date(s).toISOString().startsWith(s)
const field=(s,n)=>typeof s==='string'&&s.trim()&&s.length<=n
const current=()=>new Date().toISOString().slice(0,19).replace('T',' ')+' UTC'
function auth(key,touch){
 const s=sessions.get(key)
 if(!s)return
 if(s.end<Date.now()||s.idle<Date.now()){expireSession(key,s,s.end<Date.now()?'Session limit':'Idle timeout');return}
 if(touch)s.idle=Date.now()+15*60000
 if(s.guest)return s.guest
 return one('SELECT email,name,owner,role FROM users WHERE active=1 AND email=?',s.email)
}

function shortName(raw){
 const parts=raw.trim().split(/\s+/)
 return /^dr\.?$/i.test(parts[0])&&parts.length>1?'Dr. '+parts.at(-1):parts[0]
}
const ref=email=>email==='admin'?'admin':hash('project-g/account/'+email).slice(0,10).toUpperCase()
const personLabel=u=>u.guest?'Guest · '+ref(u.email):shortName(u.name)+' · '+ref(u.email)
db.exec("CREATE TABLE IF NOT EXISTS review(job TEXT PRIMARY KEY, stamp INTEGER, sha TEXT, batch TEXT, status TEXT, asset TEXT)")
const fixtures=JSON.parse(readFileSync('AWS/dev/fixtures.json','utf8'))
const results=JSON.parse(readFileSync('tests/fictional/results.json','utf8'))
try{
 const pending=JSON.parse(readFileSync('AWS/dev/pending.json','utf8'))
 for(const item of pending){
  if(!Object.hasOwn(fixtures,item.sha)||!/^[0-9a-f]{32}$/.test(item.job))throw Error('Invalid pending fixture')
  run("INSERT OR IGNORE INTO review VALUES(?,?,?,'aws-dev','pending',NULL)",item.job,Date.now(),item.sha)
 }
}catch(err){if(err.code!=='ENOENT')throw err}
const maxFile=20_000_000_000
const metadata=sha=>results[sha.slice(0,8).toUpperCase()]
const queue=()=>all("SELECT job,stamp,sha,batch FROM review WHERE status='pending' ORDER BY stamp,rowid")
const cloud=identity?.live
const outputs=new Map()
let pumping=false
async function pump(){
 if(pumping)return
 pumping=true
 try{
  const next=queue().find(x=>!outputs.has(x.job))
  if(next){
   const result=await identity.work('poll',{job:next.job})
   if(result.status==='REVIEW')outputs.set(next.job,result.output)
  }
 }catch{console.error('DEV review polling failed')}finally{pumping=false}
}
async function viewTicket(req,res,key){
 const m=/^\/inline\/([A-F0-9]{8}|[a-f0-9]{32})\/(\d+)(?:\/(\d+))?$/.exec(req.url)
 if(!m)return false
 const user=auth(key,true),id=m[1]
 let result='Denied'
 try{
  check(user,'Sign in again.',401)
  check(['same-origin','none'].includes(req.headers['sec-fetch-site'])&&['audio','video','image'].includes(req.headers['sec-fetch-dest']),'Use the inline viewer.',403)
  let sha
  if(id.length===32){
   check(user.owner,'Owner only.',403)
   sha=one("SELECT sha FROM review WHERE job=? AND status='pending'",id)?.sha
  }else{
   const row=one('SELECT * FROM records WHERE id=? ORDER BY seq DESC LIMIT 1',id)
   const r=row&&JSON.parse(row.data)
   check(r&&r.seq===Number(m[2])&&canRead(user,r),'Unavailable',404)
   sha=r.file?.fixture
  }
  check(Object.hasOwn(fixtures,sha),'Unavailable',404)
  const name=fixtures[sha],ext=name.split('.').pop()
  const mime={pdf:'image/png',png:'image/png',mp4:'video/mp4',wav:'audio/wav',mp3:'audio/mpeg'}[ext]
  check(mime||cloud&&ext==="txt")
  const bytes=cloud?Buffer.from(await identity.work('inline',{id,seq:Number(m[2]),page:Number(m[3]||0),role:user.owner?'admin':user.role}),'base64'):readFileSync('tests/fictional/'+(ext==='pdf'?'reading.png':name))
  res.setHeader('Content-Type',mime||'image/png')
  res.setHeader('Content-Disposition','inline')
  res.setHeader('Cross-Origin-Resource-Policy','same-origin')
  res.setHeader('Accept-Ranges','bytes')
  let a=0,b=bytes.length-1
  if(req.headers.range){
   const range=/^bytes=(\d+)-(\d*)$/.exec(req.headers.range)
   check(range,'Invalid range',416)
   a=Number(range[1]);b=Math.min(b,range[2]?Number(range[2]):b,a+1024**2-1)
   check(a<=b,'Invalid range',416)
   res.statusCode=206;res.setHeader('Content-Range','bytes '+a+'-'+b+'/'+bytes.length)
  }
  result='Success'
  res.end(bytes.subarray(a,b+1))
  return true
 }finally{logEvent(user?personLabel(user):'Signed out','Inline view',id+' / '+m[2],req.socket.remoteAddress,result,key)}
}
for(const [name,type] of [['uid','TEXT'],['sessionRef','TEXT'],['chain','TEXT'],['delivered','INTEGER DEFAULT 0'],['objectRef','TEXT'],['details','TEXT'],['client','TEXT'],['clientSeal','TEXT']]){
 if(!all('PRAGMA table_info(activity)').some(c=>c.name===name))db.exec('ALTER TABLE activity ADD COLUMN '+name+' '+type)
}
db.exec('CREATE UNIQUE INDEX IF NOT EXISTS audit_uid ON activity(uid)')
const seal=(prev,r)=>hash(JSON.stringify([prev,r.uid,r.stamp,r.actor,r.action,r.target,r.source,r.result,r.sessionRef,r.objectRef||null,...(r.details==null?[]:[r.details])]))
function logEvent(actor,action,target,source,result,key,details=null){
 const r={uid:random(16),stamp:new Date().toISOString(),actor,action,target,source,result,details:details&&JSON.stringify(details),sessionRef:key&&key!==hash('')?hash('audit/'+key).slice(0,12):'-'}
 const prev=one('SELECT chain FROM activity WHERE uid IS NOT NULL ORDER BY n DESC LIMIT 1')?.chain||''
 run('INSERT INTO activity(stamp,actor,action,target,source,result,uid,sessionRef,chain,details) VALUES(?,?,?,?,?,?,?,?,?,?)',r.stamp,actor,action,target,source,result,r.uid,r.sessionRef,seal(prev,r),r.details)
 // Page context stays on the workstation, including in the disposable DEV lab.
 if(cloud&&action!=='Page load'){
  const account=r.actor.split(' · ').at(-1)
  const safe={uid:r.uid,stamp:r.stamp,account:/^(admin|[A-F0-9]{10})$/.test(account)?account:'anonymous',
   action:r.action,target:r.target,source:r.source,result:r.result,sessionRef:r.sessionRef,chain:seal(prev,r)}
  identity.audit(safe).then(ok=>{if(ok)run('UPDATE activity SET delivered=1 WHERE uid=?',r.uid)}).catch(()=>console.error('DEV audit delivery failed',r.uid))
 }
 return r.uid
}
function importReceipts(){
 let receipts
 try{receipts=JSON.parse(readFileSync('AWS/dev/receipts.json','utf8'))}catch(err){if(err.code==='ENOENT')return;throw err}
 for(const item of receipts){
  if(!/^[a-f0-9]{32}$/.test(item.uid)||!/^intake\/[A-F0-9]{32}$/.test(item.key)||item.bucket!=='project-g-synthetic-dev-436001847949-ca-central-1'||one('SELECT n FROM activity WHERE uid=?',item.uid))continue
  const r={uid:item.uid,stamp:new Date(item.stamp).toISOString(),actor:'DEV worker',action:'Intake checkpoint',target:item.job,source:'ca-central-1',result:item.status,sessionRef:'-',objectRef:JSON.stringify([item.key,item.version])}
  const prev=one('SELECT chain FROM activity WHERE uid IS NOT NULL ORDER BY n DESC LIMIT 1')?.chain||''
  run('INSERT INTO activity(stamp,actor,action,target,source,result,uid,sessionRef,chain,delivered,objectRef) VALUES(?,?,?,?,?,?,?,?,?,1,?)',r.stamp,r.actor,r.action,r.target,r.source,r.result,r.uid,r.sessionRef,seal(prev,r),r.objectRef)
 }
}
importReceipts()
function verifyTrail(){
 let prev=''
 for(const r of db.prepare('SELECT * FROM activity WHERE uid IS NOT NULL ORDER BY n').iterate()){
  if(seal(prev,r)!==r.chain||(r.client==null?null:hash(r.chain+r.client))!==r.clientSeal)return false
  prev=r.chain
 }
 return true
}
// One document receipt per HTML response, even with scripts blocked. A one-use
// receipt lets the browser add a few validated fields without counting it twice.
const pageRoute=/^\/(?:landing|get-help\/?|my-story|sign-in|create-account(?:\/verify)?|advocacy|rights(?:\/(?:why-gee|operating-contract|data-sources|privacy))?|documents(?:\/[A-F0-9]{8}(?:\/edit)?)?|people(?:\/[A-F0-9]{8})?|admin(?:\/(?:activity(?:\/advocacy)?|access(?:\/answers)?|new|upload|review))?)?$/
const receipts=new Map()
const userAgentFamilies=[
 ['Edge',/Edg(?:e|A|iOS)?\/(\d{1,3})/],['Opera',/OPR\/(\d{1,3})/],
 ['Samsung Internet',/SamsungBrowser\/(\d{1,3})/],['Firefox',/(?:Firefox|FxiOS)\/(\d{1,3})/],
 ['Chrome',/(?:Chrom(?:e|ium)|CriOS)\/(\d{1,3})/],['Safari',/Version\/(\d{1,3}).*Safari\//]
]
function connection(req){
 const ua=(req.headers['user-agent']||'').slice(0,600)
 let browser='Unknown browser'
 for(const [name,pattern] of userAgentFamilies){
  const match=pattern.exec(ua)
  if(match){browser=name+' '+match[1];break}
 }
 const os=/Android/.test(ua)?'Android':/iPhone|iPad|iPod/.test(ua)?'iOS':/Windows/.test(ua)?'Windows':/CrOS/.test(ua)?'ChromeOS':/Macintosh/.test(ua)?'macOS':/Linux/.test(ua)?'Linux':'Unknown OS'
 const device=/bot\b|crawler|spider/i.test(ua)?'Automated':/iPad|Tablet|Android(?!.*Mobile)/.test(ua)?'Tablet':/Mobile|iPhone|iPod/.test(ua)||req.headers['sec-ch-ua-mobile']==='?1'?'Mobile':os.startsWith('Unknown')?'Unknown device':'Desktop'
 const language=(req.headers['accept-language']||'').split(/[,;]/,1)[0].trim()
 return {browser,os,device,language:/^[a-z]{2,3}(?:-[a-z]{2}|-\d{3})?$/i.test(language)?language:'',transport:req.socket.encrypted?'HTTPS':'HTTP'}
}
const timeZones=new Set(['UTC',...Intl.supportedValuesOf('timeZone')])
function browserReport(b){
 const data={}
 if(timeZones.has(b.zone))data.zone=b.zone
 if(['Small','Medium','Large'].includes(b.screen))data.screen=b.screen
 if(['navigate','reload','back_forward'].includes(b.navigation))data.navigation=b.navigation
 if(b.shared===true&&Number.isInteger(b.lat)&&Math.abs(b.lat)<=90&&Number.isInteger(b.lon)&&Math.abs(b.lon)<=180){
  data.area=b.lat+'°, '+b.lon+'°'
 }
 return data
}
function pageEvent(req,key,path,via,report={}){
 const user=auth(key,false)
 const target=path==='/'?'/landing':path.replace(/^\/(documents|people)\/[A-F0-9]{8}/,'/$1/:id').replace(/\/$/,'')
 const landing=target==='/landing'
 const advocacy=landing?!user||!!user.guest:/^\/(get-help|advocacy|my-story|rights)(\/|$)/.test(target)
 const details={dashboard:advocacy?'advocacy':'private',via,...connection(req),...report}
 if(user?.guest&&(landing||target==='/rights'))details.guide=true
 return logEvent(user?personLabel(user):'Signed out','Page load',target,req.socket.remoteAddress,
   via==='Document'?'Served':'Reported',user?key:null,details)
}
function documentPage(req,key,path,html){
 const uid=pageEvent(req,key,path,'Document')
 const ticket=random(16)
 if(receipts.size>=1000)receipts.delete(receipts.keys().next().value)
 receipts.set(ticket,{uid,key,expires:Date.now()+60000})
 return html.replace('</head>','<meta name="gee-page" content="'+ticket+'"></head>')
}
setInterval(()=>{for(const [ticket,r] of receipts)if(r.expires<Date.now())receipts.delete(ticket)},60000).unref()
function reportPage(req,key,b){
 check(b&&b.constructor===Object)
 const info=browserReport(b)
 if(typeof b.ticket==='string'){
  const r=receipts.get(b.ticket)
  check(r&&r.key===key&&r.expires>=Date.now(),'Expired page receipt.',409)
  receipts.delete(b.ticket)
  const client=JSON.stringify(info)
  const {chain}=one('SELECT chain FROM activity WHERE uid=?',r.uid)
  run('UPDATE activity SET client=?,clientSeal=? WHERE uid=? AND client IS NULL',client,hash(chain+client),r.uid)
  return
 }
 check(['In app','History','Restored'].includes(b.via)&&typeof b.path==='string'&&pageRoute.test(b.path))
 const recent=(attempts.get('views')||[]).filter(t=>t>Date.now()-60000)
 check(recent.length<600,'Too many page events.',429)
 attempts.set('views',[...recent,Date.now()])
 delete info.navigation
 pageEvent(req,key,b.path,b.via,info)
}
// Classify earlier events without rewriting their immutable fields. A guest
// denied private access belongs to private security, never the public feed.
db.exec(`CREATE INDEX IF NOT EXISTS activity_session_action ON activity(sessionRef,action);
 CREATE TEMP VIEW event_groups AS SELECT a.*,
 CASE
  WHEN action='Page load' THEN 'pages'
  WHEN action='Guest sign in' OR action='Load guide' OR
    (action IN ('Sign out','Idle timeout','Session limit','Load register') AND
     (actor LIKE 'Guest · %' OR (sessionRef<>'-' AND EXISTS
       (SELECT 1 FROM activity g WHERE g.sessionRef=a.sessionRef AND g.action='Guest sign in' AND g.result='Success')))) THEN 'guests'
  WHEN action IN ('Open record','Download file') OR
       (action='Inline view' AND length(substr(target,1,instr(target,' ')-1))=8) THEN 'reads'
  WHEN action IN ('Queue files','Review pending','Reject draft','Defer draft','Approve artifact','Intake checkpoint','Save record','Delete file','Restore file','Inline view') THEN 'uploads'
  ELSE 'access'
 END AS section
 FROM activity a;
 CREATE TEMP VIEW activity_feed AS SELECT *,
 CASE WHEN section='guests' OR (section='pages' AND CASE WHEN json_valid(details) THEN json_extract(details,'$.dashboard')='advocacy' END)
      THEN 'advocacy' ELSE 'private' END AS dashboard FROM event_groups;`)
function auditHistory(b){
 const before=Number.isSafeInteger(b.before)?b.before:Number.MAX_SAFE_INTEGER
 const filter=typeof b.filter==='string'?b.filter.trim().slice(0,80):''
 // Existing owner-only API consumers can still request the complete trail.
 const dashboard=b.dashboard??'',section=b.section??''
 check(['','private','advocacy'].includes(dashboard))
 check(section===''||(dashboard==='advocacy'?['pages','guests']:['pages','reads','uploads','access']).includes(section))
 const rows=all(`SELECT * FROM activity_feed WHERE n<? AND (?='' OR dashboard=?) AND (?='' OR section=?)
  AND instr(lower(coalesce(uid,'')||' '||coalesce(sessionRef,'')||' '||actor||' '||action||' '||target||' '||result||' '||stamp||' '||source||' '||coalesce(details,'')||' '||coalesce(client,'')),lower(?))>0
  ORDER BY n DESC LIMIT 51`,before,dashboard,dashboard,section,section,filter)
 const summary=one(`SELECT count(*) total,count(*) FILTER (WHERE result='Denied') denied,
   count(*) FILTER (WHERE action='Open record' AND result='Success') reads,
   count(*) FILTER (WHERE section='pages') pages,
   count(*) FILTER (WHERE action='Guest sign in' AND result='Success') guests,
   count(*) FILTER (WHERE section='pages' AND CASE WHEN json_valid(details) THEN json_extract(details,'$.guide') END) guides,
   coalesce(sum(CASE WHEN action='Queue files' AND result='Success' THEN cast(target AS INTEGER) END),0) uploaded,
   count(*) FILTER (WHERE action='Approve artifact' AND result='Success') approved
   FROM activity_feed WHERE stamp>=? AND (?='' OR dashboard=?)`,new Date(Date.now()-86400000).toISOString(),dashboard,dashboard)
 return {verified:verifyTrail(),rows:rows.slice(0,50).map(({details,client,clientSeal,...r})=>{
  if(r.action==='Page load'){
   try{r.context={...JSON.parse(details),...JSON.parse(client)}}catch{r.context={}}
  }
  return r
 }),more:rows.length>50,summary}
}
function expireSession(key,s,action){
 logEvent(ref(s.email),action,'Session','Local server','Success',key)
 sessions.delete(key)
}
setInterval(()=>{for(const [key,s] of sessions)if(s.end<Date.now()||s.idle<Date.now())expireSession(key,s,s.end<Date.now()?'Session limit':'Idle timeout')},30000).unref()
const actions=new Map(Object.entries({
 guest:'Guest sign in',batch:'Queue files',review:'Review pending',reject:'Reject draft',defer:'Defer draft',file:'Download file',remove:'Delete file',restore:'Restore file',login:'Sign in',logout:'Sign out',register:'Registration',challenge:'Invitation check',access:'Manage access',audit:'View activity',answers:'Set answers',invite:'Issue invitation',revoke:'Revoke access',save:'Save record',history:'Open record',state:'Load register',people:'View graph',person:'Select person',documents:'View documents'
}))
async function audited(req,res,key,b){
 const action=actions.get(req.url.slice(1))
 if(!action)return api(req.url,b,res,key)
 const user=auth(key,false),account=accountFor(req.url,b)
 let actor=user?personLabel(user):'Signed out',target='—',result='Denied'
 if(['/invite','/revoke'].includes(req.url)&&user?.owner||['/login','/register','/challenge'].includes(req.url))target=ref(account)
 if(['/defer','/reject','/save'].includes(req.url)&&/^[a-f0-9]{32}$/.test(b.job))target=b.job
 if(['/history','/save','/person','/remove','/restore','/file'].includes(req.url)&&typeof b.id==='string'&&/^[A-F0-9]{8}$/.test(b.id))target=b.id
 try{
  const out=await api(req.url,b,res,key)
  if(['/login','/register'].includes(req.url))actor=personLabel(one('SELECT name,email FROM users WHERE email=?',account))
  if(req.url==='/save')target=out.id+' / '+out.seq+' · '+(out.roles.join(', ')||'Owner only')
  if(req.url==='/state')target=user?.guest?'Rights guide':out.records.length+' records'
  if(req.url==='/audit')target=b.dashboard==='advocacy'?'Advocacy':b.dashboard==='private'?'My Stuff':'All activity'
  if(req.url==='/history')target+=' / '+out.length+' revisions'
  if(req.url==='/guest'){actor=personLabel(auth(res.sessionKey,false));target='Rights · Yes / Waiver 2026-12-30.1'}
  if(req.url==='/batch')target=b.files.length+' queued'
  if(req.url==='/review')target=out.item?.job||'Empty'
  if(req.url==='/history')target+=' · SEQ '+out[0].seq
  result='Success'
  return out
 }finally{
  const uid=logEvent(actor,req.url==='/state'&&user?.guest?'Load guide':req.url==='/save'&&b.job?'Approve artifact':action,target,req.socket.remoteAddress,result,res.sessionKey||key)
  res.setHeader('X-Event-ID',uid)
 }
}
let configured=false
const hasAnswers=()=>identity?configured:one('SELECT count(*) n FROM answers').n===10
async function api(path,b,res,key){
 if(identity)check(path!=='/login','Use secure sign-in.',403)
 const email=accountFor(path,b),u=auth(key,path!=='/check')
 if(path==='/session')return {signedIn:!!u}
 if(path==='/check'){check(u,'Sign in again.',401);return {}}
 if(path==='/guest'){
  check(b.waiver===true&&b.terms==='2026-12-30.1','Review the current liability waiver before continuing.',403)
  check(b.rights==='yes','Choose Yes to enter the advocacy section.',403)
  check(!u&&field(b.nickname,32)&&/^[\p{L}\p{M}0-9_’-]+$/u.test(b.nickname.trim()),'Enter one nickname (up to 32 characters).')
  const recent=(attempts.get('guest')||[]).filter(t=>t>Date.now()-60000)
  check(recent.length<20,'Please try again later.',429);attempts.set('guest',[...recent,Date.now()])
  const token=random(),email='guest-'+random(16)
  const guest={name:b.nickname.trim(),email,owner:0,guest:true,role:'Involuntarily Committed Patient'}
  res.sessionKey=hash(token)
  sessions.set(res.sessionKey,{email,guest,end:Date.now()+hour,idle:Date.now()+15*60000})
  res.setHeader('Set-Cookie','pg='+token+'; HttpOnly; SameSite=Strict; Path=/')
  return {}
 }
 if(u?.guest){
  if(path==='/state')return {u:{name:u.name,role:u.role,guest:true},records:[]}
  check(path==='/logout','Guest access only.',403)
 }
 const tokenHash=hash(String(b.code)),invited=()=>roles.includes(b.role)&&one('SELECT 1 FROM invites WHERE email=? AND hash=? AND expires>? AND role=?',email,tokenHash,Date.now(),b.role)
 const counsel=b.role===roles[2],provider=b.role===roles[1],ready=()=>counsel||provider?true:hasAnswers()
 const allowed=()=>invited()&&ready()&&one('SELECT 1 FROM verify WHERE token=? AND tries<5 AND sent>?',tokenHash,Date.now()-1800000)
 if(path==='/challenge'){
  check(invited()&&ready(),'Check your invitation and role.')
  run("INSERT OR IGNORE INTO verify VALUES(?,'',?,0,0)",tokenHash,Date.now())
  run('UPDATE verify SET sent=? WHERE token=? AND tries<5',Date.now(),tokenHash)
  check(allowed(),'Ask the owner for a new invitation.')
  return counsel?{counsel:true}:provider?{provider:true,agreement}:{questions}
 }
 if(path==='/login'||path==='/register'){
  check(typeof b.password==='string'&&b.password.length>0&&b.password.length<=256&&(path==='/login'?/^[a-z0-9._-]{3,32}$/.test(userName(b)):/^[^\s@,;<>]+@[^\s@,;<>]+\.[^\s@,;<>]+$/.test(email)&&email.length<=254),path==='/login'?'Check your username and password.':'Enter an email address and password.')
  const now=Date.now(),failure='Check your credentials or invitation.'
  for(const k of ['all',email||'unknown:'+userName(b)]){
   const list=(attempts.get(k)||[]).filter(t=>now-t<60000)
   check(list.length<(k==='all'?25:7),'Try again in a minute.',429)
   attempts.set(k,[...list,now])
  }
  check(!busy,'Please retry in a moment.',429);busy=true
  try{
   let row=one('SELECT * FROM users WHERE email=?',email)
   if(path==='/register'){
    check(field(b.name,150)&&b.password.length>=15,'Enter your name and at least 15 password characters.')
    check(!row&&email!=='admin'&&invited(),failure)
    {
     check(allowed(),'Check your invitation or start again.')
     if(counsel){
      const bar=one('SELECT bar FROM invites WHERE email=?',email)?.bar
      check(bar,'Request a new legal invitation.')
      const [salt,digest]=bar.split('.')
      const attempt=await derive(barData(b),salt)
      if(!timingSafeEqual(attempt,Buffer.from(digest,'hex'))){
       run('UPDATE verify SET tries=tries+1 WHERE token=?',tokenHash)
       check(false,'Check the LSBC number and year of call.')
      }
     }else if(provider){
      check(b.consent==='yes'&&b.agreement===agreement,'Agreement is required to create a provider account.')
     }else{
     check(Array.isArray(b.answers)&&b.answers.length===10&&b.answers.every(x=>field(x,160)),'Answer all ten questions.')
     const keys=identity?(await identity.answers()).map(([salt,digest],id)=>({id,salt,digest})):all('SELECT * FROM answers ORDER BY id')
     check(keys.length===10)
     let score=0
     for(const k of keys){
      const attempt=await derive(clean(b.answers[k.id]),k.salt)
      score+=Number(timingSafeEqual(attempt,Buffer.from(k.digest,'hex')))
     }
     if(score<8){
      run('UPDATE verify SET tries=tries+1 WHERE token=?',tokenHash)
      check(false,'At least eight answers must match. Check your answers or request a new code.')
     }
     }
    }
    const salt=random(16),pw=identity?null:await derive(b.password,salt)
    check(allowed(),failure)
    const username=userName(b)
    check(/^[a-z0-9._-]{3,32}$/.test(username)&&username!=='admin'&&!one('SELECT 1 FROM users WHERE username=? COLLATE NOCASE',username),'Choose another username using 3–32 letters, numbers, dots, underscores or hyphens.')
    if(identity){
     check(identity.valid(email,b.password),failure)
     const subject=await identity.create(email,username,b.role,b.password)
     if(!allowed()){await identity.revoke(subject);check(false,failure)}
     run('INSERT INTO users(email,name,owner,active,role,username,subject) VALUES(?,?,0,1,?,?,?)',email,b.name.trim(),b.role,username,subject)
    }else run('INSERT INTO users(email,name,salt,pw,owner,active,role,username) VALUES(?,?,?,?,?,1,?,?)',email,b.name.trim(),salt,pw.toString('hex'),0,b.role,username)
    if(provider)run('INSERT INTO agreements VALUES(?,?,?)',email,agreement,new Date().toISOString())
    run('DELETE FROM verify WHERE token=?',tokenHash);run('DELETE FROM invites WHERE email=?',email)
    if(identity)return {enrolled:true}
   }else{
    const pw=await derive(b.password,row?.salt||random(16))
    check(row&&(row.owner?b.role==='admin':roles.includes(b.role)&&row.role===b.role)&&timingSafeEqual(pw,Buffer.from(row.pw,'hex'))&&one('SELECT active FROM users WHERE email=?',email).active,failure)
   }
   const token=random()
   res.sessionKey=hash(token)
   sessions.delete(key);sessions.set(hash(token),{email,end:now+8*hour,idle:now+15*60000})
   res.setHeader('Set-Cookie','pg='+token+'; HttpOnly; SameSite=Strict; Path=/')
   return {}
  }finally{busy=false}
 }
 if(path==='/logout'){sessions.delete(key);res.setHeader('Set-Cookie','pg=; Max-Age=0; HttpOnly; SameSite=Strict; Path=/');return {}}
 check(u,'Sign in again.',401)
 if(['/people','/documents','/person'].includes(path))return {}
 if(['/batch','/review','/reject','/defer'].includes(path)){
  check(u.owner,'Owner only.',403)
  if(path==='/batch'){
   check(Array.isArray(b.files)&&b.files.length>=1&&b.files.length<=100,'Choose 1 to 100 files.')
   for(const f of b.files){
    check(Number.isSafeInteger(f.size)&&f.size>0&&f.size<=maxFile,'File exceeds 20 GB or is empty.')
    check(typeof f.sha==='string'&&Object.hasOwn(fixtures,f.sha)&&metadata(f.sha),'DEV accepts only the approved fictional fixtures.')
    const name=fixtures[f.sha],bytes=readFileSync(name.endsWith('.pdf')?'tests/'+name:'tests/fictional/'+name)
    check(f.size===bytes.length&&hash(bytes)===f.sha,'Fixture mismatch.')
   }
   const batch=random(16)
   if(cloud){
    for(const f of b.files){
     check(auth(key,false)?.owner,'Sign in again.',401)
     const job=await identity.work('intake',{sha:f.sha})
     run("INSERT INTO review VALUES(?,?,?,?,'pending',NULL)",job,Date.now(),f.sha,batch)
    }
    void pump()
   }else{
   db.exec('BEGIN IMMEDIATE')
   try{
    for(const f of b.files)run("INSERT INTO review VALUES(?,?,?,?,'pending',NULL)",random(16),Date.now(),f.sha,batch)
    db.exec('COMMIT')
   }catch(e){db.exec('ROLLBACK');throw e}
   }
  }
  const first=queue()[0]
  if(path==='/reject'||path==='/defer'){
   check(first&&b.job===first.job,'Queue changed. Reopen review.',409)
   if(cloud){await identity.work('decide',{job:first.job,action:path.slice(1)});if(path==='/reject')outputs.delete(first.job)}
   if(path==='/reject')run("UPDATE review SET status='rejected' WHERE job=?",b.job)
   else run("UPDATE review SET stamp=(SELECT max(stamp) FROM review)+1 WHERE job=?",b.job)
  }
  const pending=queue(),item=pending[0]
  if(cloud&&item){
   const result=outputs.has(item.job)?{output:outputs.get(item.job)}:await identity.work('poll',{job:item.job})
   if(!result.output)return {count:pending.length,processing:result.status}
   outputs.set(item.job,result.output)
   return {count:pending.length,item:{job:item.job,title:fixtures[item.sha],output:result.output}}
  }
  return {count:pending.length,item:item?{job:item.job,title:fixtures[item.sha],output:metadata(item.sha)}:null}
 }
 if(path==='/state'){
  const indexed=cloud&&!u.owner?await identity.work('index',{role:u.role}):null
  const records=all('SELECT data FROM records a WHERE seq=(SELECT max(seq) FROM records WHERE id=a.id)').map(r=>JSON.parse(r.data)).filter(r=>canRead(u,r)&&(!indexed||!r.approval||indexed[r.id]===r.seq)).map(({notes,roles,deleted,file,approval,output,speakers,...summary})=>summary)
  return {pending:u.owner?queue().length:0,persons:u.owner?all("SELECT * FROM persons ORDER BY name"):[],viewer:ref(u.email),storage:!!u.owner&&storage,u:{owner:u.owner,name:shortName(u.name),role:u.role},cats,records}
 }
 if(path==='/history'){
  const rows=all('SELECT data FROM records WHERE id=? ORDER BY seq DESC',b.id).map(r=>JSON.parse(r.data))
  check(rows.length&&canRead(u,rows[0]),'Record unavailable.',404)
  if(u.owner)return rows.map(displayFile)
  if(cloud&&rows[0].approval)check((await identity.work('index',{role:u.role}))[b.id]===rows[0].seq,'Record unavailable.',404)
  const {roles:scope,approval,...current}=rows[0]
  return [displayFile(current)]
 }
 if(['/file','/remove','/restore'].includes(path)){
  check(u.owner,'Owner access required.',403)
  const row=one('SELECT * FROM records WHERE id=? ORDER BY seq DESC LIMIT 1',b.id)
  const r=row&&JSON.parse(row.data)
  check(r&&canRead(u,r)&&r.seq===b.seq,'Record unavailable.',404)
  if(path==='/restore'){
   check(!r.file&&r.deleted)
   if(r.deleted.fixture)r.file=r.deleted;else{
   const bytes=await object('Get',r.deleted)
   r.file={...r.deleted,version:await object('Put',r.deleted,bytes)}
   }
   delete r.deleted
  }else{
   check(r.file)
   check(path!=='/file','Inline viewing only.',403)
   if(!r.file.fixture)await object('Delete',r.file);r.deleted=r.file;delete r.file
  }
  r.seq++;r.updated=current()
  if(cloud&&r.approval)Object.assign(r,await identity.work('save',{record:r,actor:personLabel(u)}))
  run('INSERT INTO records VALUES(?,?,?)',r.id,r.seq,JSON.stringify(r))
  return {}
 }
 check(u.owner,'Owner access required.',403)
 if(path==='/audit'){
  const activity=auditHistory(b)
  return {...activity,alarms:cloud?await identity.alarms():null}
 }
 if(path==='/answers'){
  check(!busy,'Try again in a moment.')
  check(Array.isArray(b.answers)&&b.answers.length===10&&b.answers.every(x=>field(x,160)),'Enter all ten answers.')
  busy=true
  try{
   const keys=[]
   for(const answer of b.answers){
    const salt=random(16)
    keys.push([salt,(await derive(clean(answer),salt)).toString('hex')])
   }
   check(auth(key,false)?.owner,'Sign in again.',401)
   if(identity){
    await identity.answers(keys)
    configured=true
    run('DELETE FROM verify')
    return {}
   }
   db.exec('BEGIN')
   try{
    keys.forEach(([salt,digest],i)=>run('INSERT OR REPLACE INTO answers VALUES(?,?,?)',i,salt,digest))
    db.exec('DELETE FROM verify;COMMIT')
   }catch(e){db.exec('ROLLBACK');throw e}
   return {}
  }finally{busy=false}
 }
 if(path==='/access')return {questions,configured:hasAnswers(),users:all('SELECT name,email,active,role,wording,accepted FROM users LEFT JOIN agreements USING(email) WHERE owner=0').map(u=>({...u,name:personLabel(u)})),invites:all('SELECT email,role FROM invites WHERE expires>?',Date.now())}
 if(path==='/invite'){
  check(ready(),'Set the registration check for this role first.')
  check(/^[^\s@,;<>]+@[^\s@,;<>]+\.[^\s@,;<>]+$/.test(email)&&email.length<=254&&!one('SELECT 1 FROM users WHERE email=?',email),'Use a new email address.')
  check(roles.includes(b.role),'Select a member role.')
  const code=random(16)
  let bar=null
  if(counsel){
   check(!busy,'Please retry.',429);busy=true
   try{
    const salt=random(16)
    bar=salt+'.'+(await derive(barData(b),salt)).toString('hex')
    check(auth(key,false)?.owner,'Sign in again.',401)
   }finally{busy=false}
  }
  if(identity)await identity.invite(email,b.delivery==="ses")
  run('INSERT OR REPLACE INTO invites(email,hash,expires,role,bar) VALUES(?,?,?,?,?)',email,hash(code),Date.now()+24*hour,b.role,bar)
  return {code}
 }
 if(path==='/revoke'){
  check(email!==u.email)
  if(identity){
   const member=one('SELECT subject FROM users WHERE owner=0 AND email=?',email)
   if(member)await identity.revoke(member.subject)
  }
  run('DELETE FROM invites WHERE email=?',email)
  run('UPDATE users SET active=0 WHERE email=? AND owner=0',email)
  for(const [k,s] of sessions)if(s.email===email)expireSession(k,s,'Forced sign out')
  return {}
 }
 if(path==='/save'){
  check(field(b.title,150)&&cats.includes(b.category)&&day(b.created)&&(!b.event||day(b.event))&&typeof b.notes==='string'&&b.notes.length<=5000,'Check the title, category and dates.')
  check(Array.isArray(b.people)&&b.people.length<=50&&b.people.every(p=>field(p.name,34)&&/^(?:Dr\. )?[\p{L}\p{M}’'\-]+$/u.test(p.name)&&shortName(p.name)===p.name&&['M','F','U'].includes(p.icon)&&/^[A-F0-9]{8}$/.test(p.key)),'Use a first name or Dr. followed by a surname.')
  let id=b.id,seq=0,prior={}
  if(id){
   const old=one('SELECT * FROM records WHERE id=? ORDER BY seq DESC LIMIT 1',id)
   check(old&&old.seq===b.seq&&JSON.parse(old.data).created===b.created,'Record changed. Reload first.',409)
   prior=JSON.parse(old.data);seq=old.seq+1
  }else do{id=random(4).toUpperCase()}while(one('SELECT 1 FROM records WHERE id=?',id))
  const scope=b.roles??[]
  check(Array.isArray(b.matters)&&b.matters.length>0&&new Set(b.matters).size===b.matters.length&&b.matters.every(m=>matters.includes(m)),'Choose at least one matter.')
  check(field(b.description,480)&&[...new Intl.Segmenter('en',{granularity:'sentence'}).segment(b.description.trim())].length<=2,'Enter a one- or two-sentence description.')
  check(new Set(b.people.map(p=>p.key)).size===b.people.length)
  for(const p of b.people){
   const existing=one('SELECT * FROM persons WHERE key=?',p.key)
   check(kinds.includes(p.kind)&&(p.kind==='Doctor')===p.name.startsWith('Dr. ')&&(p.kind!=='Self'||p.key==='00000000'))
   check(!existing||['name','icon','kind'].every(k=>existing[k]===p[k]),'Person ID already in use.')
  }
  const reporter=one('SELECT * FROM persons WHERE key=?',b.reporter)||b.people.find(p=>p.key===b.reporter)
  check(reporter,'Select a reporter.')
  check(Array.isArray(scope)&&scope.every(x=>b.matters.every(m=>scopes.get(x)?.includes(m))),'Role not allowed for this matter.',403)
  const record={id,seq,matters:b.matters,reporter,description:b.description.trim(),roles:[...new Set(scope)],title:b.title.trim(),category:b.category,created:b.created,event:b.event||'',updated:current(),notes:b.notes,people:b.people.map(({name,key,icon,kind})=>({name,key,icon,kind}))}
  if(prior.approval)record.approval=prior.approval
  if(prior.output)record.output=prior.output
  if(prior.file)record.file={...prior.file,name:filename(b.filename??prior.file.name)}
  if(prior.deleted)record.deleted=prior.deleted
  check(!b.upload,'Use the batch review queue.')
  if(b.job){
   const first=queue()[0]
   check(!b.id&&first&&first.job===b.job,'Review already completed or queue changed.',409)
   check(typeof b.comment==='string'&&b.comment.length<=1000)
   record.file={name:fixtures[first.sha],fixture:first.sha}
   record.output=cloud?outputs.get(first.job):metadata(first.sha)
   check(record.output,'Wait for processing.',409)
   record.approval={actor:personLabel(u),stamp:current(),comment:b.comment.trim(),job:b.job}
  }
  if(cloud&&record.approval){
   record.speakers=b.speakers||{}
   Object.assign(record,await identity.work('save',{record,actor:personLabel(u),job:b.job}))
   id=record.id
   if(b.job)outputs.delete(b.job)
  }else if(record.file)record.pageUIDs=Array.from({length:Math.max(1,record.output?.pages?.length||0)},(_,i)=>hash(id+'/'+seq+'/'+(i+1)).slice(0,16).toUpperCase())
  db.exec('BEGIN IMMEDIATE')
  try{
   if(b.job)check(run("UPDATE review SET status='approved',asset=? WHERE job=? AND status='pending'",id,b.job).changes===1,'Approval conflict.',409)
   for(const p of b.people){
    run('INSERT OR IGNORE INTO persons VALUES(?,?,?,?)',p.key,p.name,p.kind,p.icon)
    check(one('SELECT 1 FROM persons WHERE key=? AND name=? AND kind=? AND icon=?',p.key,p.name,p.kind,p.icon))
   }
   run('INSERT INTO records VALUES(?,?,?)',id,seq,JSON.stringify(record))
   db.exec('COMMIT')
  }catch(e){db.exec('ROLLBACK');throw e}
  return displayFile(record)
 }
 check(false)
}
if(identity){
 db.exec('ALTER TABLE users ADD COLUMN subject TEXT')
 db.exec('CREATE UNIQUE INDEX subjects ON users(subject)')
 if(cloud){
  const snapshot=await identity.work('hydrate')
  for(const r of snapshot.records){
   run('INSERT INTO records VALUES(?,?,?)',r.id,r.seq,JSON.stringify(r))
   for(const p of [...r.people,r.reporter])run('INSERT OR IGNORE INTO persons VALUES(?,?,?,?)',p.key,p.name,p.kind,p.icon)
  }
  for(const j of snapshot.jobs)run("INSERT INTO review VALUES(?,?,?,?,'pending',NULL)",j.job,Date.now(),j.sha,'aws-dev')
  setInterval(pump,3500).unref()
 }
 const email='admin@example.invalid'
 const subject=await identity.create(email,'admin','admin',await identity.invite(email))
 run("INSERT INTO users(email,name,owner,active,role,username,subject) VALUES('admin','Admin',1,1,'admin','admin',?)",subject)
}
const createServer=identity?identity.createServer:http.createServer
createServer(async(req,res)=>{
 res.setHeader('Cache-Control','no-store')
 res.setHeader('Content-Security-Policy',"default-src 'none'; img-src 'self'; media-src 'self'; script-src 'self'; style-src 'self'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'")
 res.setHeader('X-Content-Type-Options','nosniff')
 res.setHeader('Referrer-Policy','no-referrer')
 const token=identity?.token(req)
 const key=token?hash("cloud/"+token):hash(req.headers.cookie?.match(/(?:^|; )pg=([a-f0-9]{64})/)?.[1]||'')
 try{
  check(req.headers.host===host)
  const post=req.method==='POST'
  if(post)check(req.headers.origin===(identity?'https://':'http://')+host,'Origin rejected.',403)
  if(identity&&post&&['/admin','/sign-in','/challenge'].includes(req.url)&&
     req.headers['content-type']?.split(';')[0]==='application/x-www-form-urlencoded'){
   let body=''
   for await(const chunk of req){body+=chunk;check(body.length<=4096)}
   const reply=await identity.invoke(req,req.url,body)
   const uid=logEvent('Signed out','Authentication '+req.url,reply.requestId,req.socket.remoteAddress,
      reply.status===200?(reply.body.signedIn?'Success':'Challenge'):'Denied',key)
   res.setHeader('X-Event-ID',uid)
   if(reply.cookies.length)res.setHeader('Set-Cookie',reply.cookies)
   res.writeHead(reply.status,{'Content-Type':'application/json'})
   return res.end(JSON.stringify(reply.body))
  }
  // Passive telemetry never extends the login lifetime or initiates a login.
  if(post&&req.url==='/page-view'){
   check(req.headers['content-type']==='application/json')
   let raw='';req.setEncoding('utf8')
   for await(const part of req){raw+=part;check(raw.length<=512)}
   reportPage(req,key,JSON.parse(raw))
   res.writeHead(204);return res.end()
  }
  if(token&&(post||req.url.startsWith('/inline/'))){
   const status=await identity.invoke(req,['/check','/session','/logout'].includes(req.url)?'/session':'/touch')
   check(status.status!==503,'Identity service unavailable.',503)
   const member=status.status===200&&one('SELECT email,name FROM users WHERE subject=? AND role=? AND active=1',status.body.subject,status.body.role)
   if(!member||req.url==='/logout'){
    const out=await identity.invoke(req,'/logout')
    check(out.status===200,'Sign out failed.',503)
    res.setHeader('Set-Cookie',out.cookies)
    const uid=logEvent(member?personLabel(member):'Signed out',member?'Sign out':'Session denied',status.requestId,req.socket.remoteAddress,member?'Success':'Denied',key)
    res.setHeader('X-Event-ID',uid)
    sessions.delete(key)
    res.writeHead(member||req.url==='/session'?200:401,{'Content-Type':'application/json'})
    return res.end(JSON.stringify({signedIn:false}))
   }
   if(!sessions.has(key))logEvent(personLabel(member),'Sign in',status.requestId,req.socket.remoteAddress,'Success',key)
   sessions.set(key,{email:member.email,end:Date.now()+8*hour,idle:Date.now()+15*60000})
  }
  if(req.method==='GET'){
   if(identity&&['/entry.js','/private_form.js'].includes(req.url)){
    res.setHeader('Content-Type','text/javascript')
    return res.end(readFileSync(req.url.slice(1)))
   }
   if(await viewTicket(req,res,key))return
   const path=req.url.split('?',1)[0]
   const page=pageRoute.test(path)
   const file=page?['index.html','text/html']:new Map([['/story-cover.jpg',['story-cover.jpg','image/jpeg']],['/story-first-night.jpg',['story-first-night.jpg','image/jpeg']],['/story-harbour.jpg',['story-harbour.jpg','image/jpeg']],['/story-flight.jpg',['story-flight.jpg','image/jpeg']],['/story-mug.jpg',['story-mug.jpg','image/jpeg']],['/story-care-team.jpg',['story-care-team.jpg','image/jpeg']],['/form-signed.png',['form-signed.png','image/png']],['/form-admission.png',['form-admission.png','image/png']],['/story-wedding.jpg',['story-wedding.jpg','image/jpeg']],['/story-home.jpg',['story-home.jpg','image/jpeg']],['/rights-advisor.jpg',['rights-advisor.jpg','image/jpeg']],['/rights-scenes.jpg',['rights-scenes.jpg','image/jpeg']],['/rights-phone.jpg',['rights-phone.jpg','image/jpeg']],['/rights-forms.jpg',['rights-forms.jpg','image/jpeg']],['/Project-G.svg',['Project-G.svg','image/svg+xml']],['/app.js',['app.js','text/javascript']],['/style.css',['style.css','text/css']]]).get(req.url)
   check(file,'Missing',404)
   res.setHeader('Content-Type',file[1]+'; charset=utf-8')
   if(file[0]==='app.js'){
    // The Markdown is text inside a textarea inside a template literal.
    const contract=readFileSync('Gee-Operating-Contract.md','utf8')
     .replaceAll('&','&amp;').replaceAll('<','&lt;').replaceAll('>','&gt;')
     .replaceAll('\x60','&#96;').replaceAll('$','&#36;').replaceAll('\\','&#92;')
    return res.end(readFileSync(file[0],'utf8').replace('__GEE_CONTRACT_MD__',()=>contract))
   }
   if(page){
    const html=readFileSync(file[0],'utf8')
    try{return res.end(documentPage(req,key,path,html))}
    catch{console.error('Page audit unavailable');return res.end(html)}
   }
   return res.end(readFileSync(file[0]))
  }
  check(post&&req.headers['content-type']==='application/json')
  let raw='';req.setEncoding('utf8')
  for await(const part of req){raw+=part;check(raw.length<30000)}
  res.setHeader('Content-Type','application/json')
  res.end(JSON.stringify(await audited(req,res,key,JSON.parse(raw))))
 }catch(e){res.writeHead(e.status||400);res.end(JSON.stringify({error:e.msg||'Request failed.'}))}
}).listen(port,'127.0.0.1',()=>{
 if(identity)process.send({ready:true});else console.log('Project Gee   http://'+host)

})
