'use strict'

const nav = document.querySelector('nav')
const tabs = [...nav.querySelectorAll('button')]
const content = $('content')
const dialog = $('confirm')
const tabName = tab => tab.getAttribute('aria-label') || tab.textContent
const currentTab = () => nav.querySelector('[aria-current]')
let page = 'Home'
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

function ask(message, action, onAccept) {
  const previous = document.activeElement
  const [cancel, confirm] = dialog.querySelectorAll('button')
  $('question').textContent = message
  confirm.textContent = action
  dialog.hidden = false
  dismiss = cancel.onclick = () => {
    dialog.hidden = true
    focus(previous)
  }
  confirm.onclick = () => { dismiss(); onAccept() }
  cancel.focus()
}

function play(item, node) {
  playback.open(item, () => {
    if (page === 'My list') {
      const index = [...content.querySelectorAll('button')].indexOf(node)
      showList()
      const buttons = content.querySelectorAll('button')
      focus(buttons[Math.min(index, buttons.length - 1)] || currentTab())
    } else {
      for (const refresh of content.querySelectorAll('[data-item]')) refresh.update()
      const recent = node.closest('#recent')
      if (page === 'Home') refreshRecent()
      const replacement = recent && [...recent.querySelectorAll('[data-item]')].find(tile => tile.dataset.item === item.id)
      focus(node.isConnected ? node : replacement || currentTab())
    }
  })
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
  const tile = button('', () => play(item, tile), hero ? 'feature' : 'tile')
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
    const recent = library.progress(item)
    saved.hidden = !library.saved(item)
    progress.hidden = !recent
    if (recent) progress.style.width = (recent.position / recent.total * 100) + '%'
    subtitle.textContent = recent ? 'Resume at ' + clock(recent.position) + ' · ' + item.subtitle : item.subtitle
  }
  tile.update()
  return tile
}

function grid(parent, items, limit) {
  const radio = items.every(item => item.kind === 'radio')
  const columns = radio ? 6 : 4
  let row
  items.slice(0, limit).forEach((item, index) => {
    if (index % columns === 0) {
      row = element('div', 'row grid' + (radio ? ' discs' : ''))
      parent.append(row)
    }
    row.append(tile(item))
  })
}

function section(parent, heading, items, limit) {
  if (!items.length) return
  parent.append(element('h2', '', heading))
  grid(parent, items, limit)
}

// Discard stale replies without replacing newer navigation or interrupting a
// playing item. A failed source still leaves the navigation and retry reachable.
async function load(area, params, draw, move) {
  const owner = document.activeElement
  const busy = element('p', 'loading', 'Loading…')
  area.replaceChildren(busy)
  let items
  try {
    items = await catalogue(params)
  } catch (_) {
    if (!busy.isConnected) return
    const source = { video: 'YouTube', radio: 'Radio Browser', live: 'the TV directory' }[params.kind]
    const row = element('div', 'row')
    row.append(button('Retry', () => load(area, params, draw, true)))
    area.replaceChildren(element('p', '', 'Could not reach ' + source + '. Check your connection and retry.'), row)
  }
  if (items) {
    if (!busy.isConnected) return
    area.replaceChildren()
    if (items.length) draw(items)
    else area.append(element('p', '', 'No matches. Try another search or category.'))
  }
  if (move && !playback.active() && dialog.hidden && (document.activeElement === owner || !owner.isConnected)) {
    focus(area.querySelector('button') || content.querySelector('input,button') || currentTab())
  }
}

function refreshRecent() {
  const holder = $('recent')
  if (!holder) return
  holder.replaceChildren()
  section(holder, 'Continue watching', library.state.recent, 4)
}

