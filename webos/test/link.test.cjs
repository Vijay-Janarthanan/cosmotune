'use strict'
const test = require('node:test')
const assert = require('node:assert/strict')
const http = require('node:http')
const qr = require('../app/qrcode')
const { pairing, seal, open, snapshot } = require('../service/link')

const video = { id: 'aqz-KE-bpKQ', title: 'Big Buck Bunny', position: 42, total: 596, saved: true }
async function begin(ttl, automatic = false) {
  const send = pairing(() => '127.0.0.1', ttl)
  const first = await send({ action: 'begin', automatic, library: { name: 'LG TV', videos: [video] } })
  const url = new URL(first.uri)
  const code = url.searchParams.get('c')
  const key = Buffer.from(url.searchParams.get('k'), 'base64url')
  const route = url.searchParams.get('to') + '/library/' + code
  const post = (body, headers = {}, sync = false) => new Promise((resolve, reject) => {
    const request = http.request(sync ? url.searchParams.get('to') + '/library/sync' : route, { method: 'POST', headers: { 'content-length': Buffer.byteLength(body), ...headers } }, res => {
      let text = ''
      res.on('data', b => { text += b })
      res.on('end', () => resolve({ status: res.statusCode, text }))
    })
    request.on('error', reject)
    request.end(body)
  })
  return { send, post, key, code, first }
}
test('Automatic pairing requires TV consent', async () => {
  const { send, post, key, code, first } = await begin(2500)
  try {
    const msg = seal(key, { type: 'phone-link-v1', code, library: { name: 'From phone', videos: [] } })
    assert.equal((await post(msg)).status, 404)
    assert.equal(await send({ action: 'poll', ticket: first.ticket }), null)
  } finally { await send({ action: 'cancel', ticket: first.ticket }) }
})
test('Automatic sync survives service restarts, rejects replays and closes on unpair', async () => {
  const { send, post, key, code, first } = await begin(3000, true)
  assert.equal(new URL(first.uri).searchParams.get('auto'), '1')
  const shelf = { name: 'Watch later', videos: [video] }
  const msg = seal(key, { type: 'phone-link-v1', code, library: shelf })
  const reply = open(key, (await post(msg)).text)
  assert.equal(reply.type, 'tv-link-v1')
  const auto = Buffer.from(reply.deviceKey, 'base64url')
  assert.equal(auto.length, 32)
  assert.notDeepEqual(key, auto)
  const paired = await send({ action: 'poll', ticket: first.ticket })
  assert.equal(paired.binding.deviceKey, reply.deviceKey)
  const next = pairing(() => '127.0.0.1')
  const refresh = { action: 'listen', binding: paired.binding, library: { name: 'LG TV', videos: [{ ...video, position: 68 }] } }
  const stop = { action: 'sleep', binding: paired.binding }
  const sync = body => post(body, {}, true)
  try {
    await next(refresh)
    await assert.rejects(next({ ...refresh, binding: { ...paired.binding, deviceKey: key.toString('base64url') } }))
    assert.equal((await post(msg)).status, 404)
    const hello = { type: 'phone-hello-v1', code: 'x'.repeat(24) }
    assert.equal((await sync(seal(key, hello))).status, 404)
    const challenge = open(auto, (await sync(seal(auto, hello))).text)
    assert.equal(challenge.type, 'tv-hello-v1')
    assert.equal(challenge.code, hello.code)
    const update = seal(auto, { type: 'phone-sync-v1', code: challenge.challenge, library: shelf })
    const result = open(auto, (await sync(update)).text)
    assert.equal(result.library.videos[0].position, 68)
    assert.equal(result.type, 'tv-sync-v1')
    assert.equal(result.code, challenge.challenge)
    assert.equal((await sync(update)).status, 404)
    assert.equal((await next(refresh)).name, 'Watch later')
    assert.equal(await next(refresh), null)
    await next(stop)
    await assert.rejects(sync(update))
    await next(refresh)
    assert.equal((await sync(update)).status, 404)
  } finally { await next(stop) }
})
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
