'use strict'

const nav = document.querySelector('nav')
const tabs = [...nav.querySelectorAll('button')]
const content = $('content')
const dialog = $('confirm')
const tabName = tab => tab.textContent.trim()
const currentTab = () => nav.querySelector('[aria-current]')
let page = 'Home'
const trail = []
let dismiss
let column = 0
let lastControl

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
  if (!node || !node.isConnected || node.disabled || node.closest('[hidden]')) return
  node.focus({ preventScroll: true })
  const row = node.closest('.row')
  if (!row || row === nav || !content.contains(node)) return
  if (row.classList.contains('feature-actions')) content.scrollTop = 0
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
      if (!trail.length) refreshContinue()
      if (content.querySelector('#queue')) return drawQueue(0)
      const replacement = [...content.querySelectorAll('[data-item]')].find(tile => tile.dataset.item === item.id)
      focus(node.isConnected ? node : replacement || currentTab())
    }
  }
  if (item.kind === 'book' || item.kind === 'manga') reader.open(item, after, file)
  else playback.open(item, after, file)
}

function tile(item) {
  const tile = button('', () => openItem(item, tile), 'tile')
  tile.dataset.item = item.id
  const cover = artwork(item)
  const title = element('strong', '', item.title)
  const subtitle = element('span', 'subtitle', item.subtitle)
  const progress = element('span', 'progress')
  const saved = element('span', 'saved', '✓')
  saved.setAttribute('aria-label', 'In My list')
  if (item.duration) cover.append(element('span', 'duration', item.duration))
  tile.append(cover, title, subtitle)
  cover.append(progress, saved)
  tile.update = () => {
    const mark = library.bookmark(item)
    const recent = mark || library.progress(item)
    saved.hidden = !library.saved(item)
    progress.hidden = !recent
    if (recent) progress.style.width = (recent.position / recent.total * 100) + '%'
    const at = mark ? item.kind === 'manga' ? 'page ' + (mark.position + 1) : Math.floor(mark.position * 100 / mark.total) + '%'
      : recent ? clock(recent.position) : ''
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
      else if (page === 'Video') refreshVideo()
      else refreshContinue()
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

// Place unfinished items in their own mode even when the online catalogue is
// slow or unavailable. Older YouTube history remains visible in Video.
function continueShelf() {
  const section = element('section')
  section.id = 'continue'
  content.append(section)
  return section
}

function refreshContinue(area = content.querySelector('#continue')) {
  if (!area) return
  const { recent, reading } = library.state
  const others = item => item.id !== area.promoted
  area.replaceChildren()
  if (area.hidden) return
  if (page === 'Music' || page === 'Watch') {
    const matches = recent.filter(item => page === 'Music' ? item.kind === 'video' && item.mode === 'Music' : item.kind === 'movie')
    section(area, 'Continue watching', matches, 4, true)
  } else if (page === 'Podio') {
    section(area, 'Continue listening', recent.filter(item => item.kind === 'episode' && others(item)), 5)
  } else {
    section(area, 'Continue reading', reading.filter(item => item.kind === (page === 'Manga' ? 'manga' : 'book') && others(item)), 5)
  }
}

// Discard stale replies without replacing newer navigation or interrupting a
// playing item. A failed source still leaves the navigation and retry reachable.
async function load(area, params, draw, move) {
  const owner = document.activeElement
  const plugin = provider(params.kind)
  if (!library.enabled(plugin)) return unavailable(area, plugin)
  const busy = element('p', 'loading', 'Loading ' + plugins[plugin].name + '…')
  busy.setAttribute('role', 'status')
  area.replaceChildren(busy)
  let items
  try {
    items = await catalogue(params)
    if (params.kind === 'video' && library.state.hideShorts) items = items.filter(item => !item.short)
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
  if (move && content.contains(area) && !playback.active() && !reader.active() && dialog.hidden &&
      (document.activeElement === owner || (!owner.isConnected && document.activeElement === document.body))) {
    const target = typeof move === 'function' && move()
    focus(target || area.querySelector('button') || content.querySelector('input,button') || currentTab())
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

function homeSections() {
  const panel = element('section')
  function render(selected, action) {
    panel.replaceChildren()
    const order = library.orderedShelves()
    for (const id of order) {
      const pinned = library.state.homePins.includes(id)
      const row = element('div', 'row')
      const name = library.shelves[id]
      const group = order.filter(key => library.state.homePins.includes(key) === pinned)
      const controls = []
      for (const [label, delta] of [[(pinned ? 'Unpin ' : 'Pin ') + name, 0], ['Move up', -1], ['Move down', 1]]) {
        if (delta && !group[group.indexOf(id) + delta]) continue
        const control = button(label, () => {
          if (library.arrange(id, delta)) render(id, delta)
          else control.textContent = 'Could not save · Retry'
        })
        if (delta) control.setAttribute('aria-label', label + ' · ' + name)
        controls.push({ control, delta })
        row.append(control)
      }
      panel.append(row)
      if (id === selected) focus((controls.find(c => c.delta === action) || controls[0]).control)
    }
  }
  render()
  return panel
}

function homeRow(parent, title, items) {
  section(parent, title, items, 4)
  if (items.length <= 4) return
  const row = element('div', 'row')
  const more = button('Show all ' + items.length, () => {
    const first = parent.querySelectorAll('button').length - 1
    row.remove()
    grid(parent, items.slice(4))
    focus(parent.querySelectorAll('button')[first])
  })
  row.append(more)
  parent.append(row)
}

function home(move) {
  const featured = element('section')
  const recent = element('section')
  recent.id = 'recent'
  const concerts = element('section')
  const videos = element('section')
  const sections = { spotlight: featured, progress: recent, live: concerts, nature: videos }
  content.append(...library.orderedShelves().map(id => sections[id]))
  refreshRecent()
  if (!library.enabled('video')) return unavailable(featured, 'video')
  const seen = new Set(library.state.recent.filter(item => item.kind === 'video').slice(0, 4).map(item => 'video:' + item.id))
  load(featured, { kind: 'video', query: discoverVideo.musicQuery('Live sessions') }, results => {
    const items = discoverVideo.unique(results, seen).map(item => ({ ...item, mode: 'Music' }))
    if (!items.length) return
    featured.append(spotlight(items.slice(0, 5), 'Featured · YouTube', 'Home'))
    homeRow(concerts, 'Live sessions', items.slice(1))
  }, move)
  load(videos, { kind: 'video', query: topics.Video.Nature }, items => {
    homeRow(videos, 'Explore nature', discoverVideo.unique(items, seen))
  })
}

function chips(labels, chosen, select) {
  const row = element('div', 'row chips')
  for (const label of labels) {
    const choice = button(label, () => {
      for (const node of row.querySelectorAll('[aria-pressed]')) node.setAttribute('aria-pressed', String(node === choice))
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
  const feature = element('section')
  let current = labels[0]
  function select(label, move) {
    current = label
    feature.replaceChildren()
    const query = video ? choices[label] : discoverVideo.musicQuery(label)
    load(area, { kind: 'video', query }, items => {
      const unique = discoverVideo.unique(items)
      const titles = video ? unique : unique.map(item => ({ ...item, mode: 'Music' }))
      feature.append(spotlight(titles.slice(0, 5), label + ' · YouTube', video ? 'Video' : 'Music'))
      if (video) {
        const shelf = $('video-history')
        if (!shelf) return
        shelf.topic = label
        discoverVideo.videoShelf(titles)
      } else section(area, label, titles.slice(1))
    }, move && (() => feature.querySelector('.feature')))
  }
  const filters = chips(labels, labels[0], label => select(label, true))
  content.append(filters, feature)
  if (page === 'Video') {
    const history = element('section')
    history.id = 'video-history'
    content.append(history)
    if (library.enabled('video')) refreshVideo()
  } else {
    refreshContinue(continueShelf())
    if (library.enabled('video')) discoverVideo.music(filters, () => select(current, false))
  }
  content.append(area)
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
  const submit = button('Search', () => {
    if (content.contains(field) && !row.hidden) run(true)
  }, 'accent')
  row.append(field, submit)
  field.onkeydown = event => {
    if (event.keyCode !== 13 || field.readOnly || event.isComposing) return
    event.preventDefault()
    event.stopPropagation()
    if (event.repeat || !content.contains(field) || row.hidden) return
    focus(submit)
    submit.click()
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

let returnToSettingsSearch

function settings(previousSearch) {
  returnToSettingsSearch = null
  const options = element('div', 'row')
  function preference(title, key) {
    const option = button('', () => {
      library.state[key] = !library.state[key]
      library.write()
      update()
    })
    function update() {
      option.textContent = title + ' · ' + (library.state[key] ? 'On' : 'Off')
      option.setAttribute('aria-pressed', String(!!library.state[key]))
    }
    update()
    options.append(option)
    return option
  }
  const shorts = preference('Hide Shorts', 'hideShorts')
  const captions = preference('Caption background', 'captionBackground')
  const results = element('section', 'settings-results')
  const search = searchBox('Search settings', findSettings)
  function findSettings(move) {
    returnToSettingsSearch = null
    const words = search.field.value.toLowerCase().trim().split(/\s+/).filter(Boolean)
    results.replaceChildren()
    const synonyms = new Map([[shorts, 'video remove disable short videos reels'], [captions, 'subtitles cc contrast text watch']])
    if (!words.length) return
    for (const target of content.querySelectorAll('button')) {
      if (results.contains(target) || target === search.submit || !target.offsetWidth) continue
      const name = target.textContent.toLowerCase() + ' ' + (synonyms.get(target) || '')
      if (!words.every(word => name.includes(word))) continue
      const row = element('div', 'row')
      const result = button(target.textContent, () => {
        returnToSettingsSearch = result
        focus(target)
      })
      row.append(result)
      results.append(row)
    }
    if (!results.children.length) results.append(element('p', '', 'No matching settings.'))
    if (move) focus(results.querySelector('button') || search.field)
  }
  search.field.oninput = () => { returnToSettingsSearch = null; results.replaceChildren() }
  const themes = { 'Dynamic artwork': 'dynamic', 'Pure black': 'oled', 'Midnight': 'midnight' }
  const selected = Object.keys(themes).find(label => themes[label] === library.state.theme)
  const actions = element('div', 'row')
  const tools = management()
  tools.append(button('Check for updates', () => detail(document.activeElement, updates)))
  const clear = button('Clear watch history', () => {
    ask('Clear watch, listening and reading progress on this TV?', 'Clear', () => {
      library.clear()
      clear.textContent = 'History cleared'
    })
  })
  actions.append(clear)
  content.append(element('span', 'label', 'Cosmotune · webOS TV'), element('h1', '', 'Settings'),
    search.row, results,
    element('h2', '', 'Theme'), chips(Object.keys(themes), selected, label => library.setTheme(themes[label])),
    element('h2', '', 'Home sections'), homeSections(),
    element('h2', '', 'Library, sources and updates'), tools,
    queueDownloads.formatOptions(),
    element('h2', '', 'History'), element('p', '', 'Manage playback and reading progress on this TV.'), actions,
    element('h2', '', 'Video'), options,
    element('p', '', 'Caption background applies to built-in Watch subtitles. YouTube has its own caption controls.'),
    element('h2', '', 'Playback'), playback.audioOptions(),
    element('p', '', 'Pure Audio plays on-demand titles at 1×. Turn it off to return to your saved speed where supported. YouTube keeps the video visible.'),
    element('p', '', 'Use OK to play or pause. Press ← or → to seek, ↓ for controls and Back to return.'),
    element('p', '', 'Playback depends on the source, TV and region.'))
  if (typeof renderLink === 'function') renderLink(content)
  if (previousSearch) {
    search.field.value = previousSearch.query
    if (previousSearch.submitted) {
      findSettings(false)
      returnToSettingsSearch = results.querySelectorAll('button')[previousSearch.index] || null
    }
  }
}

function updates() {
  const result = element('section', 'release')
  const status = element('span')
  status.setAttribute('role', 'status')
  const row = element('div', 'row')
  const refresh = button('Check again', check)
  row.append(refresh, status)
  content.append(element('h1', '', 'Cosmotune updates'), row, result)
  async function check() {
    if (refresh.getAttribute('aria-busy') === 'true') return
    refresh.setAttribute('aria-busy', 'true')
    result.replaceChildren()
    status.textContent = 'Checking GitHub for the latest release…'
    try {
      const info = await request('release', {})
      if (!content.contains(result)) return
      status.textContent = !info.newer ? info.latest === info.installed ? 'Up to date' : 'This build is ahead of the published release.'
        : info.packaged ? 'Update available' : 'New release · The LG package is not available yet.'
      result.append(element('h2', '', 'Installed ' + info.installed + '  ·  Latest ' + info.latest))
      if (info.newer && info.packaged) {
        const help = element('div', 'row')
        const code = element('canvas')
        code.setAttribute('aria-label', 'Official Cosmotune release on GitHub')
        drawCode(code, info.page)
        help.append(code, description('Scan for the official release on GitHub',
          'On a computer, download Cosmotune-webOS.ipk from this release and install it with LG Developer Mode and the webOS CLI.'))
        result.append(help)
      }
      if (info.highlights.length) {
        const list = element('ul')
        for (const note of info.highlights) list.append(element('li', '', note))
        result.append(element('h2', '', 'Release highlights'), list)
      } else result.append(element('p', '', 'No highlights were published for this release.'))
    } catch (_) {
      status.textContent = 'Could not check for updates. Check your connection and try again.'
    } finally { refresh.removeAttribute('aria-busy') }
  }
  check()
}

function navigate(name, move) {
  returnToSettingsSearch = null
  for (const prior of trail) prior.previous.remove()
  trail.length = 0
  page = name
  document.documentElement.style.removeProperty('--tint')
  document.documentElement.style.removeProperty('--wash')
  lastControl = null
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
  else if (page === 'Podio' || page === 'Read' || page === 'Manga') discover()
  else if (topics[page]) collection()
  else search('video')
  if (move) focus(cells(content)[0])
}

// A detail page keeps the search behind it mounted. Unwind to the closest
// search for this mode, or enter the global Search tab when none is available.
function openSearch(edit = true) {
  const fieldIn = root => root.querySelector('.search:not([hidden]) input:not([placeholder^="https:"])')
  if (!fieldIn(content)) {
    const source = [...trail].reverse().find(entry => fieldIn(entry.previous))
    if (source) {
      while (trail.includes(source)) returnFromDetail()
    } else {
      // Saved hides the local search row. Reopen Discover in this mode.
      navigate(['Watch', 'Podio', 'Read', 'Manga', 'Settings'].includes(page) ? page : 'Search', false)
    }
  }
  const field = fieldIn(content)
  if (field) {
    lastControl = null
    focus(field)
    if (edit) field.click()
  }
}

function back() {
  if (!dialog.hidden) return dismiss()
  if (document.activeElement.tagName === 'INPUT' && !document.activeElement.readOnly) {
    const field = document.activeElement
    field.blur()
    return focus(field)
  }
  if (trail.length) return returnFromDetail()
  if (page === 'Settings' && returnToSettingsSearch) {
    const restore = returnToSettingsSearch
    returnToSettingsSearch = null
    return focus(restore)
  }
  if (page !== 'Home') return navigate('Home', false)
  if (content.contains(document.activeElement)) {
    content.scrollTop = 0
    lastControl = null
    return focus(currentTab())
  }
  ask('Exit Cosmotune?', 'Exit', () => window.close())
}

function cells(row) {
  return [...row.querySelectorAll('button,input')].filter(node => !node.disabled && node.offsetWidth)
}

function move(code) {
  const active = document.activeElement
  const row = active.closest('.row')
  if (!row) return focus(dialog.hidden ? currentTab() : dialog.querySelector('button'))
  if (row === nav) {
    if (code === 38 || code === 40) return focus(tabs[tabs.indexOf(active) + (code === 38 ? -1 : 1)])
    if (code !== 39) return
    if (active !== currentTab()) return active.click()
    if (page === 'Search' && trail.length) return openSearch(false)
    if (lastControl && content.contains(lastControl) && lastControl.offsetWidth) return focus(lastControl)
    return focus(content.querySelector('.feature') || cells(content)[0])
  }
  if (code === 37 || code === 39) {
    const list = cells(row)
    const next = list.indexOf(active) + (code === 37 ? -1 : 1)
    if (next < 0 && dialog.hidden) {
      lastControl = active
      focus(currentTab())
    } else if (list[next]) {
      column = row.classList.contains('grid') ? [...row.children].indexOf(list[next].closest('.resume-tile') || list[next]) : 0
      focus(list[next])
    }
  } else {
    const rows = [...(dialog.hidden ? content : dialog).querySelectorAll('.row')].filter(row => cells(row).length)
    if (dialog.hidden) rows.unshift(nav)
    const next = rows[rows.indexOf(row) + (code === 38 ? -1 : 1)]
    if (!next) return
    const list = next.classList.contains('grid') ? cells(next).filter(cell => cell.classList.contains('tile')) : cells(next)
    if (next === nav) focus(currentTab())
    else if (next.classList.contains('chips')) focus(next.querySelector('[aria-pressed=true]') || list[0])
    else focus(list[next.classList.contains('grid') ? Math.min(column, list.length - 1) : 0])
  }
}

document.addEventListener('keydown', event => {
  const code = event.keyCode
  const editing = event.target.tagName === 'INPUT' && !event.target.readOnly
  if (editing && (event.isComposing || [8, 37, 39, 32].includes(code))) return
  if (!dialog.hidden) {
    if ([461, 27, 8].includes(code)) dismiss()
    else if ([37, 38, 39, 40].includes(code)) move(code)
    else if ((code === 13 || code === 32) && !event.repeat) document.activeElement.click()
  } else if (reader.active()) {
    if (event.repeat && [13, 32].includes(code)) event.preventDefault()
    else if (!reader.key(code)) return
  } else if (playback.active()) {
    if (event.repeat && [13, 32, 179].includes(code)) event.preventDefault()
    else if (!playback.key(code)) return
  } else if (event.key === 'Search' || event.key === 'BrowserSearch' || (event.ctrlKey && code === 75)) {
    if (!event.repeat) openSearch()
  } else if ([461, 27, 8].includes(code)) {
    if (!event.repeat) back()
  } else if ([37, 38, 39, 40].includes(code)) move(code)
  else if (code === 13 || code === 32) {
    if (!event.repeat) document.activeElement.click()
  } else return
  event.preventDefault()
})

for (const tab of tabs) tab.onclick = () => navigate(tabName(tab), true)
// Replacing a detail view under a stationary pointer fires mouseover again.
// Only real movement should take focus away from the remote's restored row.
document.addEventListener('mousemove', event => {
  const button = event.target.closest('button')
  if (button && button !== document.activeElement && (dialog.hidden || dialog.contains(button))) button.focus({ preventScroll: true })
})
navigate('Home', false)
queueDownloads.start()
radioReminders.start()
setInterval(() => {
  if (!document.hidden && !playback.active()) {
    for (const label of content.querySelectorAll('.guide .subtitle')) if (label.update) label.update()
  }
}, 30000)
