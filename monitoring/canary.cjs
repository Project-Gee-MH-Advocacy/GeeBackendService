'use strict';

// The scheduled event never supplies a URL, headers, a query or a question.
const { inflateSync } = require('node:zlib');
const { createHash } = require('node:crypto');
const PAGE_LIMIT = 1024 * 1024;
const GUIDE_LIMIT = 256 * 1024;
const ORIGIN = 'https://projectgee.com';
const COUNTERS = {
  visitors: ORIGIN,
  visitorsWWW: 'https://www.projectgee.com'
};

class Failure extends Error {}

async function request(path, version, origin = ORIGIN) {
  const status = Boolean(version);
  const counter = path === '/visitor-count';
  const type = counter ? 'text/plain' : status ? 'application/json' : 'text/html';
  const limit = counter ? 64 : status ? 1024 : PAGE_LIMIT + (path === '/rights' ? GUIDE_LIMIT : 0);
  const signal = AbortSignal.timeout(8000);
  const response = await fetch(origin + path, {
    method: status ? 'POST' : 'GET',
    body: status ? 'status' : undefined,
    signal, redirect: 'error', cache: 'no-store', credentials: 'omit',
    referrerPolicy: 'no-referrer',
    headers: {
      'User-Agent': 'ProjectGee-Health/1.0', Accept: type,
      'Accept-Encoding': 'identity', DNT: '1', 'Sec-GPC': '1',
      ...(status ? {
        'Content-Type': 'text/plain;charset=UTF-8', Origin: ORIGIN,
        'Sec-Fetch-Site': 'same-origin', 'X-Gee-Answer': version
      } : { Purpose: 'prefetch', 'Sec-Purpose': 'prefetch' })
    }
  });
  if (response.status !== 200 ||
      response.headers.get('content-type')?.split(';')[0].trim().toLowerCase() !== type) {
    await response.body?.cancel();
    throw new Failure(response.status !== 200 ? 'http-' + response.status : 'mime');
  }
  if (!response.body) throw new Failure('empty');
  if (counter && !response.headers.get('cache-control')?.toLowerCase().split(',').some(s => s.trim() === 'no-store')) {
    await response.body.cancel();
    throw new Failure('cache');
  }
  const chunks = [];
  let bytes = 0;
  for await (const chunk of response.body) {
    bytes += chunk.length;
    if (bytes > limit) throw new Failure('oversize');
    chunks.push(chunk);
  }
  const text = new TextDecoder('utf-8', { fatal: true }).decode(Buffer.concat(chunks));
  if (!status && text.includes('/statistics/health')) throw new Failure('preview');
  return text;
}

async function home() {
  const html = await request('/');
  if (!html.includes('class="hero"') || !html.includes('<article id="gee"') || !html.includes('<textarea')) {
    throw new Failure('chat');
  }
  // Same single-line public catalogue consumed by ai/bridge.js. Never eval page code.
  const line = html.split('\n').find(row => row.startsWith('const catalog={'));
  if (!line || line.length > 900000) throw new Failure('catalog');
  const catalog = JSON.parse(line.slice('const catalog='.length));
  const { version, packed } = catalog;
  if (typeof version !== 'string' || !/^[a-f0-9]{16}$/.test(version)) throw new Failure('catalog');
  let data = catalog;
  if (packed !== undefined) {
    try {
      // Enforce the same expansion limit as the browser. The revision belongs to the envelope.
      const bytes = inflateSync(Buffer.from(atob(packed), 'latin1'), { maxOutputLength: 500000 });
      data = JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(bytes));
      if (data.version !== undefined) throw new Failure('catalog');
    } catch {
      throw new Failure('catalog');
    }
  }
  if (!Array.isArray(data.terms) || !data.terms.length) throw new Failure('catalog');
  return { version, badge: html.match(/<b id="visitorCount">([^<]{0,64})<\/b>/)?.[1] };
}

function count(value) {
  if (!/^(?:0|[1-9]\d{0,2}(?:,\d{3})*)$/.test(value)) throw new Failure('count');
  return BigInt(value.replaceAll(',', ''));
}

async function visitorCount(origin, minimum) {
  // A quiet site is healthy. A later consistent read can be higher, never lower.
  const total = count(await request('/visitor-count', undefined, origin));
  if (minimum !== undefined && total < minimum) throw new Failure('regressed');
}

