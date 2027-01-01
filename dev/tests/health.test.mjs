import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createHash } from 'node:crypto';
import { deflateSync } from 'node:zlib';
import { handler } from '../../monitoring/canary.cjs';
import stack from '../../monitoring/stack.cjs';

const origin = 'https://projectgee.com';
const version = 'f00df00df00df00d';
const home = '<section class="hero"><article id="gee"><textarea></textarea><b id="visitorCount">1,234</b>\n' +
  'const catalog=' + JSON.stringify({ terms: [['topic']], version }) + '\n';
const guide = '<div class="reader guide"><article id="gee"><textarea>';
const packedHome = data => home.split('const catalog=')[0] + 'const catalog=' +
  JSON.stringify({ version, packed: deflateSync(JSON.stringify(data)).toString('base64') }) + '\n';
const html = body => new Response(body, { headers: { 'Content-Type': 'text/html; charset=utf-8' } });
const ready = () => Response.json({ state: 'ready' });
const hosts = ['projectgee.com','www.projectgee.com'];
const counter = (value = '1,234', policy = 'no-store') =>
  new Response(value, { headers: { 'Cache-Control': policy, 'Content-Type': 'text/plain; charset=utf-8' } });
const defaults = { '/': () => html(home), '/rights': () => html(guide), '/gee-answer': ready, '/visitor-count': counter };

async function run(t, overrides = {}, ok = false) {
  const calls = [], logs = [];
  t.mock.method(global, 'fetch', async (url, options) => {
    calls.push({ url, options });
    const path = new URL(url).pathname;
    return (overrides[url] ?? overrides[path] ?? defaults[path])();
  });
  t.mock.method(console, 'log', entry => logs.push(entry));
  const pending = handler({ tick: '2026-12-31T12:01:00Z', url: 'https://example.invalid', body: 'secret' });
  if (ok) assert.deepEqual(await pending, { ok: true });
  else await assert.rejects(pending, { message: 'Project Gee health check failed' });
  assert.equal(logs.length, 1);
  assert.doesNotMatch(logs[0], /secret|f00d|<article|textarea|1,234|1,235/i);
  const report = JSON.parse(logs[0].split('gee-health ')[1]);
  assert.equal(report.tick, Date.UTC(2026, 11, 31, 12, 1));
  assert.equal(report.ok, ok);
  return { calls, checks: report.checks };
}

test('two previews, one readiness check and both read-only Project Gee visitor totals', async t => {
  const { calls, checks } = await run(t, {}, true);
  assert.deepEqual(calls.map(x => x.url), [
    origin+'/', origin+'/rights', origin+'/gee-answer', ...hosts.map(h => 'https://'+h+'/visitor-count')
  ]);
  for (const { options: o } of calls) {
    assert.equal(o.credentials, 'omit');
    assert.equal(o.redirect, 'error');
    assert.equal(o.cache, 'no-store');
    assert.equal(o.referrerPolicy, 'no-referrer');
    assert.equal(o.headers.DNT, '1');
    assert.equal(o.headers['Sec-GPC'], '1');
    assert.ok(o.signal instanceof AbortSignal);
    assert.doesNotMatch(JSON.stringify(o.headers), /cookie|authorization|referer/i);
    if (o.method === 'GET') {
      assert.equal(o.headers.Purpose, 'prefetch');
      assert.equal(o.headers['Sec-Purpose'], 'prefetch');
      assert.equal(o.body, undefined);
    } else {
      assert.equal(o.method, 'POST');
      assert.equal(o.headers['X-Gee-Answer'], version);
      assert.equal(o.headers.Origin, origin);
      assert.equal(o.headers['Sec-Fetch-Site'], 'same-origin');
      assert.equal(o.body, 'status');
    }
  }
  assert.equal(calls[2].options.method, 'POST');
  for (const {options} of calls.slice(3)) {
    assert.equal(options.method, 'GET');
    assert.equal(options.headers.Accept, 'text/plain');
  }
  assert.deepEqual(Object.keys(checks).sort(), ['answer', 'badge', 'home', 'rights', 'visitors', 'visitorsWWW']);
  assert.ok(Object.values(checks).every(c => c.result === 'ok' && c.ms >= 0));
});

