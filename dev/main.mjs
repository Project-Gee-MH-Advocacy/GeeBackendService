import { execFile } from 'node:child_process'
import { createServer } from 'node:http'
import { once } from 'node:events'
import { resolve } from 'node:path'
import { realpathSync } from 'node:fs'
import { buildFixtures } from './fixtures/build.mjs'
import { buildSites } from './sites/build.mjs'
import { asHttp, makeGateway } from './gateway.mjs'
import { startRecords } from './records.mjs'
import { startSam } from './sam.mjs'
import { transport } from './transport.mjs'

const mode = process.argv[2]
const smoke = process.argv[3] === '--smoke'
const root = process.env.GEE_SOURCE && realpathSync(process.env.GEE_SOURCE)
const base = Number(process.env.GEE_PORT || 4173)
const ports = { patient: base, founder: base + 1, records: base + 2, preview: base }
const url = site => 'http://127.0.0.1:' + ports[site]
const cleanup = []
const controller = new AbortController()
const { signal } = controller
for (const name of ['SIGINT', 'SIGTERM', 'SIGHUP']) process.once(name, () => controller.abort())
function supervise(child) {
  cleanup.push(child.stop)
  child.exited.then(() => {
    if (signal.aborted) return
    console.error('A development service exited unexpectedly.')
    process.exitCode = 1
    controller.abort()
  })
}

async function main() {
  if (!Number.isInteger(base) || base < 1024 || base > 65533 ||
      Object.values(ports).some(port => [46921, 47921, 47922, 3011].includes(port))) {
    throw Error('Choose three free adjacent non-reserved ports with GEE_PORT.')
  }
  const sites = root ? buildSites(root, ports) :
    { preview: buildFixtures(resolve(process.env.GEE_TESTING_PLATFORM)) }
  const invoke = transport(mode)
  if (mode === 'sam') supervise(await startSam(invoke, signal))
  if (signal.aborted) return
  await invoke('ready')
  for (const [site, pages] of Object.entries(sites)) {
    const gateway = makeGateway({ site, pages, port: ports[site], mode, invoke })
    const server = createServer({ requestTimeout: 10_000, headersTimeout: 8000 }, asHttp(gateway))
    server.listen(ports[site], '127.0.0.1')
    await once(server, 'listening')
    cleanup.push(async () => {
      server.closeAllConnections()
      await new Promise(done => server.close(done))
    })
  }
  if (signal.aborted) return
  const records = root ? await startRecords(root, ports.records) : null
  if (records) supervise(records)
  if (signal.aborted) return
  const { checkRunning } = await import('./smoke.mjs')
  await checkRunning(Object.keys(sites).map(url), mode, records ? url('records') : undefined)
  if (smoke) return
  console.log('\nProject Gee · ' + mode + ' · Fictional examples only')
  if (root) {
    console.log('Patient   ' + url('patient') + '/')
    console.log('Founder   ' + url('founder') + '/landing')
    console.log('Records   ' + url('records') + '/admin')
    console.log('Temporary records login   admin   ' + records.password)
  } else console.log('Preview   ' + url('preview') + '/')
  console.log('Press Control-C to stop. Restart to rebuild the sites and reset local state.')
  if (process.env.GEE_OPEN === '1' && process.platform === 'darwin') {
    const urls = root ? [url('patient') + '/', url('founder') + '/landing', url('records') + '/admin'] : [url('preview') + '/']
    execFile('/usr/bin/open', urls, error => { if (error) console.error('Open the printed addresses in your browser.') })
  }
  if (!signal.aborted) await once(signal, 'abort')
}

try { await main() }
catch (err) {
  if (!signal.aborted) {
    if (err.code === 'EADDRINUSE') console.error('Port already in use. Choose another GEE_PORT, or free 3011 for SAM.')
    else if (err.code === 'EPERM' || err.code === 'EACCES') console.error('Local access was blocked. Run the launcher in a Terminal that allows loopback connections.')
    else if (mode === 'aws' && err.cmd) console.error('AWS invocation failed. Verify your personal profile and permission to invoke the simulator.')
    else console.error(err.message)
    process.exitCode = 1
  }
} finally {
  controller.abort()
  await Promise.allSettled(cleanup.reverse().map(stop => stop()))
}
