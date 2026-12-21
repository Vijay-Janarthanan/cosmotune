'use strict'
const assert = require('node:assert/strict')
const test = require('node:test')
const fs = require('node:fs')
const path = require('node:path')
const vm = require('node:vm')
const { uploads, subscriptions, channelId } = require('../service/discovery')
const channel = 'UCwmZiChSryoWQCZMIQezgTg'

test('A failed feed uses only the selected channel’s Videos grid, excluding mixes and unrelated cards', async () => {
  const tile = (id, type) => ({ richItemRenderer: { content: { lockupViewModel: {
    contentType: type, contentId: id, metadata: { lockupMetadataViewModel: { title: { content: 'Nature' } } },
  } } } })
  const data = {
    metadata: { channelMetadataRenderer: { externalId: channel, title: 'Earth' } },
    contents: { twoColumnBrowseResultsRenderer: { tabs: [{ tabRenderer: {
      selected: true, endpoint: { commandMetadata: { webCommandMetadata: { url: '/@earth/videos' } } },
      content: { richGridRenderer: { contents: [tile('aqz-KE-bpKQ', 'LOCKUP_CONTENT_TYPE_VIDEO'),
        tile('M7lc1UVf-VE', 'LOCKUP_CONTENT_TYPE_PLAYLIST')] } },
    } }] } },
  }
  const readPage = async url => {
    if (url.includes('/feeds/')) throw new Error('Service unavailable')
    assert.equal(url, 'https://www.youtube.com/channel/' + channel + '/videos')
    return '<script>var ytInitialData = ' + JSON.stringify(data) + ';</script>'
  }
  const results = await subscriptions([channel], readPage)
  assert.deepEqual(results.map(r => [r.id, r.channel, r.title]), [['aqz-KE-bpKQ', channel, 'Nature']])
  data.metadata.channelMetadataRenderer.externalId = 'another-channel'
  await assert.rejects(subscriptions([channel], readPage))
})

test('YouTube channels are captured by ID and uploads are scoped to their public feed', async () => {
  const endpoint = id => ({ runs: [{ navigationEndpoint: { browseEndpoint: { browseId: id } } }] })
  assert.equal(channelId(endpoint(channel)), channel)
  assert.equal(channelId(endpoint('https://example.org/')), '')
  const entry = '<entry><yt:videoId>aqz-KE-bpKQ</yt:videoId><yt:channelId>' + channel + '</yt:channelId>' +
    '<title>Waves &amp; currents</title><author><name>Earth</name></author><published>2026-01-02T00:00:00Z</published></entry>'
  const items = uploads('<feed xmlns:yt="test">' + entry + entry.replace(channel, 'other') + '</feed>', channel)
  assert.equal(items.length, 1)
  assert.equal(items[0].title, 'Waves & currents')
  assert.equal(items[0].subtitle, 'Earth')
  await assert.rejects(subscriptions(Array(7).fill(channel)))
  await assert.rejects(subscriptions(['file:///tmp']))
})

test('Video, Watch later and subscription shelves share a duplicate filter, Music follows its language', () => {
  const state = {}
  const src = fs.readFileSync(path.join(__dirname, '../app/discovery.js'), 'utf8')
  const api = vm.runInNewContext(src + '\ndiscoverVideo', { library: { state }, topics: { Music: { Jazz: 'global jazz' } } })
  const seen = new Set()
  const a = { kind: 'video', id: 'a' }
  const b = { kind: 'video', id: 'b' }
  assert.deepEqual(api.unique([a], seen), [a])
  assert.deepEqual(api.unique([a, b, b], seen), [b])
  assert.equal(api.musicQuery('Jazz'), 'global jazz')
  state.language = 'Tamil'
  assert.equal(api.musicQuery('Jazz'), 'Tamil Jazz music videos')
  state.language = 'Invalid'
  assert.equal(api.musicQuery('Jazz'), 'global jazz')
})
