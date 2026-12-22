// Integration test with the real renderer and service. Only webOS's device bus
// is substituted. Invoke explicitly because it sends requests to public sites.
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const { pathToFileURL } = require('node:url')
const { chromium } = require('playwright-core')
const { browse } = require('../service/catalogue')
const { openPlayer } = require('../service/player')

const output = process.argv[2] || path.join(__dirname, '..', '..', 'build', 'webos-smoke')
const app = pathToFileURL(path.resolve(__dirname, '..', 'app', 'index.html')).href
fs.mkdirSync(output, { recursive: true })

async function run() {
  const browser = await chromium.launch({ channel: process.env.CHROME_CHANNEL || 'chrome', headless: true })
  const page = await browser.newPage({ viewport: { width: 1280, height: 720 } })
  const errors = []
  const events = []
  const log = message => { events.push(message); console.log(message) }
  const capture = async name => {
    await page.evaluate(() => document.fonts.ready)
    await page.screenshot({ path: path.join(output, name + '.png') })
  }
  const key = name => page.keyboard.press(name)
  const remote = code => page.evaluate(keyCode => {
    document.activeElement.dispatchEvent(new KeyboardEvent('keydown', { keyCode, bubbles: true, cancelable: true }))
  }, code)
  const focused = () => page.evaluate(() => document.activeElement.textContent)
  const tab = name => page.locator('nav').getByRole('button', { name, exact: true }).click()
  const progress = () => page.evaluate(() => Number(document.querySelector('#status').textContent.match(/(\d+):(\d+) \//)?.[2]))
  const wait = condition => page.waitForFunction(condition, null, { timeout: 25000 })
  async function listing(selector) {
    await page.locator(selector + ', main button:text-is("Retry")').first().waitFor()
    if (!await page.locator(selector).count()) {
      await page.getByRole('button', { name: 'Retry' }).first().click()
      log('Retried unavailable catalogue')
    }
    await page.locator(selector).first().waitFor()
  }

  try {
    log('Chrome ' + browser.version() + ' · clean profile · packaged file origin')
    page.on('pageerror', error => { errors.push(error.message); console.error(error.message) })
    page.on('popup', () => errors.push('External window opened'))
    page.on('request', request => {
      if (request.url().includes('/embed/M7lc1UVf-VE?')) {
        const url = new URL(request.url())
        log('YouTube embed · ' + url.searchParams.get('widget_referrer') + ' · Referer ' + request.headers().referer)
      }
    })
    await page.exposeBinding('luna', async ({ frame }, url, payload) => {
      assert.equal(frame, page.mainFrame())
      const actions = {
        'luna://com.cosmotune.webos.service/browse': browse,
        'luna://com.cosmotune.webos.service/player': openPlayer,
      }
      const result = await actions[url](payload).catch(error => {
        log('Source unavailable · ' + payload.kind + ' · ' + error.message)
        throw error
      })
      if (Array.isArray(result)) log(payload.kind + ' · ' + result.length + ' results')
      else log('Opened one-time player at ' + payload.start + 's')
      return result
    })
    await page.addInitScript(() => {
      if (window !== top) return
      window.PalmServiceBridge = class {
        async call(url, params) {
          let response
          try { response = { returnValue: true, data: await window.luna(url, JSON.parse(params)) } }
          catch (_) { response = { returnValue: false } }
          this.onservicecallback(JSON.stringify(response))
        }
        cancel() {}
      }
    })
    await page.goto(app)
    await listing('.spotlight img')
    await wait(() => document.querySelector('.spotlight img')?.complete &&
      document.querySelector('.spotlight img')?.naturalWidth > 0 && document.querySelectorAll('.tile img').length >= 4)
    if (await focused() !== 'Home') await remote(461)
    assert.equal(await focused(), 'Home')
    await capture('home')
    await key('ArrowRight')
    await page.locator('.feature:focus').waitFor()
    await key('ArrowDown')
    await page.locator('.tile:focus').waitFor()
    await key('ArrowRight')
    await page.locator('.tile:nth-child(2):focus').waitFor()
    await remote(461)
    assert.equal(await focused(), 'Home')
    await key('ArrowDown')
    await key('Enter')
    await key('Enter')
    await page.keyboard.type('YouTube Developers Live Embedded Web Player Customization')
    await key('Enter')
    const tile = page.locator('[data-item="M7lc1UVf-VE"]')
    await listing('[data-item="M7lc1UVf-VE"]')
    await wait(() => [...document.querySelectorAll('.grid .tile img')].slice(0, 4).every(img => img.complete))
    await tile.focus()
    await capture('search')
    await key('Enter')
    await wait(() => document.querySelector('#toggle').textContent === 'Pause')
    await wait(() => /^0:0[3-9] \//.test(document.querySelector('#status').textContent))
    const started = await progress()
    await capture('player')
    await remote(19)
    await wait(() => document.querySelector('#status').textContent.startsWith('Paused'))
    await key('ArrowRight')
    await wait(() => /0:1\d \//.test(document.querySelector('#status').textContent))
    const sought = await progress()
    assert.ok(sought >= started + 8)
    await remote(415)
    await wait(() => document.querySelector('#toggle').textContent === 'Pause')
    await page.waitForTimeout(2100)
    const resumed = await progress()
    assert.ok(resumed > sought)
    log('Public YouTube playback ' + started + 's · paused · sought to ' + sought + 's · resumed at ' + resumed + 's')
    await wait(() => document.querySelector('#player').classList.contains('cinema'))
    await capture('full-screen')
    await key('ArrowDown')
    await key('ArrowRight')
    await key('ArrowRight')
    assert.equal(await focused(), '+ My list')
    await key('Enter')
    assert.equal(await focused(), '✓ My list')
    const host = page.frames().find(frame => frame.url().startsWith('http://127.0.0.1:'))
    await host.evaluate(() => player.setPlaybackRate(1.5))
    await host.waitForFunction(() => player.getPlaybackRate() === 1.5)
    await key('ArrowRight')
    assert.equal(await focused(), 'Pure Audio · Off')
    await key('Enter')
    await host.waitForFunction(() => player.getPlaybackRate() === 1)
    assert.equal(await focused(), 'Pure Audio · On')
    await capture('youtube-pure')
    await key('Enter')
    await host.waitForFunction(() => player.getPlaybackRate() === 1.5)
    log('Pure Audio · restored the embedded player’s 1.5× speed')
    await remote(461)
    assert.equal(await page.locator('iframe').count(), 0)
    assert.equal(await tile.evaluate(node => node === document.activeElement), true)
    await tab('My list')
    await page.locator('text=Continue watching').waitFor()
    assert.equal(await tile.count(), 2)
    await capture('my-list')
    await page.reload()
    await tab('My list')
    await tile.first().click()
    await wait(() => document.querySelector('#toggle').textContent === 'Pause')
    await wait(() => /0:[12]\d \//.test(document.querySelector('#status').textContent))
    log('Resume after reload · ' + await progress() + 's')
    await page.mouse.click(630, 300)
    await wait(() => document.activeElement.id === 'player')
    await remote(415)
    await wait(() => document.querySelector('#toggle').textContent === 'Pause')
    await page.evaluate(() => {
      Object.defineProperty(document, 'hidden', { value: true, configurable: true })
      document.dispatchEvent(new Event('visibilitychange'))
    })
    await wait(() => document.querySelector('#status').textContent.startsWith('Paused'))
    await page.evaluate(() => { delete document.hidden })
    log('Pointer and D-pad handoff · simulated visibility pause')
    await remote(413)
    let interruptions = 0
    await page.route('https://www.youtube.com/iframe_api', route => { interruptions++; return route.abort() }, { times: 2 })
    await tile.first().click()
    await page.locator('#retry:focus').waitFor()
    assert.equal(interruptions, 2)
    await capture('offline')
    await key('Enter')
    await wait(() => document.querySelector('#toggle').textContent === 'Pause')
    log('YouTube script failure · one automatic reconnect · manual retry returned to playing')
    await remote(461)
    for (const name of ['Music', 'Video', 'Live TV', 'Radio']) {
      if (name === 'Live TV' || name === 'Radio') {
        await tab(name === 'Live TV' ? 'Watch' : 'Podio')
        await page.locator('main').getByRole('button', { name: name === 'Live TV' ? name : 'Live radio', exact: true }).click()
      } else await tab(name)
      await listing('.tile')
      await page.waitForTimeout(1100)
      await capture(name.toLowerCase().replace(' ', '-'))
      assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth && document.querySelector('#content').scrollWidth <= innerWidth))
      if (name === 'Live TV') {
        const support = await page.evaluate(() => document.createElement('video').canPlayType('application/vnd.apple.mpegurl'))
        const channel = page.locator('.tile').filter({ hasText: '3CatInfo' })
        await (await channel.count() ? channel : page.locator('.tile').first()).click()
        await wait(() => document.querySelector('video')?.currentTime > 1 || !document.querySelector('#retry').hidden)
        log('HLS support · ' + (support || 'not advertised') + ' · ' + await page.locator('#status').textContent())
        await remote(461)
      }
    }
    for (const station of (await page.locator('.tile').all()).slice(0, 5)) {
      await station.click()
      await page.waitForFunction(() => document.querySelector('#toggle').textContent === 'Pause' ||
        !document.querySelector('#retry').hidden, null, { timeout: 8000 }).catch(() => {})
      if (await page.evaluate(() => document.querySelector('audio')?.readyState >= 2)) break
      await remote(461)
    }
    await wait(() => document.querySelector('audio')?.currentTime > 1)
    log('Radio playing · ' + await page.locator('#now').innerText())
    await capture('radio-playing')
    await remote(461)
    await tab('Settings')
    await page.getByRole('button', { name: 'Midnight' }).click()
    await capture('midnight')
    await page.getByRole('button', { name: 'Clear watch history' }).click()
    await key('ArrowRight')
    await key('Enter')
    await tab('My list')
    assert.equal(await tile.count(), 1)
    await remote(461)
    await remote(461)
    await page.locator('#confirm').waitFor()
    await remote(461)
    assert.equal(await focused(), 'Home')
    await page.setViewportSize({ width: 1920, height: 1080 })
    await wait(() => document.querySelector('.spotlight img')?.complete && document.querySelector('.spotlight img')?.naturalWidth > 0)
    await capture('home-fhd')
    assert.deepEqual(errors, [])
    assert.equal(page.url(), app)
    log('PASS · focus, search, play/pause/seek, save, Back, persistence, resume, Music, Video, TV listings, radio, settings, exit cancel')
  } finally {
    if (events.at(-1)?.indexOf('PASS') !== 0) {
      await capture('failure')
      log('Last status · ' + await page.locator('#status').textContent())
    }
    fs.writeFileSync(path.join(output, 'browser.log'), [...events, ...errors].join('\n'))
    await browser.close()
  }
}
run().catch(error => { console.error(error); process.exitCode = 1 })
