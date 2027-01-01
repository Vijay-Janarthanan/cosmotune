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
    const longRequest = ['guide', 'watch', 'files', 'manga'].includes(payload.kind) ||
      (method === 'browse' && payload.kind === 'novel-hall' && payload.id)
    const timeout = setTimeout(() => finish(null), longRequest ? 29000 : 21000)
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
  const ttl = ['guide', 'schedule'].includes(params.kind) ? 60000 : 300000
  if (previous && Date.now() - previous.at < ttl) return previous.items
  let items
  try {
    items = await request('browse', params)
  } catch (error) {
    // Keep an already loaded Archive shelf searchable through a temporary outage.
    // Never put a partial match into the results cache or borrow another category.
    if (params.kind === 'watch' || params.kind === 'manga') {
      const query = (params.query || '').trim().toLowerCase()
      const shelf = shelves.get(JSON.stringify({ ...params, query: '' }))
      if (query && shelf) {
        const matches = shelf.items.filter(item => item.title.toLowerCase().includes(query))
        if (matches.length) return matches
      }
    }
    throw error
  }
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

function artwork(item, sample, eager = false) {
  const cover = element('span', 'art ' + item.kind, item.title.slice(0, 2).toUpperCase())
  const available = item.addon ? library.state.addons.some(plugin => plugin.base === item.addon && !plugin.off)
    : library.enabled(item.provider || provider(item.kind))
  if (item.image && available) {
    const image = element('img')
    image.alt = ''
    image.loading = sample || eager ? 'eager' : 'lazy'
    if (sample) {
      image.crossOrigin = 'anonymous'
      // Some older titles return a 120px placeholder instead of a 404.
      // Step down to a real thumbnail before giving up palette sampling.
      const source = item.image.replace('/hqdefault.jpg', '/maxresdefault.jpg')
      const fallback = source !== item.image ? [item.image.replace('/hqdefault.jpg', '/sddefault.jpg'), item.image] : []
      image.onload = () => {
        if (image.naturalWidth < 320 && fallback.length) image.src = fallback.shift()
        else sample(image)
      }
      image.onerror = () => {
        if (fallback.length) image.src = fallback.shift()
        else {
          image.removeAttribute('crossorigin')
          image.onload = null
          image.onerror = () => image.remove()
          image.src = item.image
        }
      }
      image.src = source
    } else {
      image.onerror = () => image.remove()
      image.src = item.image
    }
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
  for (const name of ['queue', 'reading', 'disabled', 'addons', 'novels', 'completed']) if (!Array.isArray(state[name])) state[name] = []
  state.pureAudio = state.pureAudio === true
  // Stable IDs let display titles change without resetting the remote's shelf choices.
  const shelfLabels = { spotlight: 'Featured', progress: 'Continue', live: 'Live sessions', nature: 'Explore nature' }
  const shelfIds = Object.keys(shelfLabels)
  const known = value => Array.isArray(value) ? value.filter(id => shelfIds.includes(id)) : []
  state.homePins = [...new Set(known(state.homePins))]
  state.homeOrder = [...new Set([...known(state.homeOrder), ...shelfIds])]
  function orderedShelves() {
    return [...state.homePins, ...state.homeOrder.filter(id => !state.homePins.includes(id))]
  }
  function arrange(id, delta) {
    if (!shelfIds.includes(id)) return false
    const before = [state.homePins, state.homeOrder]
    const pinned = state.homePins.includes(id)
    if (!delta) {
      state.homePins = pinned ? state.homePins.filter(k => k !== id) : [...state.homePins, id]
    } else {
      const group = orderedShelves().filter(k => state.homePins.includes(k) === pinned)
      const index = group.indexOf(id)
      if (Math.abs(delta) !== 1 || !group[index + delta]) return false
      group.splice(index + delta, 0, group.splice(index, 1)[0])
      if (pinned) state.homePins = group
      else state.homeOrder = group.concat(state.homePins)
    }
    if (write()) return true
    ;[state.homePins, state.homeOrder] = before
    return false
  }
  if (!Array.isArray(state.vocabulary)) state.vocabulary = []
  if (!Array.isArray(state.privateSeries)) state.privateSeries = []
  const isPrivate = item => state.privateReading === true || (item.kind === 'manga' && state.privateSeries.includes(item.id))
  function saveWord(item, word, language, offset) {
    const value = word.trim().normalize('NFC')
    if (!value || value.length > 200) return false
    const previous = state.vocabulary
    const card = previous.find(entry => entry.language === language && entry.word.toLowerCase() === value.toLowerCase())
    const passages = (card?.passages || []).filter(place => place.item.id !== item.id || place.offset !== offset)
    passages.unshift({ item, offset })
    state.vocabulary = [{ word: value, language, passages }, ...previous.filter(entry => entry !== card)]
    if (write()) return true
    state.vocabulary = previous
    return false
  }
  state.downloadFormat = state.downloadFormat === 'aac' ? 'aac' : 'source'
  const speeds = [1, 1.25, 1.5, 1.75, 2, 0.75]
  if (!speeds.includes(state.speed)) state.speed = 1
  function write() {
    try {
      localStorage.setItem(key, JSON.stringify(state))
      return true
    } catch (_) { return false }
  }
  const same = (a, b) => a.kind === b.kind && a.id === b.id
  const saved = item => state.saved.some(entry => same(item, entry))
  const progress = item => state.recent.find(entry => same(item, entry))
  const completed = item => state.completed.some(entry => same(item, entry))
  function finishWatching(item, done) {
    if (!['video', 'movie'].includes(item.kind)) return
    state.recent = state.recent.filter(entry => !same(entry, item))
    state.completed = state.completed.filter(entry => !same(entry, item))
    if (done) state.completed.unshift({ kind: item.kind, id: item.id })
    state.completed.length = Math.min(256, state.completed.length)
    write()
  }
  const bookmark = item => state.reading.find(entry => same(item, entry))
  const queued = item => state.queue.some(entry => same(item, entry))
  function enqueue(item) {
    if (item.kind !== 'episode' || queued(item) || state.queue.length >= 40) return false
    state.queue.push(item)
    write()
    return true
  }
  function dequeue(item) {
    state.queue = state.queue.filter(entry => !same(item, entry))
    write()
  }
  function mark(item, position, total) {
    if (isPrivate(item)) return
    state.reading = state.reading.filter(entry => !same(item, entry))
    if (position > 0 && position < total) {
      state.reading.unshift({ ...item, position, total })
      state.reading.length = Math.min(32, state.reading.length)
    }
    write()
  }
  function toggle(item) {
    if (item.addon) item = { ...item, url: undefined }
    state.saved = saved(item) ? state.saved.filter(entry => !same(entry, item)) : [item, ...state.saved].slice(0, 120)
    write()
  }
  function remember(item, position, total) {
    if (item.addon) item = { ...item, url: undefined }
    state.recent = state.recent.filter(entry => !same(entry, item))
    if (['video', 'movie', 'episode'].includes(item.kind) && item.duration !== 'LIVE' && position >= 5 && total - position > 5) {
      state.completed = state.completed.filter(entry => !same(entry, item))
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
  const enabled = key => typeof key === 'string' && key.startsWith('novel-') ? state.novels.includes(key) : !state.disabled.includes(key)
  function switchPlugin(key) {
    if (key.startsWith('novel-')) state.novels = enabled(key) ? state.novels.filter(value => value !== key) : [...state.novels, key]
    else state.disabled = enabled(key) ? [...state.disabled, key] : state.disabled.filter(value => value !== key)
    shelves.clear()
    write()
    if (key === 'podcast') document.dispatchEvent(new Event('podcastschange'))
  }
  return {
    state, speeds, saved, progress, toggle, remember, setTheme, write, enabled, switchPlugin,
    shelves: shelfLabels, orderedShelves, arrange,
    bookmark, mark, queued, enqueue, dequeue, isPrivate, saveWord,
    completed, finishWatching,
    clear() { state.recent = []; state.reading = []; state.completed = []; write() },
  }
})()
