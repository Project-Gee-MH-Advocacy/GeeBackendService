import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { deflateSync } from 'node:zlib';
import { handler } from '../../monitoring/canary.cjs';
import stack from '../../monitoring/stack.cjs';

const origin = 'https://projectgee.com';
const version = 'f00df00df00df00d';
const home = '<section class="hero"><article id="gee"><textarea>\n' +
  'const catalog=' + JSON.stringify({ terms: [['topic']], version }) + '\n';
const guide = '<div class="reader guide"><article id="gee"><textarea>';
const packedHome = data => home.split('const catalog=')[0] + 'const catalog=' +
  JSON.stringify({ version, packed: deflateSync(JSON.stringify(data)).toString('base64') }) + '\n';
const html = body => new Response(body, { headers: { 'Content-Type': 'text/html; charset=utf-8' } });
const ready = () => Response.json({ state: 'ready' });
const defaults = { '/': () => html(home), '/rights': () => html(guide), '/gee-answer': ready };

async function run(t, overrides = {}, ok = false) {
  const calls = [], logs = [];
  t.mock.method(global, 'fetch', async (url, options) => {
    calls.push({ url, options });
    const path = new URL(url).pathname;
    return (overrides[path] ?? defaults[path])();
  });
  t.mock.method(console, 'log', entry => logs.push(entry));
  const pending = handler({ tick: '2026-12-31T12:01:00Z', url: 'https://example.invalid', body: 'secret' });
  if (ok) assert.deepEqual(await pending, { ok: true });
  else await assert.rejects(pending, { message: 'Project Gee health check failed' });
  assert.equal(logs.length, 1);
  assert.doesNotMatch(logs[0], /secret|f00d|<article|textarea/i);
  const report = JSON.parse(logs[0].split('gee-health ')[1]);
  assert.equal(report.tick, Date.UTC(2026, 11, 31, 12, 1));
  assert.equal(report.ok, ok);
  return { calls, checks: report.checks };
}

test('two previews and exactly one readiness check use the live catalogue', async t => {
  const { calls, checks } = await run(t, {}, true);
  assert.deepEqual(calls.map(x => x.url), ['/', '/rights', '/gee-answer'].map(p => origin+p));
  for (const { options: o } of calls) {
    assert.equal(o.credentials, 'omit');
    assert.equal(o.redirect, 'error');
    assert.equal(o.cache, 'no-store');
    assert.equal(o.referrerPolicy, 'no-referrer');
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
  assert.ok(Object.values(checks).every(c => c.result === 'ok' && c.ms >= 0));
});

test('packed catalogue uses the public revision and validates the compressed payload', async t => {
  const page = packedHome({ terms: [['topic']] });
  const { calls } = await run(t, { '/': () => html(page) }, true);
  assert.equal(calls[2].options.headers['X-Gee-Answer'], version);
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
  ['version mismatch', '/gee-answer', () => new Response('secret', { status: 403 }), 'http-403'],
  ['service error', '/gee-answer', () => new Response('secret', { status: 503 }), 'http-503'],
  ['HTTP 200 offline', '/gee-answer', () => Response.json({state:'offline'}), 'unready'],
  ['extra answer data', '/gee-answer', () => Response.json({state:'ready',answer:'secret'}), 'unready'],
  ['HTML in place of status', '/gee-answer', () => html('secret'), 'mime'],
  ['corrupt response', '/gee-answer', () => new Response('secret', {headers:{'content-type':'application/json'}}), 'json'],
  ['large response', '/gee-answer', () => Response.json({p:'x'.repeat(1024)}), 'oversize']
]) test(label, async t => {
  const { calls, checks } = await run(t, { [path]: response });
  assert.equal(checks[{'/':'home','/rights':'rights','/gee-answer':'answer'}[path]].result, reason);
  assert.equal(calls.length, path === '/' ? 2 : 3);
  if (path === '/') assert.equal(checks.answer.result, 'skipped');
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
  assert.ok(Probe.Properties.Timeout < 60 && Probe.Properties.Timeout > 16);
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
  assert.match(alarm.Metrics[2].Expression, /FILL\(runs, 0\).*FILL\(errors, 0\), 1/);
  assert.equal(stack.Parameters.AlarmTopic.Default, '');
});
