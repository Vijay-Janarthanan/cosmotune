// Optional offline Chrome smoke test. Only the LG bus and artwork are fixtures.
const { chromium } = require('playwright-core')
const { pathToFileURL } = require('node:url')
const assert = require('node:assert/strict')

async function run() {
  const browser = await chromium.launch({ channel: process.env.CHROME_CHANNEL || 'chrome', headless: true })
  try {
    const page = await browser.newPage({ viewport: { width: 1280, height: 720 } })
    page.setDefaultTimeout(5000)
    const errors = []
    page.on('pageerror', error => errors.push(error.message))
    await page.route(/^https?:/, route => route.fulfill({
      contentType: 'image/svg+xml', headers: { 'access-control-allow-origin': '*' },
      body: '<svg xmlns="http://www.w3.org/2000/svg" width="300" height="450"><rect width="300" height="450" fill="blue"/></svg>',
    }))
    await page.addInitScript(() => {
      window.PalmServiceBridge = class {
        call(url, params) {
          const { query, kind, bookPage } = JSON.parse(params)
          const items = [1, 2, 3].map(n => ({
            kind: kind === 'watch' ? 'movie' : kind, id: kind + n, channel: 'channel' + n,
            title: (query || 'A very long title that wraps on a TV banner and leaves room for the buttons') + ' ' + n,
            subtitle: 'Description of the selected item with several details and its release date',
            summary: 'Episode notes from the provider',
            image: 'https://art.invalid/' + n,
          }))
          if (kind === 'book') {
            items.forEach((item, i) => { item.id = String((bookPage || 1) * 10 + i) })
            if (!bookPage) items[0].moreBooks = 'index'
          }
          const finish = () => this.onservicecallback(JSON.stringify({ returnValue: true, data: items }))
          if (query === 'slow') window.finishSlow = finish
          else queueMicrotask(finish)
        }
        cancel() {}
      }
    })
    const key = value => page.keyboard.press(value)
    const select = async (name, region = 'main') => {
      await page.locator(region).getByRole('button', { name, exact: true }).first().focus()
      await key('Enter')
    }
    const input = page.locator('main .search input')
    const search = async value => {
      if (await input.evaluate(node => node.readOnly)) await input.click()
      await input.fill(value)
      await key('Enter')
    }
    await page.goto(pathToFileURL(require.resolve('../app/index.html')).href)
    await select('Search', 'nav')
    await search('artist')
    await select('Manage channels')
    await key('Control+k')
    assert.equal(await input.inputValue(), 'artist')
    await search('new query')
    await page.locator('main .tile:focus').waitFor()
    assert.equal(await page.locator('main .tile strong').first().textContent(), 'new query 1')
    await select('Manage channels')
    await key('Escape')
    assert.equal(await page.locator('main button:focus').textContent(), 'Manage channels')
    await key('Enter')
    await key('ArrowLeft')
    await key('ArrowRight')
    assert.equal(await input.inputValue(), 'new query')
    assert.ok(await input.evaluate(node => node.readOnly && document.activeElement === node))
    await search('slow')
    await search('latest')
    await page.evaluate(() => window.finishSlow())
    assert.equal(await page.locator('main .tile strong').first().textContent(), 'latest 1')
    await select('Manage channels')
    await select('Watch', 'nav')
    await page.locator('main .watch-feature img').waitFor()
    for (const width of [960, 1280, 1920]) {
      await page.setViewportSize({ width, height: width * 9 / 16 })
      assert.ok(await page.locator('main .watch-feature').evaluate(panel => {
        const poster = panel.querySelector('img')
        const bounds = panel.getBoundingClientRect()
        const left = poster.getBoundingClientRect().left
        return getComputedStyle(poster).objectFit === 'contain' &&
          [...panel.querySelectorAll('h1,.subtitle,button')].every(node => {
            const rect = node.getBoundingClientRect()
            return rect.right <= left && rect.bottom <= bounds.bottom && rect.top >= bounds.top
          })
      }), 'Watch header overlap at ' + width)
    }
    await select('Settings', 'nav')
    await search('plugins')
    await key('Enter')
    await key('Enter')
    await page.getByRole('button', { name: 'Back', exact: true }).waitFor()
    await key('Escape')
    assert.equal(await input.inputValue(), 'plugins')
    assert.equal(await page.locator('main button:focus').textContent(), 'Plugins')
    await key('Escape')
    assert.equal(await page.locator('.settings-results button:focus').textContent(), 'Plugins')
    await select('Podio', 'nav')
    await select('View episodes')
    await page.locator('main [data-episode]').first().focus()
    await key('Enter')
    assert.equal(await page.locator('main .episode-summary').textContent(), 'Episode notes from the provider')
    assert.equal(await page.locator('main button:focus').textContent(), 'Play')
    await select('+ Queue')
    await key('Escape')
    assert.equal(await page.locator('main [data-episode]:focus').count(), 1)
    await select('Podcast queue')
    await page.locator('main [data-episode]').first().focus()
    await key('Enter')
    await select('✓ Queued')
    await key('Escape')
    assert.equal(await page.locator('main #queue .listing').count(), 0)
    for (const mode of ['Podio', 'Read', 'Manga']) {
      await select(mode, 'nav')
      if (mode === 'Read') {
        await select('More books')
        await page.locator('main [data-item="20"]').waitFor()
        assert.equal(await page.locator('main button:focus').getAttribute('data-item'), '20')
        assert.ok(await page.locator('main [data-item="11"]').count())
      }
      await select('Saved')
      await key('Control+k')
      assert.equal((await page.locator('nav [aria-current]').textContent()).trim(), mode)
      assert.ok(await input.evaluate(node => !node.readOnly && document.activeElement === node))
    }
    assert.deepEqual(errors, [])
    console.log('Search, channel details, stale requests, Watch layout and Settings Back passed')
  } finally {
    await browser.close()
  }
}
run().catch(error => { console.error(error); process.exitCode = 1 })
