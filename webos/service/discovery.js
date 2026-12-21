'use strict'

const { read, clean } = require('./public')
const channel = /^UC[\w-]{22}$/

function channelId(byline) {
  const run = byline && byline.runs && byline.runs[0]
  const endpoint = run && run.navigationEndpoint && run.navigationEndpoint.browseEndpoint
  return endpoint && channel.test(endpoint.browseId) ? endpoint.browseId : ''
}

function uploads(xml, id) {
  if (!channel.test(id) || !xml.includes('<feed ')) throw new Error('Invalid channel')
  const field = (text, tag) => {
    const match = text.match(new RegExp('<' + tag + '>([^<]*)</' + tag + '>'))
    if (!match) return ''
    return clean(match[1].replace(/&quot;/g, '"').replace(/&apos;|&#39;/g, "'").replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&amp;/g, '&'))
  }
  const list = []
  for (const entry of xml.split('<entry>').slice(1, 16)) {
    const key = field(entry, 'yt:videoId')
    const title = field(entry, 'title')
    if (!/^[\w-]{11}$/.test(key) || field(entry, 'yt:channelId') !== id || !title) continue
    list.push({ kind: 'video', id: key, title, subtitle: field(entry, 'name'), channel: id,
      published: Date.parse(field(entry, 'published')) || 0, duration: '',
      image: 'https://i.ytimg.com/vi/' + key + '/hqdefault.jpg' })
  }
  return list
}

function youtubeData(html) {
  const marker = /(?:var\s+ytInitialData|window\["ytInitialData"\])\s*=\s*/.exec(html)
  if (!marker) throw new Error('Missing YouTube page data')
  const start = marker.index + marker[0].length
  const end = html.indexOf('</script>', start)
  const data = JSON.parse(html.slice(start, html.lastIndexOf('}', end) + 1))
  if (!data.contents) throw new Error('No public catalogue')
  return data
}

function channelVideos(html, id) {
  const data = youtubeData(html)
  const owner = data.metadata && data.metadata.channelMetadataRenderer
  if (!owner || owner.externalId !== id) throw new Error('Channel mismatch')
  const browser = data.contents.twoColumnBrowseResultsRenderer
  const selected = browser && browser.tabs.map(t => t.tabRenderer).find(t => t && t.selected)
  const endpoint = selected && selected.endpoint && selected.endpoint.commandMetadata
  const page = endpoint && endpoint.webCommandMetadata
  const grid = selected && selected.content && selected.content.richGridRenderer
  if (!grid || !page || !/\/videos\/?$/.test(page.url)) throw new Error('Uploads unavailable')
  const items = []
  for (const row of grid.contents) {
    const content = row.richItemRenderer && row.richItemRenderer.content
    const card = content && content.lockupViewModel
    if (!card || card.contentType !== 'LOCKUP_CONTENT_TYPE_VIDEO' || !/^[\w-]{11}$/.test(card.contentId)) continue
    const meta = card.metadata && card.metadata.lockupMetadataViewModel
    const title = meta && meta.title && clean(meta.title.content)
    if (!title) continue
    items.push({ kind: 'video', id: card.contentId, title, subtitle: clean(owner.title), channel: id,
      duration: '', published: 0, image: 'https://i.ytimg.com/vi/' + card.contentId + '/hqdefault.jpg' })
    if (items.length === 15) break
  }
  if (!items.length) throw new Error('No channel uploads')
  return items
}

async function subscriptions(ids, fetchPage = read) {
  if (!Array.isArray(ids) || !ids.length || ids.length > 6 || !ids.every(id => typeof id === 'string' && channel.test(id))) {
    throw new Error('Select up to six public channels')
  }
  const replies = await Promise.allSettled([...new Set(ids)].map(async id => {
    try { return uploads(await fetchPage('https://www.youtube.com/feeds/videos.xml?channel_id=' + id), id) }
    catch (_) { return channelVideos(await fetchPage('https://www.youtube.com/channel/' + id + '/videos'), id) }
  }))
  const items = replies.filter(r => r.status === 'fulfilled').reduce((list, r) => list.concat(r.value), [])
  if (!items.length && replies.some(r => r.status === 'rejected')) throw new Error('Channels unavailable')
  return items.sort((a, b) => b.published - a.published).slice(0, 32)
}

module.exports = { subscriptions, uploads, channelId, youtubeData }
