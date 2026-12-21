'use strict'

const nav = document.querySelector('nav')
const tabs = [...nav.querySelectorAll('button')]
const content = $('content')
const dialog = $('confirm')
const tabName = tab => tab.getAttribute('aria-label') || tab.textContent
const currentTab = () => nav.querySelector('[aria-current]')
let page = 'Home'
const trail = []
let dismiss
let column = 0

const topics = {
  Music: {
    'Live sessions': 'NPR music tiny desk concerts',
    'New releases': 'new official music videos this week',
    'Acoustic': 'acoustic live sessions Mahogany',
    'Jazz': 'jazz live sessions',
    'Classical': 'classical live concert orchestra',
    'Indie': 'KEXP live indie music',
  },
  Video: {
    'Nature': 'BBC Earth nature documentaries',
    'Travel': 'travel documentary 4K',
    'Science': 'NASA space exploration',
    'Food': 'street food around the world',
    'Design': 'architecture design home tours',
    'Films': 'official free full length movies',
  },
}
const categories = ['News', 'Movies', 'Music', 'Sports', 'Documentary', 'Kids', 'Entertainment', 'General']

function button(label, action, className) {
  const node = element('button', className, label)
  node.onclick = action
  return node
}

function focus(node) {
  if (!node) return
  node.focus({ preventScroll: true })
  const row = node.closest('.row')
  if (!row || row === nav) {
    content.scrollTop = 0
    return
  }
  const rect = row.getBoundingClientRect()
  const root = content.getBoundingClientRect()
  const margin = window.innerWidth * 0.018
  if (rect.top < root.top + margin) content.scrollTop -= root.top - rect.top + margin * 3
  if (rect.bottom > root.bottom - margin) content.scrollTop += rect.bottom - root.bottom + margin
}

function ask(message, action, onAccept, alternate) {
  const previous = document.activeElement
  const [cancel, confirm] = dialog.querySelectorAll('button')
  $('question').textContent = message
  confirm.textContent = action
  dialog.hidden = false
  const other = alternate && button(alternate.label, () => { dismiss(); alternate.run() })
  if (other) confirm.parentNode.append(other)
  dismiss = cancel.onclick = () => {
    if (other) other.remove()
    dialog.hidden = true
    focus(previous)
  }
  confirm.onclick = () => { dismiss(); onAccept() }
  cancel.focus()
}

function play(item, node, file) {
  if (!file && !allowed(item, node)) return
  const after = () => {
    if (page === 'My list' && !trail.length) {
      const index = [...content.querySelectorAll('button')].indexOf(node)
      showList()
      const buttons = content.querySelectorAll('button')
      focus([...buttons].find(tile => tile.dataset.item === item.id) || buttons[Math.min(index, buttons.length - 1)] || currentTab())
    } else {
      for (const refresh of content.querySelectorAll('[data-item], [data-refresh], [data-queued]')) refresh.update()
      if (!trail.length && page === 'Home') refreshRecent()
      if (!trail.length && page === 'Video') refreshVideo()
      if ($('queue')) return drawQueue(0)
      const replacement = [...content.querySelectorAll('[data-item]')].find(tile => tile.dataset.item === item.id)
      focus(node.isConnected ? node : replacement || currentTab())
    }
  }
  if (item.kind === 'book' || item.kind === 'manga') reader.open(item, after, file)
  else playback.open(item, after, file)
}

// Sample only a tiny copy of the public, CORS-enabled YouTube cover.
// Keep enough contrast for the cream title over the darkest third.
function colorFromCover(image) {
  if (!image.isConnected) return
  const canvas = element('canvas')
  canvas.width = canvas.height = 8
  const context = canvas.getContext('2d')
  context.drawImage(image, 0, 0, 8, 8)
  const data = context.getImageData(0, 0, 8, 8).data
  const rgb = [0, 0, 0]
  for (let i = 0; i < data.length; i += 4) {
    for (let c = 0; c < 3; c++) rgb[c] += data[i + c] / 64
  }
  const peak = Math.max(...rgb, 1)
  const color = amount => 'rgb(' + rgb.map(value => Math.round(12 + amount * Math.pow(value / peak, 3))).join(',') + ')'
  document.documentElement.style.setProperty('--tint', color(94))
  document.documentElement.style.setProperty('--wash', color(60))
}

