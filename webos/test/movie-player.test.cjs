const test = require('node:test')
const assert = require('node:assert/strict')
const vm = require('node:vm')
const { readFileSync } = require('node:fs')

// Drive the packaged player's remote handler with a deterministic media clock.
function openMovie(resume = 0) {
  const ids = {}
  const timers = new Map()
  let now = 0
  let media
  const document = { addEventListener() {}, hidden: false }
  const element = tag => {
    const node = {
      classList: { add() {}, remove() {} }, focus() { document.activeElement = node },
      append() {}, replaceChildren() {}, setAttribute() {}, querySelectorAll: () => [],
      play: async () => {}, pause() {}, removeAttribute() {}, load() {},
      currentTime: 0, duration: NaN, buffered: { length: 0 },
    }
    if (tag === 'video') media = node
    return node
  }
  const $ = id => ids[id] || (ids[id] = element(id))
  const context = vm.createContext({
    $, element, document, window: { addEventListener() {} }, clock: String,
    library: { state: { speed: 1.5 }, write() {}, saved: () => false, progress: () => ({ position: resume }), remember() {} },
    setTimeout(fn, ms) { timers.set(fn, now + ms); return fn },
    clearInterval() {}, clearTimeout(fn) { timers.delete(fn) }, Date: { now: () => now },
  })
  const player = vm.runInContext(readFileSync(require.resolve('../app/player.js'), 'utf8') + '\nplayback', context)
  player.open({ kind: 'movie', title: 'Movie', url: 'https://archive.org/example.mp4' }, () => {})
  const tick = ms => {
    now += ms
    for (const [fn, at] of Array.from(timers)) if (at <= now && timers.delete(fn)) fn()
  }
  return { player, get media() { return media }, tick, retry: $('retry'), pure: $('pure'), settings: context.library.state }
}

test('remote skips before metadata accumulate from resume, survive an early update and apply once', () => {
  const { media, player } = openMovie(34)
  player.key(39)
  player.key(417)
  player.key(412)
  media.ontimeupdate()
  media.duration = 180
  media.onloadedmetadata()
  assert.equal(media.currentTime, 44)
  media.currentTime = 98
  media.onloadedmetadata()
  assert.equal(media.currentTime, 98)
})

test('loading a film allows further startup time only while media data arrives', () => {
  const { media, tick, retry } = openMovie()
  tick(20000)
  media.buffered = { length: 1, end: () => 4 }
  media.onprogress?.()
  tick(6000)
  assert.equal(retry.hidden, true)
  media.onprogress?.()
  tick(20000)
  assert.equal(retry.hidden, false)
})

test('continued progress without a playable frame has an absolute deadline', () => {
  const { media, tick, retry } = openMovie()
  for (let i = 1; i <= 3; i++) {
    tick(19000)
    media.buffered = { length: 1, end: () => i }
    media.onprogress()
  }
  assert.equal(retry.hidden, true)
  tick(3100)
  assert.equal(retry.hidden, false)
})

test('movie startup with no data times out and a started film cancels the timer', () => {
  const stalled = openMovie()
  stalled.tick(26000)
  assert.equal(stalled.retry.hidden, false)
  const active = openMovie()
  active.media.onplaying()
  active.tick(70000)
  assert.equal(active.retry.hidden, true)
})

test('Pure Audio restores the chosen speed after reconnect and leaves the playhead in place', () => {
  const view = openMovie()
  const first = view.media
  first.duration = 200
  first.onplaying()
  first.currentTime = 81.25
  assert.equal(first.playbackRate, 1.5)
  view.pure.onclick()
  assert.equal(first.playbackRate, 1)
  assert.equal(view.settings.speed, 1.5)
  first.error = { code: 2 }
  first.onerror()
  view.tick(1000)
  assert.notEqual(view.media, first)
  assert.equal(first.onerror, null)
  view.media.duration = 200
  view.media.onloadedmetadata()
  view.media.onplaying()
  assert.equal(view.media.playbackRate, 1)
  view.pure.onclick()
  assert.equal(view.media.playbackRate, 1.5)
  assert.equal(view.media.currentTime, 81.25)
  view.media.error = { code: 2 }
  view.media.onerror()
  view.tick(5000)
  assert.equal(view.retry.hidden, false)
  view.retry.onclick()
  view.media.duration = 200
  view.media.onloadedmetadata()
  assert.equal(view.media.currentTime, 81.25)
})

test('a persistent mid-stream stall retries once, normal buffering and pauses cancel the timer', () => {
  for (const event of ['onplaying', 'onpause', null]) {
    const view = openMovie()
    const first = view.media
    first.onplaying()
    first.onwaiting()
    view.tick(14000)
    first.onwaiting()
    if (event) first[event]()
    view.tick(1100)
    view.tick(1000)
    assert.equal(view.media === first, !!event)
  }
})

test('Back, pause, and unsupported media never trigger automatic playback', () => {
  for (const key of [461, 19, null]) {
    const view = openMovie()
    const first = view.media
    first.onplaying()
    first.error = { code: key ? 2 : 4 }
    first.onerror()
    if (key) view.player.key(key)
    view.tick(2500)
    assert.equal(view.media, first)
    assert.equal(view.player.active(), key !== 461)
    if (key !== 461) assert.equal(view.retry.hidden, false)
  }
})