function home(move) {
  const featured = element('section')
  const recent = element('section')
  recent.id = 'recent'
  const concerts = element('section')
  const videos = element('section')
  content.append(featured, recent, concerts, videos)
  refreshRecent()
  load(featured, { kind: 'video', query: topics.Music['Live sessions'] }, ([first, ...items]) => {
    const row = element('div', 'row')
    row.append(tile(first, true))
    featured.append(row)
    section(concerts, 'Live sessions', items, 4)
  }, move)
  load(videos, { kind: 'video', query: topics.Video.Nature }, items => {
    section(videos, 'Explore nature', items, 4)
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
  function select(label, move) {
    load(area, { kind: 'video', query: choices[label] }, items => section(area, label, items), move)
  }
  content.append(element('span', 'label', 'YouTube'), element('h1', '', page),
    chips(labels, labels[0], label => select(label, true)), area)
  select(labels[0])
}

function search(kind) {
  const video = kind === 'video'
  const live = kind === 'live'
  const label = video ? 'Search YouTube' : live ? 'Live TV' : 'Radio'
  const placeholder = video ? 'Search videos or paste a YouTube link' : live ? 'Channel in this category' : 'Station name'
  const row = element('div', 'row search')
  const field = element('input')
  const area = element('section')
  let category = categories[0]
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
  function run(move) {
    const query = field.value.trim()
    if (video && !query) {
      field.click()
      return
    }
    const heading = query ? 'Search results' : live ? category : 'Stations'
    load(area, { kind, query, category: category.toLowerCase() }, items => section(area, heading, items), move)
  }
  field.onkeydown = event => {
    if (event.keyCode !== 13 || field.readOnly || event.isComposing) return
    event.preventDefault()
    event.stopPropagation()
    focus(submit)
    run(true)
  }
  content.append(element('span', 'label', video ? 'Video' : live ? 'iptv-org' : 'Radio Browser'), element('h1', '', label))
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
  if (!recent.length && !saved.length) {
    content.append(element('p', '', 'While playing, press ↓ and choose + My list to save a video, channel or station.'))
    const row = element('div', 'row')
    row.append(button('Browse videos', () => navigate('Video', true), 'accent'))
    content.append(row)
  }
  section(content, 'Continue watching', recent)
  section(content, 'Videos', saved.filter(item => item.kind === 'video'))
  section(content, 'Live TV', saved.filter(item => item.kind === 'live'))
  section(content, 'Radio', saved.filter(item => item.kind === 'radio'))
}

function settings() {
  const themes = { 'Dynamic artwork': 'dynamic', 'Pure black': 'oled', 'Midnight': 'midnight' }
  const selected = Object.keys(themes).find(label => themes[label] === library.state.theme)
  const actions = element('div', 'row')
  const clear = button('Clear watch history', () => {
    ask('Clear watch history on this TV?', 'Clear', () => {
      library.clear()
      clear.textContent = 'History cleared'
    })
  })
  actions.append(clear)
  content.append(element('span', 'label', 'Cosmotune · webOS TV'), element('h1', '', 'Settings'),
    element('h2', '', 'Theme'), chips(Object.keys(themes), selected, label => library.setTheme(themes[label])),
    element('h2', '', 'History'), element('p', '', 'My list and playback positions stay on this TV.'), actions,
    element('h2', '', 'Playback'),
    element('p', '', 'Use OK to play or pause. Press ← or → to seek, ↓ for controls and Back to return.'),
    element('p', '', 'YouTube, iptv-org and Radio Browser supply the catalogues. Availability depends on the source and region.'))
}

function navigate(name, move) {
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
  else if (topics[page]) collection()
  else search({ Search: 'video', Radio: 'radio', 'Live TV': 'live' }[page])
  if (move) focus(content.querySelector('input,button'))
}

function back() {
  if (!dialog.hidden) return dismiss()
  if (document.activeElement.tagName === 'INPUT' && !document.activeElement.readOnly) {
    document.activeElement.blur()
    return focus(content.querySelector('input'))
  }
  if (page !== 'Home') return navigate('Home', false)
  if (content.contains(document.activeElement)) return focus(currentTab())
  ask('Exit Cosmotune?', 'Exit', () => window.close())
}

function move(code) {
  const rows = [...(dialog.hidden ? $('browse') : dialog).querySelectorAll('.row')]
  const active = document.activeElement
  const row = active.closest('.row')
  if (!row) return focus(dialog.hidden ? currentTab() : dialog.querySelector('button'))
  const cells = row => [...row.querySelectorAll('button,input')]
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
  if (playback.active()) {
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
