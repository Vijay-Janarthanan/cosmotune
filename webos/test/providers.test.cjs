'use strict'

const test = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const vm = require('node:vm')
const { browse, secureUrl } = require('../service/catalogue')
const { sources, archiveRead } = require('../service/archive')
const { audioItems, stationCode, radioListings } = require('../service/audio')
const { indexGuide, xmlTime } = require('../service/guide')
const { publications, text, books } = require('../service/books')

test('Read offers only full text for the exact book and rebuilds the next page URL', async () => {
  const title = { id: 42, title: 'The Coast', media_type: 'Text', copyright: false,
    formats: { 'text/plain; charset=utf-8': 'https://www.gutenberg.org/ebooks/42.txt.utf-8' } }
  const calls = []
  const pages = await books('coast', 2, 'index', async url => {
    calls.push(url)
    return JSON.stringify({ next: 'https://invalid.example', results: [
      title, title, { ...title, id: 55 }, { ...title, title: 'Preview' }, { ...title, copyright: true },
      { ...title, formats: { 'text/plain': 'https://invalid.example/text' } },
    ] })
  })
  assert.deepEqual(calls, ['https://gutendex.com/books/?page=2&search=coast'])
  assert.deepEqual(pages.map(row => [row.id, row.title, row.moreBooks]), [['42', 'The Coast', 'index']])
  await assert.rejects(books('', -2))
})

test('Read falls back to Gutenberg OPDS and keeps its page size on subsequent requests', async () => {
  const calls = []
  const read = async url => {
    calls.push(url)
    if (url.startsWith('https://gutendex.com/')) throw new Error('Offline')
    return '<feed xmlns="atom"><link rel="next"/><entry><title>Book</title><id>https://www.gutenberg.org/ebooks/42.opds</id></entry></feed>'
  }
  const first = await books('book', 1, undefined, read)
  assert.equal(first[0].moreBooks, 'opds')
  await books('book', 2, first[0].moreBooks, read)
  assert.equal(calls.length, 3)
  assert.match(calls[2], /start_index=26&query=book/)
  assert.deepEqual(await books('Harry Potter', 1, undefined, read), [])
})

test('Read keeps authors separate in the index and in combined OPDS credits', async () => {
  const index = async () => JSON.stringify({ results: [{
    id: 42, title: 'A Child’s Story', copyright: false, media_type: 'Text',
    authors: [{ name: 'Jeschke, Harry' }, { name: 'Potter, Milton C.' }],
    formats: { 'text/plain': 'https://www.gutenberg.org/ebooks/42.txt.utf-8' },
  }] })
  const opds = async () => '<feed xmlns="atom"><entry><title>A Child’s Story</title>' +
    '<id>https://www.gutenberg.org/ebooks/42.opds</id><content>Jeschke, Harry, Potter, Milton C., and Gillet, Harry</content></entry></feed>'
  for (const [source, read] of [['index', index], ['opds', opds]]) {
    assert.deepEqual(await books('Harry Potter', 1, source, read), [])
    assert.deepEqual((await books('Milton Potter', 1, source, read)).map(row => row.id), ['42'])
    assert.deepEqual((await books("A Child's Story", 1, source, read)).map(row => row.id), ['42'])
  }
})

test('Archive retries one transient catalogue failure within the bridge deadline', async () => {
  for (const [reason, attempts] of [[{ status: 503 }, 2], [{ code: 'ETIMEDOUT' }, 2],
    [{ status: 429 }, 1], [{ status: 403 }, 1], [{ status: 503, retryAfter: '30' }, 1], [{}, 1]]) {
    let count = 0
    const request = () => archiveRead('fixture', async (_, stream, timeout) => {
      assert.equal(stream, null)
      assert.ok(timeout > 0 && timeout <= 26500)
      if (!count) assert.equal(timeout, 21000)
      if (++count === 1) throw Object.assign(new Error('fixture'), reason)
      return 'data'
    })
    if (attempts === 2) assert.equal(await request(), 'data')
    else await assert.rejects(request)
    assert.equal(count, attempts)
  }
  let failed = 0
  await assert.rejects(archiveRead('fixture', async () => { failed++; throw Object.assign(new Error(), { status: 502 }) }))
  assert.equal(failed, 2)
})