function tile(item, hero = false) {
  const tile = button('', () => openItem(item, tile), hero ? 'feature' : 'tile')
  tile.dataset.item = item.id
  const cover = artwork(item, hero ? colorFromCover : null)
  const title = element('strong', '', item.title)
  const subtitle = element('span', 'subtitle', item.subtitle)
  const progress = element('span', 'progress')
  const saved = element('span', 'saved', '✓')
  saved.setAttribute('aria-label', 'In My list')
  if (hero) {
    const info = element('span', 'headline')
    const label = element('span', 'label', ['Featured', 'YouTube', item.duration].filter(Boolean).join(' · '))
    info.append(label, title, subtitle)
    const play = element('span', 'play')
    play.setAttribute('aria-label', 'Play')
    tile.append(cover, info, play)
  } else {
    if (item.duration) cover.append(element('span', 'duration', item.duration))
    tile.append(cover, title, subtitle)
  }
  cover.append(progress, saved)
  tile.update = () => {
    const mark = library.bookmark(item)
    const recent = mark || library.progress(item)
    saved.hidden = !library.saved(item)
    progress.hidden = !recent
    if (recent) progress.style.width = (recent.position / recent.total * 100) + '%'
    const at = mark ? Math.floor(mark.position * 100 / mark.total) + '%' : recent ? clock(recent.position) : ''
    subtitle.textContent = recent ? 'Resume at ' + at + ' · ' + item.subtitle
      : (library.completed(item) ? 'Completed · ' : '') + (item.subtitle || '')
  }
  tile.update()
  return tile
}

function resumeTile(item) {
  const wrap = element('div', 'resume-tile')
  const more = button('•••', () => {
    const index = [...content.querySelectorAll('.resume-tile')].indexOf(wrap)
    function finish(done) {
      library.finishWatching(item, done)
      if (page === 'My list') showList()
      else if (page === 'Home') refreshRecent()
      else refreshVideo()
      for (const card of content.querySelectorAll('[data-item]')) card.update()
      const remaining = content.querySelectorAll('.resume-tile .tile')
      focus(remaining[Math.min(index, remaining.length - 1)] || currentTab())
    }
    ask(item.title, 'Mark as completed', () => finish(true), {
      label: 'Remove from Continue watching', run: () => finish(false),
    })
  }, 'resume-more')
  more.setAttribute('aria-label', 'More options for ' + item.title)
  wrap.append(tile(item), more)
  return wrap
}

function grid(parent, items, limit, resume = false) {
  const radio = items.every(item => item.kind === 'radio')
  const portrait = items.every(item => ['book', 'manga', 'podcast', 'episode'].includes(item.kind))
  const columns = radio ? 6 : portrait ? 5 : 4
  let row
  items.slice(0, limit).forEach((item, index) => {
    if (index % columns === 0) {
      row = element('div', 'row grid' + (radio ? ' discs' : portrait ? ' covers' : ''))
      parent.append(row)
    }
    row.append(resume ? resumeTile(item) : tile(item))
  })
}

function section(parent, heading, items, limit, resume = false) {
  if (!items.length) return
  parent.append(element('h2', '', heading))
  grid(parent, items, limit, resume)
}

