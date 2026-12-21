'use strict'

const plugins = {
  video: { name: 'YouTube', use: 'Home, Music, Video and video search' },
  watch: { name: 'Internet Archive', use: 'Classic films and series' },
  live: { name: 'iptv-org', use: 'Live TV streams' },
  guide: { name: 'epg.pw', use: 'Regional listings for iptv-org' },
  radio: { name: 'Radio Browser', use: 'Station search and playback' },
  schedule: { name: 'BBC, Sveriges Radio and NTS', use: 'Station schedules and direct streams' },
  podcast: { name: 'Apple Podcasts', use: 'Find shows and play publisher audio' },
  book: { name: 'Project Gutenberg', use: 'Search and read text editions' },
  manga: { name: 'Internet Archive · Japanese rare books', use: 'Historical manga scans' },
}
const provider = kind => ({ movie: 'watch', files: 'watch', episode: 'podcast' }[kind] || kind)

// Keep previous shelves and in-flight searches mounted but hidden. Returning
// from an episode or guide restores the query, selection and scroll position.
function detail(node, render) {
  const previous = element('div')
  previous.hidden = true
  trail.push({ previous, node, scroll: content.scrollTop, column })
  $('browse').append(previous)
  previous.append(...content.childNodes)
  const backRow = element('div', 'row')
  backRow.append(button('Back', back))
  content.append(backRow)
  content.scrollTop = column = 0
  render()
  focus([...content.querySelectorAll('button,input')][1] || backRow.firstChild)
}

function returnFromDetail() {
  const prior = trail.pop()
  content.replaceChildren(...prior.previous.childNodes)
  prior.previous.remove()
  if (['My list', 'Settings'].includes(page) && !trail.length) {
    const index = [...content.querySelectorAll('button')].indexOf(prior.node)
    if (page === 'Settings') {
      // Leaving Settings ended any phone pairing request. Recreate the
      // controls and visibility listener before another pairing attempt.
      content.replaceChildren()
      settings()
    } else showList()
    prior.node = content.querySelectorAll('button')[Math.max(0, index)]
  }
  for (const action of content.querySelectorAll('[data-item], [data-refresh], [data-queued]')) action.update()
  column = prior.column
  content.scrollTop = prior.scroll
  focus(prior.node?.isConnected ? prior.node : currentTab())
}

function management() {
  const row = element('div', 'row')
  row.append(button('Downloads', () => detail(document.activeElement, showDownloads)),
    button('Podcast queue', () => detail(document.activeElement, queuePage)),
    button('Plugins', () => detail(document.activeElement, managePlugins)))
  return row
}

function managePlugins() {
  content.append(element('h1', '', 'Plugins'))
  addons.settings(content)
  content.append(element('h2', '', 'Built-in providers'), element('p', '', 'Choose providers for this TV. Downloads remain available.'))
  for (const [key, plugin] of Object.entries(plugins)) {
    const row = element('div', 'row listing')
    const title = description(plugin.name, plugin.use)
    const switcher = button('', () => {
      library.switchPlugin(key)
      update()
    })
    function update() {
      const on = library.enabled(key)
      switcher.textContent = on ? 'On' : 'Off'
      switcher.setAttribute('aria-pressed', String(on))
      switcher.setAttribute('aria-label', plugin.name)
    }
    update()
    row.append(title, switcher)
    content.append(row)
  }
}

function allowed(item, node) {
  if (item.addon) return addons.allowed(item, node)
  const key = item.provider || provider(item.kind)
  if (library.enabled(key)) return true
  ask(plugins[key].name + ' is off. Turn it on?', 'Turn on', () => {
    library.switchPlugin(key)
    openItem(item, node)
  })
  return false
}

function unavailable(area, plugin) {
  const row = element('div', 'row')
  row.append(button('Turn on', () => {
    library.switchPlugin(plugin)
    navigate(page, true)
  }))
  area.replaceChildren(element('p', '', plugins[plugin].name + ' is off on this TV.'), row)
}

