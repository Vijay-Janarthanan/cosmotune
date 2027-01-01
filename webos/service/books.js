'use strict'

const { read, plain } = require('./public')
const gutenberg = 'https://www.gutenberg.org'

function publications(xml, query) {
  if (!xml.includes('<feed ')) throw new Error('Invalid OPDS feed')
  const matches = workSearch(query)
  const items = []
  for (const entry of xml.split('<entry>').slice(1, 26)) {
    const id = /<id>https?:\/\/www\.gutenberg\.org\/ebooks\/([1-9]\d{0,6})\.opds<\/id>/.exec(entry)
    const title = /<title>([^<]+)<\/title>/.exec(entry)
    const author = /<content[^>]*>([^<]+)<\/content>/.exec(entry)
    if (!id || !title) continue
    const name = plain(title[1])
    const credit = author ? plain(author[1]) : ''
    if (matches(name, [credit])) items.push({
      kind: 'book', id: id[1], title: name, subtitle: credit || 'Project Gutenberg',
      image: gutenberg + '/cache/epub/' + id[1] + '/pg' + id[1] + '.cover.medium.jpg',
    })
  }
  return items
}

// webOS reads plain text. An EPUB-only or catalogue-only record cannot open in this reader.
function fullTextBooks(body, query) {
  const index = JSON.parse(body)
  if (!index || !Array.isArray(index.results)) throw new Error('Invalid book index')
  const matches = workSearch(query)
  const rows = new Map()
  for (const book of index.results.slice(0, 32)) {
    if (!book || book.copyright !== false || book.media_type !== 'Text' || !Number.isSafeInteger(book.id) ||
        book.id < 1 || book.id > 9999999 || !plain(book.title) || /\b(sample|preview|excerpt)\b/i.test(book.title)) continue
    const id = String(book.id)
    const files = Object.entries(book.formats || {})
    if (!files.some(([mime, link]) => /^text\/plain(;|$)/.test(mime) &&
      (link === gutenberg + '/ebooks/' + id + '.txt.utf-8' || link === gutenberg + '/cache/epub/' + id + '/pg' + id + '.txt'))) continue
    const authors = Array.isArray(book.authors) ? book.authors.map(author => plain(author && author.name)).filter(Boolean) : []
    const title = plain(book.title)
    if (!matches(title, authors)) continue
    rows.set(id, { kind: 'book', id, title, subtitle: authors.join(', ') || 'Project Gutenberg',
      image: gutenberg + '/cache/epub/' + id + '/pg' + id + '.cover.medium.jpg' })
  }
  const items = [...rows.values()]
  if (items.length && index.next) items[0].moreBooks = 'index'
  return items
}

// Match one title or one person before joining display credits. OPDS can pack
// multiple "Surname, First" pairs and dates into a single string.
function workSearch(query) {
  if (!query || !query.trim()) return () => true
  const words = text => text.normalize('NFC').toLowerCase().match(/[\p{L}\p{M}\p{N}]+/gu) || []
  const terms = words(query)
  const matches = tokens => terms.length > 0 && terms.every(word => tokens.includes(word))
  function matchesCredit(credit) {
    const parts = credit.split(',').map(words).filter(tokens => tokens.some(word => /\p{L}/u.test(word)))
    if (parts.some(matches)) return true
    for (let i = 0; i + 1 < parts.length; i += 2) {
      const a = parts[i], b = parts[i + 1]
      if ((a.length === 1 || b.length === 1) && matches(a.concat(b))) return true
    }
    return false
  }
  return (title, authors) => matches(words(title)) ||
    authors.some(author => author.split(/[;|&/\n]|\s+and\s+/i).some(matchesCredit))
}

async function books(query, page = 1, source, get = read) {
  if (!Number.isSafeInteger(page) || page < 1 || page > 1000) throw new Error('Invalid book page')
  if (source !== 'opds') {
    const params = new URLSearchParams()
    if (page > 1) params.set('page', String(page))
    if (query) params.set('search', query)
    try {
      return fullTextBooks(await get('https://gutendex.com/books/' + (params.toString() ? '?' + params : ''), null, 6000), query)
    } catch (err) {
      // Never change sort order during a paged visit.
      if (page !== 1) throw err
    }
  }
  const url = gutenberg + '/ebooks/search.opds/?sort_order=downloads&start_index=' + ((page - 1) * 25 + 1)
  const xml = await get(url + (query ? '&query=' + encodeURIComponent(query) : ''))
  const items = publications(xml, query)
  if (items.length && /<link\b[^>]*\brel=["']next["']/.test(xml)) items[0].moreBooks = 'opds'
  return items
}

// Retain at most one edition for sequential Luna requests. Chunks keep a
// multi-megabyte novel off the bus as a single JSON response.
let edition
async function text({ id, offset }) {
  if (typeof id !== 'string' || id.length > 450 || !Number.isSafeInteger(offset) || offset < 0) {
    throw new Error('Invalid page')
  }
  if (id.startsWith('novel-')) {
    if (!edition || id !== edition.id) edition = { id, body: await require('./novels').novelText(id) }
  } else if (!/^[1-9]\d{0,6}$/.test(id)) throw new Error('Invalid edition')
  else if (!edition || id !== edition.id) {
    const body = await read(gutenberg + '/cache/epub/' + id + '/pg' + id + '.txt')
    if (!/Project Gutenberg/i.test(body.slice(0, 1000))) throw new Error('No text edition')
    edition = { id, body: body.replace(/\r\n?/g, '\n') }
  }
  const length = edition.body.length
  if (offset >= length) throw new Error('Invalid offset')
  return { chunk: edition.body.slice(offset, offset + 24000), length }
}

module.exports = { books, publications, text, fullTextBooks }
