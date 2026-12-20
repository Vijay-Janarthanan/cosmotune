'use strict'

// Keep the LG bridge alive until the service replies. Each request is finite
// and independently cancellable, including two shelves started on the same tick.
const requests = new Set()
function request(method, payload) {
  return new Promise((resolve, reject) => {
    const bridge = new PalmServiceBridge()
    requests.add(bridge)
    function finish(response) {
      if (!requests.delete(bridge)) return
      clearTimeout(timeout)
      bridge.cancel()
      if (response && response.returnValue) resolve(response.data)
      else reject(new Error('Source unavailable'))
    }
    const timeout = setTimeout(() => finish(null), 21000)
    bridge.onservicecallback = raw => {
      let result
      try { result = JSON.parse(raw) } catch (_) { /* malformed service reply */ }
      finish(result)
    }
    try {
      bridge.call('luna://com.cosmotune.webos.service/' + method, JSON.stringify(payload))
    } catch (_) {
      finish(null)
    }
  })
}

// Home, Music and Video share the same shelves. Keep only recent, successful
// public responses in memory so backing out does not repeat those downloads.
const shelves = new Map()
async function catalogue(params) {
  const key = JSON.stringify(params)
  const previous = shelves.get(key)
  if (previous && Date.now() - previous.at < 5 * 60 * 1000) return previous.items
  const items = await request('browse', params)
  if (items.length) {
    shelves.set(key, { items, at: Date.now() })
    if (shelves.size > 8) shelves.delete(shelves.keys().next().value)
  }
  return items
}

const $ = id => document.getElementById(id)
function element(tag, className, value) {
  const node = document.createElement(tag)
  node.className = className || ''
  if (value) node.textContent = value
  return node
}

function artwork(item, sample) {
  const cover = element('span', 'art ' + item.kind, item.title.slice(0, 2).toUpperCase())
  if (item.image) {
    const image = element('img')
    image.alt = ''
    image.loading = sample ? 'eager' : 'lazy'
    if (sample) {
      image.crossOrigin = 'anonymous'
      image.onload = () => sample(image)
    }
    image.onerror = () => {
      if (image.crossOrigin) {
        image.removeAttribute('crossorigin')
        image.onload = null
        image.src = item.image
      } else image.remove()
    }
    image.src = sample ? item.image.replace('/hqdefault.jpg', '/maxresdefault.jpg') : item.image
    cover.append(image)
  }
  return cover
}

function clock(seconds) {
  const value = Math.max(0, Math.floor(seconds))
  const hours = Math.floor(value / 3600)
  const minutes = Math.floor(value / 60) % 60
  const pad = number => String(number).padStart(2, '0')
  return (hours ? hours + ':' + pad(minutes) : minutes) + ':' + pad(value % 60)
}

const library = (() => {
  const key = 'cosmotune.tv.v1'
  let state = { theme: 'dynamic', saved: [], recent: [] }
  try {
    const previous = JSON.parse(localStorage.getItem(key))
    if (previous && Array.isArray(previous.saved) && Array.isArray(previous.recent)) state = previous
  } catch (_) { /* Storage is optional on the TV. */ }
  function write() {
    try { localStorage.setItem(key, JSON.stringify(state)) } catch (_) { /* session only */ }
  }
  const same = (a, b) => a.kind === b.kind && a.id === b.id
  const saved = item => state.saved.some(entry => same(item, entry))
  const progress = item => state.recent.find(entry => same(item, entry))
  function toggle(item) {
    state.saved = saved(item) ? state.saved.filter(entry => !same(entry, item)) : [item, ...state.saved].slice(0, 120)
    write()
  }
  function remember(item, position, total) {
    state.recent = state.recent.filter(entry => !same(entry, item))
    if (item.kind === 'video' && item.duration !== 'LIVE' && position >= 5 && total - position > 5) {
      state.recent.unshift({ ...item, position: Math.floor(position), total: Math.floor(total) })
      state.recent.length = Math.min(32, state.recent.length)
    }
    write()
  }
  function setTheme(theme) {
    state.theme = theme
    document.body.dataset.theme = theme
    write()
  }
  document.body.dataset.theme = state.theme
  return { state, saved, progress, toggle, remember, setTheme, clear() { state.recent = []; write() } }
})()