function emptyMessage(kind) {
  return {
    guide: 'No matching live channels with listings. Try another region or return to the full channel list.',
    schedule: 'No upcoming programmes published. You can still listen live.',
    files: 'This title has no public MP4 that can play on this TV.',
    episode: 'No public HTTPS audio episodes for this show.',
  }[kind] || 'No matches. Try another search or category.'
}

function saveButton(item) {
  const save = button('', () => { library.toggle(item); update() })
  save.dataset.refresh = ''
  save.update = update
  function update() {
    save.textContent = library.saved(item) ? '✓ My list' : '+ My list'
    save.setAttribute('aria-pressed', String(library.saved(item)))
  }
  update()
  return save
}

function description(title, subtitle) {
  const info = element('span', 'description')
  info.append(element('strong', '', title), element('span', 'subtitle', subtitle))
  return info
}

function openItem(item, node) {
  if (!allowed(item, node)) return
  if (item.addon) return detail(node, () => addons.title(item))
  if (item.kind === 'movie' && !item.url) return detail(node, () => movie(item))
  if (item.kind === 'podcast') return detail(node, () => podcast(item))
  play(item, node)
}

function watch() {
  const categories = {
    Films: 'feature_films', Series: 'classic_tv', 'Silent era': 'silent_films',
    'Film noir': 'film_noir', 'Sci-fi': 'SciFi_Horror', Cartoons: 'classic_cartoons',
  }
  let chosen = 'Films'
  const shows = ['Sherlock Holmes', 'Bonanza', 'One Step Beyond', 'Dragnet', 'The Lucy Show']
  const area = element('section')
  const series = element('section')
  const { row, field } = searchBox('Search films in this collection', run)
  function run(move) {
    const query = field.value.trim()
    const title = query || (chosen === 'Series' ? 'Classic TV' : chosen)
    load(area, { kind: 'watch', category: categories[chosen], query }, items => section(area, title, items), move)
  }
  function change(label) {
    chosen = label
    const tv = chosen === 'Series'
    field.placeholder = tv ? 'Search shows and episodes' : 'Search films in this collection'
    field.setAttribute('aria-label', field.placeholder)
    field.value = tv ? shows[0] : ''
    series.replaceChildren()
    if (tv) series.append(chips(shows, shows[0], name => { field.value = name; run(true) }))
    run(!tv)
  }
  const sources = chips(Object.keys(categories), chosen, change)
  sources.append(button('More sources', () => detail(document.activeElement, addons.sources)))
  content.append(element('span', 'label', 'Internet Archive'), element('h1', '', 'Watch'),
    sources, series, row, area)
  run(false)
}

function movie(item) {
  const actions = element('div', 'row')
  actions.append(saveButton(item))
  const area = element('section')
  content.append(element('h1', '', item.title), element('p', '', item.subtitle), actions, area)
  load(area, { kind: 'files', id: item.id }, sources => {
    for (const source of sources) {
      const row = element('div', 'row listing')
      const target = sources.length === 1 ? { ...item, url: source.url }
        : { ...item, id: item.id + '/' + source.name, title: source.name, url: source.url }
      const action = button('', () => play(target, action), 'accent')
      const info = description(sources.length === 1 ? item.title : source.name)
      action.dataset.refresh = ''
      action.update = () => {
        const recent = library.progress(target)
        action.textContent = recent ? 'Resume' : 'Play'
        info.lastChild.textContent = ['MP4', source.height ? source.height + 'p' : '', recent ? clock(recent.position) : ''].filter(Boolean).join(' · ')
      }
      action.update()
      row.append(info, action)
      area.append(row)
    }
  }, true)
}

function discover() {
  const kind = { Read: 'book', Manga: 'manga', Podcasts: 'podcast' }[page]
  const area = element('section')
  const hint = { book: 'Search by author or book title', manga: 'Search historical manga', podcast: 'Search podcasts' }
  const { row, field } = searchBox(hint[kind], run)
  const heading = { book: 'Popular books', manga: 'Japanese woodblock prints', podcast: 'Science podcasts' }
  function run(move) {
    const query = field.value.trim()
    load(area, { kind, query }, items => section(area, query ? 'Search results' : heading[kind], items), move)
  }
  content.append(element('span', 'label', plugins[kind].name), element('h1', '', page), row)
  if (kind === 'book' || kind === 'podcast') {
    const actions = element('div', 'row')
    if (kind === 'podcast') actions.append(button('Podcast queue', () => detail(document.activeElement, queuePage)))
    actions.append(button('Downloads', () => detail(document.activeElement, showDownloads)))
    content.append(actions)
  }
  content.append(area)
  run(false)
}

