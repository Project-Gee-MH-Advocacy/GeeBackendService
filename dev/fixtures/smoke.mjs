// Optional real-browser check. Intercept every request before it reaches a socket.
import assert from 'node:assert/strict'
import { createRequire } from 'node:module'
import { resolve } from 'node:path'
import { makeGateway } from '../gateway.mjs'
import { transport } from '../transport.mjs'
import { buildFixtures } from './build.mjs'

const repo = resolve(process.argv[2] || '../GeeTestingPlatform')
const { chromium } = createRequire(resolve(repo, 'package.json'))('playwright')
const pages = buildFixtures(repo)
const port = 3010
const origin = 'http://127.0.0.1:' + port
const gateway = makeGateway({ site: 'fixture', mode: 'local', pages, port, invoke: transport('local') })
const browser = await chromium.launch()

async function check(width) {
  const page = await browser.newPage({ viewport: { width, height: 800 }, serviceWorkers: 'block' })
  page.setDefaultTimeout(6000)
  const errors = [], requests = []
  page.on('pageerror', error => errors.push(error.name))
  page.on('popup', () => errors.push('popup'))
  await page.context().route('**/*', async route => {
    const req = route.request()
    const url = new URL(req.url())
    if (url.origin !== origin || url.search || !['/', '/rights/data-sources', '/gee-answer'].includes(url.pathname)) {
      errors.push('unexpected request')
      return route.abort()
    }
    const body = req.postData() ?? ''
    if (req.method() === 'POST') requests.push(body)
    const result = await gateway({
      method: req.method(), url: url.pathname, body,
      headers: { host: url.host, ...await req.allHeaders() }
    })
    if (result.status !== 200) errors.push('HTTP ' + result.status)
    await route.fulfill(result)
  })

  const fits = async () => assert(await page.evaluate(() =>
    document.documentElement.scrollWidth <= window.innerWidth), 'horizontal overflow at ' + width)
  await page.goto(origin)
  await fits()
  await page.waitForFunction(() => document.querySelector('.about-chat')?.textContent.includes('Simulator ready'))
  await page.getByRole('button', { name: 'How do I ask for a review hearing?' }).click()
  await page.locator('.ai-request > summary').first().click()
  await fits()
  assert.deepEqual(requests, ['status'])
  await page.getByRole('button', { name: 'Send to simulator' }).click()
  await page.getByRole('heading', { name: 'Simulated reply' }).waitFor()
  assert.deepEqual(requests, ['status', 'ask/7/18/next/0'])
  await page.locator('.ai-answer .qa-show').click()
  await page.getByRole('button', { name: 'Done' }).click()
  await page.locator('.qa-action').first().click()
  await page.getByText(/External actions are disabled/).waitFor()
  await page.keyboard.press('Escape')
  await page.getByRole('button', { name: 'Clear chat' }).click()
  assert.equal(await page.locator('.gee-turn').count(), 0)
  await page.locator('#question').fill('My name is TestExample. Can I ask for a review hearing?')
  await page.locator('.send-question').click()
  assert.equal(await page.locator('.ai-request').count(), 0)
  await page.getByRole('link', { name: 'Sources', exact: true }).click()
  await page.locator('#search').fill('Form 7 and section 25')
  const visible = page.locator('#results li:visible')
  assert.equal(await visible.count(), 2)
  await page.locator('[data-tag="forms"]').click()
  assert.equal(await visible.count(), 1)
  await page.locator('#clear-search').click()
  assert.equal(await visible.count(), 8)
  await fits()
  assert.deepEqual(requests, ['status', 'ask/7/18/next/0'])
  assert.deepEqual(errors, [])
  await page.close()
  console.log('PASS synthetic Ask Gee and source search at ' + width + 'px')
}

try {
  for (const width of [320, 1280]) await check(width)
} finally {
  await browser.close()
}
