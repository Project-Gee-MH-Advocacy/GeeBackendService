// Optional maintainer adapter. Never start the real checkout's server in place.
// Work on a disposable copy of an explicit set of sources and fictional uploads.
// The original private directory, identity broker, report readers, credentials,
// receipts, and pending jobs are deliberately absent.
import { mkdtempSync, realpathSync, readFileSync, mkdirSync, writeFileSync, rmSync, statSync } from 'node:fs'
import { join, dirname, sep } from 'node:path'
import { tmpdir } from 'node:os'
import { fork } from 'node:child_process'

const sources = [
  'index.html', 'style.css', 'app.js', 'Gee-Operating-Contract.md', 'Project-G.svg', 'story-first-night.jpg',
  'story-harbour.jpg', 'story-flight.jpg', 'story-mug.jpg', 'story-care-team.jpg', 'story-wedding.jpg', 'story-home.jpg', 'story-cover.jpg',
  'form-signed.png', 'form-admission.png',
  'rights-advisor.jpg', 'rights-scenes.jpg', 'rights-phone.jpg', 'rights-forms.jpg',
  'AWS/dev/fixtures.json', 'tests/Fictional-Record.pdf',
  ...['note.txt', 'desk.png', 'dialogue.mp4', 'pattern.mp4', 'reading.png', 'signal.mp3',
    'signal.wav', 'results.json'].map(name => 'tests/fictional/' + name)
]
function replaceOnce(value, from, to) {
  if (value.split(from).length !== 2) throw Error('The local records server changed. Review the development adapter.')
  return value.replace(from, () => to)
}

export function stageRecords(root, port) {
  if (!Number.isInteger(port) || port < 1024 || port > 65535 || port === 46921) throw Error('Bad development port.')
  const source = realpathSync(root)
  const dir = mkdtempSync(join(tmpdir(), 'gee-records-'))
  const cleanup = () => rmSync(dir, { recursive: true, force: true })
  function read(name) {
    const file = join(source, name)
    if (realpathSync(file) !== file || !file.startsWith(source + sep) || !statSync(file).isFile()) {
      throw Error('Expected a regular local source file.')
    }
    return readFileSync(file)
  }
  try {
    for (const name of sources) {
      const target = join(dir, name)
      mkdirSync(dirname(target), { recursive: true, mode: 0o700 })
      let content = read(name)
      if (name === 'index.html') {
        content = replaceOnce(content.toString(), '<title>Project Gee</title>', '<title>Project Gee · Fictional DEV</title>')
      }
      writeFileSync(target, content, { mode: 0o600 })
    }
    let js = read('server.mjs').toString()
    js = replaceOnce(js, "new DatabaseSync('private/g.sqlite')", "new DatabaseSync(':memory:')")
    js = replaceOnce(js, ":46921,host=", ':' + port + ',host=')
    // Keep reports unavailable even if the source server gains a live reader again.
    if (/runReport|node:child_process/.test(js)) throw Error('Review the records report adapter.')
    if (js.split('pg=').length !== 5) throw Error('Review the records session adapter.')
    js = js.replaceAll('pg=', 'gee_records_dev=')
    js = replaceOnce(js, 'createServer(async(req,res)=>{', `
const password=random(18),salt=random(16)
const digest=(await derive(password,salt)).toString('hex')
run("INSERT INTO users(email,name,salt,pw,owner,active,role,username) VALUES('admin','Tester',?,?,1,1,'admin','admin')",salt,digest)
const localServer=createServer(async(req,res)=>{
  if(req.url==='/live-answers'){res.writeHead(503);return res.end(JSON.stringify({error:'Live reports disabled'}))}`)
    // Replace only the last listener. Support an in-process verification run
    // through the real request handler on hosts where networking is disabled.
    const at = js.indexOf("}).listen(port,'127.0.0.1',")
    if (at < 0 || !js.slice(at).trim().endsWith('})') || js.length - at > 300) throw Error('Review records listener.')
    js = js.slice(0, at) + `})
process.once('disconnect',()=>process.exit(0))
if(process.argv[2]==='check'){
  const {Readable}=await import('node:stream')
  const send=async(url, body, cookie='', method='POST')=>{
    const data=Readable.from([Buffer.from(JSON.stringify(body))])
    Object.assign(data,{url,method,headers:{host,cookie,origin:'http://'+host,'content-type':'application/json'},socket:{remoteAddress:'127.0.0.1'}})
    const headers={}
    let status=200, value=''
    const response={
      setHeader(k,v){headers[k.toLowerCase()]=v},
      writeHead(s){status=s},
      end(v){value=v}
    }
    await localServer.listeners('request')[0](data,response)
    return {status,value,headers}
  }
  const ensure=condition=>{if(!condition)throw Error('Records self-test failed')}
  ensure((await send('/admin',{},'','GET')).value.includes('Fictional DEV'))
  ensure((await send('/state',{})).status===401)
  const login=await send('/login',{username:'admin',password,role:'admin'})
  ensure(login.status===200)
  const cookie=login.headers['set-cookie'].split(';')[0]
  ensure(cookie.startsWith('gee_records_dev='))
  const state=JSON.parse((await send('/state',{},cookie)).value)
  ensure(state.u.owner===1&&state.records.length===0&&!state.storage)
  const sha=Object.keys(fixtures).find(k=>fixtures[k]==='note.txt')
  const batch=await send('/batch',{files:[{sha,size:readFileSync('tests/fictional/note.txt').length}]},cookie)
  ensure(batch.status===200&&JSON.parse(batch.value).item.title==='note.txt')
  ensure((await send('/live-answers',{},cookie)).status===503)
  await send('/logout',{},cookie)
  ensure((await send('/state',{},cookie)).status===401)
  db.close()
  process.send({checked:true},()=>process.exit(0))
}else{
  localServer.listen(port,'127.0.0.1',()=>process.send({ready:true,password}))
}
`
    writeFileSync(join(dir, 'run.mjs'), js, { mode: 0o600 })
    return { dir, cleanup }
  } catch (error) { cleanup(); throw error }
}

export async function startRecords(root, port, check = false) {
  const { dir, cleanup } = stageRecords(root, port)
  const child = fork(join(dir, 'run.mjs'), [check ? 'check' : 'run'], {
    cwd: dir, execArgv: ['--disable-warning=ExperimentalWarning'],
    env: { HOME: dir, PATH: '/usr/bin:/bin', GEE_LOGIN_TEST: '1', AWS_EC2_METADATA_DISABLED: 'true' },
    stdio: ['ignore', 'ignore', 'inherit', 'ipc']
  })
  const exited = new Promise(resolve => child.once('exit', code => { cleanup(); resolve(code) }))
  const stop = () => { if (child.exitCode === null && !child.killed) child.kill(); return exited }
  try {
    const result = await new Promise((resolve, reject) => {
      const timeout = setTimeout(() => reject(Error('Records startup timed out.')), check ? 90_000 : 60_000)
      child.once('error', reject)
      child.once('message', msg => { clearTimeout(timeout); resolve(msg) })
      child.once('exit', () => { clearTimeout(timeout); reject(Error('Records process exited during startup.')) })
    })
    if (check) {
      if (!result.checked || await exited !== 0) throw Error('Records checks failed.')
      return
    }
    if (!result.ready) throw Error('Records process did not start.')
    return { password: result.password, stop, exited }
  } catch (err) { await stop(); throw err }
}