// Discard stale replies without replacing newer navigation or interrupting a
// playing item. A failed source still leaves the navigation and retry reachable.
async function load(area, params, draw, move) {
  const owner = document.activeElement
  const plugin = provider(params.kind)
  if (!library.enabled(plugin)) return unavailable(area, plugin)
  const busy = element('p', 'loading', 'Loading…')
  area.replaceChildren(busy)
  let items
  try {
    items = await catalogue(params)
  } catch (_) {
    if (!busy.isConnected) return
    const source = plugins[plugin].name
    const row = element('div', 'row')
    row.append(button('Retry', () => load(area, params, draw, true)))
    area.replaceChildren(element('p', '', 'Could not reach ' + source + '. Check your connection and retry.'), row)
  }
  if (items) {
    if (!busy.isConnected) return
    area.replaceChildren()
    if (items.length) draw(items)
    else area.append(element('p', '', emptyMessage(params.kind)))
  }
  if (move && !playback.active() && !reader.active() && dialog.hidden &&
      (document.activeElement === owner || (!owner.isConnected && document.activeElement === document.body))) {
    focus(area.querySelector('button') || content.querySelector('input,button') || currentTab())
  }
}

function refreshRecent() {
  const holder = $('recent')
  if (!holder) return
  holder.replaceChildren()
  section(holder, 'Continue watching', library.state.recent.filter(item => item.kind !== 'episode'), 4, true)
  section(holder, 'Continue listening', library.state.recent.filter(item => item.kind === 'episode'), 5)
  section(holder, 'Continue reading', library.state.reading, 5)
}

function home(move) {
  const featured = element('section')
  const recent = element('section')
  recent.id = 'recent'
  const concerts = element('section')
  const videos = element('section')
  content.append(featured, recent, concerts, videos)
  refreshRecent()
  if (!library.enabled('video')) return unavailable(featured, 'video')
  const seen = new Set(library.state.recent.filter(item => item.kind === 'video').slice(0, 4).map(item => 'video:' + item.id))
  load(featured, { kind: 'video', query: discoverVideo.musicQuery('Live sessions') }, results => {
    const [first, ...items] = discoverVideo.unique(results, seen)
    if (!first) return
    const row = element('div', 'row')
    row.append(tile(first, true))
    featured.append(row)
    section(concerts, 'Live sessions', items, 4)
  }, move)
  load(videos, { kind: 'video', query: topics.Video.Nature }, items => {
    section(videos, 'Explore nature', discoverVideo.unique(items.slice(0, 4), seen))
  })
}

function chips(labels, chosen, select) {
  const row = element('div', 'row chips')
  for (const label of labels) {
    const choice = button(label, () => {
      for (const node of row.children) node.setAttribute('aria-pressed', String(node === choice))
      select(label)
    })
    choice.setAttribute('aria-pressed', String(label === chosen))
    row.append(choice)
  }
  return row
}

function collection() {
  const choices = topics[page]
  const area = element('section')
  const labels = Object.keys(choices)
  const video = page === 'Video'
  let current = labels[0]
  function select(label, move) {
    current = label
    const query = video ? choices[label] : discoverVideo.musicQuery(label)
    load(area, { kind: 'video', query }, items => {
      if (video) {
        const shelf = $('video-history')
        if (!shelf) return
        shelf.topic = label
        discoverVideo.videoShelf(items)
        if (move && !trail.length && !playback.active() && dialog.hidden && document.activeElement.closest('.chips')) {
          focus(shelf.querySelector('.topics .tile') || document.activeElement)
        }
      } else section(area, label, discoverVideo.unique(items))
    }, move && !video)
  }
  content.append(element('span', 'label', 'YouTube'), element('h1', '', page),
    chips(labels, labels[0], label => select(label, true)), area)
  if (page === 'Video') {
    const history = element('section')
    history.id = 'video-history'
    area.before(history)
    if (library.enabled('video')) refreshVideo()
  } else if (library.enabled('video')) discoverVideo.music(area, () => select(current, false))
  select(labels[0])
}

function refreshVideo() {
  discoverVideo.videoShelf()
}

function searchBox(placeholder, run) {
  const row = element('div', 'row search')
  const field = element('input')
  field.type = 'text'
  field.maxLength = 240
  field.placeholder = placeholder
  field.setAttribute('aria-label', placeholder)
  field.autocomplete = 'off'
  field.readOnly = true
  field.onblur = () => { field.readOnly = true }
  field.onclick = () => {
    // The LG keyboard opens on focus of an editable input. Moving through
    // this row with the D-pad should not summon it until the user presses OK.
    if (!field.readOnly) return
    field.blur()
    field.readOnly = false
    field.focus()
  }
  const submit = button('Search', () => run(true), 'accent')
  row.append(field, submit)
  field.onkeydown = event => {
    if (event.keyCode !== 13 || field.readOnly || event.isComposing) return
    event.preventDefault()
    event.stopPropagation()
    focus(submit)
    run(true)
  }
  return { row, field, submit }
}

