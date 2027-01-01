'use strict'

// The TV only needs names, chapter references and plain text. These short identifiers
// have fixed origins and path grammars, including for saved chapters loaded after restart.
const { read, plain } = require('./public')
const full = {
  book: /^\/([\w-]{3,180})\.html$/,
  part: /^\/([\w-]{3,180})\/(?:chapter|prologue|epilogue|volume|vol-)[\w-]{0,180}\.html$/i,
  body: 'chapter-content',
}
const sites = {
  'novel-full': { ...full, host: 'novelfull.com' },
  'novel-novgo': { ...full, host: 'novgo.net' },
  'novel-chi': {
    host: 'chireads.com', book: /^\/category\/translatedtales\/([\w-]{2,180})\/$/,
    part: /^\/translatedtales\/([\w-]{2,180})\/[\w-]{1,180}\/\d{4}\/\d{2}\/\d{2}\/$/, body: 'read-txt',
  },
  'novel-hall': {
    host: 'www.novelhall.com', book: /^\/([\w-]{2,160}-\d+)\/$/,
    // The complete series index can take over 20 seconds. Leave room for the LG bridge response.
    indexTimeout: 25000,
    part: /^\/([\w-]{2,160}-\d+)\/\d{1,15}\.html$/, body: 'htmlContent',
  },
  'novel-wuxia': {
    host: 'wuxiaworld.site', book: /^\/novel\/([\w-]{2,180})\/?$/,
    part: /^\/novel\/([\w-]{2,180})\/chapter-[\w-]{1,180}\/?$/, body: 'content-rendered',
  },
}

function site(key) {
  if (typeof key !== 'string' || !Object.prototype.hasOwnProperty.call(sites, key)) throw new Error('Unknown source')
  return sites[key]
}

function links(key, id, html) {
  const spec = site(key)
  const book = id && spec.book.exec(id)
  if (id && !book) throw new Error('Invalid work')
  const base = 'https://' + spec.host
  const found = new Map()
  const anchors = /<a\b([^>]{0,2048})>([\s\S]{0,1800}?)<\/a>/gi
  let a
  while ((a = anchors.exec(html)) && found.size < (book ? 1200 : 80)) {
    const href = /\bhref=["']([^"']+)["']/i.exec(a[1])
    if (!href) continue
    let url
    try { url = new URL(href[1], base + (id || '/')) } catch (_) { continue }
    if (url.origin !== base || url.username || url.password || url.search) continue
    const path = url.pathname
    const match = (book ? spec.part : spec.book).exec(path)
    if (!match || (book && match[1] !== book[1]) || found.has(path)) continue
    const title = plain(a[2].replace(/<[^>]*>/g, ' ') || '').trim() || plain((/\btitle=["']([^"']+)/.exec(a[1]) || [])[1])
    if (!title || /^(home|next|prev(ious)?|more|read now|\d+)$/i.test(title) || /hent/i.test(title)) continue
    found.set(path, { id: book ? key + ':' + path : path, title, provider: key, kind: book ? 'book' : 'novel' })
  }
  const items = Array.from(found.values())
  if (book) {
    const number = entry => {
      const name = entry.id.slice(entry.id.lastIndexOf('/' + book[1] + '/') + book[1].length + 2)
      const n = /(?:chapter|chapitre)-?(\d+)/i.exec(name) || /^(\d+)\.html/.exec(name)
      return n ? Number(n[1]) : 0
    }
    items.sort((a, b) => number(a) - number(b))
  }
  return items
}

async function page(key, id = '', fetchPage = read) {
  const spec = site(key)
  if (typeof id !== 'string' || (id && !spec.book.test(id))) throw new Error('Invalid work')
  const timeout = id ? spec.indexTimeout : undefined
  const items = links(key, id, await fetchPage('https://' + spec.host + (id || '/'), null, timeout))
  if (!items.length) throw new Error('No public listings')
  return items
}

// Discard markup on the service side. The app only renders the resulting string with textContent.
function chapter(key, html) {
  const spec = site(key)
  const start = new RegExp('<div\\b[^>]*\\b(?:id|class)=["\'][^"\']*\\b' + spec.body + '\\b[^"\']*["\'][^>]*>', 'i').exec(html)
  if (!start) throw new Error('Chapter unavailable')
  const at = start.index + start[0].length
  const divs = /<\/?div\b[^>]*>/gi
  divs.lastIndex = at
  let depth = 1
  let end
  while ((end = divs.exec(html))) {
    depth += end[0][1] === '/' ? -1 : 1
    if (!depth) break
  }
  if (!end) throw new Error('Incomplete chapter')
  const body = html.slice(at, end.index)
    .replace(/<(script|style|nav|aside|form|noscript)\b[^>]*>[\s\S]*?<\/\1>/gi, '')
    .replace(/<\/p>|<br\s*\/?>/gi, '\n\n').replace(/<[^>]*>/g, '')
    .replace(/&nbsp;/gi, ' ').replace(/&(?:quot|amp|apos|lt|gt|#\d{1,7}|#x[\da-f]{1,6});/gi, entity => plain(entity))
    .replace(/[ \t]*\n[ \t]*/g, '\n').replace(/\n{3,}/g, '\n\n').trim()
  if (!body) throw new Error('No chapter text')
  return body
}

async function novelText(id) {
  const split = id.indexOf(':')
  const key = id.slice(0, split)
  const path = id.slice(split + 1)
  const spec = site(key)
  if (!spec.part.test(path)) throw new Error('Invalid chapter')
  return chapter(key, await read('https://' + spec.host + path))
}

module.exports = { sites, page, links, chapter, novelText }
