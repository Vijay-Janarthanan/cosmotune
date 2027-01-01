'use strict'

// Explicit live smoke test. Only use the app's metadata APIs. Do not dereference covers, files or enclosures.
const { browse } = require('../service/catalogue')
const assert = require('node:assert/strict')

async function check(params) {
  try {
    const rows = await browse(params)
    assert.ok(rows.length, 'No matching metadata')
    assert.ok(rows.every(row => row.title && (params.kind === 'schedule' ? row.start < row.end : row.kind === params.kind && row.id)))
    if (params.kind === 'episode') assert.ok(rows.every(row => row.series === params.id && row.url.startsWith('https://')))
    console.log(params.kind, rows.length, rows[0].title.slice(0, 80), params.kind === 'episode' ? rows.filter(row => row.episodeType).length + ' typed' : '')
    return rows
  } catch (error) {
    process.exitCode = 1
    console.error(params.kind, error.code || error.status || '', error.message.slice(0, 100))
    return []
  }
}

async function podcast() {
  const rows = await check({ kind: 'podcast', query: 'Science Friday' })
  const show = rows.find(row => row.title === 'Science Friday')
  if (show) await check({ kind: 'episode', id: show.id })
  else if (rows.length) { console.error('Science Friday not found'); process.exitCode = 1 }
}

Promise.all([podcast(), check({ kind: 'book', query: 'Pride and Prejudice' }), check({ kind: 'manga' }),
  check({ kind: 'schedule', id: 'p1' })])