function search(kind) {
  const video = kind === 'video'
  const live = kind === 'live'
  const label = video ? 'Search YouTube' : live ? 'Live TV' : 'Radio'
  const placeholder = video ? 'Search videos or paste a YouTube link' : live ? 'Channel in this category' : 'Station name'
  const area = element('section')
  let category = categories[0]
  const { row, field, submit } = searchBox(placeholder, run)
  function run(move) {
    const query = field.value.trim()
    if (video && !query) {
      field.click()
      return
    }
    const heading = query ? 'Search results' : live ? category : 'Stations'
    load(area, { kind, query, category: category.toLowerCase() }, items => {
      section(area, heading, items)
      if (video) discoverVideo.channelAction(area, items)
    }, move)
  }
  content.append(element('span', 'label', video ? 'Video' : live ? 'iptv-org' : 'Radio Browser'), element('h1', '', label))
  if (live || kind === 'radio') {
    const tools = element('div', 'row')
    tools.append(button(live ? 'Programme guide' : 'Radio schedules', () => detail(document.activeElement, live ? showGuide : radioGuide)))
    content.append(tools)
  }
  if (live) content.append(chips(categories, category, label => { category = label; run(true) }))
  content.append(row, area)
  if (video) {
    area.append(element('h2', '', 'Try a search'),
      chips(['Live concerts', 'Short films', 'Space', 'Cooking', 'Wildlife'], '', term => {
        field.value = term
        focus(submit)
        run(true)
      }))
  } else run(false)
}

function showList() {
  content.replaceChildren(element('span', 'label', 'On this TV'), element('h1', '', 'My list'))
  const { recent, saved } = library.state
  content.append(management())
  if (!recent.length && !saved.length && !library.state.reading.length && !library.state.phone?.items?.length) {
    content.append(element('p', '', 'While playing, press ↓ and choose + My list to save a video, channel or station.'))
    const row = element('div', 'row')
    row.append(button('Browse videos', () => navigate('Video', true), 'accent'))
    content.append(row)
  }
  section(content, 'Continue watching', recent.filter(item => item.kind !== 'episode'), undefined, true)
  section(content, 'Continue listening', recent.filter(item => item.kind === 'episode'))
  section(content, 'Continue reading', library.state.reading)
  section(content, 'Videos', saved.filter(item => item.kind === 'video'))
  section(content, 'Films and series', saved.filter(item => item.kind === 'movie'))
  section(content, 'Podcasts', saved.filter(item => item.kind === 'podcast'))
  section(content, 'Episodes', saved.filter(item => item.kind === 'episode'))
  section(content, 'Books and manga', saved.filter(item => ['book', 'manga'].includes(item.kind)))
  section(content, 'Live TV', saved.filter(item => item.kind === 'live'))
  section(content, 'Radio', saved.filter(item => item.kind === 'radio'))
  if (typeof renderPaired === 'function') renderPaired(content)
}

function settings() {
  const themes = { 'Dynamic artwork': 'dynamic', 'Pure black': 'oled', 'Midnight': 'midnight' }
  const selected = Object.keys(themes).find(label => themes[label] === library.state.theme)
  const actions = element('div', 'row')
  const clear = button('Clear watch history', () => {
    ask('Clear watch, listening and reading progress on this TV?', 'Clear', () => {
      library.clear()
      clear.textContent = 'History cleared'
    })
  })
  actions.append(clear)
  content.append(element('span', 'label', 'Cosmotune · webOS TV'), element('h1', '', 'Settings'),
    element('h2', '', 'Theme'), chips(Object.keys(themes), selected, label => library.setTheme(themes[label])),
    element('h2', '', 'Library and sources'), management(),
    element('h2', '', 'History'), element('p', '', 'Manage playback and reading progress on this TV.'), actions,
    element('h2', '', 'Playback'),
    element('p', '', 'Use OK to play or pause. Press ← or → to seek, ↓ for controls and Back to return.'),
    element('p', '', 'Playback depends on the source, TV and region.'))
  if (typeof renderLink === 'function') renderLink(content)
}

