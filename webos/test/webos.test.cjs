const test = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const http = require('node:http')
const vm = require('node:vm')
const { videos, channels, stations, secureUrl, linkedVideo, browse } = require('../service/catalogue')
const { openPlayer } = require('../service/player')
const app = require('../app/appinfo.json')
const service = require('../service/package.json')
const services = require('../service/services.json')

const file = relative => fs.readFileSync(path.join(__dirname, '..', relative))
const video = { id: 'M7lc1UVf-VE', kind: 'video', title: 'A video' }

test('app, TV service, entry points and LG icon dimensions agree', () => {
  assert.equal(app.id, 'com.cosmotune.webos')
  assert.equal(service.name, app.id + '.service')
  assert.equal(service.version, app.version)
  assert.equal(services.id, service.name)
  assert.equal(services.services[0].name, service.name)
  assert.equal(app.type, 'web')
  assert.equal(app.disableBackHistoryAPI, true)
  assert.deepEqual(app.requiredACG, [])
  assert.ok(file('service/' + service.main).length)
  const html = file('app/' + app.main).toString()
  for (const [_, local] of html.matchAll(/(?:src|href)="([^"]+)"/g)) {
    const bytes = file('app/' + local)
    if (local.endsWith('.js')) new vm.Script(bytes.toString())
  }
  for (const [icon, px] of [[app.icon, 80], [app.largeIcon, 130]]) {
    const bytes = file('app/' + icon)
    assert.equal(bytes.readUInt32BE(16), px)
    assert.equal(bytes.readUInt32BE(20), px)
  }
})

test('public searches keep a single titled entry per video and do not execute page scripts', () => {
  const renderer = {
    videoId: video.id, title: { runs: [{ text: 'A ' }, { text: 'video' }] },
    ownerText: { simpleText: 'Creator' }, lengthText: { simpleText: '3:52' },
  }
  const data = { contents: { shelf: [
    { videoRenderer: renderer }, { videoRenderer: renderer },
    { videoRenderer: { ...renderer, videoId: 'invalid' } },
    { videoRenderer: { ...renderer, videoId: 'aaaaaaaaaaa', upcomingEventData: {} } },
    { videoRenderer: { ...renderer, videoId: 'bbbbbbbbbbb', badges: [{ metadataBadgeRenderer: { style: 'BADGE_STYLE_TYPE_LIVE_NOW' } }] } },
  ] } }
  const results = videos('<script>throw Error()</script><script>var ytInitialData = ' + JSON.stringify(data) + ';</script>')
  assert.equal(results.length, 2)
  assert.deepEqual(results[0], { ...video, subtitle: 'Creator', image: 'https://i.ytimg.com/vi/' + video.id + '/hqdefault.jpg', duration: '3:52' })
  assert.equal(results[1].duration, 'LIVE')
  assert.throws(() => videos('Consent required'))
  assert.throws(() => videos('var ytInitialData = alert(1);</script>'))
})

test('an ended broadcast with a stale Live badge is a replay, and Shorts require an explicit signal', () => {
  const row = { videoId: video.id, title: { simpleText: 'Replay' }, lengthText: { simpleText: '3:52' },
    isPostLiveDvr: true, badges: [{ metadataBadgeRenderer: { style: 'BADGE_STYLE_TYPE_LIVE_NOW' } }] }
  const data = { contents: [{ videoRenderer: row }, { videoRenderer: { ...row, videoId: 'bbbbbbbbbbb',
    navigationEndpoint: { reelWatchEndpoint: {} } } }] }
  const results = videos('<script>var ytInitialData = ' + JSON.stringify(data) + ';</script>')
  assert.equal(results[0].duration, '3:52')
  assert.equal(results[0].short, undefined)
  assert.equal(results[1].short, true)
})

test('a shared link identifies only the video, never an arbitrary destination', () => {
  for (const prefix of ['https://www.youtube.com/watch?v=', 'm.youtube.com/watch?v=', 'youtu.be/', 'youtube.com/shorts/', 'https://youtube.com/live/', 'id:']) {
    assert.equal(linkedVideo(prefix + video.id), video.id)
  }
  assert.equal(linkedVideo('https://youtube.com.example/watch?v=' + video.id), '')
  assert.equal(linkedVideo('https://youtu.be/no'), '')
  assert.equal(linkedVideo('documentary'), '')
})

