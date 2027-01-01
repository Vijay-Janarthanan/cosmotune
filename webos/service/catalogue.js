'use strict'

const { read, secureUrl, clean } = require('./public')
const { watch, files, manga } = require('./archive')
const { podcasts, schedule, stationCode } = require('./audio')
const { guide } = require('./guide')
const { books } = require('./books')
const { subscriptions, channelId, youtubeData } = require('./discovery')
const videoId = /^[a-zA-Z0-9_-]{11}$/
const categories = ['news', 'movies', 'music', 'sports', 'documentary', 'kids', 'entertainment', 'general']

function linkedVideo(query) {
  if (query.startsWith('id:') && videoId.test(query.slice(3))) return query.slice(3)
  try {
    const url = new URL(query.includes('://') ? query : 'https://' + query)
    const path = url.pathname.split('/')
    let id
    if (url.hostname === 'youtu.be') id = path[1]
    if (/^(?:(?:www|m|music)\.)?youtube\.com$/.test(url.hostname)) {
      if (path[1] === 'watch') id = url.searchParams.get('v')
      if (['shorts', 'embed', 'live'].includes(path[1])) id = path[2]
    }
    return videoId.test(id) ? id : ''
  } catch (_) {
    return ''
  }
}

function video(id, title, subtitle, duration) {
  return {
    kind: 'video', id, title, subtitle: subtitle || 'YouTube', duration,
    image: 'https://i.ytimg.com/vi/' + id + '/hqdefault.jpg',
  }
}

function text(node) {
  if (!node) return ''
  if (Array.isArray(node.runs)) return clean(node.runs.map(run => run.text).join(''))
  return clean(node.simpleText)
}

function videos(html) {
  const data = youtubeData(html)
  const results = new Map()
  function visit(node) {
    if (!node || typeof node !== 'object' || results.size >= 32) return
    const item = node.videoRenderer
    if (!item) {
      Object.values(node).forEach(visit)
      return
    }
    const id = item.videoId
    const title = text(item.title)
    if (!title || !videoId.test(id) || results.has(id) || item.upcomingEventData) return
    const ended = item.isPostLiveDvr || item.liveBroadcastDetails?.endTimestamp
    const live = !ended && (item.badges || []).some(badge =>
      badge.metadataBadgeRenderer && badge.metadataBadgeRenderer.style === 'BADGE_STYLE_TYPE_LIVE_NOW')
    const byline = item.ownerText || item.shortBylineText
    const card = video(id, title, text(byline), live ? 'LIVE' : text(item.lengthText))
    if (item.navigationEndpoint?.reelWatchEndpoint || (item.thumbnailOverlays || []).some(overlay =>
      overlay.thumbnailOverlayTimeStatusRenderer?.style === 'SHORTS')) card.short = true
    const owner = channelId(byline)
    if (owner) card.channel = owner
    results.set(id, card)
  }
  visit(data.contents)
  return Array.from(results.values())
}

async function youtube(query) {
  const id = linkedVideo(query)
  if (!id) return videos(await read('https://www.youtube.com/results?search_query=' + encodeURIComponent(query)))
  try {
    const info = JSON.parse(await read('https://www.youtube.com/oembed?format=json&url=https://www.youtube.com/watch?v=' + id))
    return [video(id, clean(info.title), clean(info.author_name), '')]
  } catch (_) {
    // A valid shared URL can still be checked by the player when oEmbed is unavailable.
    return [video(id, 'YouTube · ' + id, 'YouTube', '')]
  }
}

function channels(playlist, category, query, limit = 72) {
  if (!playlist.startsWith('#EXTM3U')) throw new Error('Invalid channel list')
  const results = new Map()
  const lines = playlist.split(/\r?\n/)
  for (let i = 0; i < lines.length && results.size < limit; i++) {
    const line = lines[i]
    if (!line.startsWith('#EXTINF:') || /\[(?:Geo-blocked|Not 24\/7)\]/i.test(line)) continue
    const id = /tvg-id="([^"@]+)/.exec(line)
    const logo = /tvg-logo="([^"]+)"/.exec(line)
    const url = secureUrl(lines[i + 1])
    const title = clean(line.slice(line.indexOf(',') + 1).replace(/\s+\(\d+p\)$/, ''))
    if (!id || !title || !url || !/\.m3u8(?:\?|$)/i.test(url) || results.has(id[1])) continue
    if (!title.toLowerCase().includes(query.toLowerCase())) continue
    const country = id[1].split('.').pop().toUpperCase()
    const group = category[0].toUpperCase() + category.slice(1)
    results.set(id[1], { kind: 'live', id: id[1], title, subtitle: group + ' · ' + country, url, image: logo ? secureUrl(logo[1]) : '' })
  }
  return Array.from(results.values())
}

function stations(list) {
  const results = new Map()
  for (const item of list) {
    const url = secureUrl(item.url_resolved) || secureUrl(item.url)
    const id = clean(item.stationuuid)
    const title = clean(item.name)
    if (!url || !title || !/^[\w-]{1,64}$/.test(id) || results.has(id) || item.lastcheckok === 0) continue
    const subtitle = [clean(item.country), clean(item.codec)].filter(Boolean).join(' · ')
    const itemData = { kind: 'radio', id, title, subtitle, url, image: secureUrl(item.favicon) }
    const code = stationCode(url)
    if (code) itemData.station = code
    results.set(id, itemData)
    if (results.size >= 48) break
  }
  return Array.from(results.values())
}

async function browse({ kind, query, category, id, bookPage, bookSource }) {
  const term = clean(query)
  if (kind === 'video' && id) return subscriptions(id)
  if (kind === 'watch') return watch(category, term)
  if (kind === 'files') return files(id)
  if (kind === 'podcast') return podcasts(term)
  if (kind === 'episode' && id) return podcasts('', id)
  if (kind === 'schedule') return schedule(id)
  if (kind === 'book') return books(term, bookPage, bookSource)
  if (typeof kind === 'string' && kind.startsWith('novel-')) return require('./novels').page(kind, id)
  if (kind === 'manga') return manga(term)
  if (kind === 'guide') return guide(category, channels)
  if (kind === 'video' && term) return youtube(term)
  if (kind === 'live' && categories.includes(category)) {
    const list = await read('https://iptv-org.github.io/iptv/categories/' + category + '.m3u')
    return channels(list, category, term)
  }
  if (kind === 'radio') {
    const path = '/json/stations/search?hidebroken=true&order=clickcount&reverse=true&limit=100' +
      (term ? '&name=' + encodeURIComponent(term) : '')
    for (const mirror of ['de1', 'de2']) {
      try {
        return stations(JSON.parse(await read('https://' + mirror + '.api.radio-browser.info' + path)))
      } catch (_) {
        // Public directory mirrors have independent availability.
      }
    }
  }
  throw new Error('Source unavailable')
}

module.exports = { browse, linkedVideo, videos, channels, stations, secureUrl }
