'use strict'

function phoneSnapshot() {
  const videos = library.state.saved.filter(item => item.kind === 'video')
    .map(item => ({ id: item.id, title: item.title, subtitle: item.subtitle, saved: true }))
  const recent = library.state.recent.find(item => item.kind === 'video')
  if (recent) videos.unshift({ id: recent.id, title: recent.title, subtitle: recent.subtitle,
    position: recent.position, total: recent.total, saved: library.saved(recent) })
  return { name: 'LG TV', videos: videos.slice(0, 120) }
}

function applyShelf(reply, automatic) {
  if (!reply.videos.length && (!automatic || !reply.name)) return
  const first = reply.videos[0]
  const items = reply.videos.map(v => ({
    kind: 'video', id: v.id, title: v.title, subtitle: v.subtitle,
    image: 'https://i.ytimg.com/vi/' + v.id + '/hqdefault.jpg',
    duration: v.total ? clock(v.total) : '',
  }))
  const next = { name: reply.name || 'From phone', items, position: first?.position || 0 }
  const previous = library.state.phone
  if (automatic && JSON.stringify(previous) === JSON.stringify(next)) return
  if (items.length) library.state.phone = next
  else delete library.state.phone
  // An unchanged phone bookmark must never rewind a video watched on the TV.
  if (first && first.position > 0 && first.total > first.position && !playback.active() &&
      (!automatic || previous?.items?.[0]?.id !== first.id || previous.position !== first.position)) {
    library.remember(items[0], first.position, first.total)
  }
  library.write()
  if (page === 'My list' && !trail.length && !playback.active() && dialog.hidden) {
    const active = document.activeElement
    const index = [...content.querySelectorAll('button')].indexOf(active)
    const scroll = content.scrollTop
    showList()
    if (index >= 0) {
      const buttons = [...content.querySelectorAll('button')]
      const target = buttons.find(tile => active.dataset.item && tile.dataset.item === active.dataset.item)
      focus(target || buttons[Math.min(index, buttons.length - 1)] || currentTab())
    } else content.scrollTop = scroll
  }
}

// The device key is separate from library data, exports, and the disposable QR.
// Renew the JS service only while visible. If the app exits the lease expires.
const phoneLink = (() => {
  const name = 'cosmotune.tv.paired.v1'
  let binding
  let generation = 0
  let timer
  try { binding = JSON.parse(localStorage.getItem(name)) } catch (_) {}
  function pause() {
    generation++
    clearTimeout(timer)
    if (binding) request('link', { action: 'sleep', binding }).catch(() => {})
  }
  function run() {
    if (!binding || document.hidden) return
    clearTimeout(timer)
    const token = ++generation
    const active = () => generation === token && !document.hidden
    async function poll() {
      if (!active()) return
      try {
        const reply = await request('link', { action: 'listen', binding, library: phoneSnapshot() })
        if (active() && reply) applyShelf(reply, true)
      } catch (_) { /* TV just resumed, or Wi-Fi is reconnecting. */ }
      if (active()) timer = setTimeout(poll, 3000)
    }
    poll()
  }
  function remember(device) {
    localStorage.setItem(name, JSON.stringify(device))
    binding = device
    run()
  }
  function forget() {
    pause()
    binding = null
    localStorage.removeItem(name)
  }
  document.addEventListener('visibilitychange', () => document.hidden ? pause() : run())
  window.addEventListener('pagehide', pause)
  window.addEventListener('pageshow', run)
  return { connected: () => !!binding, remember, forget }
})()

function drawCode(qr, text) {
  const matrix = qrcode(0, 'M')
  matrix.addData(text)
  matrix.make()
  const size = matrix.getModuleCount()
  qr.width = qr.height = (size + 8) * 6
  const ctx = qr.getContext('2d')
  ctx.fillStyle = '#fff'
  ctx.fillRect(0, 0, qr.width, qr.height)
  ctx.fillStyle = '#000'
  for (let y = 0; y < size; y++) for (let x = 0; x < size; x++) {
    if (matrix.isDark(y, x)) ctx.fillRect((x + 4) * 6, (y + 4) * 6, 6, 6)
  }
}