test('legacy Gutenberg trust anchor matches the public SSL.com TLS RSA Root CA 2022 fingerprint', () => {
  const { X509Certificate } = require('node:crypto')
  const pem = fs.readFileSync(require.resolve('../service/sslcom-tls-rsa-root-2022.crt'), 'utf8').replace(/\r\n/g, '\n')
  const block = /^-----BEGIN CERTIFICATE-----\n([A-Za-z0-9+/\n]+={0,2})\n-----END CERTIFICATE-----\n?$/.exec(pem)
  assert.ok(block, 'Expected one public PEM certificate and no other data')
  const cert = new X509Certificate(pem)
  assert.equal(block[1].replace(/\n/g, ''), cert.raw.toString('base64'))
  assert.equal(cert.ca, true)
  assert.equal(cert.fingerprint256, '8F:AF:7D:2E:2C:B4:70:9B:B8:E0:B3:36:66:BF:75:A5:DD:45:B5:DE:48:0F:8E:A8:D4:BF:E6:BE:BC:17:F2:ED')
})

test('provider parameters are IDs and fixed regions, never client-supplied URLs', async () => {
  for (const kind of ['files', 'episode', 'schedule', 'guide', 'watch']) {
    for (const id of ['..', '../x', 'https://example.org', '1#secret', ['12'], null]) {
      await assert.rejects(browse({ kind, id, category: id }))
    }
  }
  for (const params of [{ id: '11', offset: -1 }, { id: '11/2', offset: 0 }, { id: 11, offset: 0 }]) {
    await assert.rejects(text(params))
  }
  for (const host of ['0x7f000001', '2130706433', '127.1', '100.64.1.1', 'user:pw@media.test',
    'host.local.', 'foo.internal', '[::ffff:127.0.0.1]']) assert.equal(secureUrl('https://' + host), '')
})

test('Archive restricts resolutions to public collection MP4s and encodes each path segment', () => {
  const metadata = { identifier: 'show', title: 'Mystery', mediatype: 'movies', collection: ['classic_tv'] }
  const files = [
    { name: 'Episode 1/Small.mp4', original: 'ep1', format: '512Kb MPEG4', height: 240 },
    { name: 'Episode 1/Film?#.mp4', original: 'ep1', format: 'h.264', height: 432, size: '6543210' },
    { name: 'Episode 2/movie.mp4', original: 'ep2', format: 'h.264', height: 480 },
    { name: 'private.mp4', private: 'true' }, { name: 'Trailer.avi' }, { name: '../not-allowed.mp4' },
    { name: 'cover.mp4', source: 'metadata' }, { name: 'preview.mp4', format: 'Thumbnail' },
  ]
  const result = sources({ metadata, files }, 'show')
  assert.equal(result.length, 2)
  assert.equal(result[0].url, 'https://archive.org/download/show/Episode%201/Film%3F%23.mp4')
  assert.equal(result[0].height, 432)
  assert.equal(result[0].size, 6543210)
  assert.equal(result[0].codec, 'H.264')
  assert.deepEqual(sources({ metadata, files }, 'other'), [])
  for (const change of [{ collection: 'unknown' }, { 'access-restricted-item': 'true' }, { subject: ['adult'] }]) {
    assert.deepEqual(sources({ metadata: { ...metadata, ...change }, files }, 'show'), [])
  }
})

test('podcast lookup never substitutes previews, other shows, videos or local URLs for audio', () => {
  const show = { kind: 'podcast', collectionId: 22, collectionName: 'Series', artistName: 'Publisher', feedUrl: 'https://private.local' }
  const episode = { kind: 'podcast-episode', collectionId: 22, collectionName: 'Series', trackId: 112, trackName: 'Part 1',
    episodeContentType: 'audio', episodeUrl: 'https://cdn.example/1.mp3', trackTimeMillis: 92000 }
  assert.deepEqual(audioItems([show, show, episode]), [{ kind: 'podcast', id: '22', title: 'Series', subtitle: 'Publisher', image: '' }])
  const list = audioItems([show, episode, episode,
    { ...episode, trackId: 113, episodeUrl: '', previewUrl: 'https://example.org/sample' },
    { ...episode, trackId: 114, episodeUrl: 'https://192.168.4.5/audio' },
    { ...episode, trackId: 115, episodeContentType: 'video' },
    { ...episode, trackId: 116, collectionId: 77 }], '22')
  assert.equal(list.length, 1)
  assert.equal(list[0].url, episode.episodeUrl)
  assert.equal(list[0].duration, '2 min')
  const detail = audioItems([{ ...episode, description: '<p>A short &amp; useful <strong>summary</strong></p>' }], '22')
  assert.equal(detail[0].summary, 'A short & useful summary')
})

