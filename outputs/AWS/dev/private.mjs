// Loaded only by an isolated, disposable copy of the application.
import {spawn} from 'node:child_process'
import {createInterface} from 'node:readline'
import {randomBytes,createHash} from 'node:crypto'
import {readFileSync,existsSync} from 'node:fs'
import https from 'node:https'
if(!process.send||!existsSync('dev.crt')||existsSync('private/g.sqlite'))throw Error('Isolated DEV launcher required')
const broker=spawn(process.env.DEV_PYTHON||'python3',[process.env.DEV_BROKER],{stdio:['pipe','pipe','inherit']})
const pending=[]
const unavailable=()=>({status:503,msg:'Identity service unavailable.'})
broker.on('exit',code=>{
 for(const p of pending.splice(0))p.reject(unavailable())
 process.exit(code||0)
})
createInterface({input:broker.stdout}).on('line',line=>{
 const reply=JSON.parse(line),p=pending.shift()
 clearTimeout(p.timer)
 if(reply.error)p.reject(unavailable())
 else p.resolve(reply.result)
})
process.on('disconnect',()=>broker.stdin.end())
function rpc(op,args){
 return new Promise((resolve,reject)=>{
  if(!broker.stdin.writable)return reject(unavailable())
  pending.push({resolve,reject,timer:setTimeout(()=>reject(unavailable()),30000).unref()})
  broker.stdin.write(JSON.stringify({...args,op})+'\n')
 })
}
export const createServer=fn=>https.createServer({key:readFileSync('dev.key'),cert:readFileSync('dev.crt'),minVersion:'TLSv1.2'},fn)
const digest=x=>createHash('sha256').update(x).digest('hex')
const mail=new Map()
export async function invite(email,deliver=false){
 if(!/^[a-z0-9._+-]+@example\.invalid$/.test(email))throw {status:400,msg:'Use a fictional @example.invalid address.'}
 const password='Aa1!'+randomBytes(24).toString('base64url')
 if(deliver)await rpc('invite',{email,password})
 mail.set(email,digest(password))
 process.send({email,password})
 return password
}
export const valid=(email,password)=>mail.get(email)===digest(password)
export const create=(email,username,role,password)=>rpc('create',{email,username,role,password})
export const revoke=sub=>rpc('revoke',{sub})
export const answers=keys=>rpc('answers',{keys})
export const token=req=>req.headers.cookie?.match(/(?:^|;\s*)__Host-gee=([\w-]{40,128})(?:;|$)/)?.[1]
export const invoke=(req,path,body='')=>rpc('invoke',{path,body,cookies:(req.headers.cookie||'').split(/;\s*/).filter(c=>/^__Host-gee(-step)?=/.test(c))})

export const live=!!process.env.GEE_DESK
export const work=(task,args={})=>rpc('records',{task,args})
export const audit=event=>rpc('audit',{event})

export const alarms=()=>rpc('alarms',{})