function renderLink(parent) {
  const box = element('section')
  const status = element('p')
  status.setAttribute('role', 'status')
  const row = element('div', 'row')
  const qr = element('canvas')
  qr.setAttribute('aria-label', 'One-time code for Cosmotune on Android')
  qr.style.width = '300rem'
  qr.style.imageRendering = 'pixelated'
  qr.hidden = true
  const layout = element('div')
  layout.style.cssText = 'display:flex;gap:30rem;align-items:center'
  const info = element('div')
  info.append(status, row)
  layout.append(qr, info)
  box.append(element('h2', '', 'Phone & account'), layout)
  parent.append(box)
  let token = 0
  let pending
  let timer
  let busy = false

  function clear() {
    token++
    busy = false
    clearTimeout(timer)
    if (pending) request('link', { action: 'cancel', ticket: pending }).catch(() => {})
    pending = null
    qr.width = 1
    qr.hidden = true
    start.textContent = 'Pair Android phone'
    start.hidden = auto.hidden = !busy && phoneLink.connected()
    disconnect.hidden = !phoneLink.connected()
    unlink.hidden = !library.state.phone || phoneLink.connected()
    if (document.activeElement === start) focus(start)
  }

  function note() {
    if (phoneLink.connected()) {
      status.textContent = 'Auto sync is on. Open Cosmotune on your phone on this Wi-Fi to refresh My list.'
      return
    }
    status.textContent = library.state.phone
      ? 'My list · ' + library.state.phone.name + ' · Sync again to refresh from your phone.'
      : 'Bring a playlist or your place in a song from Android. Saved YouTube videos on this TV return to your phone.'
  }

  async function begin(automatic) {
    if (busy) { clear(); note(); return }
    busy = true
    const id = ++token
    start.textContent = 'Cancel pairing'
    auto.hidden = true
    focus(start)
    unlink.hidden = true
    status.textContent = 'Preparing private code…'
    const active = () => parent.contains(box) && box.isConnected && !document.hidden && id === token
    try {
      const session = await request('link', { action: 'begin', automatic, library: phoneSnapshot() })
      if (!active()) { request('link', { action: 'cancel', ticket: session.ticket }).catch(() => {}); return }
      pending = session.ticket
      drawCode(qr, session.uri)
      qr.hidden = false
      status.textContent = 'On the same Wi-Fi, open Cosmotune → Settings → Account → Pair LG TV. Scan and confirm ' +
        session.code + ' within 2 minutes. This shares saved YouTube videos and the last unfinished video with that phone.' +
        (automatic ? ' Auto sync continues while both apps are open on this Wi-Fi. Disconnect here at any time.' : '')
      focus(start)
      layout.scrollIntoView({ block: 'nearest' })
      async function poll() {
        if (!active()) return
        try {
          const reply = await request('link', { action: 'poll', ticket: pending })
          if (!active()) return
          if (reply) {
            pending = null
            if (reply.binding) phoneLink.remember(reply.binding)
            applyShelf(reply, !!reply.binding)
            clear()
            if (reply.binding) { note(); focus(disconnect) }
            else status.textContent = reply.videos.length ? 'Synced ' + reply.videos.length + ' · Find them in My list.' : 'Shared with your phone.'
            return
          }
          if (Date.now() >= session.expires) throw new Error('Expired')
          timer = setTimeout(poll, 900)
        } catch (_) {
          if (active()) { clear(); status.textContent = 'Pairing ended. Choose Pair Android phone for a new code.' }
        }
      }
      timer = setTimeout(poll, 900)
    } catch (_) {
      if (active()) { clear(); status.textContent = 'Could not start pairing. Connect this TV to a private Wi-Fi or Ethernet network and try again.' }
    }
  }
  const start = button('Pair Android phone', () => begin(false))
  const auto = button('Pair for auto sync', () => begin(true))
  const disconnect = button('Disconnect phone', () => ask('Stop auto sync and remove the phone shelf? Your saved videos and history stay on this TV.', 'Disconnect', () => {
    phoneLink.forget()
    delete library.state.phone
    library.write()
    clear()
    note()
    focus(start)
  }))
  const unlink = button('Remove phone shelf', () => ask('Remove the phone shelf? Saved titles and playback history stay on this TV.', 'Remove', () => {
    delete library.state.phone
    library.write()
    clear()
    note()
    focus(start)
  }))
  row.append(start, auto, disconnect, unlink)
  clear()
  note()
  const hide = () => { if (document.hidden && busy) { clear(); note() } }
  document.addEventListener('visibilitychange', hide)
  const observer = new MutationObserver(() => {
    if (parent.contains(box) && box.isConnected) return
    observer.disconnect()
    document.removeEventListener('visibilitychange', hide)
    clear()
  })
  observer.observe(parent, { childList: true })
}

function renderPaired(parent) {
  const phone = library.state.phone
  if (phone && Array.isArray(phone.items)) section(parent, 'From phone · ' + phone.name, phone.items)
}
