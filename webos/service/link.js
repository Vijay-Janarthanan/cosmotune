'use strict'

// The phone is the account holder. A sync transfers public video IDs, text and
// progress only. No cookies, account tokens, files or arbitrary playback URLs.
const crypto = require('crypto')
const http = require('http')
const os = require('os')
const ip = require('net').isIPv4
const PRIVATE = /^(?:10\.|192\.168\.|172\.(?:1[6-9]|2\d|3[01])\.)/
const local = host => ip(host) && PRIVATE.test(host)
const encode = bytes => bytes.toString('base64').replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')
const clean = (x, max) => typeof x === 'string' ? x.replace(/[\x00-\x1f\x7f]/g, ' ').trim().slice(0, max) : ''
const seconds = x => Number.isSafeInteger(x) && x > 0 && x <= 604800 ? x : 0

function snapshot(value) {
  if (!value || !Array.isArray(value.videos) || value.videos.length > 120) throw new Error('Invalid library')
  const videos = []
  const seen = new Set()
  for (const v of value.videos) {
    if (!v || typeof v.id !== 'string' || !/^[A-Za-z0-9_-]{11}$/.test(v.id) || !clean(v.title, 150)) throw new Error('Invalid video')
    if (seen.has(v.id)) continue
    seen.add(v.id)
    videos.push({ id: v.id, title: clean(v.title, 150), subtitle: clean(v.subtitle, 100),
      position: seconds(v.position), total: seconds(v.total), saved: v.saved === true })
  }
  return { name: clean(value.name, 70), videos }
}

// Match the existing native PhoneSignIn AES-GCM envelope (nonce, payload, tag).
function seal(key, value) {
  const iv = crypto.randomBytes(12)
  const cipher = crypto.createCipheriv('aes-256-gcm', key, iv)
  return encode(Buffer.concat([iv, cipher.update(JSON.stringify(value)), cipher.final(), cipher.getAuthTag()]))
}

function open(key, body) {
  if (!/^[A-Za-z0-9_-]+$/.test(body)) throw new Error('Invalid request')
  const data = Buffer.from(body, 'base64')
  const decipher = crypto.createDecipheriv('aes-256-gcm', key, data.slice(0, 12))
  decipher.setAuthTag(data.slice(-16))
  return JSON.parse(Buffer.concat([decipher.update(data.slice(12, -16)), decipher.final()]).toString())
}

function address() {
  return Object.values(os.networkInterfaces()).reduce((a, b) => a.concat(b || []), [])
    .filter(entry => !entry.internal && local(entry.address)).map(entry => entry.address)[0]
}

// Inject loopback only in tests. The application cannot supply a host or port.
function pairing(host = address, ttl = 120000) {
  let session
  function stop() {
    if (!session) return
    clearTimeout(session.timer)
    session.key.fill(0)
    if (session.server.listening) session.server.close()
    session = undefined
  }
  return async function link({ action, ticket, library }) {
    if (action === 'begin') {
      const outgoing = snapshot(library)
      const addr = host()
      if (!local(addr) && addr !== '127.0.0.1') throw new Error('No local network')
      stop()
      const code = encode(crypto.randomBytes(18))
      const key = crypto.randomBytes(32)
      const state = { key, ticket: encode(crypto.randomBytes(24)), attempts: 0, expires: Date.now() + ttl }
      const server = http.createServer((req, res) => {
        res.setHeader('Connection', 'close')
        res.setHeader('Cache-Control', 'no-store')
        const refuse = () => { res.writeHead(404); res.end() }
        if (session !== state || state.received || req.method !== 'POST' || req.url !== '/library/' + code ||
            req.headers.host !== state.authority || req.headers.origin || req.headers['transfer-encoding'] ||
            !(Number(req.headers['content-length']) > 0 && Number(req.headers['content-length']) <= 196608) ||
            !(local(req.socket.remoteAddress) || (addr === '127.0.0.1' && req.socket.remoteAddress === addr))) return refuse()
        let body = ''
        req.setEncoding('ascii')
        req.on('error', () => res.destroy())
        req.on('data', chunk => { body += chunk })
        req.on('end', () => {
          if (session !== state || state.received || Date.now() >= state.expires || ++state.attempts > 5) return refuse()
          try {
            const data = open(key, body)
            if (data.type !== 'phone-library-v1' || data.code !== code) throw new Error('Invalid transfer')
            const incoming = snapshot(data.library)
            const reply = seal(key, { type: 'tv-library-v1', code, library: outgoing })
            state.received = incoming
            key.fill(0)
            res.writeHead(200, { 'Content-Type': 'text/plain', 'Content-Length': Buffer.byteLength(reply) })
            res.end(reply)
            server.close()
          } catch (_) { refuse() }
        })
      })
      session = state
      state.server = server
      server.maxConnections = 4
      server.headersTimeout = 7000
      server.setTimeout(9000, socket => socket.destroy())
      state.timer = setTimeout(() => { if (session === state) stop() }, ttl)
      try {
        await new Promise((resolve, reject) => {
          server.on('error', reject)
          server.listen(0, addr, resolve)
        })
        if (session !== state) { server.close(); throw new Error('Cancelled') }
        state.authority = addr + ':' + server.address().port
        return { ticket: state.ticket, code: code.slice(-6), expires: state.expires,
          uri: 'cosmotune://tv-sync?to=http://' + state.authority + '&c=' + code + '&k=' + encode(key) }
      } catch (e) {
        if (session === state) stop()
        throw e
      }
    }
    if (!session || session.ticket !== ticket || Date.now() >= session.expires) throw new Error('Expired')
    if (action === 'cancel') { stop(); return {} }
    if (action !== 'poll') throw new Error('Unknown action')
    const result = session.received
    if (result) stop()
    return result || null
  }
}

module.exports = { link: pairing(), pairing, open, seal, snapshot }
