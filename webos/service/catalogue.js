'use strict'

// This service only reads metadata at the fixed public sources below. Streams are
// opened by the TV's own media element or the visible YouTube IFrame player.
const https = require('https')
const { version } = require('./package.json')
const videoId = /^[a-zA-Z0-9_-]{11}$/
const categories = ['news', 'movies', 'music', 'sports', 'documentary', 'kids', 'entertainment', 'general']
const clean = value => typeof value === 'string' ? value.trim().slice(0, 240) : ''

function read(address) {
  return new Promise((resolve, reject) => {
    const request = https.get(address, {
      headers: { 'User-Agent': 'Cosmotune/' + version + ' (webOS TV; +https://cosmotune.shutterisland.in/)' },
    }, response => {
      if (response.statusCode !== 200) {
        response.destroy()
        reject(new Error('Catalogue unavailable'))
        return
      }
      const buffers = []
      let bytes = 0
      response.on('data', chunk => {
        bytes += chunk.length
        if (bytes > 5 * 1024 * 1024) response.destroy(new Error('Catalogue too large'))
        else buffers.push(chunk)
      })
      response.on('error', reject)
      response.on('aborted', () => reject(new Error('Interrupted response')))
      response.on('end', () => resolve(Buffer.concat(buffers).toString('utf8')))
    })
    const timeout = setTimeout(() => request.destroy(new Error('Catalogue timed out')), 9000)
    request.on('error', reject)
    request.on('close', () => clearTimeout(timeout))
  })
}

function secureUrl(value) {
  try {
    const url = new URL(value)
    const host = url.hostname
    if (url.protocol !== 'https:' || url.username || url.password || value.length > 2048 ||
        !host.includes('.') || host.endsWith('.local') || host.endsWith('.localhost') ||
        /^(0|10|127|169\.254|192\.168|172\.(1[6-9]|2\d|3[01]))\./.test(host)) return ''
    return url.href
  } catch (_) {
    return ''
  }
}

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
  const marker = /(?:var\s+ytInitialData|window\["ytInitialData"\])\s*=\s*/.exec(html)
  if (!marker) throw new Error('Missing YouTube page data')
  const start = marker.index + marker[0].length
  const end = html.indexOf('</script>', start)
  const data = JSON.parse(html.slice(start, html.lastIndexOf('}', end) + 1))
  if (!data.contents) throw new Error('No public catalogue')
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
    const live = (item.badges || []).some(badge =>
      badge.metadataBadgeRenderer && badge.metadataBadgeRenderer.style === 'BADGE_STYLE_TYPE_LIVE_NOW')
    results.set(id, video(id, title, text(item.ownerText || item.shortBylineText), live ? 'LIVE' : text(item.lengthText)))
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

function channels(playlist, category, query) {
  if (!playlist.startsWith('#EXTM3U')) throw new Error('Invalid channel list')
  const results = new Map()
  const lines = playlist.split(/\r?\n/)
  for (let i = 0; i < lines.length && results.size < 72; i++) {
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
    results.set(id, { kind: 'radio', id, title, subtitle, url, image: secureUrl(item.favicon) })
    if (results.size >= 48) break
  }
  return Array.from(results.values())
}

async function browse({ kind, query, category }) {
  const term = clean(query)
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
