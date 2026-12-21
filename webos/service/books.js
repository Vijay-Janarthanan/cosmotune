'use strict'

const { read, plain } = require('./public')
const gutenberg = 'https://www.gutenberg.org'

function publications(xml) {
  if (!xml.includes('<feed ')) throw new Error('Invalid OPDS feed')
  const items = []
  for (const entry of xml.split('<entry>').slice(1, 26)) {
    const id = /<id>https?:\/\/www\.gutenberg\.org\/ebooks\/([1-9]\d{0,6})\.opds<\/id>/.exec(entry)
    const title = /<title>([^<]+)<\/title>/.exec(entry)
    const author = /<content[^>]*>([^<]+)<\/content>/.exec(entry)
    if (id && title) items.push({
      kind: 'book', id: id[1], title: plain(title[1]), subtitle: author ? plain(author[1]) : 'Project Gutenberg',
      image: gutenberg + '/cache/epub/' + id[1] + '/pg' + id[1] + '.cover.medium.jpg',
    })
  }
  return items
}

async function books(query) {
  const url = gutenberg + '/ebooks/search.opds/?sort_order=downloads&start_index=1'
  return publications(await read(url + (query ? '&query=' + encodeURIComponent(query) : '')))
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

module.exports = { books, publications, text }
