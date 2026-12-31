import assert from 'node:assert/strict'
import { test } from 'node:test'
import { existsSync, readFileSync, writeFileSync } from 'node:fs'
import { invokePersonal, samUrl, transport } from '../transport.mjs'
import { handler } from '../simulator/index.js'

test('SAM template binds only the simulator directory with no HTTP routes', () => {
  const template = JSON.parse(readFileSync(new URL('../template.json', import.meta.url)))
  assert.deepEqual(Object.keys(template.Resources), ['GeeSimulator'])
  const properties = template.Resources.GeeSimulator.Properties
  assert.equal(properties.Handler, 'index.handler')
  assert.equal(properties.CodeUri, 'simulator/')
  assert(!properties.FunctionUrlConfig && !properties.Events && !properties.Policies)
})

test('in-process, SAM and personal transports agree for every scenario', async () => {
  const local = transport('local')
  for (const scenario of ['ready', 'review', 'withhold']) {
    const expected = await local(scenario)
    const sam = transport('sam', { request: async (url, options) => {
      assert.equal(url, samUrl)
      assert.equal(options.redirect, 'error')
      assert.deepEqual(JSON.parse(options.body), { scenario })
      return Response.json(expected)
    } })
    assert.deepEqual(await sam(scenario), expected)
    const aws = transport('aws', { personal: async e => { assert.deepEqual(e, { scenario }); return handler(e) } })
    assert.deepEqual(await aws(scenario), expected)
  }
  assert.deepEqual(await handler({ scenario: 'review', unexpected: 'arbitrary text' }), { state: 'offline' })
  await assert.rejects(local('unknown'))
  assert.throws(() => transport('production'))
})

test('a failed or stale backend never silently switches to a local answer', async () => {
  for (const response of [Response.json({ state: 'ready' }), new Response('', { status: 503 }),
    Response.json({ state: 'answered' }, { headers: { 'x-amz-function-error': 'Unhandled' } })]) {
    await assert.rejects(transport('sam', { request: async () => response })('review'))
  }
  await assert.rejects(transport('aws', { personal: async () => ({ state: 'ready' }) })('review'))
})

test('the CLI gets only a named event and verified ARN, removes temporary output even after failures', async () => {
  const env = { GEE_AWS_ACCOUNT: '123456789012', GEE_AWS_PROFILE: 'personal-test', GEE_SANDBOX: 'demo',
    AWS_IGNORE_CONFIGURED_ENDPOINT_URLS: 'true',
    GEE_FUNCTION_ARN: 'arn:aws:lambda:ca-central-1:123456789012:function:gee-personal-demo-GeeSimulator-EXAMPLE' }
  const event = { scenario: 'ready' }
  let out, calls = 0
  const execute = async (exe, args, options) => {
    calls++
    assert.equal(exe, 'aws')
    assert.equal(options.env.AWS_MAX_ATTEMPTS, '1')
    assert.equal(args[args.indexOf('--function-name') + 1], env.GEE_FUNCTION_ARN)
    assert.deepEqual(JSON.parse(Buffer.from(args[args.indexOf('--payload') + 1], 'base64').toString()), event)
    out = args.at(-1)
    writeFileSync(out, JSON.stringify({ state: 'ready' }))
    return { stdout: JSON.stringify(calls === 1 ? { StatusCode: 200 } : { StatusCode: 200, FunctionError: 'Denied' }) }
  }
  assert.deepEqual(await invokePersonal(event, env, execute), { state: 'ready' })
  assert(!existsSync(out))
  await assert.rejects(invokePersonal(event, env, execute))
  assert(!existsSync(out))
  await assert.rejects(invokePersonal(event, { ...env, GEE_AWS_ACCOUNT: '000000000000' }, execute))
  await assert.rejects(invokePersonal(event, { ...env, GEE_AWS_PROFILE: 'default' }, execute))
  await assert.rejects(invokePersonal(event, { ...env, GEE_SANDBOX: 'wrong' }, execute))
  await assert.rejects(invokePersonal({ ...event, text: 'test' }, env, execute))
  assert.equal(calls, 2)
})