test('the service has no arbitrary URL method and categories use an allowlist', async () => {
  await assert.rejects(browse({ kind: 'fetch', query: 'https://example.org' }))
  await assert.rejects(browse({ kind: 'live', category: '../somewhere' }))
  await assert.rejects(browse({ kind: 'video', query: '   ' }))
})

test('reject unsuitable media URLs', () => {
  for (const address of ['javascript:1', 'file:///tmp', 'http://stream.example', 'https://user@stream.example',
    'https://localhost', 'https://127.0.0.1', 'https://10.2.3.4', 'https://[::1]', 'https://device.local']) {
    assert.equal(secureUrl(address), '')
  }
  assert.equal(secureUrl('https://stream.example/live.m3u8'), 'https://stream.example/live.m3u8')
})

test('IPTV skips restricted and duplicate streams and filters by channel name', () => {
  const rows = [
    '#EXTM3U',
    '#EXTINF:-1 tvg-id="News.uk@HD" tvg-logo="https://img.example/logo.png",Today (720p)',
    'https://stream.example/live.m3u8',
    '#EXTINF:-1 tvg-id="News.uk@SD",Today (480p)',
    'https://stream.example/sd.m3u8',
    '#EXTINF:-1 tvg-id="Local.uk",Local [Geo-blocked]',
    'https://stream.example/region.m3u8',
    '#EXTINF:-1 tvg-id="Header.uk",Header required',
    '#EXTVLCOPT:http-referrer=https://host.example',
    'https://stream.example/header.m3u8',
    '#EXTINF:-1 tvg-id="Unsafe.uk",Bad',
    'http://stream.example/bad.m3u8',
  ].join('\r\n')
  assert.deepEqual(channels(rows, 'news', ''), [{
    id: 'News.uk', kind: 'live', title: 'Today', image: 'https://img.example/logo.png',
    subtitle: 'News · UK', url: 'https://stream.example/live.m3u8',
  }])
  assert.deepEqual(channels(rows, 'news', 'other'), [])
  assert.throws(() => channels('<html>', 'news', ''))
})

test('Radio Browser prefers resolved HTTPS streams and filters broken stations', () => {
  const item = { stationuuid: 'abc', name: 'Station', country: 'India', codec: 'AAC', url: 'https://stream.example/playlist', url_resolved: 'https://stream.example/live' }
  assert.deepEqual(stations([item, item, { ...item, stationuuid: 'broken', lastcheckok: 0 }]), [
    { kind: 'radio', id: 'abc', title: 'Station', subtitle: 'India · AAC', url: item.url_resolved, image: '' },
  ])
})

function read(url, options) {
  return new Promise((resolve, reject) => {
    http.get(url, { ...options, agent: false }, res => {
      let body = ''
      res.on('data', chunk => { body += chunk })
      res.on('end', () => resolve({ body, code: res.statusCode, headers: res.headers }))
    }).on('error', reject)
  })
}

test('single-use loopback page only serves the embed to the expected host and path', async () => {
  await assert.rejects(openPlayer({ id: '<script>' }))
  const url = await openPlayer({ id: video.id, start: 19.9 })
  assert.match(url, /^http:\/\/127\.0\.0\.1:\d+\/[0-9a-f]{40}$/)
  assert.equal((await read(url + 'x')).code, 404)
  assert.equal((await read(url, { headers: { Host: 'unexpected.example' } })).code, 404)
  const response = await read(url)
  assert.equal(response.code, 200)
  assert.equal(response.headers['cache-control'], 'no-store')
  assert.equal(response.headers['referrer-policy'], 'strict-origin-when-cross-origin')
  assert.match(response.body, /https:\/\/www\.youtube\.com\/iframe_api/)
  assert.match(response.body, /origin: location\.origin/)
  assert.ok(response.body.includes("widget_referrer: 'https://" + app.id + "'"))
  assert.ok(response.body.includes("videoId: '" + video.id + "'"))
  assert.match(response.body, /start: 19,/)
  await assert.rejects(read(url))
})

