'use strict'

const test = require('node:test')
const assert = require('node:assert/strict')
const vm = require('node:vm')
const fs = require('node:fs')
const { audioItems } = require('../service/audio')

function load(file, name, context = {}) {
  return vm.runInNewContext(fs.readFileSync(require.resolve('../app/' + file + '.js'), 'utf8') + '\n;' + name, context)
}

test('shelf pins and order survive a restart without trusting unknown sections', () => {
  let bytes = JSON.stringify({ recent: [], saved: [], homeOrder: ['bad', 'live', 'live'] })
  const localStorage = { getItem: () => bytes, setItem: (_, next) => { bytes = next } }
  const open = () => load('data', 'library', { localStorage, document: { body: { dataset: {} } } })
  const library = open()
  assert.equal(library.arrange('bad', 0), false)
  assert.equal(library.arrange('nature', 0), true)
  assert.equal(library.arrange('progress', -1), true)
  assert.deepEqual([...open().orderedShelves()], ['nature', 'live', 'progress', 'spotlight'])
})

test('private series leave existing markers untouched and explicit words merge offline', () => {
  let bytes
  const localStorage = { getItem: () => bytes, setItem: (_, next) => { bytes = next } }
  const open = () => load('data', 'library', { localStorage, document: { body: { dataset: {} } } })
  const library = open()
  const first = { kind: 'manga', id: '1' }
  const second = { kind: 'manga', id: '2' }
  library.mark(first, 2, 100)
  library.state.privateSeries = ['1']
  library.mark(first, 3, 100)
  library.mark(second, 4, 100)
  library.state.privateReading = true
  library.mark(second, 8, 100)
  for (const id of ['A', 'B', 'B']) assert.ok(library.saveWord({ kind: 'book', id }, 'தமிழ்', 'ta', 10))
  const restored = open()
  assert.equal(restored.bookmark(first).position, 2)
  assert.equal(restored.bookmark(second).position, 4)
  assert.equal(restored.state.vocabulary.length, 1)
  assert.equal(restored.state.vocabulary[0].passages.length, 2)
})

test('a rotating inbox keeps the last successful feed through an outage', async () => {
  const refresh = load('collections', 'refreshPodcastBatch')
  const shows = Array.from({ length: 500 }, (_, i) => ({ id: String(i + 1) }))
  const state = {}
  let current = 0
  let peak = 0
  const fetch = async id => {
    if (id === '60') throw Error('Broken feed')
    peak = Math.max(peak, ++current)
    await Promise.resolve()
    current--
    return [{ id }]
  }
  for (let i = 0; i < 63; i++) await refresh(shows, state, fetch)
  assert.equal(peak, 4)
  assert.equal(state.podcastFeeds['500'].items[0].id, '500')
  assert.equal(state.podcastFeeds['61'].items[0].id, '61')
  assert.equal(state.podcastFeeds['60'].failed, true)
  const id = state.podcastCursor
  await refresh(shows, state, async () => { throw Error('Offline') })
  assert.equal(state.podcastFeeds[id].failed, true)
  assert.equal(state.podcastFeeds[id].items[0].id, id)
})

test('publisher type filters include unlabelled episodes and can be overridden', () => {
  const allowed = load('schedule', 'episodeAllowed', { library: { state: {} } })
  const base = { kind: 'podcast-episode', collectionId: 99, episodeContentType: 'audio', episodeUrl: 'https://example.com/a.mp3' }
  const rows = audioItems([{ ...base, trackId: 1, trackName: 'Preview', episodeType: 'trailer' },
    { ...base, trackId: 2, trackName: 'Trailer park', episodeType: 'full' },
    { ...base, trackId: 3, trackName: 'Unlabelled' }], '99')
  const state = { downloadTypes: 'full' }
  assert.deepEqual(rows.filter(row => allowed(row, state)).map(it => it.id), ['2', '3'])
  state.showTypes = { 99: 'trailer' }
  assert.deepEqual(rows.filter(row => allowed(row, state)).map(it => it.id), ['1', '3'])
})

test('programme reminders require the exact active listing at the time of delivery', () => {
  const reminders = load('guides', 'radioReminders', { library: { state: {} } })
  const slot = { title: 'Live', start: 100, end: 200 }
  assert.equal(reminders.live(slot, [slot], 110), true)
  assert.equal(reminders.live(slot, [], 110), false)
  assert.equal(reminders.live(slot, [{ ...slot, start: 102 }], 110), false)
  assert.equal(reminders.live(slot, [slot], 200), false)
})