test('station IDs come from exact broadcaster hosts and paths, without query parameters', () => {
  assert.equal(stationCode('https://live1.sr.se/p1-mp3-128?token=secret'), 'p1')
  assert.equal(stationCode('https://edge2.sr.se/p2-aac-96'), 'p2')
  assert.equal(stationCode('https://ljud2-cdn.sr.se/lc/p4gbg.m3u8'), 'p4gbg')
  assert.equal(stationCode('https://www.sverigesradio.se/topsy/direkt/srapi/701.mp3'), 'p4sth')
  assert.equal(stationCode('https://stream-relay-geo.ntslive.net/stream?tracking=secret'), 'nts1')
  assert.equal(stationCode('https://stream-relay-geo.ntslive.net/stream2'), 'nts2')
  assert.equal(stationCode('https://stream-relay-geo.ntslive.net.evil.example/stream'), '')
  assert.equal(stationCode('https://stream.live.vc.bbcmedia.co.uk/bbc_world_service'), 'bbc_world_service')
  assert.equal(stationCode('https://a.files.bbci.co.uk/audio/simulcast/hls/nonuk/bbc_radio_one.m3u8?token=private'), 'bbc_radio_one')
  assert.equal(stationCode('https://live1.sr.se.other.example/p1-mp3-128'), '')
  assert.equal(stationCode('https://other.example/bbc_world_service'), '')
  assert.deepEqual(radioListings({ schedule: [
    { channel: { id: 132 }, title: 'Bad', starttimeutc: '/Date(50)/', endtimeutc: '/Date(40)/' },
    { channel: { id: 163 }, title: 'Other', starttimeutc: '/Date(20)/', endtimeutc: '/Date(40)/' },
    { channel: { id: 132 }, title: 'News', starttimeutc: '/Date(20)/', endtimeutc: '/Date(40)/' },
  ] }, 'p1'), [{ title: 'News', start: 20, end: 40 }])
  const show = { broadcast_title: 'NTS show', start_timestamp: '2026-12-20T04:00:00Z', end_timestamp: '2026-12-20T05:00:00Z' }
  const nts = { results: [{ channel_name: '2', now: show, next: show }, { channel_name: '1' }] }
  assert.deepEqual(radioListings(nts, 'nts1'), [])
  assert.deepEqual(radioListings(nts, 'nts2').map(row => row.title), ['NTS show'])
  const item = { type: 'broadcast_summary', titles: { primary: 'Live' }, start: '2026-12-20T04:00:00Z', end: '2026-12-20T05:00:00Z' }
  assert.equal(radioListings({ data: [{ id: 'schedule_items', data: [item, { ...item, type: 'advert' }] }] })[0].title, 'Live')
})

test('guide streaming handles split UTF-8 text, time zones, shuffled times and ambiguous names', () => {
  const now = Date.parse('2026-12-20T04:00:00Z')
  assert.equal(xmlTime('20261220093000 +0530'), now)
  assert.equal(xmlTime('20261219230000 -0500'), now)
  const index = indexGuide([{ title: 'News HD' }, { title: 'Sky' }, { title: 'Sky 2' }], now)
  const channel = (id, name) => '<channel id="' + id + '"><display-name>' + name + '</display-name></channel>'
  const show = (id, label, start, stop) => '<programme channel="' + id + '" start="20261220' + start +
    '0000 +0000" stop="20261220' + stop + '0000 +0000"><title lang="en">' + label + '</title></programme>'
  const xml = channel(1, 'News') + channel(2, 'Sky') + channel(3, 'Sky HD') + show(1, 'Next', '05', '06') +
    show(1, 'Nü &amp; more', '04', '05') + show(1, 'Past', '03', '04') + show(2, 'Ambiguous', '04', '05')
  for (let i = 0; i < xml.length; i += 7) index.consume(xml.slice(i, i + 7))
  const rows = index.rows()
  assert.equal(rows.length, 1)
  assert.deepEqual(rows[0].slots.map(slot => slot.title), ['Nü & more', 'Next'])
  assert.throws(() => index.consume('x'.repeat(300000)))
})

