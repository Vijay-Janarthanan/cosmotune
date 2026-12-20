'use strict'

const fs = require('fs')
const http = require('http')
const path = require('path')
const { randomBytes } = require('crypto')
const { name } = require('./package.json')

// A packaged file:// page cannot send an HTTP referrer. Give the official
// player its own real, local document origin. Only one GET to a random path is
// served. No public directory, media proxy, app state or RPCs on this socket.
function openPlayer({ id, start }) {
  return new Promise((resolve, reject) => {
    if (typeof id !== 'string' || !/^[a-zA-Z0-9_-]{11}$/.test(id)) throw new Error('Invalid video ID')
    const seconds = Number.isFinite(start) ? Math.max(0, Math.floor(start)) : 0
    const route = '/' + randomBytes(20).toString('hex')
    const html = fs.readFileSync(path.join(__dirname, 'player.html'), 'utf8')
      .replace('APP_ID', name.replace(/\.service$/, ''))
      .replace('VIDEO_ID', id)
      .replace('START_SECONDS', String(seconds))
    let served = false
    let authority
    const server = http.createServer((request, response) => {
      if (served || request.method !== 'GET' || request.url !== route ||
          request.headers.host !== authority) {
        response.writeHead(404, { Connection: 'close' })
        response.end()
        return
      }
      served = true
      response.writeHead(200, {
        'Content-Type': 'text/html; charset=utf-8',
        'Cache-Control': 'no-store',
        'Referrer-Policy': 'strict-origin-when-cross-origin',
        'X-Content-Type-Options': 'nosniff',
        Connection: 'close',
      })
      response.end(html)
      server.close()
    })
    server.setTimeout(4000)
    server.on('error', reject)
    server.listen(0, '127.0.0.1', () => {
      authority = '127.0.0.1:' + server.address().port
      const timer = setTimeout(() => server.close(), 4500)
      server.once('close', () => clearTimeout(timer))
      resolve('http://' + authority + route)
    })
  })
}

module.exports = { openPlayer }
