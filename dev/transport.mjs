import { execFile } from 'node:child_process'
import { promisify, isDeepStrictEqual } from 'node:util'
import { mkdtemp, readFile, rm } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { handler } from './simulator/index.js'

const run = promisify(execFile)
export const samUrl = 'http://127.0.0.1:3011/2015-03-31/functions/GeeSimulator/invocations'
const safeScenarios = new Set(['ready', 'review', 'withhold'])

// Convert the finite catalogue protocol to fixed examples on this machine.
// No link, header, cookie, topic ID, account, or browser text goes into an event.
export function scenarioFor(code, topicCount = 69) {
  if (code === 'status') return 'ready'
  const match = /^ask\/[0-8]\/((?:0|[1-9]\d{0,2})(?:\.(?:0|[1-9]\d{0,2})){0,7})\/(?:next|plain|written|words)\/[01]$/.exec(code)
  if (!match) return null
  const topics = match[1].split('.')
  if (new Set(topics).size !== topics.length || topics.some(id => Number(id) >= topicCount)) return null
  return match[1] === '18' ? 'review' : 'withhold'
}

export async function invokePersonal(event, env, execute = run) {
  if (!event || Object.keys(event).length !== 1 || !safeScenarios.has(event.scenario)) {
    throw Error('Only named simulator scenarios can leave this machine.')
  }
  const arn = env.GEE_FUNCTION_ARN
  if (!/^\d{12}$/.test(env.GEE_AWS_ACCOUNT) ||
      !/^personal-[a-z][a-z0-9-]{0,38}$/.test(env.GEE_AWS_PROFILE) ||
      !/^arn:aws:lambda:ca-central-1:\d{12}:function:[\w-]+$/.test(arn) ||
      !/^[a-z][a-z0-9-]{0,23}$/.test(env.GEE_SANDBOX) ||
      !arn.split(':')[6].startsWith('gee-personal-' + env.GEE_SANDBOX + '-') ||
      arn.split(':')[4] !== env.GEE_AWS_ACCOUNT || env.AWS_IGNORE_CONFIGURED_ENDPOINT_URLS !== 'true') {
    throw Error('Run ./gee aws with a verified personal profile.')
  }
  const directory = await mkdtemp(join(tmpdir(), 'gee-invoke-'))
  try {
    const target = join(directory, 'response.json')
    const { stdout } = await execute('aws', [
      '--profile', env.GEE_AWS_PROFILE, '--region', 'ca-central-1', '--no-cli-pager',
      'lambda', 'invoke', '--function-name', arn, '--output', 'json',
      '--payload', Buffer.from(JSON.stringify(event)).toString('base64'),
      '--cli-binary-format', 'base64', target
    ], { timeout: 12_000, maxBuffer: 16_384, env: { ...env, AWS_MAX_ATTEMPTS: '1' } })
    const metadata = JSON.parse(stdout)
    if (metadata.StatusCode !== 200 || metadata.FunctionError) throw Error('Invocation failed.')
    return JSON.parse(await readFile(target, 'utf8'))
  } finally {
    await rm(directory, { recursive: true, force: true })
  }
}

export function transport(mode, { request = fetch, personal = invokePersonal, env = process.env } = {}) {
  if (!['local', 'sam', 'aws'].includes(mode)) throw Error('Unknown mode.')
  return async scenario => {
    if (!safeScenarios.has(scenario)) throw Error('Unknown scenario.')
    const event = { scenario }
    const expected = await handler(event)
    if (mode === 'local') return expected
    let received
    if (mode === 'sam') {
      const response = await request(samUrl, {
        method: 'POST', redirect: 'error', signal: AbortSignal.timeout(25_000),
        headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(event)
      })
      if (!response.ok || response.headers.has('x-amz-function-error')) throw Error('SAM invocation failed.')
      received = await response.json()
    } else {
      received = await personal(event, env)
    }
    if (!isDeepStrictEqual(received, expected)) throw Error('Simulator version mismatch. Restart or redeploy.')
    return received
  }
}