test('OPDS entries use only Gutenberg numeric identifiers, plain names and fixed cover URLs', () => {
  const entry = '<entry><title>Alice&#39;s &amp; Bob</title><id>https://www.gutenberg.org/ebooks/11.opds</id>' +
    '<content type="text">Author</content><link href="https://private.local"/></entry>'
  const results = publications('<feed xmlns="atom">' + entry + entry.replace('www.gutenberg.org', 'other.test') + '</feed>')
  assert.deepEqual(results, [{ kind: 'book', id: '11', title: "Alice's & Bob", subtitle: 'Author',
    image: 'https://www.gutenberg.org/cache/epub/11/pg11.cover.medium.jpg' }])
})

function script(file, name, context = {}) {
  return vm.runInNewContext(fs.readFileSync(require.resolve('../app/' + file), 'utf8') + '\n' + name, context)
}

test('mode artwork uses the correct action and local resume point for each provider', () => {
  const { library, clock } = script('data', ';({ library, clock })', { document: { body: { dataset: {} } } })
  const describe = script('feature', 'featureInfo', { library, clock })
  const item = kind => ({ kind, id: '7', title: 'Title', subtitle: 'Author' })
  const movie = item('movie')
  const episode = item('episode')
  const music = { ...item('video'), mode: 'Music' }
  const book = item('book')
  const manga = item('manga')
  assert.equal(describe(music).label, 'Play video')
  assert.equal(describe(item('podcast')).label, 'View episodes')
  assert.equal(describe(book).label, 'Read')
  assert.equal(describe(manga).label, 'Read volume')
  library.remember(movie, 15, 60)
  library.remember(episode, 30, 120)
  library.remember(music, 60, 120)
  library.mark(manga, 9, 24)
  library.mark(book, 345, 1000)
  assert.equal(describe(movie).label, 'Choose source')
  assert.equal(describe(episode).label, 'Resume')
  assert.equal(describe(episode).metadata, 'Author · 1:30 left')
  assert.equal(describe(music).percent, 50)
  assert.equal(describe(book).label, 'Resume reading')
  assert.equal(describe(book).metadata, 'Author · 34% read')
  assert.equal(describe(manga).metadata, 'Author · Page 10 of 24')
  library.finishWatching(music, true)
  assert.equal(describe(music).label, 'Play video')
  assert.match(describe(music).metadata, /Completed/)
})

test('an unavailable Archive search can still find titles from the same loaded shelf', async () => {
  const catalogue = script('data', 'catalogue', {
    document: { body: { dataset: {} } }, localStorage: { getItem() {} }, setTimeout, clearTimeout,
    PalmServiceBridge: class {
      call(url, params) {
        const { query } = JSON.parse(params)
        this.onservicecallback(JSON.stringify({ returnValue: !query, data: [{ title: 'A Film' }, { title: 'Another' }] }))
      }
      cancel() {}
    },
  })
  await catalogue({ kind: 'watch', category: 'feature_films', query: '' })
  const items = await catalogue({ kind: 'watch', category: 'feature_films', query: 'film' })
  assert.equal(items.length, 1)
  assert.equal(items[0].title, 'A Film')
  await assert.rejects(catalogue({ kind: 'watch', category: 'classic_tv', query: 'film' }))
  await assert.rejects(catalogue({ kind: 'watch', category: 'feature_films', query: 'Unknown' }))
})

test('Stremio imports only public host paths and ignores unsupported media and credential URLs', () => {
  const addons = script('addons', 'addons', { URL })
  const base = 'https://studio.github.io/movies'
  assert.equal(addons.source(base + '/manifest.json'), base)
  for (const url of ['http://studio.github.io', 'https://token@studio.github.io', 'https://127.0.0.1', 'https://studio.github.io.evil.test',
    'https://studio.vercel.app/token', 'https://studio.github.io/movies/../foo']) assert.equal(addons.source(url + '/manifest.json'), '')
  for (const url of ['javascript:alert(1)', 'https://127.0.0.1/film.mp4', 'http://example.org/movie.mp4', 'https://host.local/audio.mp4',
    'https://user:password@archive.org/stream', 'https://archive.org/movie.mp4?token=secret',
    'https://archive.org.other.test/movie.mp4', 'https://local.nip.io/movie.mp4']) assert.equal(addons.media(url), '')
  assert.equal(addons.media('https://archive.org/download/film/movie.mp4'), 'https://archive.org/download/film/movie.mp4')
  const plugin = addons.manifest(base, { name: 'Public', catalogs: [{ type: 'movie', id: 'top', extra: [{ name: 'search' }] },
    { type: 'series', id: '../stream' }], resources: ['stream', { name: 'meta' }] })
  assert.equal(plugin.catalogs.length, 1)
  assert.ok(plugin.catalogs[0].search && plugin.stream && plugin.meta)
  assert.throws(() => addons.manifest(base, { name: 'No', catalogs: [{ type: 'tv', id: 'live' }] }))
})

