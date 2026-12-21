'use strict'
// Explicit integration test on a disposable emulator running both dev APKs.
// node webos/test/android-link.cjs emulator-5560
const { execFileSync } = require('node:child_process')
const assert = require('node:assert/strict')
const { pairing } = require('../service/link')
const serial = process.argv[2]
assert.match(serial || '', /^emulator-\d+$/)
const adb = (...args) => execFileSync('adb', ['-s', serial, ...args], { encoding: 'utf8', timeout: 60000, windowsHide: true })
async function run() {
  const send = pairing(() => '127.0.0.1')
  const video = { id: 'aqz-KE-bpKQ', title: 'Big Buck Bunny', position: 37, total: 596, saved: true }
  const { ticket, uri } = await send({ action: 'begin', library: { name: 'LG TV', videos: [video] } })
  const port = 'tcp:' + new URL(new URL(uri).searchParams.get('to')).port
  try {
    adb('reverse', '--no-rebind', port, port)
    const result = await new Promise((resolve, reject) => {
      const args = ['-s', serial, 'shell', 'am', 'instrument', '-w',
        '-e', 'class', 'com.cosmotune.music.LgPairingAndroidTest',
        '-e', 'lgCode', Buffer.from(uri).toString('base64url'),
        'com.cosmotune.dev.test/androidx.test.runner.AndroidJUnitRunner']
      require('node:child_process').execFile('adb', args, { timeout: 75000, windowsHide: true }, (error, stdout) => {
        if (error) reject(new Error('Emulator test failed'))
        else resolve(stdout)
      })
    }).finally(() => adb('reverse', '--remove', port))
    assert.match(result, /OK \(1 test\)/)
    const received = await send({ action: 'poll', ticket })
    assert.equal(received.videos[0].position, 93)
    assert.equal(received.name, 'தமிழ்')
    console.log('PASS · Android and webOS sent and received distinct resume positions')
  } finally { await send({ action: 'cancel', ticket }).catch(() => {}) }
}
run().catch(error => { console.error(error); process.exitCode = 1 })