test('packed catalogue uses the public revision and validates the compressed payload', async t => {
  const page = packedHome({ terms: [['topic']] });
  const { calls } = await run(t, { '/': () => html(page) }, true);
  assert.equal(calls[2].options.headers['X-Gee-Answer'], version);
});

const denied = () => new Response('secret', { status: 403 });
const nextVersion = 'feedfeedfeedfeed';
const newHome = packedHome({ terms: [['topic']] }).replace(version, nextVersion);

function rolloutClock(t) {
  let now = 0;
  const waits = [];
  t.mock.method(performance, 'now', () => now);
  t.mock.method(global, 'setTimeout', (resolve, ms) => {
    waits.push(ms);
    now += ms;
    queueMicrotask(resolve);
  });
  return waits;
}

for (const [label, switchAt, second, result, waits] of [
  ['already changed', 2, ready, 'ok', []],
  ['18 seconds later', 3, ready, 'ok', [18000]],
  ['late in the rollout', 4, ready, 'ok', [18000, 22000]],
  ['unchanged version', Infinity, ready, 'http-403', [18000, 22000]],
  ['still forbidden', 2, denied, 'http-403', []],
  ['new service offline', 2, () => Response.json({state:'offline'}), 'unready', []]
]) test('readiness 403 during deployment: ' + label, async t => {
  const delays = rolloutClock(t);
  let pages = 0, posts = 0;
  const { calls, checks } = await run(t, {
    '/': () => html(++pages >= switchAt ? newHome : home),
    '/gee-answer': () => ++posts === 1 ? denied() : second()
  }, result === 'ok');
  assert.deepEqual(delays, waits);
  assert.equal(checks.answer.initialResult, 'http-403');
  assert.equal(checks.answer.retried, switchAt !== Infinity);
  assert.equal(checks.answer.result, result);
  assert.equal(checks.answer.ms, waits.reduce((a,b) => a+b, 0));
  assert.doesNotMatch(JSON.stringify(checks), /feedfeed/);
  assert.equal(pages, Math.min(switchAt, 4));
  assert.equal(calls.filter(c => c.url.endsWith('/visitor-count')).length, 2);
  const requests = calls.filter(c => c.options.method === 'POST');
  assert.deepEqual(requests.map(c => c.options.headers['X-Gee-Answer']),
    switchAt === Infinity ? [version] : [version, nextVersion]);
  for (const {url, options} of calls) {
    assert.equal(options.credentials, 'omit');
    assert.equal(options.cache, 'no-store');
    if (options.method === 'POST') {
      assert.equal(url, origin+'/gee-answer');
      assert.equal(options.body, 'status');
    } else {
      assert.equal(options.headers.Purpose, 'prefetch');
      assert.equal(options.headers['Sec-Purpose'], 'prefetch');
    }
  }
});

test('invalid replacement catalogue never authorizes a retry', async t => {
  let pages = 0;
  const { calls, checks } = await run(t, {
    '/': () => html(++pages === 1 ? home : newHome.replace(nextVersion, 'bad')),
    '/gee-answer': denied
  });
  assert.equal(checks.answer.result, 'http-403');
  assert.equal(checks.answer.refreshError, 'catalog');
  assert.equal(checks.answer.retried, false);
  assert.equal(calls.filter(c => c.options.method === 'POST').length, 1);
});