test('LG premieres retain an offset, use local date-only midnight and leave undated episodes open', () => {
  const { premiere } = script('addons', 'addons', { URL })
  assert.equal(premiere('2026-12-17T02:00:00+05:30').at, Date.parse('2026-12-16T20:30:00Z'))
  assert.equal(premiere('2026-12-17').at, new Date(2026, 11, 17).getTime())
  assert.equal(premiere('unknown'), null)
  assert.equal(premiere(), null)
})

test('public Watch episode metadata retains each exact Cinemeta release instant',
  { skip: !process.env.COSMOTUNE_WATCH_LIVE }, async () => {
    const { premiere, source } = script('addons', 'addons', { URL })
    const host = source('https://v3-cinemeta.strem.io/manifest.json')
    const response = await fetch(host + '/meta/series/tt0944947.json', { signal: AbortSignal.timeout(15000) })
    assert.ok(response.ok)
    const episodes = (await response.json()).meta.videos.filter(v => v.name && v.id && v.released?.includes('T'))
    assert.ok(episodes.length > 1)
    for (const episode of episodes) {
      const parsed = premiere(episode.released)
      assert.equal(parsed.at, Date.parse(episode.released))
      assert.equal(parsed.label, new Date(episode.released).toLocaleString())
    }
  })

test('LG Watch source filters survive restart with independent viewer choices and confirmed track labels', () => {
  let state = { addons: [] }
  const open = () => script('watch', 'watchChoices', { library: { state, write() {} } })
  open().save({ audio: 'Tamil', height: 1080, subtitles: 'English', order: ['b', 'a'] })
  state = JSON.parse(JSON.stringify(state))
  const filters = open()
  const source = { audio: ['ta-IN'], height: 720, subtitles: ['eng'] }
  assert.equal(filters.accepts(source), true)
  assert.equal(filters.accepts({ ...source, height: 2160 }), false)
  assert.equal(filters.accepts({ ...source, audio: [] }), false)
  assert.equal(filters.accepts({ ...source, subtitles: [] }), false)
  const media = { audioTracks: [{ language: 'en' }, { language: 'tam' }] }
  filters.tracks(media)
  assert.equal(media.audioTracks[1].enabled, true)
  state.watchViewer = 1
  assert.equal(filters.accepts({}), true)
  state.watchViewer = 0
  assert.equal(filters.current().order.join(','), 'b,a')
})

test('upgrade preserves saved video, episode queue, reading progress and provider choices independently', () => {
  let stored = JSON.stringify({ theme: 'midnight', saved: [{ kind: 'video', id: 'old' }], recent: [] })
  const open = () => script('data', 'library', {
    document: { body: { dataset: {} } }, localStorage: {
      getItem() { return stored }, setItem(_, value) { stored = value },
    },
  })
  const library = open()
  const episode = { kind: 'episode', id: '12' }
  const book = { kind: 'book', id: '12' }
  const movie = { kind: 'movie', id: '12', addon: 'source', url: 'https://example.test/movie.mp4' }
  library.remember(movie, 49, 200)
  library.remember(episode, 16, 100)
  library.toggle(movie)
  assert.equal(library.enqueue(movie), false)
  assert.equal(library.enqueue(episode), true)
  assert.equal(library.enqueue(episode), false)
  library.mark(book, 5, 100)
  library.switchPlugin('guide')
  const next = open()
  assert.equal(next.state.theme, 'midnight')
  assert.equal(next.state.saved.length, 2)
  assert.equal(next.progress(episode).position, 16)
  assert.equal(next.progress(movie).position, 49)
  assert.equal(next.bookmark(book).position, 5)
  assert.equal(next.enabled('guide'), false)
  assert.equal(next.enabled('live'), true)
  assert.equal(stored.includes('movie.mp4'), false)
  next.clear()
  assert.equal(next.queued(episode), true)
  assert.equal(next.progress(movie), undefined)
  assert.equal(next.bookmark(book), undefined)
  next.dequeue(episode)
  assert.equal(open().state.queue.length, 0)
})