function podcast(show) {
  const actions = element('div', 'row')
  actions.append(saveButton(show), button('Podcast queue', () => detail(document.activeElement, queuePage)))
  const area = element('section')
  content.append(element('h1', '', show.title), element('p', '', show.subtitle), actions, area)
  load(area, { kind: 'episode', id: show.id }, items => {
    for (const item of items) area.append(episodeRow(item))
  }, true)
}

function episodeRow(item, index) {
  const row = element('div', 'row listing')
  const start = button('', () => play(item, start))
  const info = description(item.title)
  start.dataset.refresh = ''
  start.update = () => {
    const recent = library.progress(item)
    start.textContent = recent ? 'Resume' : 'Play'
    info.lastChild.textContent = [index === undefined ? item.date : item.subtitle, item.duration, recent ? clock(recent.position) : '']
      .filter(Boolean).join(' · ')
  }
  start.update()
  row.append(info, start)
  if (index !== undefined) {
    if (index > 0) row.append(button('Play first', () => {
      library.dequeue(item)
      library.state.queue.unshift(item)
      library.write()
      drawQueue(0)
    }))
    row.append(button('Remove', () => { library.dequeue(item); drawQueue(index) }))
  } else {
    const add = button('', () => {
      if (library.queued(item)) library.dequeue(item)
      else if (!library.enqueue(item)) {
        add.textContent = 'Queue full'
        return
      }
      add.update()
    })
    add.dataset.queued = item.id
    add.update = () => {
      add.textContent = library.queued(item) ? '✓ Queued' : '+ Queue'
      add.setAttribute('aria-pressed', String(library.queued(item)))
    }
    add.update()
    row.append(add, downloads.control(item))
  }
  return row
}

function queuePage() {
  const queue = element('section')
  queue.id = 'queue'
  content.append(element('h1', '', 'Podcast queue'), queue)
  drawQueue()
}

function drawQueue(index) {
  const area = $('queue')
  area.replaceChildren()
  if (!library.state.queue.length) area.append(element('p', '', 'Choose + Queue beside an episode to listen to it next.'))
  library.state.queue.forEach((item, i) => area.append(episodeRow(item, i)))
  if (index !== undefined) {
    const row = area.children[Math.min(index, area.children.length - 1)]
    focus(row.querySelector('button') || content.querySelector('button'))
  }
}

async function showDownloads() {
  const area = element('section')
  content.append(element('h1', '', 'Downloads'), area)
  try {
    const items = await downloads.all()
    if (!area.isConnected) return
    const empty = () => area.append(element('p', '', 'Download a book from its reader or choose Download beside a podcast episode.'))
    if (!items.length) empty()
    for (const { item, size } of items) {
      const row = element('div', 'row listing')
      const start = button(item.kind === 'book' ? 'Read' : 'Play', async () => {
        const data = await downloads.get(item).catch(() => null)
        if (!content.contains(row) || playback.active() || reader.active()) return
        if (data) play(item, start, data)
        else start.textContent = 'File unavailable'
      })
      const remove = button('Remove', () => ask('Remove this download from the TV?', 'Remove', async () => {
        try {
          await downloads.remove(item)
          row.remove()
          if (!area.children.length) empty()
          if (content.contains(area)) focus(area.querySelector('button') || content.querySelector('button'))
        } catch (_) { remove.textContent = 'Retry removal' }
      }))
      row.append(description(item.title, item.subtitle + ' · ' + (size / 1048576).toFixed(1) + ' MB'), start, remove)
      area.append(row)
    }
  } catch (_) {
    area.append(element('p', '', 'Download storage is unavailable on this TV.'))
  }
}
