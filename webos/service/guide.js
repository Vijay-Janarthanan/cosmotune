'use strict'

const { read, plain } = require('./public')
const regions = ['in', 'gb', 'us', 'au', 'fr', 'de', 'ca', 'br']
const key = value => value.toLowerCase().replace(/[\s._-]/g, '').replace(/hd$/, '')
const attr = (tag, name) => (tag.match(new RegExp('\\b' + name + '="([^"]+)"')) || [])[1]
function xmlTime(value) {
  const match = /^(\d{4})(\d\d)(\d\d)(\d\d)(\d\d)(\d\d) ([+-])(\d\d)(\d\d)$/.exec(value)
  if (!match) return NaN
  const [, year, month, day, hour, minute, second, sign, h, m] = match
  return Date.UTC(year, month - 1, day, hour, minute, second) -
    (Number(h) * 60 + Number(m)) * (sign === '+' ? 60000 : -60000)
}

// epg.pw assigns its own numeric IDs. Use an unambiguous name from the
// same country only. Keep at most four upcoming broadcasts per station.
function indexGuide(channels, now) {
  const names = new Map()
  const wanted = new Set(channels.map(channel => key(channel.title)))
  const listings = new Map()
  let tail = ''
  function consume(chunk) {
    tail += chunk
    while (true) {
      // XMLTV records can span many lines, but only a single record needs
      // to be retained between chunks.
      const close = /<\/(?:channel|programme)>/.exec(tail)
      if (!close) break
      const stop = close.index + close[0].length
      const row = tail.slice(0, stop)
      tail = tail.slice(stop)
      if (close[0] === '</channel>') {
        const tag = /<channel [^>]+>/.exec(row)
        const id = tag && attr(tag[0], 'id')
        if (!id || !/^\d+$/.test(id)) continue
        for (const [, value] of row.matchAll(/<display-name\b[^>]*>([^<]+)</g)) {
          const name = key(plain(value))
          if (!wanted.has(name)) continue
          names.set(name, names.has(name) && names.get(name) !== id ? null : id)
          listings.set(id, [])
        }
      } else {
        const tag = /<programme [^>]+>/.exec(row)
        const slots = tag && listings.get(attr(tag[0], 'channel'))
        if (!slots) continue
        const end = xmlTime(attr(tag[0], 'stop'))
        const start = xmlTime(attr(tag[0], 'start'))
        if (!(end > now && end > start && start < now + 86400000)) continue
        const title = /<title\b[^>]*>([^<]+)</.exec(row)
        if (!title || slots.some(slot => slot.start === start)) continue
        slots.push({ title: plain(title[1]), start, end })
        slots.sort((a, b) => a.start - b.start)
        if (slots.length > 4) slots.pop()
      }
    }
    if (tail.length > 256 * 1024) throw new Error('Invalid XMLTV')
  }
  function rows() {
    const result = []
    for (const channel of channels) {
      const slots = listings.get(names.get(key(channel.title)))
      if (slots && slots.length) result.push({ ...channel, slots })
      if (result.length === 60) break
    }
    return result
  }
  return { consume, rows }
}

async function guide(region, channels) {
  if (!regions.includes(region)) throw new Error('Unknown region')
  const playlist = await read('https://iptv-org.github.io/iptv/countries/' + (region === 'gb' ? 'uk' : region) + '.m3u')
  const local = channels(playlist, 'live', '', 4000).filter(channel =>
    channel.id.toLowerCase().endsWith('.' + region) || region === 'gb' && channel.id.toLowerCase().endsWith('.uk'))
  const index = indexGuide(local, Date.now())
  await read('https://epg.pw/xmltv/epg_' + region.toUpperCase() + '.xml.gz', index.consume)
  return index.rows()
}

module.exports = { guide, indexGuide, xmlTime }
