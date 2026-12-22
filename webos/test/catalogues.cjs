// Run explicitly. A clean browser profile exercises real providers through
// the same JSON request and response boundary as the packaged application.
const { chromium } = require('playwright-core')
const fs = require('node:fs')
const assert = require('node:assert/strict')
const path = require('node:path')
const { pathToFileURL } = require('node:url')
const { browse } = require('../service/catalogue')
const { text } = require('../service/books')
const { checkRelease } = require('../service/releases')
const { pairing, seal, open } = require('../service/link')

const output = process.argv[2] || path.join(__dirname, '../../build/webos-catalogues')
const app = pathToFileURL(path.resolve(__dirname, '../app/index.html')).href
fs.mkdirSync(output, { recursive: true })

async function run() {
  const browser = await chromium.launch({ channel: process.env.CHROME_CHANNEL || 'chrome', headless: true })
  const page = await browser.newPage({ viewport: { width: 1280, height: 720 } })
  const key = name => page.keyboard.press(name)
  const back = () => key('Escape')
  const tab = name => page.locator('nav').getByRole('button', { name, exact: true }).click()
  const action = name => page.locator('main').getByRole('button', { name, exact: true }).first()
  const tiles = page.locator('main .tile')
  const wait = callback => page.waitForFunction(callback, null, { timeout: 40000 })
  const screenshot = async name => {
    await page.waitForFunction(() => [...document.querySelectorAll('main .spotlight .art img, main .tile img')].slice(0, 5)
      .every(image => image.complete), null, { timeout: 9000 }).catch(() => {})
    await page.screenshot({ path: path.join(output, name + '.png') })
    assert.ok(await page.evaluate(() => ['nav', 'main'].every(name => {
      const node = document.querySelector(name)
      return node.scrollWidth <= node.clientWidth + 1
    })), 'Overflow at ' + name)
  }
  const search = async term => {
    await page.locator('main input').click()
    await page.locator('main input').fill(term)
    await key('Enter')
  }
  let offline = false
  let releaseChecks = 0
  let pairingSession
  const pair = pairing(() => '127.0.0.1', 15000)
  async function link(payload) {
    const result = await pair(payload)
    if (payload.action === 'begin') pairingSession = result
    if (payload.action === 'cancel') pairingSession = null
    return result
  }
  const log = []
  const errors = []
  page.on('pageerror', error => errors.push(error.message))
  page.on('popup', () => errors.push('External popup'))
  await page.exposeBinding('luna', async ({ frame }, url, payload) => {
    assert.equal(frame, page.mainFrame())
    const handler = { browse, text, link, release: checkRelease }[url.split('/').pop()]
    if (!handler) throw new Error('Unexpected request')
    if (handler === checkRelease) releaseChecks++
    if (offline) throw new Error('Offline')
    const result = await handler(payload)
    if (Array.isArray(result)) log.push(payload.kind + ' · ' + result.length + ' results')
    return result
  })
  await page.addInitScript(() => {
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

  async function check(name, test) {
    if (process.env.COSMOTUNE_WEBOS_SECTION && process.env.COSMOTUNE_WEBOS_SECTION !== name) return
    try {
      await page.goto(app)
      await test()
      console.log('PASS', name)
      log.push('PASS ' + name)
    } catch (error) {
      errors.push(name + ' · ' + error.message)
      console.error('FAIL', name, error.message)
      if (name !== 'pairing') await page.screenshot({ path: path.join(output, name + '-failure.png') })
    } finally {
      offline = false
      await page.context().setOffline(false)
      await page.goto('about:blank')
    }
  }

  try {
    await check('modes', async () => {
      const modes = {
        Music: 'Play video', Video: 'Play video', Watch: 'Choose source',
        Podio: 'View episodes', Read: 'Read', Manga: 'Read volume',
      }
      const hero = page.locator('main .spotlight')
      const focused = () => page.evaluate(() => document.activeElement.textContent.trim())
      await key('ArrowDown') // Home to Search
      for (const [mode, primary] of Object.entries(modes)) {
        await key('ArrowDown')
        assert.equal(await focused(), mode)
        await key('Enter')
        await hero.waitFor()
        const title = await hero.locator('h1').innerText()
        assert.ok(title)
        assert.equal(await hero.locator('.feature').innerText(), primary)
        await key('ArrowDown')
        if (!['Music', 'Video'].includes(mode)) await key('ArrowDown')
        assert.equal(await focused(), primary)
        for (const width of [1280, 1920]) {
          await page.setViewportSize({ width, height: width * 9 / 16 })
          await screenshot(mode.toLowerCase() + '-' + width)
          if (mode === 'Video') {
            const image = hero.locator('.art img')
            assert.ok(await image.evaluate(img => img.naturalWidth >= 480))
            const imageLeft = (await image.boundingBox()).x
            for (const node of await hero.locator('h1, .feature-actions button').all()) {
              const bounds = await node.boundingBox()
              assert.ok(bounds.x + bounds.width <= imageLeft, 'Controls obscure the Video thumbnail')
            }
          }
          assert.ok(await page.evaluate(() => [...document.querySelectorAll('nav button, main .feature-actions button')]
            .every(button => {
              const { top, bottom, left, right } = button.getBoundingClientRect()
              return top >= 0 && bottom <= innerHeight && left >= 0 && right <= innerWidth
            })), 'Offscreen control in ' + mode)
        }
        await page.setViewportSize({ width: 1280, height: 720 })
        await key('ArrowRight')
        assert.equal(await focused(), '+ My list')
        await key('Enter')
        assert.equal(await focused(), '✓ My list')
        await key('Enter')
        await key('ArrowRight')
        await key('ArrowRight')
        await key('Enter')
        assert.notEqual(await hero.locator('h1').innerText(), title)
        await key('ArrowLeft')
        await key('Enter')
        assert.equal(await hero.locator('h1').innerText(), title)
        await key('ArrowLeft')
        await key('ArrowLeft')
        if (mode === 'Watch' || mode === 'Podio') {
          await key('Enter')
          await page.locator('main .listing').first().waitFor()
          const count = await page.locator('main .listing').count()
          const expected = mode === 'Watch' ? 'Choose source' : 'Episodes'
          assert.equal(await page.locator('main h2').innerText(), expected + ' · ' + count)
          if (mode === 'Watch') assert.match(await page.locator('main .listing').first().innerText(), /MP4/)
          await screenshot(mode.toLowerCase() + '-detail')
          await back()
          assert.equal(await focused(), primary)
        }
        await key('ArrowLeft')
        assert.equal(await focused(), mode)
      }
    })

    await check('discovery', async () => {
      await tab('Music')
      await action('Language · Global').click()
      await action('Tamil').click()
      await action('Language · Tamil').waitFor()
      await tiles.first().waitFor()
      await screenshot('language')
      await action('Undo').click()
      await action('Language · Global').waitFor()
      await tab('Video')
      await action('Manage channels').click()
      const channel = page.locator('main .chips').first()
      await channel.getByText('Learning', { exact: true }).click()
      await screenshot('channels')
      await back()
      await page.getByText('Latest uploads', { exact: true }).waitFor()
      const ids = await tiles.evaluateAll(items => items.map(item => item.dataset.item))
      assert.equal(ids.length, new Set(ids).size)
      await screenshot('subscriptions')
      await page.reload()
      await tab('Video')
      await page.getByText('Latest uploads', { exact: true }).waitFor()
      await action('Manage channels').click()
      await channel.getByText('Off', { exact: true }).click()
      await back()
      await page.getByText('Latest uploads', { exact: true }).waitFor({ state: 'hidden' })
    })

    await check('watch', async () => {
      await tab('Watch')
      await tiles.first().waitFor()
      await screenshot('films')
      await action('Series').focus()
      await key('Enter')
      await page.locator('main .tile').filter({ hasText: /Sherlock Holmes/i }).first().waitFor()
      await screenshot('series')
      await tiles.first().click()
      await action('Play').waitFor()
      await action('+ My list').click()
      await action('Play').click()
      await wait(() => document.querySelector('video')?.currentTime > 0.5)
      await key('ArrowRight')
      await wait(() => document.querySelector('video').currentTime >= 10)
      await wait(() => document.querySelector('video').readyState >= 2)
      await key('Enter')
      await wait(() => document.querySelector('video').paused)
      await back()
      await back()
      await page.locator('main .tile:focus').waitFor()
      await tab('My list')
      await page.locator('main .tile').filter({ hasText: /Resume at/ }).first().waitFor()
      await tab('Watch')
      await search('His Girl Friday')
      await tiles.first().click()
      await action('Play').click()
      await wait(() => document.querySelector('video')?.currentTime > 0.5)
      await back()
    })

    await check('podcasts', async () => {
      await tab('Podio')
      await search('NPR News Now')
      await page.locator('main .tile').filter({ hasText: 'NPR News Now' }).first().click()
      await action('+ Queue').click()
      await action('+ Queue').click()
      await screenshot('episodes')
      await action('Download').click()
      await action('Downloaded').waitFor({ timeout: 120000 })
      await action('Podcast queue').click()
      await action('Play first').click()
      await action('Play').click()
      await wait(() => document.querySelector('audio')?.currentTime > 0.5)
      const first = await page.locator('#now').textContent()
      await page.locator('#next').click()
      await wait(() => document.querySelector('audio')?.currentTime > 0.5)
      assert.notEqual(await page.locator('#now').textContent(), first)
      await key('ArrowRight')
      await wait(() => document.querySelector('audio').currentTime > 9)
      await back()
      assert.equal(await page.locator('#queue .listing').count(), 1)
      await action('Remove').click()
      await back()
      assert.equal(await page.locator('main button[data-queued][aria-pressed=true]').count(), 0)
      offline = true
      await page.context().setOffline(true)
      await page.reload()
      await tab('My list')
      await action('Downloads').click()
      await action('Play').click()
      await wait(() => document.querySelector('audio')?.currentTime > 0.5)
      assert.ok(await page.evaluate(() => document.querySelector('audio').src.startsWith('blob:')))
      await back()
    })

    await check('novels', async () => {
      await tab('Settings')
      await action('Plugins').click()
      await action('Add NovelFull').click()
      await action('Browse NovelFull').waitFor()
      await page.reload()
      await tab('Read')
      await action('Web novels').click()
      await action('Browse NovelFull').click()
      await page.locator('main button[aria-label^="Chapters "]').first().click()
      await page.locator('main button[aria-label^="Read "]').first().click()
      await wait(() => document.querySelector('#reader article')?.textContent.length > 100)
      const opening = await page.locator('#reader article').textContent()
      await key('ArrowRight')
      await wait(() => document.querySelector('#reader .subtitle')?.textContent.includes('%'))
      assert.notEqual(await page.locator('#reader article').textContent(), opening)
      await back()
      await back()
      await back()
      await action('Remove NovelFull').click()
      await action('Add NovelFull').waitFor()
    })

    await check('read', async () => {
      await tab('Read')
      await search('Alice in Wonderland')
      await tiles.first().waitFor()
      await screenshot('books')
      await tiles.first().click()
      await page.locator('#reader button:text-is("Download")').click()
      await page.locator('#reader button:text-is("Downloaded")').waitFor()
      await page.locator('#reader article').focus()
      const opening = await page.locator('#reader article').textContent()
      await key('ArrowRight')
      await key('ArrowLeft')
      assert.equal(await page.locator('#reader article').textContent(), opening)
      await key('ArrowRight')
      const place = await page.locator('#reader article').textContent()
      assert.notEqual(place, opening)
      await screenshot('reader')
      await back()
      offline = true
      await page.context().setOffline(true)
      await page.reload()
      await tab('My list')
      await action('Downloads').click()
      await action('Read').click()
      await wait(() => document.querySelector('#reader .prose')?.textContent.length > 10)
      assert.equal(await page.locator('#reader article').textContent(), place)
      await back()
      await page.locator('main .listing').filter({ hasText: /Alice/i }).getByText('Remove').click()
      await key('ArrowRight')
      await key('Enter')
      await wait(() => !document.querySelector('main .listing')?.innerText.includes('Alice'))
    })

    await check('manga', async () => {
      await tab('Manga')
      const series = page.locator('main .tile').filter({ hasText: 'Hokusai' }).first()
      await series.waitFor()
      await screenshot('manga')
      await series.click()
      await wait(() => document.querySelector('.scan img')?.complete && document.querySelector('.scan img').naturalWidth > 0)
      await key('ArrowRight')
      await wait(() => document.querySelector('.scan img')?.complete && document.querySelector('.scan img').naturalWidth > 0)
      await screenshot('scan')
      await page.evaluate(() => document.activeElement.dispatchEvent(new KeyboardEvent('keydown', { keyCode: 417, bubbles: true })))
      await page.getByText(/^Page [3-9]\d* of/).waitFor()
      await page.evaluate(() => document.activeElement.dispatchEvent(new KeyboardEvent('keydown', { keyCode: 412, bubbles: true })))
      await back()
      await series.click()
      await page.getByText(/^Page 2 of/).waitFor()
      await back()
    })

    await check('guide', async () => {
      await tab('Watch')
      await action('Live TV').click()
      await action('Programme guide').click()
      await page.locator('main .guide').first().waitFor()
      await screenshot('tv-guide')
      await action('UK').click()
      await page.locator('main .guide').first().waitFor()
      const channels = page.locator('main .guide button:first-child')
      let playing = false
      for (const channel of (await channels.all()).slice(0, 3)) {
        await channel.click()
        await page.locator('#player video').waitFor()
        await page.waitForFunction(() => document.querySelector('video')?.currentTime > 1 || !document.querySelector('#retry').hidden,
          null, { timeout: 12000 }).catch(() => {})
        playing = await page.evaluate(() => document.querySelector('video')?.currentTime > 1)
        if (playing) log.push('HLS from guide · ' + await page.locator('#now').innerText())
        await back()
        if (playing) break
      }
      if (!playing) log.push('No native HLS playback in tested guide channels')
      await back()
      await action('Programme guide').waitFor()
    })

    await check('radio', async () => {
      await tab('Podio')
      await action('Live radio').click()
      await action('Radio schedules').click()
      await page.locator('main .guide').first().waitFor()
      await screenshot('schedules')
      await action('Listen live').click()
      await wait(() => document.querySelector('audio')?.currentTime > 1)
      await wait(() => document.querySelector('.station p')?.textContent.includes(' · '))
      await back()
      for (const name of ['BBC World Service', 'NTS 1', 'NTS 2']) {
        await action(name).click()
        await page.locator('main .guide').first().waitFor()
        await action('Listen live').click()
        await wait(() => document.querySelector('audio')?.currentTime > 1)
        await wait(() => document.querySelector('.station p')?.textContent.includes(' · '))
        assert.equal(await page.locator('#now').textContent(), name)
        await back()
      }
    })

    await check('pairing', async () => {
      await tab('Settings')
      await action('Pair Android phone').click()
      await wait(() => document.querySelector('main canvas')?.width > 100)
      const session = new URL(pairingSession.uri)
      const code = session.searchParams.get('c')
      const token = Buffer.from(session.searchParams.get('k'), 'base64url')
      const library = { name: 'Test phone', videos: [{ id: 'aqz-KE-bpKQ', title: 'Big Buck Bunny', position: 48, total: 596 }] }
      const body = seal(token, { type: 'phone-library-v1', code, library })
      const reply = await fetch(session.searchParams.get('to') + '/library/' + code, { method: 'POST', body })
      assert.equal(reply.status, 200)
      await wait(() => document.querySelector('main canvas')?.hidden)
      await tab('My list')
      await page.getByText('From phone · Test phone').waitFor()
      await page.locator('main .tile').filter({ hasText: 'Resume at 0:48' }).first().waitFor()
      await tab('Settings')
      await action('Remove phone shelf').click()
      await key('ArrowRight')
      await key('Enter')
      await action('Pair Android phone').click()
      await wait(() => document.querySelector('main canvas')?.width > 100)
      await action('Plugins').click()
      await page.waitForTimeout(500)
      assert.ok(!pairingSession)
      await tab('Settings')
      await action('Pair for auto sync').click({ timeout: 4000 })
      await wait(() => document.querySelector('main canvas')?.width > 100)
      const second = new URL(pairingSession.uri)
      assert.equal(second.searchParams.get('auto'), '1')
      const root = second.searchParams.get('to') + '/library/'
      const check = second.searchParams.get('c')
      const once = Buffer.from(second.searchParams.get('k'), 'base64url')
      const link = await fetch(root + check, { method: 'POST', body: seal(once, {type: 'phone-link-v1', code: check, library}) })
      const secret = Buffer.from(open(once, await link.text()).deviceKey, 'base64url')
      await action('Disconnect phone').waitFor()
      await page.reload()
      await tab('My list')
      await page.getByText('From phone · Test phone').waitFor()
      const send = async packet => {
        const response = await fetch(root + 'sync', { method: 'POST', body: seal(secret, packet) })
        return open(secret, await response.text())
      }
      const hello = await send({ type: 'phone-hello-v1', code: 'a'.repeat(24) })
      const changed = { name: 'After restart', videos: [{id: 'M7lc1UVf-VE', title: 'New item'}] }
      await send({ type: 'phone-sync-v1', code: hello.challenge, library: changed })
      await page.getByText('From phone · After restart').waitFor({ timeout: 8000 })
      await tab('Settings')
      await action('Disconnect phone').click()
      await key('ArrowRight')
      await key('Enter')
      await action('Pair Android phone').waitFor()
      await page.waitForTimeout(300)
      await assert.rejects(send({ type: 'phone-hello-v1', code: 'a'.repeat(24) }))
    })

    await check('addons', async () => {
      await tab('Settings')
      await action('Plugins').click()
      await action('Add by URL').click()
      await search('https://127.0.0.1/manifest.json')
      await page.getByText(/Enter a supported public URL/).waitFor()
      assert.equal(await page.locator('#confirm').isVisible(), false)
      await search('https://v3-cinemeta.strem.io/manifest.json')
      await key('ArrowRight')
      await key('Enter')
      await action('Browse').click()
      await search('His Girl Friday')
      await page.locator('main .tile').filter({ hasText: 'His Girl Friday' }).first().click()
      await action('Find on Internet Archive').click()
      await tiles.first().click()
      await page.locator('main .listing').getByRole('button', { name: /Play|Resume/ }).first().waitFor()
      await tab('Watch')
      await action('More sources').click()
      await action('Browse').click()
      await action('Series').click()
      await search('Sherlock Holmes')
      await page.locator('main .tile').filter({ hasText: '1954' }).first().click()
      await action('Open').waitFor()
      await screenshot('series-details')
      await tab('Settings')
      await action('Plugins').click()
      await action('Remove').click()
      await key('ArrowRight')
      await key('Enter')
      await action('Browse').waitFor({ state: 'hidden' })
      await action('Add Public Domain Movies').click()
      await key('ArrowRight')
      await key('Enter')
      await action('Browse').click()
      await tiles.first().click()
      await action('Find on Internet Archive').waitFor()
    })

    await check('updates', async () => {
      await tab('Settings')
      assert.equal(releaseChecks, 0, 'Opening Settings must not contact GitHub')
      await action('Check for updates').click()
      await page.locator('main .release h2').first().waitFor()
      assert.equal(releaseChecks, 1)
      const version = require('../app/appinfo.json').version
      const summary = await page.locator('main .release h2').first().innerText()
      assert.ok(summary.includes('Installed ' + version))
      assert.match(summary, /Latest \d+\.\d+\.\d+/)
      assert.ok(await page.locator('.release li, .release p').count())
      await screenshot('updates')
      offline = true
      await action('Check again').click()
      await page.getByText(/Could not check for updates/).waitFor()
      assert.equal(await page.locator('main .release h2').count(), 0)
      offline = false
      await key('Enter')
      await page.locator('main .release h2').first().waitFor()
      assert.equal(releaseChecks, 3)
      await back()
      await page.locator('main button:focus:text-is("Check for updates")').waitFor()
    })

    await check('plugins', async () => {
      await page.setViewportSize({ width: 1920, height: 1080 })
      await tab('Settings')
      await action('Plugins').click()
      await action('Project Gutenberg').click()
      await screenshot('plugins')
      await page.reload()
      await tab('Read')
      await action('Turn on').click()
      await tiles.first().waitFor()
      await screenshot('books-fhd')
    })

    await check('audio', async () => {
      await page.emulateMedia({ reducedMotion: 'reduce' })
      await page.setViewportSize({ width: 1280, height: 720 })
      const remote = async (...keys) => { for (const name of keys) await key(name) }
      const preferences = () => page.evaluate(() => JSON.parse(localStorage.getItem('cosmotune.tv.v1')))
      await tab('Settings')
      await action('AAC only').click()
      await action('Pure Audio · Off').focus()
      await remote('Enter', 'ArrowRight', 'Enter')
      assert.equal((await preferences()).speed, 1.25)
      assert.equal((await preferences()).pureAudio, true)
      assert.equal((await preferences()).downloadFormat, 'aac')
      await screenshot('pure-options')

      await tab('Podio')
      await search('NPR News Now')
      await page.locator('main .tile').filter({ hasText: 'NPR News Now' }).first().click()
      await action('Download').click()
      await page.getByText(/AAC unavailable/).waitFor()
      await back()
      await search('Indie Travel Podcast enhanced')
      await page.locator('main [data-item="280043653"]').click()
      await page.locator('main .listing').filter({ hasText: /19 min/ }).first().getByText('+ Queue').click()
      await action('Podcast queue').click()
      await remote('Enter', 'ArrowRight', 'Enter', 'ArrowDown', 'ArrowRight', 'ArrowRight', 'ArrowRight', 'Enter')
      await screenshot('schedule-editor')
      await remote('ArrowDown', 'Enter')
      await page.locator('main .download-plan').filter({ hasText: 'Daily' }).waitFor()
      const schedule = (await preferences()).downloadSchedule
      assert.ok(schedule.daily)
      await screenshot('scheduled-queue')

      // Only the clock is advanced. The download is the actual public M4A
      // served by Libsyn, fetched from the app's file origin with CORS.
      offline = true
      await page.context().setOffline(true)
      await page.clock.setFixedTime(new Date(schedule.at + 1000))
      await page.reload()
      await tab('My list')
      await action('Downloads').click()
      await page.getByText(/Waiting for a connection/).waitFor()
      offline = false
      await page.context().setOffline(false)
      const saved = page.locator('main .listing').filter({ hasText: / · AAC · / })
      await saved.waitFor({ timeout: 155000 })
      await screenshot('aac-download')
      const tomorrow = (await preferences()).downloadSchedule
      assert.ok(tomorrow.at > schedule.at)
      await page.clock.setFixedTime(new Date(tomorrow.at + 1000))
      await page.reload()
      await tab('My list')
      await action('Downloads').click()
      await page.getByText(/1 already saved/).waitFor()
      await saved.waitFor()
      assert.equal(await saved.count(), 1)
      await action('Schedule downloads').click()
      await remote('ArrowDown', 'ArrowDown', 'ArrowRight', 'Enter')
      assert.equal((await preferences()).downloadSchedule, undefined)

      offline = true
      await page.context().setOffline(true)
      await saved.getByText('Play').click()
      await wait(() => document.querySelector('audio')?.currentTime > 0.5)
      const audio = page.locator('audio')
      assert.ok(await audio.evaluate(node => node.src.startsWith('blob:') && node.playbackRate === 1))
      await remote('ArrowDown', 'ArrowRight', 'ArrowRight', 'ArrowRight')
      assert.ok(await page.locator('#pure:focus').count())
      await screenshot('pure-audio')
      await key('Enter')
      assert.equal(await audio.evaluate(node => node.playbackRate), 1.25)
      assert.equal((await preferences()).downloadFormat, 'aac')
      assert.equal((await preferences()).speed, 1.25)
      await back()
    })
    assert.deepEqual(errors, [])
    assert.ok(log.some(entry => entry.startsWith('PASS ')), 'No browser checks were selected')
  } finally {
    fs.writeFileSync(path.join(output, 'catalogues.log'), [...log, ...errors].join('\n'))
    await browser.close()
  }
}
run().catch(error => { console.error(error); process.exitCode = 1 })