test('the embedded document accepts commands only from its own packaged parent', async () => {
  const { body } = await read(await openPlayer({ id: video.id, start: -3 }))
  const script = body.match(/<script>([\s\S]*?)<\/script>/)[1]
  let message
  let events
  const actions = []
  const parent = { postMessage: data => actions.push(data.type) }
  const context = {
    window: { addEventListener: (_, listener) => { message = listener } },
    location: { origin: 'http://127.0.0.1:5000' },
    parent,
    setInterval() {},
    YT: {
      Player: class {
        constructor(_, options) {
          events = options.events
          assert.equal(options.playerVars.start, 0)
          options.events.onReady()
        }
        getCurrentTime() { return 8 }
        seekTo(t) { actions.push(t) }
        pauseVideo() { actions.push('pause') }
        playVideo() { actions.push('play') }
        setPlaybackRate(rate) { actions.push(rate) }
      },
    },
  }
  vm.runInNewContext(script + '\nonYouTubeIframeAPIReady()', context)
  message({ source: {}, origin: 'null', data: 'play' })
  message({ source: parent, origin: 'https://example.org', data: 'play' })
  assert.deepEqual(actions, ['ready'])
  for (const data of ['pause', 'forward', 'rewind', 'restart']) message({ source: parent, origin: 'null', data })
  assert.deepEqual(actions, ['ready', 'pause', 18, 0, 0, 'play'])
  actions.length = 0
  const speed = (rate, locked, origin = 'null') => message({ source: parent, origin, data: { type: 'speed', rate, locked } })
  speed(1.5, false, 'https://example.org')
  speed(9, false)
  speed(1.5, true)
  events.onPlaybackRateChange({ data: 2 })
  speed(1.5, false)
  events.onPlaybackRateChange({ data: 1.5 })
  assert.deepEqual(actions, [1, 1, 1.5, 'speed'])
})

test('audio options survive restart independently of library history and invalid legacy values', () => {
  let value = JSON.stringify({ saved: [], recent: [], speed: 80, pureAudio: 'false', downloadFormat: 'mp4' })
  const storage = { getItem: () => value, setItem: (_, next) => { value = next } }
  const lib = openLibrary(storage)
  assert.equal(lib.state.speed, 1)
  assert.equal(lib.state.pureAudio, false)
  assert.equal(lib.state.downloadFormat, 'source')
  Object.assign(lib.state, { speed: 1.5, pureAudio: true, downloadFormat: 'aac' })
  lib.clear()
  const next = openLibrary(storage)
  assert.equal(next.state.speed, 1.5)
  assert.equal(next.state.pureAudio, true)
  assert.equal(next.state.downloadFormat, 'aac')
})

function openLibrary(localStorage) {
  return vm.runInNewContext(file('app/data.js').toString() + '\nlibrary', {
    localStorage, document: { body: { dataset: {} } },
  })
}

test('resume actions affect one title, survive restart and leave saved and podcast items alone', () => {
  let value
  const storage = { getItem: () => value, setItem: (_, next) => { value = next } }
  const lib = openLibrary(storage)
  const movie = { ...video, kind: 'movie' }
  const podcast = { ...video, kind: 'episode' }
  lib.toggle(video)
  for (const item of [video, movie, podcast]) lib.remember(item, 45, 120)
  lib.finishWatching(video, true)
  lib.finishWatching(movie, false)
  const next = openLibrary(storage)
  assert.equal(next.state.recent.length, 1)
  assert.equal(next.progress(podcast).position, 45)
  assert.ok(next.completed(video))
  assert.ok(!next.completed(movie))
  assert.ok(next.saved(video))
  next.remember(video, 30, 120)
  assert.ok(!next.completed(video))
  assert.equal(next.progress(video).position, 30)
})

test('resume is local, excludes live and completed content, and survives app restarts', () => {
  let value
  const storage = { getItem: () => value, setItem: (_, next) => { value = next } }
  const first = openLibrary(storage)
  first.toggle(video)
  first.remember(video, 17.5, 60)
  first.remember({ ...video, id: 'live', duration: 'LIVE' }, 20, 60)
  const second = openLibrary(storage)
  assert.equal(second.state.recent.length, 1)
  assert.equal(second.progress(video).position, 17)
  assert.ok(second.saved(video))
  second.remember(video, 56, 60)
  assert.equal(second.progress(video), undefined)
  second.toggle(video)
  assert.equal(openLibrary(storage).state.saved.length, 0)
})

test('playback and saved state still work in memory when storage is unavailable', () => {
  const library = openLibrary({ getItem: () => 'bad json', setItem() { throw new Error('No storage') } })
  library.toggle(video)
  library.remember(video, 10, 100)
  library.clear()
  assert.equal(library.state.recent.length, 0)
  assert.equal(library.saved(video), true)
})
