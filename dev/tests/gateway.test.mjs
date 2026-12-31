import { test } from 'node:test'
import assert from 'node:assert/strict'
import { Readable } from 'node:stream'
import { Script } from 'node:vm'
import { asHttp, makeGateway } from '../gateway.mjs'
import { scenarioFor, transport } from '../transport.mjs'
import { checkRunning } from '../smoke.mjs'
import { buildFixtures } from '../fixtures/build.mjs'

const host = '127.0.0.1:4173', origin = 'http://' + host
const headers = { host, origin, 'x-gee-answer': '0000000000000001', 'content-type': 'text/plain;charset=UTF-8' }
const ask = { method: 'POST', url: '/gee-answer', body: 'ask/7/18/next/0', headers }
const guest = { method: 'POST', url: '/rights', body: 'role=3&nickname=Guest&rights=yes&waiver=2026-12-30.1',
  headers: { host, origin, 'content-type': 'application/x-www-form-urlencoded' } }
function demo(options) {
  const pages = new Map([['/', 'Project Gee'], ['/rights', 'sign in'], ['POST /rights', 'guide value=logout']])
  return makeGateway({ site: 'preview', pages, mode: 'local', port: 4173, invoke: transport('local'), ...options })
}

test('preview uses the pinned contributor catalogue', { skip: !process.env.GEE_TESTING_PLATFORM }, async () => {
  const pages = buildFixtures(process.env.GEE_TESTING_PLATFORM)
  for (const path of ['/', '/rights/data-sources']) {
    const html = pages.get(path)
    assert(html.includes('Synthetic data only'))
    assert(!html.includes('Send this question to AI'))
    for (const [, code] of html.matchAll(/<script>(.*?)<\/script>/gs)) new Script(code)
  }
  assert.equal((await demo({ pages })(ask)).status, 200)
})

test('no raw text, URL parameters, wrong origins, methods, duplicate IDs or out-of-range choices reach the handler', async () => {
  const calls = []
  const invoke = async value => { calls.push(value); return { state: 'offline' } }
  const service = demo({ invoke })
  for (const body of ['not a code', 'status\n', 'ask/9/18/next/0', 'ask/7/18.18/next/1', 'ask/0/001/plain/0',
    'ask/7/69/next/0', 'ask/0/1.2.3.4.5.6.7.8.9/written/0', 'ask/7/18/next/0\n', 'x'.repeat(513)]) {
    assert((await service({ ...ask, body })).status >= 400)
  }
  for (const item of [{ host: 'outside.invalid' }, { origin: 'null' }, { origin: undefined },
    { 'sec-fetch-site': 'cross-site' }, { 'content-type': 'application/json' }, { 'x-gee-answer': 'other' }]) {
    assert((await service({ ...ask, headers: { ...headers, ...item } })).status >= 400)
  }
  for (const url of ['/gee-answer?query=1', '//gee-answer', '/api', '/admin', '/private/g.sqlite', '/../../.env']) {
    assert((await service({ ...ask, url })).status >= 400)
    assert((await service({ ...ask, method: 'GET', url })).status >= 400)
  }
  assert.equal((await service({ ...ask, method: 'DELETE' })).status, 405)
  assert.equal((await demo({ site: 'founder', invoke })(ask)).status, 404)
  assert.deepEqual(calls, [])
  await service(ask)
  await service({ ...ask, body: 'ask/3/18.4/words/1' })
  assert.deepEqual(calls, ['review', 'withhold'])
  assert.equal(scenarioFor('ask/0/236/words/1', 237), 'withhold')
})

test('guest session requires an exact form, expires, and cannot be restored by reusing a cookie', async () => {
  let time = 0
  const service = demo({ site: 'founder', now: () => time })
  for (const body of [guest.body + '&role=3', guest.body.replace('Guest', 'Somebody'), guest.body.replace('yes', 'no')]) {
    assert.equal((await service({ ...guest, body })).status, 400)
  }
  const login = await service(guest)
  assert.equal(login.status, 303)
  const token = login.headers['Set-Cookie']
  assert.match(token, /HttpOnly; SameSite=Strict/)
  const cookie = token.split(';')[0]
  const view = () => service({ method: 'GET', url: '/rights', headers: { host, cookie } })
  assert.equal((await view()).body, 'guide value=logout')
  time = 900000
  assert.equal((await view()).body, 'sign in')
  time = 1
  assert.equal((await view()).body, 'sign in')
})

test('service failure responds once with a generic error, with bounded calls per minute', async () => {
  let calls = 0, time = 0
  const service = demo({ now: () => time, invoke: async () => { calls++; throw Error('Internal details') } })
  for (let i = 0; i < 60; i++) {
    const response = await service(ask)
    assert.equal(response.status, 503)
    assert.equal(response.body, '{"state":"offline"}')
  }
  assert.equal((await service(ask)).status, 429)
  assert.equal(calls, 60)
  time = 60000
  assert.equal((await service(ask)).status, 503)
})

test('smoke checks exercise the same streaming HTTP adapter without listening on a port', async () => {
  for (const site of ['preview', 'founder']) {
    const handle = asHttp(demo({ site }))
    async function request(address, init = {}) {
      const url = new URL(address)
      const request = new Request(address, init)
      const req = Readable.from([Buffer.from(await request.text())])
      Object.assign(req, { method: request.method, url: url.pathname, headers: { host, ...Object.fromEntries(request.headers) } })
      let received
      await handle(req, {
        writeHead(status, headers) {
          return { end(body) { received = new Response(body, { status, headers }) } }
        }
      })
      return received
    }
    await checkRunning([origin], 'local', undefined, request)
    assert.equal((await request(origin + '/gee-answer', { method: 'POST', body: 'x'.repeat(600) })).status, 413)
  }
})
