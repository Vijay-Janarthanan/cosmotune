'use strict'

// No connection is made until Pair is selected. Keep the session in memory and
// destroy its QR when leaving Settings, hiding the app, or after two minutes.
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
    unlink.hidden = !library.state.phone
    if (document.activeElement === start) focus(start)
  }

  function note() {
    status.textContent = library.state.phone
      ? 'My list · ' + library.state.phone.name + ' · Sync again to refresh from your phone.'
      : 'Bring a playlist or your place in a song from Android. Saved YouTube videos on this TV return to your phone.'
  }

  async function begin() {
    if (busy) { clear(); note(); return }
    busy = true
    const id = ++token
    start.textContent = 'Cancel pairing'
    unlink.hidden = true
    status.textContent = 'Preparing private code…'
    const active = () => parent.contains(box) && box.isConnected && !document.hidden && id === token
    try {
      const saved = library.state.saved.filter(item => item.kind === 'video')
      const recent = library.state.recent.find(item => item.kind === 'video')
      const videos = saved.map(item => ({ id: item.id, title: item.title, subtitle: item.subtitle, saved: true }))
      if (recent) videos.unshift({ id: recent.id, title: recent.title, subtitle: recent.subtitle,
        position: recent.position, total: recent.total, saved: library.saved(recent) })
      const session = await request('link', { action: 'begin', library: { name: 'LG TV', videos: videos.slice(0, 120) } })
      if (!active()) { request('link', { action: 'cancel', ticket: session.ticket }).catch(() => {}); return }
      pending = session.ticket
      const matrix = qrcode(0, 'M')
      matrix.addData(session.uri)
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
      qr.hidden = false
      status.textContent = 'On the same Wi-Fi, open Cosmotune → Settings → Account → Pair LG TV. Scan and confirm ' +
        session.code + ' within 2 minutes. This shares saved YouTube videos and the last unfinished video with that phone.'
      focus(start)
      layout.scrollIntoView({ block: 'nearest' })
      async function poll() {
        if (!active()) return
        try {
          const reply = await request('link', { action: 'poll', ticket: pending })
          if (!active()) return
          if (reply) {
            pending = null
            const items = reply.videos.map(v => ({
              kind: 'video', id: v.id, title: v.title, subtitle: v.subtitle,
              image: 'https://i.ytimg.com/vi/' + v.id + '/hqdefault.jpg',
              duration: v.total ? clock(v.total) : '',
            }))
            if (items.length) {
              library.state.phone = { name: reply.name || 'From phone', items }
              const first = reply.videos[0]
              if (first.position > 0 && first.total > first.position) library.remember(items[0], first.position, first.total)
              library.write()
            }
            clear()
            status.textContent = items.length ? 'Synced ' + items.length + ' · Find them in My list.' : 'Shared with your phone.'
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
  const start = button('Pair Android phone', begin)
  const unlink = button('Remove phone shelf', () => ask('Remove the phone shelf? Saved titles and playback history stay on this TV.', 'Remove', () => {
    delete library.state.phone
    library.write()
    clear()
    note()
    focus(start)
  }))
  unlink.hidden = !library.state.phone
  row.append(start, unlink)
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
