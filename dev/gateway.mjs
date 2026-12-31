import { randomBytes } from 'node:crypto'
import { scenarioFor } from './transport.mjs'

const headers = {
  'Cache-Control': 'no-store',
  'Content-Security-Policy': "default-src 'none'; style-src 'unsafe-inline' 'self'; script-src 'unsafe-inline' 'self'; img-src 'self' data:; connect-src 'self'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'",
  'Referrer-Policy': 'no-referrer',
  'X-Content-Type-Options': 'nosniff',
  'Cross-Origin-Resource-Policy': 'same-origin',
  'X-Robots-Tag': 'noindex, nofollow'
}
function reply(status, body = '', type = 'text/plain', extra = {}) {
  return { status, body, headers: { ...headers, 'Content-Type': type + '; charset=utf-8', ...extra } }
}
const json = (obj, status = 200) => reply(status, JSON.stringify(obj), 'application/json')
function matches(form, expected) {
  return [...form].length === Object.keys(expected).length &&
    Object.entries(expected).every(([k, v]) => form.get(k) === v)
}

export function makeGateway({ site, pages, port, mode, invoke, now = Date.now }) {
  const host = '127.0.0.1:' + port
  const sessions = new Map()
  const founder = site === 'founder'
  const cookie = 'gee_guest_' + port
  const redirect = token => reply(303, '', 'text/plain', {
    Location: token ? '/rights' : '/landing',
    'Set-Cookie': cookie + '=' + token + '; Path=/; HttpOnly; SameSite=Strict; Max-Age=' + (token ? 900 : 0)
  })
  let inFlight = 0
  let windowStart = now(), calls = 0
  return async ({ method, url, headers: input, body = '' }) => {
    const origin = 'http://' + host
    if (input.host !== host || (input.origin && input.origin !== origin)) return reply(403)
    if (input['sec-fetch-site'] === 'cross-site' && method !== 'GET') return reply(403)
    if (!url.startsWith('/') || url.startsWith('//') || url.includes('\\')) return reply(400)
    const path = url.split('?', 1)[0]
    const token = (input.cookie || '').split(/;\s*/).find(v => v.startsWith(cookie + '='))?.slice(cookie.length + 1)
    for (const [key, end] of sessions) if (end <= now()) sessions.delete(key)
    if (method === 'GET' || method === 'HEAD') {
      if (path === '/__dev/health') return json({ site, mode, ready: true })
      const showGuide = founder && sessions.has(token) && ['/', '/landing', '/landing/', '/rights', '/get-help', '/get-help/'].includes(path)
      const page = pages.get(showGuide ? 'POST /rights' : path)
      if (typeof page !== 'string') return reply(404, 'No local route.')
      const type = path.endsWith('.css') ? 'text/css' : path.endsWith('.svg') ? 'image/svg+xml' :
        path.endsWith('.js') ? 'text/javascript' : 'text/html'
      return reply(200, method === 'HEAD' ? '' : page, type, founder ? { 'Referrer-Policy': 'same-origin' } : {})
    }
    if (method !== 'POST') return reply(405)
    if (url !== path || input.origin !== origin) return reply(403)
    if (Buffer.byteLength(body) > 512) return reply(413)
    const type = (input['content-type'] || '').split(';')[0].trim()
    if (founder && path === '/rights' && type === 'application/x-www-form-urlencoded') {
      const fields = new URLSearchParams(body)
      if (matches(fields, { action: 'logout' })) {
        sessions.delete(token)
        return redirect('')
      }
      if (!matches(fields, { role: '3', nickname: 'Guest', rights: 'yes', waiver: '2026-12-30.1' })) {
        return reply(400, 'Check the fictional guest form.')
      }
      sessions.delete(token)
      if (sessions.size >= 64) return reply(429)
      const id = randomBytes(24).toString('hex')
      sessions.set(id, now() + 900_000)
      return redirect(id)
    }
    if (!founder && path === '/gee-answer') {
      if (type !== 'text/plain' || input['x-gee-answer'] !== '0000000000000001') return reply(400)
      const scenario = scenarioFor(body, pages.topicCount ?? 69)
      if (!scenario) return reply(400)
      if (now() - windowStart >= 60_000) { windowStart = now(); calls = 0 }
      if (inFlight >= 4 || calls >= 60) return reply(429)
      calls++; inFlight++
      try { return json(await invoke(scenario)) }
      catch { return json({ state: 'offline' }, 503) }
      finally { inFlight-- }
    }
    return reply(404)
  }
}

export function asHttp(gateway) {
  return async (req, res) => {
    try {
      const chunks = []
      let n = 0
      for await (const part of req) {
        n += part.length
        if (n > 512) {
          res.writeHead(413, { Connection: 'close' }).end()
          return
        }
        chunks.push(part)
      }
      const result = await gateway({
        method: req.method, url: req.url, headers: req.headers,
        body: Buffer.concat(chunks).toString('utf8')
      })
      res.writeHead(result.status, result.headers).end(result.body)
    } catch { res.writeHead(500).end() }
  }
}
