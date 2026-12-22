'use strict'

const { read, clean } = require('./public')
const base = 'https://archive.org'
const validId = id => typeof id === 'string' && /^[a-zA-Z0-9][a-zA-Z0-9._-]{0,99}$/.test(id)
const films = ['feature_films', 'silent_films', 'film_noir', 'SciFi_Horror', 'classic_cartoons']
const collections = [...films, 'classic_tv']
const excluded = /\b(?:sex|sexy|sexual|sexploitation|nude|nudist|nudity|naked|erotic|erotica|porn\w*|xxx|stripper|striptease|burlesque|adult|stag film)\b/i

// Slow searches need time to finish. Keep the original attempt and retry inside one Luna deadline.
async function archiveRead(address, load = read) {
  const deadline = Date.now() + 26500
  try { return await load(address, null, 21000) } catch (error) {
    if (error.retryAfter || (![502, 503, 504].includes(error.status) &&
      !['ETIMEDOUT', 'ECONNRESET', 'EAI_AGAIN'].includes(error.code))) throw error
    await new Promise(resolve => setTimeout(resolve, 300))
    const remaining = deadline - Date.now()
    if (remaining < 1000) throw error
    return load(address, null, remaining)
  }
}

async function search(filter, order, query) {
  const term = query.replace(/["\\\x00-\x1f]/g, ' ').trim()
  if (term) filter += ' AND title:"' + term + '"'
  const address = base + '/advancedsearch.php?q=' + encodeURIComponent(filter) +
    '&fl[]=identifier&fl[]=title&fl[]=year&fl[]=collection&fl[]=subject&fl[]=imagecount&fl[]=volume' +
    '&rows=40&output=json&sort[]=' + order
  return JSON.parse(await archiveRead(address)).response.docs
}

function visible(item) {
  return validId(item.identifier) && clean(item.title) &&
    !excluded.test([item.title, item.subject, item.collection].join(' '))
}

async function watch(category, query) {
  if (!collections.includes(category)) throw new Error('Unknown collection')
  const series = category === 'classic_tv'
  const filter = 'mediatype:movies AND collection:' + category +
    ' AND format:"h.264" AND NOT collection:(adultcdroms OR sexploitation OR erotica OR stag_films)'
  const data = await search(filter, 'downloads+desc', query)
  return data.filter(visible).slice(0, 24).map(doc => ({
    id: doc.identifier, kind: 'movie', title: clean(doc.title),
    subtitle: [series ? 'Classic TV' : 'Film', Number(doc.year) || '', 'Internet Archive'].filter(Boolean).join(' · '),
    image: base + '/services/img/' + doc.identifier,
  }))
}

function sources(meta, id) {
  const item = meta.metadata
  if (!item || item.identifier !== id || item.mediatype !== 'movies' || item['access-restricted-item'] ||
      !visible(item) || !collections.some(key => [].concat(item.collection).includes(key))) return []
  // Keep one preferred MP4 per original. Multi-episode uploads can contain
  // several encodes of each episode and thumbnails named like video files.
  const versions = new Map()
  const ordered = meta.files.filter(f => !f.private && f.source !== 'metadata' && !/thumb/i.test(f.format) &&
    typeof f.name === 'string' && f.name.length <= 300 && /\.mp4$/i.test(f.name) &&
    !f.name.split('/').some(part => !part || part === '.' || part === '..' || part.includes('\\')))
    .sort((a, b) => Number(b.format === 'h.264') - Number(a.format === 'h.264') || Number(b.height) - Number(a.height))
  for (const file of ordered) {
    const key = file.original || file.name
    if (versions.has(key)) continue
    versions.set(key, {
      name: clean(file.name), url: base + '/download/' + id + '/' + file.name.split('/').map(encodeURIComponent).join('/'),
      height: Number(file.height) || 0, size: Number(file.size) || 0, codec: file.format === 'h.264' ? 'H.264' : '',
    })
    if (versions.size >= 60) break
  }
  return Array.from(versions.values()).sort((a, b) => a.name.localeCompare(b.name))
}

async function files(id) {
  if (!validId(id)) throw new Error('Invalid item')
  return sources(JSON.parse(await archiveRead(base + '/metadata/' + id)), id)
}

async function manga(query) {
  const data = await search('mediatype:texts AND collection:japaneserarebooks AND title:manga AND year:[1600 TO 1929]',
    'identifier+asc', query)
  return data.filter(doc => visible(doc) && Number.isInteger(doc.imagecount) && doc.imagecount > 0 && doc.imagecount <= 1000)
    .map(doc => ({
      id: doc.identifier, kind: 'manga', title: clean(doc.title.split(' : ')[0]) + (doc.volume ? ' · Vol. ' + clean(String(doc.volume)) : ''),
      subtitle: Number(doc.year) + ' · ' + doc.imagecount + ' scans', pages: doc.imagecount, image: base + '/services/img/' + doc.identifier,
    }))
}

module.exports = { watch, files, sources, manga, archiveRead }
