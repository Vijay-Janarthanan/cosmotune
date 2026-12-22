'use strict'

const test = require('node:test')
const assert = require('node:assert/strict')
const vm = require('node:vm')
const { readFileSync } = require('node:fs')
const app = file => readFileSync(require.resolve('../app/' + file), 'utf8')
const isAac = vm.runInNewContext(app('aac') + '\nisAac')

test('AAC only accepts complete ADTS packets and rejects mislabeled MP3, empty or truncated data', async () => {
  const frame = Buffer.from([0xff, 0xf1, 0x50, 0x80, 1, 0x1f, 0xfc, 0])
  const adts = new Blob([frame, frame], { type: 'audio/aac' })
  assert.ok(await isAac(adts))
  assert.ok(await isAac(new Blob([Buffer.from('ID3'), Buffer.alloc(7), adts])))
  for (const invalid of [adts.slice(0, 15), Buffer.from('ID3MP3 mp4a esds AAC'), '']) {
    assert.equal(await isAac(new Blob([invalid], { type: 'audio/aac' })), false)
  }
})

test('AAC in M4A requires matching decoder descriptors inside the mp4a entry', async () => {
  const box = (name, body) => {
    const header = Buffer.alloc(8)
    header.writeUInt32BE(body.length + 8)
    header.write(name, 4)
    return Buffer.concat([header, body])
  }
  function file(codec, profile) {
    const decoder = Buffer.from([3, 22, 0, 1, 0, 4, 17, codec, ...Buffer.alloc(12), 5, 2, profile, 0x10])
    let data = box('esds', Buffer.concat([Buffer.alloc(4), decoder]))
    for (const name of ['mp4a', 'stsd', 'stbl', 'minf', 'mdia', 'trak', 'moov']) {
      const skip = name === 'mp4a' ? 28 : name === 'stsd' ? 8 : 0
      data = box(name, Buffer.concat([Buffer.alloc(skip), data]))
    }
    return new Blob([box('ftyp', Buffer.from('M4A ')), box('mdat', Buffer.alloc(64)), data], { type: 'audio/mp4' })
  }
  assert.ok(await isAac(file(0x40, 0x12)))
  assert.equal(await isAac(file(0x6b, 0x12)), false)
  assert.equal(await isAac(file(0x40, 0x90)), false)
  assert.equal(await isAac(file(0x40, 0x12).slice(0, -1)), false)
})

const episode = id => ({ kind: 'episode', id: String(id), url: 'https://traffic.libsyn.com/series/' + id })
const now = new Date(2026, 10, 18, 23, 59).getTime()
function prepare(transfer, daily = false) {
  const state = {
    queue: [episode(1), episode(1), episode(2), { ...episode(3), kind: 'video' }, { ...episode(4), url: 'file:///x' }],
    downloadFormat: 'aac', downloadSchedule: { minutes: 60, at: now - 86400000 * 3, daily },
  }
  const context = {
    document: { querySelectorAll: () => [], hidden: false }, navigator: { onLine: true },
    library: { state, enabled: () => true, write: () => true }, downloads: { transfer }, AbortController,
    setTimeout() {}, clearTimeout() {}, Date: class extends Date { static now() { return now } },
  }
  const api = vm.runInNewContext(app('schedule') + '\n;({ queueDownloads, nextDownloadTime })', context)
  return { ...api, ...context, state }
}

test('the next local time rolls over midnight and the daily queue catches up only once', async () => {
  const items = []
  const { state, queueDownloads, nextDownloadTime } = prepare(async (item, controller, format) => {
    assert.equal(format, 'aac')
    items.push(item.id)
    return item.id === '1' ? 'saved' : 'existing'
  }, true)
  assert.equal(nextDownloadTime(0), new Date(2026, 10, 19).getTime())
  await queueDownloads.check()
  await queueDownloads.check()
  assert.deepEqual(items, ['1', '2'])
  assert.equal(state.downloadReport, '1 saved · 1 already saved')
  assert.equal(state.downloadSchedule.at, new Date(2026, 10, 19, 1).getTime())
  assert.equal(state.queue.length, 5)
})

test('an offline or disabled provider defers a one-shot schedule and failures do not block the next item', async () => {
  const items = []
  const { state, library, navigator, document, queueDownloads } = prepare(async item => {
    items.push(item.id)
    if (item.id === '1') throw new Error('AAC unavailable')
    return 'saved'
  })
  navigator.onLine = false
  await queueDownloads.check()
  navigator.onLine = true
  document.hidden = true
  await queueDownloads.check()
  document.hidden = false
  library.enabled = () => false
  await queueDownloads.check()
  assert.deepEqual(items, [])
  library.enabled = () => true
  await queueDownloads.check()
  await queueDownloads.check()
  assert.deepEqual(items, ['1', '2'])
  assert.equal(state.downloadReport, '1 saved · 1 without AAC')
  assert.equal(state.downloadSchedule, undefined)
})

test('cancelling an in-flight schedule aborts the transfer and prevents overlapping or subsequent runs', async () => {
  let count = 0
  const { state, queueDownloads } = prepare((item, controller) => new Promise((_, reject) => {
    count++
    controller.signal.addEventListener('abort', () => reject(new Error('Cancelled')))
  }), true)
  const pending = queueDownloads.check()
  await queueDownloads.check()
  queueDownloads.cancel()
  await pending
  assert.equal(count, 1)
  assert.equal(state.downloadSchedule, undefined)
  assert.match(state.downloadReport, /cancelled/)
})
