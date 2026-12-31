import { spawn } from 'node:child_process'
import { once } from 'node:events'
import { fileURLToPath } from 'node:url'
import { createServer } from 'node:net'
import { setTimeout as sleep } from 'node:timers/promises'

export async function startSam(invoke, signal) {
  // Don't accidentally run checks against a different emulator.
  const probe = createServer()
  probe.listen(3011, '127.0.0.1')
  await once(probe, 'listening')
  await new Promise(resolve => probe.close(resolve))
  const env = { ...process.env }
  for (const key of Object.keys(env)) if (/^(AWS_|GEE_|SAM_)/.test(key)) delete env[key]
  Object.assign(env, {
    AWS_DEFAULT_REGION: 'ca-central-1', AWS_CONFIG_FILE: '/dev/null',
    AWS_SHARED_CREDENTIALS_FILE: '/dev/null', AWS_EC2_METADATA_DISABLED: 'true',
    SAM_CLI_TELEMETRY: '0'
  })
  const child = spawn('sam', ['local', 'start-lambda', '--template', 'template.json',
    '--region', 'ca-central-1', '--host', '127.0.0.1', '--port', '3011', '--warm-containers', 'EAGER'],
    { cwd: fileURLToPath(new URL('.', import.meta.url)), env, stdio: 'inherit' })
  const exited = new Promise(resolve => {
    child.once('error', () => resolve(1))
    child.once('exit', code => resolve(code ?? 1))
  })
  async function stop() {
    if (child.pid && child.exitCode === null && child.signalCode === null) child.kill('SIGINT')
    const kill = setTimeout(() => child.kill('SIGKILL'), 8000)
    await exited
    clearTimeout(kill)
  }
  try {
    const deadline = Date.now() + 300_000
    while (Date.now() < deadline && !signal.aborted) {
      if (await Promise.race([exited.then(() => true), sleep(500, false)])) throw Error('SAM exited. Check Docker and the SAM CLI.')
      try {
        await invoke('ready')
        return { exited, stop }
      } catch (err) {
        if (err.cause?.code !== 'ECONNREFUSED') throw err
      }
    }
    throw Error('SAM startup was interrupted or exceeded five minutes.')
  } catch (err) { await stop(); throw err }
}