async function rights() {
  const html = await request('/rights');
  if (!html.includes('class="reader guide"')) throw new Failure('guide');
  // V21 carries a compressed guide in addition to the classic reader. Keep the
  // original page budget and grant extra bytes only to this verified payload.
  const marker = '<template id="geeRights21">';
  const start = html.indexOf(marker);
  if (start < 0) {
    if (Buffer.byteLength(html) > PAGE_LIMIT) throw new Failure('oversize');
    if (html.includes("getElementById('geeRights21')")) throw new Failure('guide');
    return;
  }
  const offset = start + marker.length;
  const end = html.indexOf('</template>', offset);
  if (end <= offset || html.lastIndexOf(marker) !== start) throw new Failure('guide');
  const packed = html.slice(offset, end);
  if (packed.length > GUIDE_LIMIT || Buffer.byteLength(html) - packed.length > PAGE_LIMIT) {
    throw new Failure('oversize');
  }
  try {
    const compressed = Buffer.from(packed, 'base64');
    if (compressed.toString('base64') !== packed) throw new Failure('guide');
    const bytes = inflateSync(compressed, { maxOutputLength: 512 * 1024 });
    const digest = createHash('sha256').update(bytes).digest('hex');
    const page = new TextDecoder('utf-8', { fatal: true }).decode(bytes);
    if (!html.includes("getElementById('geeRights21')") || !html.includes("hash!=='" + digest + "'") ||
        !page.includes('<main') || !page.includes('<script')) throw new Failure('guide');
  } catch {
    throw new Failure('guide');
  }
}

async function answer(version) {
  const body = JSON.parse(await request('/gee-answer', version));
  // A 200 with state "offline" is a failure even if the guide still works.
  if (body?.state !== 'ready' || Object.keys(body).length !== 1) throw new Failure('unready');
}

async function check(action) {
  const start = performance.now();
  let result = 'ok', value;
  try {
    value = await action();
  } catch (error) {
    // Never propagate raw HTML, request headers, JSON parse errors or network details.
    result = error instanceof Failure ? error.message :
      error instanceof SyntaxError ? 'json' : error?.name === 'TimeoutError' ? 'timeout' : 'transport';
  }
  return { value, summary: { result, ms: Math.round(performance.now() - start) } };
}

async function checkAnswer(version, started) {
  const start = performance.now();
  const first = await check(() => answer(version));
  if (first.summary.result !== 'http-403') return first;

  // The gateway and public catalogue roll out separately. Never guess a revision
  // or replay a question. Leave two full request windows before Lambda times out.
  const summary = first.summary;
  summary.initialResult = 'http-403';
  summary.retried = false;
  for (const offset of [0, 18000, 40000]) {
    const delay = started + offset - performance.now();
    if (delay > 0) await new Promise(resolve => setTimeout(resolve, delay));
    const page = await check(home);
    if (!page.value) {
      summary.refreshError = page.summary.result;
      break;
    }
    if (page.value.version === version) continue;
    summary.retried = true;
    const retry = await check(() => answer(page.value.version));
    summary.result = retry.summary.result;
    break;
  }
  summary.ms = Math.round(performance.now() - start);
  return first;
}

exports.handler = async event => {
  const started = performance.now();
  const [page, guide] = await Promise.all([check(home), check(rights)]);
  const skipped = { summary: { result: 'skipped', ms: 0 } };
  const badge = page.value ? await check(() => count(page.value.badge)) : skipped;
  // Counter reads run once, independently of a catalogue refresh.
  const [api, ...counters] = await Promise.all([
    page.value ? checkAnswer(page.value.version, started) : skipped,
    ...Object.values(COUNTERS).map(origin => check(() => visitorCount(origin, badge.value)))
  ]);
  const checks = { home: page.summary, rights: guide.summary, answer: api.summary, badge: badge.summary };
  Object.keys(COUNTERS).forEach((key, i) => { checks[key] = counters[i].summary; });
  const ok = Object.values(checks).every(c => c.result === 'ok');
  const scheduled = typeof event?.tick === 'string' ? Date.parse(event.tick) : NaN;
  const tick = Number.isFinite(scheduled) ? scheduled : null;
  console.log('gee-health ' + JSON.stringify({ tick, ok, checks }));
  if (!ok) throw new Error('Project Gee health check failed');
  return { ok };
};

if (require.main === module) exports.handler({}).catch(() => { process.exitCode = 1; });
