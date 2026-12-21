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

async function subscriptions(ids) {
  if (!Array.isArray(ids) || !ids.length || ids.length > 6 || !ids.every(id => typeof id === 'string' && channel.test(id))) {
    throw new Error('Select up to six public channels')
  }
  const replies = await Promise.allSettled([...new Set(ids)].map(async id =>
    uploads(await read('https://www.youtube.com/feeds/videos.xml?channel_id=' + id), id)))
  const items = replies.filter(r => r.status === 'fulfilled').reduce((list, r) => list.concat(r.value), [])
  if (!items.length && replies.some(r => r.status === 'rejected')) throw new Error('Channels unavailable')
  return items.sort((a, b) => b.published - a.published).slice(0, 32)
}

module.exports = { subscriptions, uploads, channelId }
