'use strict'

const { read, secureUrl, clean, plain } = require('./public')
const apple = 'https://itunes.apple.com/'
const validId = value => typeof value === 'string' && /^[1-9]\d{0,15}$/.test(value)

function audioItems(items, series) {
  const results = new Map()
  for (const row of items) {
    const id = String(series ? row.trackId : row.collectionId)
    const title = clean(series ? row.trackName : row.collectionName)
    if (!validId(id) || !title || results.has(id)) continue
    const image = secureUrl(row.artworkUrl600) || secureUrl(row.artworkUrl100)
    if (series) {
      const url = secureUrl(row.episodeUrl)
      if (row.kind !== 'podcast-episode' || String(row.collectionId) !== series ||
          row.episodeContentType !== 'audio' || !url) continue
      const minutes = Math.ceil(Number(row.trackTimeMillis) / 60000)
      const type = String(row.episodeType || '').trim().toLowerCase()
      const summary = plain(row.shortDescription || row.description).replace(/<[^>]*>/g, ' ').replace(/\s+/g, ' ').trim()
      results.set(id, {
        kind: 'episode', id, series, title, image, url, subtitle: clean(row.collectionName),
        ...(summary ? { summary } : {}),
        ...(['full', 'trailer', 'bonus'].includes(type) ? { episodeType: type } : {}),
        date: clean(row.releaseDate).slice(0, 10), duration: minutes > 0 ? minutes + ' min' : '',
      })
    } else if (row.kind === 'podcast') {
      results.set(id, { kind: 'podcast', id, title, subtitle: clean(row.artistName), image })
    }
  }
  return Array.from(results.values())
}

// Never fetch an arbitrary RSS URL. Use the publisher's full audio enclosure
// from an ID-based lookup, skipping previews and subscription-only episodes.
async function podcasts(query, id) {
  if (id !== undefined && !validId(id)) throw new Error('Invalid podcast ID')
  const address = id ? 'lookup?id=' + id + '&media=podcast&entity=podcastEpisode&limit=30'
    : 'search?term=' + encodeURIComponent(query || 'science') + '&media=podcast&entity=podcast&limit=24'
  return audioItems(JSON.parse(await read(apple + address)).results, id)
}

// Keep channel mappings aligned with PodioOnAir.kt. A P4 stream must
// resolve to its own regional station, even during national broadcasts.
const sweden = new Map(Object.entries({
  p1: 132, p2: 163, p3: 164, p4blek: 213, p4dala: 223, p4gotl: 205,
  p4gavl: 210, p4gbg: 212, p4hall: 220, p4jmtl: 200, p4jkpg: 203,
  p4kalm: 201, p4krist: 211, p4kron: 214, p4malm: 207, p4nbtn: 209,
  p4sju: 206, p4skbg: 208, p4sth: 701, p4sorm: 202, p4uppl: 218,
  p4vrml: 204, p4vest: 219, p4vast: 219, p4vbtn: 215, p4vnrl: 216,
  p4vstm: 217, p4oreb: 221, p4ostg: 222, p4sdtj: 5283, p4plus: 4951,
  sapmi: 224, sisu: 226, p2musik: 2562, dingata: 2576,
}))

function stationCode(address) {
  const url = new URL(address)
  const host = url.hostname
  const path = url.pathname
  if (host === 'stream-relay-geo.ntslive.net') return path === '/stream' ? 'nts1' : path === '/stream2' ? 'nts2' : ''
  let sr
  if (/^(?:live|edge)[12]\.sr\.se$/.test(host)) sr = /^\/([a-z0-9]+)-(?:flac|(?:mp3|aac)-\d{2,3})$/.exec(path)
  if (/^ljud[12]-cdn\.sr\.se$/.test(host)) sr = /^\/lc\/([a-z0-9]+)\.m3u8$/.exec(path)
  if (sr && sweden.has(sr[1])) return sr[1]
  if (host === 'sverigesradio.se' || host === 'www.sverigesradio.se') {
    const direct = /^\/topsy\/direkt\/(?:srapi\/)?(\d{1,5})(?:-hi|-lo)?\.(?:mp3|aac)$/.exec(path)
    if (direct) {
      for (const [key, channel] of sweden) if (Number(direct[1]) === channel) return key
    }
  }
  if (host === 'stream.live.vc.bbcmedia.co.uk' && path === '/bbc_world_service') return 'bbc_world_service'
  let code
  if (host === 'a.files.bbci.co.uk' && path.includes('/simulcast/')) code = /\/(bbc_[a-z0-9_]+)\.m3u8$/.exec(path)
  if (/^as-hls-(?:ww|uk)-live\.akamaized\.net$/.test(host)) code = /\/(bbc_[a-z0-9_]+)\.isml\//.exec(path)
  return code ? code[1] : ''
}

function radioListings(data, id) {
  const sr = sweden.get(id)
  const rows = []
  const srTime = value => Number((/^\/Date\((\d+)\)\/$/.exec(value) || [])[1])
  if (sr) {
    for (const show of data.schedule) {
      if (!show.channel || Number(show.channel.id) !== sr) continue
      rows.push({ title: clean(show.title), start: srTime(show.starttimeutc), end: srTime(show.endtimeutc) })
    }
  } else if (id === 'nts1' || id === 'nts2') {
    const station = data.results.find(entry => String(entry.channel_name) === id.slice(-1))
    if (!station) return []
    for (const show of [station.now, station.next, station.next2]) {
      if (show) rows.push({
        title: clean(show.broadcast_title), start: Date.parse(show.start_timestamp), end: Date.parse(show.end_timestamp),
      })
    }
  } else {
    for (const group of data.data) {
      if (group.id !== 'schedule_items') continue
      for (const show of group.data) {
        if (show.type !== 'broadcast_summary' || (show.service_id && show.service_id !== id)) continue
        rows.push({ title: clean(show.titles && show.titles.primary), start: Date.parse(show.start), end: Date.parse(show.end) })
      }
    }
  }
  const valid = rows.filter(row => row.title && row.end > row.start).sort((a, b) => a.start - b.start)
  return valid.filter((row, index) => !index || valid[index - 1].start !== row.start)
}

async function schedule(id) {
  const sr = sweden.get(id)
  let url
  if (sr) url = 'https://api.sr.se/api/v2/scheduledepisodes?channelid=' + sr + '&format=json&pagination=false'
  else if (id === 'nts1' || id === 'nts2') url = 'https://www.nts.live/api/v2/live'
  else if (typeof id === 'string' && /^bbc_[a-z0-9_]{2,64}$/.test(id)) url = 'https://rms.api.bbc.co.uk/v2/experience/inline/schedules/' + id
  else throw new Error('Unknown station')
  return radioListings(JSON.parse(await read(url)), id).filter(slot => slot.end > Date.now()).slice(0, 12)
}

module.exports = { podcasts, audioItems, schedule, stationCode, radioListings }