for (const [label, path, response, reason] of [
  ['home misrouted', '/', () => html(guide), 'chat'],
  ['rights misrouted', '/rights', () => html(home), 'guide'],
  ['diagnostics unexpectedly enabled', '/', () => html(home+'/statistics/health'), 'preview'],
  ['malformed catalogue', '/', () => html(home.replace(version, 'bad')), 'catalog'],
  ['conflicting packed revision', '/', () => html(packedHome({terms:[1], version})), 'catalog'],
  ['bad compressed bytes', '/', () => html(home.replace('"terms"', '"packed"')), 'catalog'],
  ['packed expansion limit', '/', () => html(packedHome({terms:['x'.repeat(500000)]})), 'catalog'],
  ['large page', '/', () => html(home + 'x'.repeat(1024*1024)), 'oversize'],
  ['redirect', '/', () => Response.redirect(origin+'/rights'), 'http-302'],
  ['transport error', '/rights', () => { throw new Error('secret'); }, 'transport'],
  ['timeout', '/rights', () => { throw new DOMException('secret', 'TimeoutError'); }, 'timeout'],
  ['service error', '/gee-answer', () => new Response('secret', { status: 503 }), 'http-503'],
  ['HTTP 200 offline', '/gee-answer', () => Response.json({state:'offline'}), 'unready'],
  ['extra answer data', '/gee-answer', () => Response.json({state:'ready',answer:'secret'}), 'unready'],
  ['HTML in place of status', '/gee-answer', () => html('secret'), 'mime'],
  ['corrupt response', '/gee-answer', () => new Response('secret', {headers:{'content-type':'application/json'}}), 'json'],
  ['large response', '/gee-answer', () => Response.json({p:'x'.repeat(1024)}), 'oversize']
]) test(label, async t => {
  const { calls, checks } = await run(t, { [path]: response });
  assert.equal(checks[{'/':'home','/rights':'rights','/gee-answer':'answer'}[path]].result, reason);
  assert.equal(calls.length, path === '/' ? 4 : 5);
  if (path === '/') assert.equal(checks.answer.result, 'skipped');
});

test('accepts traffic arriving between the page and the two parallel reads', async t => {
  await run(t, { ['https://'+hosts[1]+'/visitor-count']: () => counter('1,235') }, true);
});

test('a broken apex counter still checks www and readiness', async t => {
  const { checks } = await run(t, { [origin+'/visitor-count']: () => html('secret') });
  assert.equal(checks.visitors.result, 'mime');
  assert.equal(checks.visitorsWWW.result, 'ok');
  assert.equal(checks.answer.result, 'ok');
});

test('accepts an empty site with zero recorded entries', async t => {
  await run(t, { '/': () => html(home.replace('1,234','0')), '/visitor-count': () => counter('0') }, true);
});

for (const [label, response, reason] of [
  ['silent storage error', () => counter(''), 'count'],
  ['unavailable', () => new Response(null, {status:204}), 'http-204'],
  ['cached', () => counter('1,235','public, max-age=300'), 'cache'],
  ['bad separators', () => counter('1,23'), 'count'],
  ['leading zeros', () => counter('01,234'), 'count'],
  ['markup', () => html('secret'), 'mime'],
  ['oversize', () => counter('1'.repeat(65)), 'oversize'],
  ['lower than the homepage', () => counter('999'), 'regressed']
]) test('one broken counter fails the check: ' + label, async t => {
  const { checks } = await run(t, { 'https://www.projectgee.com/visitor-count': response });
  assert.equal(checks.visitorsWWW.result, reason);
  assert.equal(checks.visitors.result, 'ok');
  assert.equal(checks.answer.result, 'ok');
});

test('a failed homepage counter still checks AI readiness and the public endpoints', async t => {
  const { calls, checks } = await run(t, { '/': () => html(home.replace('1,234','')) });
  assert.equal(checks.badge.result, 'count');
  assert.equal(checks.visitors.result, 'ok');
  assert.equal(checks.answer.result, 'ok');
  assert.equal(calls.length, 5);
});

