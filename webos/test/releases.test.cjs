'use strict'

const test = require('node:test')
const assert = require('node:assert/strict')
const { releaseInfo } = require('../service/releases')

const base = 'https://github.com/Vijay-Janarthanan/cosmotune/releases/'
const name = 'Cosmotune-webOS.ipk'
const asset = { name, browser_download_url: base + 'download/v1.10.0/' + name }
const release = {
  tag_name: 'v1.10.0', assets: [asset],
  body: '# Cosmotune\nIntro\n## Highlights\n\n- <!-- icon: playback --> **Music** — Listen.\n- [Read](https://example.org)\n## Notes\nExtra',
}

test('LG manual update comparison uses stable numeric versions and only the official IPK for that tag', () => {
  const info = releaseInfo(release, '1.9.12')
  assert.equal(info.newer, true)
  assert.equal(info.latest, '1.10.0')
  assert.equal(info.packaged, true)
  assert.equal(info.page, base + 'tag/v1.10.0')
  assert.deepEqual(info.highlights, ['Music — Listen.', 'Read'])
  assert.equal(releaseInfo(release, '1.10.0').newer, false)
  assert.equal(releaseInfo(release, '2.0.0').newer, false)
  assert.equal(releaseInfo({ ...release, assets: [] }, '1.0.0').packaged, false)
  for (const url of [base + 'download/v1.0.0/' + name, 'https://example.org/' + name]) {
    const assets = [{ name, browser_download_url: url }]
    assert.equal(releaseInfo({ ...release, assets }, '1.0.0').packaged, false)
  }
})

test('LG update notes are bounded and drafts, prereleases and malformed tags are rejected', () => {
  for (const change of [{ draft: true }, { prerelease: true }, { tag_name: 'v1.2.3-beta' }, { tag_name: '../1.2.3' }]) {
    assert.throws(() => releaseInfo({ ...release, ...change }, '1.0.0'))
  }
  const lines = releaseInfo({ ...release, body: ('- ' + 'long '.repeat(100) + '\n').repeat(10) }, '1.0.0').highlights
  assert.equal(lines.length, 4)
  assert.ok(lines.every(line => line.length <= 140))
  assert.deepEqual(releaseInfo({ ...release, body: null }, '1.0.0').highlights, [])
})
