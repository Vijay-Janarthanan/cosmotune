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

// The QR and the remembered connection are separate listeners. Only the
// packaged app supplies the shelf and renews the short foreground lease.
function pairing(host = address, ttl = 120000) {
  let session
  function stop() {
    if (!session) return
    clearTimeout(session.timer)
    session.key.fill(0)
    if (session.server.listening) session.server.close()
    session = undefined
  }
  function renew(state, duration) {
    clearTimeout(state.timer)
    state.expires = Date.now() + duration
    state.timer = setTimeout(() => { if (session === state) stop() }, duration)
  }

  function exchange(state, data) {
    if (state.binding) {
      // Authenticate the device before sending a shelf. Each successful write
      // consumes the TV's challenge, including after either app restarts.
      if (data.type === 'phone-hello-v1' && typeof data.code === 'string' && /^[A-Za-z0-9_-]{24}$/.test(data.code)) {
        state.challenge = encode(crypto.randomBytes(18))
        state.deadline = Date.now() + 15000
        return { type: 'tv-hello-v1', code: data.code, challenge: state.challenge }
      }
      if (!state.challenge || data.type !== 'phone-sync-v1' || data.code !== state.challenge || Date.now() > state.deadline) {
        throw new Error('Expired exchange')
      }
      state.challenge = null
      state.received = snapshot(data.library)
      return { type: 'tv-sync-v1', code: data.code, library: state.outgoing }
    }
    const remember = data.type === 'phone-link-v1' && state.automatic
    if ((!remember && data.type !== 'phone-library-v1') || data.code !== state.code) throw new Error('Invalid transfer')
    const incoming = snapshot(data.library)
    const result = { type: remember ? 'tv-link-v1' : 'tv-library-v1', code: data.code, library: state.outgoing }
    if (remember) {
      result.deviceKey = encode(crypto.randomBytes(32))
      incoming.binding = { deviceKey: result.deviceKey, port: state.server.address().port }
    }
    state.received = incoming
    return result
  }

  async function start(state, port) {
    const addr = host()
    if (!local(addr) && addr !== '127.0.0.1') throw new Error('No local network')
    const path = state.binding ? '/library/sync' : '/library/' + state.code
    const server = http.createServer((req, res) => {
      res.setHeader('Connection', 'close')
      res.setHeader('Cache-Control', 'no-store')
      const refuse = () => { res.writeHead(404); res.end() }
      if (session !== state || req.method !== 'POST' || req.url !== path ||
          req.headers.host !== state.authority || req.headers.origin || req.headers['transfer-encoding'] ||
          !(Number(req.headers['content-length']) > 0 && Number(req.headers['content-length']) <= 196608) ||
          !(local(req.socket.remoteAddress) || (addr === '127.0.0.1' && req.socket.remoteAddress === addr))) return refuse()
      let body = ''
      req.setEncoding('ascii')
      req.on('error', () => res.destroy())
      req.on('data', chunk => { body += chunk })
      req.on('end', () => {
        if (session !== state || Date.now() >= state.expires ||
            (!state.binding && (state.received || ++state.attempts > 5))) return refuse()
        try {
          const reply = seal(state.key, exchange(state, open(state.key, body)))
          res.writeHead(200, { 'Content-Type': 'text/plain', 'Content-Length': Buffer.byteLength(reply) })
          res.end(reply)
          if (!state.binding) {
            state.key.fill(0)
            server.close()
          }
        } catch (_) { refuse() }
      })
    })
    session = state
    state.server = server
    server.maxConnections = 4
    server.headersTimeout = 7000
    server.setTimeout(9000, socket => socket.destroy())
    renew(state, state.binding ? 12000 : ttl)
    try {
      await new Promise((resolve, reject) => {
        server.on('error', reject)
        server.listen(port, addr, resolve)
      })
      if (session !== state) { server.close(); throw new Error('Cancelled') }
      state.authority = addr + ':' + server.address().port
    } catch (e) {
      if (session === state) stop()
      throw e
    }
  }

  return async function link({ action, ticket, library, automatic, binding }) {
    if (action === 'listen' || action === 'sleep') {
      if (!binding || !Number.isInteger(binding.port) || binding.port < 1024 || binding.port > 65535 ||
          typeof binding.deviceKey !== 'string' || !/^[A-Za-z0-9_-]{43}$/.test(binding.deviceKey)) throw new Error('Invalid device')
      if (session && (!session.binding || session.binding.deviceKey !== binding.deviceKey ||
          session.binding.port !== binding.port)) throw new Error('Other session')
      if (action === 'sleep') { stop(); return null }
      const outgoing = snapshot(library)
      if (!session) {
        await start({ key: Buffer.from(binding.deviceKey, 'base64'), binding, outgoing }, binding.port)
        return null
      }
      renew(session, 12000)
      session.outgoing = outgoing
      const result = session.received
      session.received = undefined
      return result || null
    }
    if (action === 'begin') {
      const outgoing = snapshot(library)
      stop()
      const code = encode(crypto.randomBytes(18))
      const key = crypto.randomBytes(32)
      const state = { code, key, outgoing, automatic: automatic === true, ticket: encode(crypto.randomBytes(24)), attempts: 0 }
      await start(state, 0)
      return { ticket: state.ticket, code: code.slice(-6), expires: state.expires,
        uri: 'cosmotune://tv-sync?to=http://' + state.authority + '&c=' + code + '&k=' + encode(key) + (state.automatic ? '&auto=1' : '') }
    }
    if (!session || session.binding || session.ticket !== ticket || Date.now() >= session.expires) throw new Error('Expired')
    if (action === 'cancel') { stop(); return {} }
    if (action !== 'poll') throw new Error('Unknown action')
    const result = session.received
    if (result) stop()
    return result || null
  }
}

module.exports = { link: pairing(), pairing, open, seal, snapshot }
