// Run against an explicitly selected, trusted source tree. No socket, account or browser required.
import assert from 'node:assert/strict'
import { Script, runInNewContext } from 'node:vm'
import { buildSites } from './build.mjs'
import { makeGateway } from '../gateway.mjs'
import { transport } from '../transport.mjs'

if (process.argv.length !== 3) throw Error('Usage: node dev/sites/check.mjs PATH_TO_PROJECT_GEE_SOURCE')
const ports = { patient: 4173, founder: 4174 }
const sites = buildSites(process.argv[2], ports)
const gateway = site => makeGateway({
  site, pages: sites[site], port: ports[site], mode: 'local', invoke: transport('local')
})

for (const [site, pages] of Object.entries(sites)) {
  assert(!pages.has('/admin'))
  for (const [route, html] of pages) {
    if (route.endsWith('.css') || route.endsWith('.svg')) continue
    assert(html.includes('Local development'), site + route)
    assert(!/class="mac-admin"|127\.0\.0\.1:46921|Send this question to AI|_NONCE"/.test(html))
    for (const [, script] of html.matchAll(/<script>(.*?)<\/script>/gs)) new Script(script)
    for (const [, href] of html.split('<script>')[0].matchAll(/(?:href|src|action)="(\/[^"]*)"/g)) {
      assert(pages.has(href.split(/[?#]/)[0]), 'Missing local destination on ' + site + ' ' + route)
    }
  }
}

for (const [route, html] of sites.founder) {
  assert.equal(html.includes('<article class="reflection"'), route === '/reflection')
  assert.equal(html.includes('id="reflection-title"'), route === '/reflection')
}
assert(!sites.founder.get('/my-story').includes('The Things We Remember'))
const founder = gateway('founder')
const host = '127.0.0.1:' + ports.founder
const request = (method, body = '', cookie = '') => founder({
  method, url: '/rights', body, headers: {
    host, origin: 'http://' + host, 'content-type': 'application/x-www-form-urlencoded', cookie
  }
})
const form = 'role=3&nickname=Guest&rights=yes&waiver=2026-12-30.1'
for (const route of ['/landing', '/get-help']) {
  const page = sites.founder.get(route)
  assert(page.includes('<form id="auth" method="post" action="/rights"'))
  for (const [key, value] of new URLSearchParams(form)) {
    assert(page.includes('name="' + key + '" value="' + value + '"'), key)
  }
}
const direct = sites.founder.get('/get-help')
assert(!direct.includes('class="roleboxes"') && !direct.includes('id="patient-layout"'))
assert.equal(direct.match(/name="role"/g).length, 1)
assert(direct.includes('Open the official PDF') && direct.includes('href="/rights/privacy"'))
assert.equal((await request('POST', form + '&role=0')).status, 400)
const signed = await request('POST', form)
assert.equal(signed.status, 303)
const cookie = signed.headers['Set-Cookie'].split(';')[0]
const guide = (await request('GET', '', cookie)).body
assert(guide.includes('id=logout name=action value=logout'))
assert(guide.includes('class="rights-warning"'))
const citations = html => (html.match(/<a data-source=/g) || []).length
assert(citations(guide) > 0)
assert.equal(citations(sites.founder.get('/rights/data-sources')), citations(guide))
assert.equal((await request('POST', 'action=logout', cookie)).status, 303)
assert(!(await request('GET', '', cookie)).body.includes('class="rights-warning"'))

// Minimal DOM for the actual patient router, evidence checks and click handlers.
// This exercises interaction logic, not rendering, layout or browser permissions.
class Element {
  constructor(tag, className = '') {
    Object.assign(this, { tag, className, children: [], text: '', value: '', checked: false,
      dataset: {}, classList: { add() {}, remove() {}, toggle() {} } })
  }
  closest(selector) {
    const [tag, name] = selector.split('.')
    if ((!tag || this.tag === tag) && (!name || this.className.split(' ').includes(name))) return this
    return this.parent?.closest(selector) ?? null
  }
  get childNodes() { return this.children }
  get childElementCount() { return this.children.length }
  get firstElementChild() { return this.children[0] }
  get lastElementChild() { return this.children.at(-1) }
  get parentElement() { return this.parent }
  get isConnected() { return this.tag === 'body' || Boolean(this.parent?.isConnected) }
  get textContent() { return this.children.map(child => child.textContent).join('') + this.text }
  set textContent(value) { this.replaceChildren(); this.text = value }
  setAttribute(key, val) { this[key] = val }
  getAttribute(key) { return this[key] }
  addEventListener() {}
  focus() {}
  contains(el) { return this === el || this.children.some(child => child.contains(el)) }
  before(node) { this.parent.insertBefore(node, this) }
  blur() { this.blurred = true }
  get parentNode() { return this.parent }
  scrollIntoView() {}
  getBoundingClientRect() { return { top: 0 } }
  remove() {
    if (this.parent) this.parent.children.splice(this.parent.children.indexOf(this), 1)
    this.parent = null
  }
  insertAt(i, child) { child.remove(); this.children.splice(i, 0, child); child.parent = this }
  add(option) { this.append(option) }
  append(...nodes) { for (const node of nodes) this.insertAt(this.children.length, node) }
  prepend(node) { this.insertAt(0, node) }
  after(node) { this.parent.insertAt(this.parent.children.indexOf(this) + 1, node) }
  insertBefore(node, next) { this.insertAt(this.children.indexOf(next), node) }
  replaceWith(node) { this.after(node); this.remove() }
  replaceChildren(...nodes) {
    for (const child of [...this.children]) child.remove()
    this.text = ''
    this.append(...nodes)
  }
  querySelectorAll(selector) {
    if (selector === '.source-details p:not(.reference-edition)') {
      return this.querySelectorAll('.source-details').flatMap(element =>
        element.children.filter(n => n.tag === 'p' && n.className !== 'reference-edition'))
    }
    return this.children.flatMap(child => {
      const hit = child.tag === selector || child.className.split(' ').some(c => '.' + c === selector)
      return [...(hit ? [child] : []), ...child.querySelectorAll(selector)]
    })
  }
  querySelector(selector) { return this.querySelectorAll(selector)[0] }
}

const patient = gateway('patient'), calls = []
const location = new URL('http://127.0.0.1:' + ports.patient + '/#gee')
const body = new Element('body')
const page = new Element('article')
body.append(page)
for (const name of ['chat-stream', 'send-question', 'chat-log', 'chat-prompts', 'ask-hint',
  'turn-cue', 'latest', 'jump-prompts', 'follow-label',
  'erase', 'draft-status', 'chat-hello', 'chat-about', 'chat-back', 'about-chat', 'customize-gee']) {
  page.append(new Element('div', name))
}
page.querySelector('.about-chat').append(new Element('span', 'chat-status'))
const field = new Element('textarea')
page.append(field)
const env = {
  Option: class extends Element {
    constructor(text, value) { super('option'); this.textContent = text; this.value = value }
  },
  document: { body, createElement: tag => new Element(tag) },
  atob, Blob, DecompressionStream, TextDecoder,
  location, performance, AbortController, setTimeout, clearTimeout,
  async fetch(url, { body, method, headers }) {
    calls.push([url, body])
    const input = new Headers(headers)
    input.set('host', location.host)
    input.set('origin', location.origin)
    input.set('content-type', 'text/plain;charset=UTF-8')
    const response = await patient({ method, url, body, headers: Object.fromEntries(input) })
    return new Response(response.body, response)
  }
}
const script = sites.patient.get('/').match(/<script>(.*?)<\/script>/s)[1]
const boot = script.indexOf('(()=>{\nconst $=s=>document.querySelector(s)')
assert(boot > 0, 'Review the changed browser bootstrap')
// Exercise the shipped phone handler without actually taking over a browser.
const phoneStart = script.indexOf('const touchBrowser=', boot)
const phoneEnd = script.indexOf('function fitKeyboard()', phoneStart)
assert(phoneStart > boot && phoneEnd > phoneStart)
{
  let requests = 0, exits = 0, change
  const media = { matches: true }
  const document = {
    fullscreenEnabled: true, fullscreenElement: null,
    addEventListener(name, callback) { assert.equal(name, 'fullscreenchange'); change = callback },
    async exitFullscreen() { exits++; this.fullscreenElement = null; change() }
  }
  const html = {
    async requestFullscreen({ navigationUI }) {
      assert.equal(navigationUI, 'hide')
      requests++
      document.fullscreenElement = html
      change()
    }
  }
  const phone = { document, html, matchMedia: () => media, fitKeyboard() {}, prev: 'gee' }
  runInNewContext(script.slice(phoneStart, phoneEnd), phone, { timeout: 1000 })
  assert.equal(requests, 0)
  await phone.expandChat()
  assert.equal(document.fullscreenElement, html)
  phone.leaveFullscreen()
  assert.equal(exits, 1)
  document.fullscreenElement = html
  await phone.expandChat()
  phone.leaveFullscreen()
  assert.equal(exits, 1, 'Keep an existing full-screen session')
  document.fullscreenElement = null
  media.matches = false
  await phone.expandChat()
  media.matches = true
  document.fullscreenEnabled = false
  await phone.expandChat()
  assert.equal(requests, 1, 'Skip installed, desktop and unsupported browsers')
  document.fullscreenEnabled = true
  const pending = phone.expandChat()
  phone.prev = 'support'
  await pending
  assert.equal(exits, 2, 'Close even if the browser responds after navigation')
  phone.prev = 'gee'
  html.requestFullscreen = async () => { throw new Error('Declined') }
  await phone.expandChat()
  assert.equal(document.fullscreenElement, null)
}
runInNewContext(script.slice(0, boot), env, { timeout: 5000 })
env.startQuestions(page, () => {}, () => {})
const q = selector => page.querySelector(selector)
// The browser unpacks the catalogue asynchronously before checking the local gateway.
const readyUntil = performance.now() + 3000
while (!q('.about-chat').textContent.includes('This development build') && performance.now() < readyUntil) {
  await new Promise(resolve => setTimeout(resolve, 5))
}
assert.match(q('.about-chat').textContent, /This development build uses prepared replies/)
assert.equal(q('.turn-cue').textContent, 'Ask Gee')
assert.equal(q('.latest').hidden, true)
assert(script.includes('chat:null'), 'The local simulator only accepts topic codes')
// Default Send routes the application to the guided catalogue. The simulator
// has no bound evidence for that topic and must withhold the answer.
field.value = 'How do I ask for a review hearing in BC?'
field.oninput()
q('.send-question').onclick()
assert(field.blurred, 'Release the mobile keyboard after Send')
await new Promise(resolve => setImmediate(resolve))
assert.deepEqual(calls, [['/gee-answer', 'status'], ['/gee-answer', 'ask/7/294/next/0']])
assert(!q('.ai-answer'))
assert.match(q('.ai-status').textContent, /couldn’t verify/)
q('.erase').onclick()
calls.length = 0
q('.customize-gee').checked = true
field.value = 'Can I ask for a review hearing in BC?'
field.oninput()
q('.send-question').onclick()
assert.equal(field.value, '')
assert.deepEqual(calls, [])
assert.equal(q('.ask-ai').textContent, 'Send to simulator')
await q('.ask-ai').onclick()
assert.deepEqual(calls, [['/gee-answer', 'ask/7/18/next/0']])
assert(q('.ai-answer').textContent.includes('Simulated reply'))
assert(q('.ai-answer').querySelector('a').href.endsWith('#section25'))
q('.erase').onclick()
assert(!q('.ai-answer'))
assert.equal(q('.follow-label').textContent, 'Tap to ask')
console.log('Verified both site bundles, local links, guest sign-in and sign-out, source index, chat preview, simulated reply, citation and clear.')
