// Opt-in Chrome integration run. Live video metadata only. The LG service bus is the only stub.
const { chromium } = require('playwright-core')
const { pathToFileURL } = require('node:url')
const assert = require('node:assert/strict')
const { browse } = require('../service/catalogue')

async function testHome() {
  const browser = await chromium.launch({ channel: process.env.CHROME_CHANNEL || 'chrome', headless: true })
  try {
    const page = await browser.newPage({ viewport: { width: 1280, height: 720 } })
    const errors = []
    page.on('pageerror', error => errors.push(error.message))
    await page.exposeBinding('catalogueRequest', async ({ frame }, url, payload) => {
      if (frame !== page.mainFrame() || !url.endsWith('/browse') || payload.kind !== 'video') return []
      const rows = await browse(payload)
      console.log(rows.length, 'public listings')
      return rows
    })
    await page.addInitScript(() => {
      window.PalmServiceBridge = class {
        async call(url, params) {
          try {
            const data = await window.catalogueRequest(url, JSON.parse(params))
            this.onservicecallback(JSON.stringify({ returnValue: true, data }))
          } catch (_) { this.onservicecallback(JSON.stringify({ returnValue: false })) }
        }
        cancel() {}
      }
    })
    const key = name => page.keyboard.press(name)
    const select = async (name, region = 'main') => {
      await page.locator(region).getByRole('button', { name, exact: true }).first().focus()
      await key('Enter')
    }
    await page.goto(pathToFileURL(require.resolve('../app/index.html')).href)
    const more = page.locator('main button').filter({ hasText: /^Show all / }).first()
    await more.waitFor({ timeout: 45000 })
    const count = await page.locator('main .tile').count()
    await more.focus()
    await key('Enter')
    assert.ok(await page.locator('main .tile').count() > count)
    assert.ok(await page.locator('.tile:focus').count())
    await select('Settings', 'nav')
    await select('Pin Explore nature')
    assert.equal(await page.locator('button:focus').textContent(), 'Unpin Explore nature')
    await select('Move up · Live sessions')
    await page.reload()
    await page.locator('main h2').filter({ hasText: 'Explore nature' }).waitFor()
    assert.equal(await page.locator('main > section').first().locator('h2').textContent(), 'Explore nature')
    await select('Settings', 'nav')
    await select('Unpin Explore nature')
    await select('Move up · Live sessions')
    assert.ok(await page.locator('main button:focus').count())
    assert.deepEqual(errors, [])
    console.log('Expanded, pinned, moved and restored Home using remote OK')
  } finally { await browser.close() }
}
testHome().catch(error => { console.error(error); process.exitCode = 1 })
