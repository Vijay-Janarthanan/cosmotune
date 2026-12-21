'use strict'

// Only call from provider modules with a fixed HTTPS origin. No Luna method
// accepts a request URL, headers, redirect targets or authentication data.
const https = require('https')
const zlib = require('zlib')
const { StringDecoder } = require('string_decoder')
const { version } = require('./package.json')
const clean = value => typeof value === 'string' ? value.trim().slice(0, 240) : ''

// Node 12.21 predates the root in Gutenberg's certificate chain. Add
// SSL.com's public 2022 RSA root only for this host on legacy runtimes.
// Use normal chain and hostname verification. See https://www.ssl.com/repository/
function legacyTrust(address) {
  if (!address.startsWith('https://www.gutenberg.org/') || parseInt(process.versions.node, 10) >= 18) return {}
  const file = require('path').join(__dirname, 'sslcom-tls-rsa-root-2022.crt')
  const cert = require('fs').readFileSync(file, 'utf8')
  return { ca: require('tls').rootCertificates.concat(cert), rejectUnauthorized: true }
}

// Regional XMLTV files are much larger after inflation. Feed them to a
// streaming parser instead of retaining the entire guide on the TV.
function read(address, consumeGuide, timeoutMs = consumeGuide ? 17000 : 9000) {
  return new Promise((resolve, reject) => {
    const decoder = new StringDecoder('utf8')
    const max = consumeGuide ? 28 * 1024 * 1024 : 5 * 1024 * 1024
    const limit = consumeGuide ? 192 * 1024 * 1024 : max
    let bytes = 0
    let decoded = 0
    let body = ''
    let stream
    function fail(error) {
      clearTimeout(timer)
      if (stream) stream.destroy()
      request.destroy()
      reject(error)
    }
    const request = https.get(address, {
      ...legacyTrust(address),
      headers: { 'User-Agent': 'Cosmotune/' + version + ' (webOS TV; +https://cosmotune.shutterisland.in/)' },
    }, response => {
      response.on('error', fail)
      response.on('aborted', () => fail(new Error('Interrupted response')))
      if (response.statusCode !== 200) return fail(Object.assign(new Error('Catalogue unavailable'),
        { status: response.statusCode, retryAfter: response.headers['retry-after'] }))
      response.on('data', chunk => {
        bytes += chunk.length
        if (bytes > max) fail(new Error('Catalogue too large'))
      })
      stream = consumeGuide || response.headers['content-encoding'] === 'gzip'
        ? response.pipe(zlib.createGunzip()).on('error', fail) : response
      stream.on('data', chunk => {
        decoded += chunk.length
        if (decoded > limit) return fail(new Error('Catalogue too large'))
        const text = decoder.write(chunk)
        if (consumeGuide) {
          try { consumeGuide(text) } catch (error) { fail(error) }
        } else body += text
      })
      stream.on('end', () => {
        clearTimeout(timer)
        resolve(body + decoder.end())
      })
    })
    const timer = setTimeout(() => fail(Object.assign(new Error('Catalogue timed out'), { code: 'ETIMEDOUT' })), timeoutMs)
    request.on('error', fail)
  })
}

function secureUrl(value) {
  if (typeof value !== 'string' || value.length > 2048) return ''
  try {
    const url = new URL(value)
    const host = url.hostname
    if (url.protocol !== 'https:' || url.username || url.password ||
        !host.includes('.') || host.endsWith('.') || /\.(?:local|localhost|internal|lan|home|arpa)$/.test(host) ||
        /^(0|10|127|169\.254|192\.168|172\.(1[6-9]|2\d|3[01])|100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7])|198\.1[89]|2(2[4-9]|[3-5]\d))\./.test(host)) return ''
    return url.href
  } catch (_) {
    return ''
  }
}

// Only ever display decoded XML as text. Ignore nested markup and custom
// entities, which a provider does not need to supply titles or attribution.
function plain(text) {
  const entities = { quot: '"', amp: '&', apos: "'", lt: '<', gt: '>' }
  return clean(text).replace(/&(quot|amp|apos|lt|gt|#\d{1,7}|#x[\da-f]{1,6});/gi, (_, name) => {
    if (name[0] !== '#') return entities[name.toLowerCase()]
    const value = Number(name.slice(1).replace(/^x/i, '0x'))
    return value <= 0x10ffff ? String.fromCodePoint(value) : ''
  })
}

module.exports = { read, secureUrl, clean, plain }