function navigate(name, move) {
  for (const prior of trail) prior.previous.remove()
  trail.length = 0
  page = name
  column = 0
  for (const tab of tabs) {
    if (tabName(tab) === name) tab.setAttribute('aria-current', 'page')
    else tab.removeAttribute('aria-current')
  }
  content.replaceChildren()
  content.scrollTop = 0
  focus(currentTab())
  if (page === 'Home') return home(move)
  if (page === 'My list') showList()
  else if (page === 'Settings') settings()
  else if (page === 'Watch') watch()
  else if (page === 'Podcasts' || page === 'Read' || page === 'Manga') discover()
  else if (topics[page]) collection()
  else search({ Search: 'video', Radio: 'radio', 'Live TV': 'live' }[page])
  if (move) focus(content.querySelector('input,button'))
}

function back() {
  if (!dialog.hidden) return dismiss()
  if (document.activeElement.tagName === 'INPUT' && !document.activeElement.readOnly) {
    const field = document.activeElement
    field.blur()
    return focus(field)
  }
  if (trail.length) return returnFromDetail()
  if (page !== 'Home') return navigate('Home', false)
  if (content.contains(document.activeElement)) return focus(currentTab())
  ask('Exit Cosmotune?', 'Exit', () => window.close())
}

function move(code) {
  const cells = row => [...row.querySelectorAll('button,input')].filter(node => !node.disabled && node.offsetWidth)
  const rows = [...(dialog.hidden ? $('browse') : dialog).querySelectorAll('.row')].filter(row => cells(row).length)
  const active = document.activeElement
  const row = active.closest('.row')
  if (!row) return focus(dialog.hidden ? currentTab() : dialog.querySelector('button'))
  if (code === 37 || code === 39) {
    const list = cells(row)
    const next = list.indexOf(active) + (code === 37 ? -1 : 1)
    if (list[next]) {
      column = row.classList.contains('grid') ? next : 0
      focus(list[next])
    }
  } else {
    const next = rows[rows.indexOf(row) + (code === 38 ? -1 : 1)]
    if (!next) return
    const list = cells(next)
    if (next === nav) focus(currentTab())
    else if (next.classList.contains('chips')) focus(next.querySelector('[aria-pressed=true]') || list[0])
    else focus(list[Math.min(column, list.length - 1)])
  }
}

document.addEventListener('keydown', event => {
  const code = event.keyCode
  const editing = event.target.tagName === 'INPUT' && !event.target.readOnly
  if (editing && (event.isComposing || [8, 37, 39, 32].includes(code))) return
  if (reader.active()) {
    if (event.repeat && [13, 32].includes(code)) event.preventDefault()
    else if (!reader.key(code)) return
  } else if (playback.active()) {
    if (event.repeat && [13, 32, 179].includes(code)) event.preventDefault()
    else if (!playback.key(code)) return
  } else if ([461, 27, 8].includes(code)) {
    if (!event.repeat) back()
  } else if ([37, 38, 39, 40].includes(code)) move(code)
  else if (code === 13 || code === 32) {
    if (!event.repeat) document.activeElement.click()
  } else return
  event.preventDefault()
})

for (const tab of tabs) tab.onclick = () => navigate(tabName(tab), true)
document.addEventListener('mouseover', event => {
  const button = event.target.closest('button')
  if (button && (dialog.hidden || dialog.contains(button))) button.focus({ preventScroll: true })
})
navigate('Home', false)
setInterval(() => {
  if (!document.hidden && !playback.active()) {
    for (const label of content.querySelectorAll('.guide .subtitle')) if (label.update) label.update()
  }
}, 30000)
