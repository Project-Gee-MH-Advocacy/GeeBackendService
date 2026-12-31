import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { runInNewContext } from 'node:vm';
import { setImmediate as settle } from 'node:timers/promises';

// Exercise the shipped poller and Stats renderer with no requests or real timers.
const source = file => readFileSync(new URL('../../outputs/AWS/gee-com/'+file, import.meta.url), 'utf8');
const poll = source('site.js').match(/function watchVisits\(\)\{[\s\S]*?\n\}/)[0];
const render = source('stats.js').match(/function visits\(\)\{[\s\S]*?\n \}/)[0];

function page(initial, pathname = '/rights/how-it-works', reply = '1,235') {
  const count = { textContent: initial, dataset: {}, parentNode: { hidden: true } };
  const fields = { '#gs-visits': {}, '#gs-status': {} };
  const events = {}, calls = [];
  const addEventListener = (key, fn) => { events[key] = fn; };
  const document = { hidden: false, addEventListener };
  let interval, timeout;
  const context = {
    count, document, navigator: { onLine: true }, AbortController, addEventListener,
    location: { protocol: 'https:', hostname: 'projectgee.com', pathname },
    find: id => fields[id],
    setInterval(fn, ms) { interval = { fn, ms }; },
    setTimeout(fn, ms) { timeout = { fn, ms }; },
    clearTimeout() {},
    async fetch(path, options) {
      calls.push({path, options});
      return typeof reply === 'function' ? reply(options.signal) : new Response(reply);
    }
  };
  runInNewContext(poll+'\n'+render+'\nwatchVisits()', context);
  return {
    calls, events, document, count,
    display() {
      context.visits();
      return [fields['#gs-visits'].textContent, fields['#gs-status'].textContent];
    },
    tick(value) { reply = value; assert.equal(interval.ms, 5000); return interval.fn(); },
    expire() { assert.equal(timeout.ms, 8000); timeout.fn(); }
  };
}

test('Stats refreshes, hides failed or regressed reads and recovers on the same total', async () => {
  const p = page('1,234');
  assert.deepEqual(p.display(), ['1,234', 'At page load']);
  await p.tick('1,235');
  assert.equal(p.display()[0], '1,235');
  assert.match(p.display()[1], /^Checked at /);
  for (const bad of ['', '01,235', '1,234', '1,2', () => new Response(null,{status:204}), () => { throw Error(); }]) {
    await p.tick(bad);
    assert.deepEqual(p.display(), ['—','Count unavailable']);
    await p.tick('1,235');
    assert.equal(p.display()[0], '1,235');
    assert.match(p.display()[1], /^Checked at /);
  }
  await p.tick('1,236');
  assert.equal(p.display()[0], '1,236');
  for (const {path,options} of p.calls) {
    assert.equal(path, '/visitor-count');
    assert.equal(options.method, 'GET');
    assert.equal(options.credentials, 'omit');
    assert.equal(options.cache, 'no-store');
    assert.equal(options.referrerPolicy, 'no-referrer');
  }
});

test('a missing or unexpanded badge recovers without waiting for the first interval', async () => {
  for (const placeholder of ['', 'VISITORS']) {
    const p = page(placeholder);
    await settle();
    assert.equal(p.calls.length, 1);
    assert.equal(p.display()[0], '1,235');
  }
});

test('hidden, offline and hung tabs recover without overlapping polls', async () => {
  const p = page('999');
  p.document.hidden = true;
  await p.tick('1,000');
  assert.equal(p.calls.length, 0);
  p.document.hidden = false;
  const hung = p.tick(signal => new Promise((_, reject) => signal.addEventListener('abort', reject)));
  await p.tick('1,000');
  assert.equal(p.calls.length, 1);
  p.expire();
  await hung;
  assert.equal(p.display()[0], '—');
  await p.events.online();
  assert.equal(p.display()[0], '1,000');
  p.events.offline();
  assert.equal(p.display()[0], '—');
  await p.events.online();
  assert.equal(p.display()[0], '1,000');
});

test('Back/Forward restores only post on entry and help pages', async () => {
  for (const path of ['/', '/get-help', '/landing', '/my-story', '/rights/how-it-works']) {
    const p = page('999', path);
    p.events.pageshow({ persisted: false });
    assert.equal(p.calls.length, 0);
    p.events.pageshow({ persisted: true });
    await settle();
    const counted = ['/', '/get-help', '/landing'].includes(path);
    assert.equal(p.calls.length, 1);
    assert.equal(p.calls[0].path, counted ? '/statistics/restore' : '/visitor-count');
    assert.equal(p.calls[0].options.method, counted ? 'POST' : 'GET');
    assert.equal(p.display()[0], '1,235');
  }
});