test('the packaged handler is scheduled every five minutes with no deferred retries', () => {
  const { Schedule, Probe, NoReplay, ProbeRole, ScheduleRole, Log, HealthAlarm } = stack.Resources;
  const s = Schedule.Properties;
  assert.equal(s.State, 'ENABLED');
  assert.equal(s.ScheduleExpression, 'cron(1/5 * * * ? *)');
  assert.equal(s.FlexibleTimeWindow.Mode, 'OFF');
  assert.deepEqual(s.Target.Arn, { 'Fn::GetAtt': ['Probe', 'Arn'] });
  assert.equal(JSON.parse(s.Target.Input).tick, '<aws.scheduler.scheduled-time>');
  assert.equal(s.Target.RetryPolicy.MaximumRetryAttempts, 0);
  assert.equal(NoReplay.Properties.MaximumRetryAttempts, 0);
  assert.equal(Probe.Properties.Code.ZipFile, readFileSync(new URL('../../monitoring/canary.cjs', import.meta.url), 'utf8'));
  assert.equal(Probe.Properties.Handler, 'index.handler');
  assert.ok(Probe.Properties.Timeout < 60 && Probe.Properties.Timeout > 40 + 2 * 8);
  const grants = role => role.Properties.Policies[0].PolicyDocument.Statement[0];
  assert.deepEqual(grants(ProbeRole).Action, ['logs:CreateLogStream', 'logs:PutLogEvents']);
  assert.equal(grants(ScheduleRole).Action, 'lambda:InvokeFunction');
  assert.deepEqual(grants(ScheduleRole).Resource, s.Target.Arn);
  assert.equal(Log.Properties.RetentionInDays, 7);
  const alarm = HealthAlarm.Properties;
  assert.equal(alarm.TreatMissingData, 'breaching');
  assert.equal(alarm.DatapointsToAlarm, 2);
  assert.equal(alarm.EvaluationPeriods, 2);
  assert.deepEqual(alarm.Metrics.slice(0,2).map(m => m.MetricStat.Period), [300,300]);
  assert.deepEqual(alarm.Metrics.map(m => m.Id), ['runs','errors','gee','unhealthy']);
  assert.deepEqual(alarm.Metrics[2].MetricStat, {
    Period: 300, Stat: 'Sum', Metric: { Namespace: 'ProjectGee/PublicWeb', MetricName: 'CounterFailures',
      Dimensions: [{Name:'Site',Value:'ProjectGee'}] }
  });
  assert.equal(alarm.Metrics[3].Expression, 'IF(FILL(runs, 0) > 0, FILL(errors, 0), 1) + FILL(gee, 0)');
  assert.equal(stack.Parameters.AlarmTopic.Default, '');
});

function withGuide(page, encode = value => value) {
  const packed = encode(deflateSync(page).toString('base64'));
  const digest = createHash('sha256').update(page).digest('hex');
  return guide + '<template id="geeRights21">' + packed + '</template>' +
    "getElementById('geeRights21'); if(hash!=='" + digest + "') throw Error()";
}

const v21 = '<main>Fictional guide</main><script></script>';
test('the embedded guide has its own bounded allowance above the classic reader', async t => {
  const body = withGuide(v21) + 'x'.repeat(1024 * 1024 - 245);
  assert.ok(Buffer.byteLength(body) > 1024 * 1024);
  await run(t, { '/rights': () => html(body) }, true);
});

for (const [label, body, reason] of [
  ['oversized classic guide', guide + 'x'.repeat(1024 * 1024), 'oversize'],
  ['oversized base with guide', withGuide(v21) + 'x'.repeat(1024 * 1024), 'oversize'],
  ['oversized guide response', guide + 'x'.repeat(1280 * 1024), 'oversize'],
  ['oversized packed data', withGuide(v21, () => 'A'.repeat(262148)), 'oversize'],
  ['oversized expansion', withGuide(v21 + 'x'.repeat(512 * 1024)), 'guide'],
  ['wrong digest', withGuide(v21).replace("hash!=='", "hash!=='0"), 'guide'],
  ['damaged data', withGuide(v21, () => 'not base64'), 'guide'],
  ['duplicate guides', withGuide(v21) + withGuide(v21), 'guide'],
  ['missing guide', guide + "getElementById('geeRights21')", 'guide'],
  ['missing script', withGuide('<main>Empty</main>'), 'guide']
]) test(label, async t => {
  const { checks } = await run(t, { '/rights': () => html(body) });
  assert.equal(checks.rights.result, reason);
  assert.equal(checks.answer.result, 'ok');
});
