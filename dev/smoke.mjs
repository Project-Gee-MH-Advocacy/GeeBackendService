import assert from 'node:assert/strict'

export async function checkRunning(bases, mode, records, request = fetch) {
  for (const base of bases) {
    const get = async (path, init = {}) => request(base + path,
      { ...init, redirect: 'manual', signal: AbortSignal.timeout(25_000) })
    const { site, mode: actual, ready } = await (await get('/__dev/health')).json()
    assert.equal(actual, mode)
    assert.equal(ready, true)
    const page = await get('/')
    assert.equal(page.status, 200)
    assert.match(await page.text(), /Project Gee/)
    assert.equal((await get('/admin')).status, 404)
    if (site === 'founder') {
      const response = await get('/rights', {
        method: 'POST', headers: { Origin: base },
        body: new URLSearchParams({ role: '3', nickname: 'Guest', rights: 'yes', waiver: '2026-12-30.1' })
      })
      assert.equal(response.status, 303)
      const cookie = response.headers.get('set-cookie').split(';')[0]
      if (!(await (await get('/rights', { headers: { cookie } })).text()).includes('value=logout')) {
        throw Error('Missing guest guide.')
      }
      const logout = await get('/rights', { method: 'POST', headers: { Origin: base, cookie },
        body: new URLSearchParams({ action: 'logout' }) })
      assert.equal(logout.status, 303)
    } else {
      const post = body => get('/gee-answer', { method: 'POST', headers: {
        Origin: base, 'X-Gee-Answer': '0000000000000001', 'Content-Type': 'text/plain'
      }, body })
      assert.equal((await post('fictional text')).status, 400)
      for (const [code, expected] of [['status', 'ready'], ['ask/7/18/next/0', 'answered'], ['ask/0/2/plain/0', 'withheld']]) {
        const res = await post(code)
        assert.equal(res.status, 200)
        assert.equal((await res.json()).state, expected)
      }
    }
    console.log(site + ' HTTP smoke passed')
  }
  if (records) {
    const page = await request(records + '/admin', { redirect: 'error', signal: AbortSignal.timeout(5000) })
    if (page.status !== 200 || !(await page.text()).includes('Fictional DEV')) throw Error('Unexpected records service.')
    console.log('records HTTP smoke passed')
  }
}
