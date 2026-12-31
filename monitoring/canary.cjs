'use strict';

// The scheduled event never supplies a URL, headers, a query or a question.
const { inflateSync } = require('node:zlib');
const ORIGIN = 'https://projectgee.com';

class Failure extends Error {}

async function request(path, version) {
  const status = Boolean(version);
  const type = status ? 'application/json' : 'text/html';
  const limit = status ? 1024 : 1024 * 1024;
  const signal = AbortSignal.timeout(8000);
  const response = await fetch(ORIGIN + path, {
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
  return version;
}

async function rights() {
  const html = await request('/rights');
  if (!html.includes('class="reader guide"')) throw new Failure('guide');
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

exports.handler = async event => {
  const [page, guide] = await Promise.all([check(home), check(rights)]);
  const api = page.value ? await check(() => answer(page.value)) :
    { summary: { result: 'skipped', ms: 0 } };
  const checks = { home: page.summary, rights: guide.summary, answer: api.summary };
  const ok = Object.values(checks).every(c => c.result === 'ok');
  const scheduled = typeof event?.tick === 'string' ? Date.parse(event.tick) : NaN;
  const tick = Number.isFinite(scheduled) ? scheduled : null;
  console.log('gee-health ' + JSON.stringify({ tick, ok, checks }));
  if (!ok) throw new Error('Project Gee health check failed');
  return { ok };
};

if (require.main === module) exports.handler({}).catch(() => { process.exitCode = 1; });
