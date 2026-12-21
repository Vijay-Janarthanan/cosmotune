'use strict'
const test = require('node:test')
const assert = require('node:assert/strict')
const { links, chapter, sites, page } = require('../service/novels')
const { text } = require('../service/books')

test('web novels only follow the selected public catalogue and book', () => {
  const book = links('novel-full', '', '<a href="/sky.html">Sky</a><a href="https://other.com/sky.html">Outside</a><a href="/sky.html">Duplicate</a>')
  assert.equal(book.length, 1)
  const list = links('novel-full', book[0].id, '<a href="/else/chapter-4.html">Different</a>' +
    '<a href="/sky/chapter-5.html">Five</a><a href="/sky/chapter-2.html">Two</a>')
  assert.deepEqual(list.map(c => c.title), ['Two', 'Five'])
  assert.equal(list[0].kind, 'book')
  assert.equal(list[0].provider, 'novel-full')
  assert.equal(chapter('novel-full', '<div id="chapter-content"><p>One &amp; two</p><script>discard()</script><p>Three.</p></div><aside>Other</aside>'),
    'One & two\n\nThree.')
})

test('TV does not accept arbitrary destinations, HTML pages or access prompts as chapters', async () => {
  for (const id of ['novel-full://example.org', 'novel-full:/../x', 'novel-full:/login', 'novel-full:/sky/chapter-1.html?x', 'novel-no:/sky/chapter-1.html']) {
    await assert.rejects(text({ id, offset: 0 }))
  }
  await assert.rejects(page('novel-full', '/login'))
  assert.throws(() => chapter('novel-full', '<main>Sign in</main>'))
})

test('opt-in webOS public directory to a real text chapter', { skip: !process.env.COSMOTUNE_NOVELS_LIVE }, async () => {
  const jobs = Object.keys(sites).map(async key => {
    const books = await page(key)
    const chapters = await page(key, books[0].id)
    const result = await text({ id: chapters[0].id, offset: 0 })
    assert.ok(result.chunk.length > 80)
    console.log(key, books.length, chapters.length, result.length)
  })
  const results = await Promise.allSettled(jobs)
  for (const [i, result] of results.entries()) {
    assert.equal(result.status, 'fulfilled', Object.keys(sites)[i] + ': ' + result.reason)
  }
})
