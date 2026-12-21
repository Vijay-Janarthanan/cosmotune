'use strict'
const test = require('node:test')
const assert = require('node:assert/strict')
const http = require('node:http')
const qr = require('../app/qrcode')
const { pairing, seal, open, snapshot } = require('../service/link')

const video = { id: 'aqz-KE-bpKQ', title: 'Big Buck Bunny', position: 42, total: 596, saved: true }
async function begin(ttl) {
  const send = pairing(() => '127.0.0.1', ttl)
  const first = await send({ action: 'begin', library: { name: 'LG TV', videos: [video] } })
  const url = new URL(first.uri)
  const code = url.searchParams.get('c')
  const key = Buffer.from(url.searchParams.get('k'), 'base64url')
  const route = url.searchParams.get('to') + '/library/' + code
  const post = (body, headers = {}) => new Promise((resolve, reject) => {
    const request = http.request(route, { method: 'POST', headers: { 'content-length': Buffer.byteLength(body), ...headers } }, res => {
      let text = ''
      res.on('data', b => { text += b })
      res.on('end', () => resolve({ status: res.statusCode, text }))
    })
    request.on('error', reject)
    request.end(body)
  })
  return { send, post, key, code, first }
}
test('Pair only once, share public fields, and retain playback position both ways', async () => {
  const { send, post, key, code, first } = await begin(5000)
  const matrix = qr(0, 'M')
  matrix.addData(first.uri)
  matrix.make()
  assert.ok(matrix.getModuleCount() > 20)
  assert.equal(first.code, code.slice(-6))
  const poll = { action: 'poll', ticket: first.ticket }
  await assert.rejects(send({ action: 'poll', ticket: 'another-app' }))
  const msg = seal(key, { type: 'phone-library-v1', code, library: { name: 'From phone', videos: [{ ...video, url: 'file:///private' }, video] } })
  assert.equal((await post(msg, { origin: 'https://external.example' })).status, 404)
  assert.equal((await post('bad')).status, 404)
  assert.equal(await send(poll), null)
  const reply = await post(msg)
  assert.equal(reply.status, 200)
  const tv = open(key, reply.text)
  assert.equal(tv.type, 'tv-library-v1')
  assert.equal(tv.library.videos[0].position, 42)
  const phone = await send(poll)
  assert.deepEqual(phone, snapshot({ name: 'From phone', videos: [video] }))
  await assert.rejects(send(poll))
  await assert.rejects(post(msg))
})
test('Cancel and expiry close the LAN listener, with no user supplied address or URL', async () => {
  const { send, first, post } = await begin(1000)
  await send({ action: 'cancel', ticket: first.ticket })
  await assert.rejects(post('no'))
  const short = await begin(50)
  await new Promise(done => setTimeout(done, 90))
  await assert.rejects(short.post('no'))
  await assert.rejects(pairing(() => '8.8.8.8')({ action: 'begin', library: { videos: [] } }))
  assert.throws(() => snapshot({ videos: [{ ...video, id: 'not a valid ID' }] }))
  assert.throws(() => snapshot({ videos: Array(121).fill(video) }))
})
