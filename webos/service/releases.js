'use strict'

const { read } = require('./public')
const { version } = require('./package.json')
const repo = 'Vijay-Janarthanan/cosmotune'
const packageName = 'Cosmotune-webOS.ipk'

function highlights(notes) {
  if (typeof notes !== 'string') return []
  const lines = notes.slice(0, 20000).split(/\r?\n/)
  const start = lines.findIndex(line => /^#{1,4}\s+Highlights\s*$/i.test(line))
  const items = []
  for (const line of lines.slice(start + 1)) {
    if (/^#/.test(line)) {
      if (start >= 0 || items.length) break
      continue
    }
    const clean = line.replace(/<!--.*?-->/g, '').replace(/\[([^\]]+)\]\([^)]+\)/g, '$1')
      .replace(/^\s*[-*+]\s+/, '').replace(/[*_`]/g, '').trim()
    if (!clean) continue
    items.push(clean.length <= 140 ? clean : clean.slice(0, 139).replace(/\s+\S*$/, '') + '…')
    if (items.length === 4) break
  }
  return items
}

function releaseInfo(release, installed) {
  const stable = /^\d{1,6}\.\d{1,6}\.\d{1,6}$/
  if (!release || release.draft || release.prerelease || typeof release.tag_name !== 'string') throw new Error('Invalid release')
  const latest = release.tag_name.replace(/^v/, '')
  if (!stable.test(latest) || !stable.test(installed)) throw new Error('Invalid version')
  const a = latest.split('.').map(Number)
  const b = installed.split('.').map(Number)
  const difference = a[0] - b[0] || a[1] - b[1] || a[2] - b[2]
  const base = 'https://github.com/' + repo + '/releases/'
  const url = base + 'download/' + release.tag_name + '/' + packageName
  const packaged = Array.isArray(release.assets) && release.assets.some(asset =>
    asset && asset.name === packageName && asset.browser_download_url === url)
  return {
    installed, latest, newer: difference > 0, packaged,
    page: base + 'tag/' + release.tag_name, highlights: highlights(release.body),
  }
}

// This action has no user-supplied URL, tag, headers or install operation.
async function checkRelease() {
  const response = await read('https://api.github.com/repos/' + repo + '/releases/latest')
  return releaseInfo(JSON.parse(response), version)
}

module.exports = { checkRelease, releaseInfo }
