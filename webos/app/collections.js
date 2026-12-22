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
  'novel-full': { name: 'NovelFull', use: 'English' },
  'novel-novgo': { name: 'AllNovelFull', use: 'English' },
  'novel-chi': { name: 'Chireads', use: 'French' },
  'novel-hall': { name: 'NovelHall', use: 'English' },
  'novel-wuxia': { name: 'WuxiaWorldSite', use: 'English' },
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
  if (!trail.length) refreshContinue()
  column = prior.column
  content.scrollTop = prior.scroll
  const replacement = prior.node?.dataset.item && [...content.querySelectorAll('[data-item]')]
    .find(tile => tile.dataset.item === prior.node.dataset.item)
  focus(prior.node?.isConnected ? prior.node : replacement || currentTab())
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
  content.append(element('h2', '', 'Web novels'))
  novelManagement()
  content.append(element('h2', '', 'Built-in providers'), element('p', '', 'Choose providers for this TV. Downloads remain available.'))
  for (const [key, plugin] of Object.entries(plugins)) {
    if (key.startsWith('novel-')) continue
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

function novelManagement() {
  const note = element('p', '', 'Add an iReader provider to browse its public chapters on this TV.')
  content.append(note)
  for (const [key, plugin] of Object.entries(plugins)) {
    if (!key.startsWith('novel-')) continue
    const row = element('div', 'row listing')
    const browse = button('Browse', () => detail(browse, () => novelList(key)))
    let checking = false
    const toggle = button('', async () => {
      if (checking) return
      if (!library.enabled(key)) {
        checking = true
        toggle.textContent = 'Checking…'
        try {
          const items = await catalogue({ kind: key })
          if (!items.length) throw new Error()
        } catch (_) {
          note.textContent = plugin.name + ' is unavailable. Try a different provider or retry later.'
          return
        } finally {
          checking = false
          update()
        }
        if (!content.contains(row) || library.enabled(key)) return
      }
      library.switchPlugin(key)
      update()
      note.textContent = plugin.name + (library.enabled(key) ? ' added. Choose Browse to pick a title.' : ' removed. Your saved chapters are kept.')
    })
    function update() {
      browse.hidden = !library.enabled(key)
      toggle.textContent = browse.hidden ? 'Add' : 'Remove'
      toggle.setAttribute('aria-label', toggle.textContent + ' ' + plugin.name)
      browse.setAttribute('aria-label', 'Browse ' + plugin.name)
    }
    update()
    row.append(description(plugin.name, plugin.use), browse, toggle)
    content.append(row)
  }
}

function novelList(kind, book) {
  const area = element('section')
  const title = book ? book.title : plugins[kind].name
  content.append(element('h1', '', title), area)
  load(area, book ? { kind, id: book.id } : { kind }, items => {
    const list = element('section')
    const { row, field } = searchBox(book ? 'Find a chapter' : 'Find a title', () => draw(true))
    function draw(move) {
      const query = field.value.trim().toLowerCase()
      const matches = items.filter(item => item.title.toLowerCase().includes(query))
      list.replaceChildren(element('p', '', matches.length + (book ? ' chapters listed' : ' titles listed')))
      let offset = 0
      function more() {
        const start = offset
        for (const item of matches.slice(offset, offset + 30)) {
          const line = element('div', 'row listing')
          const action = button(book ? 'Read' : 'Chapters', () => {
            if (book) openItem({ ...item, subtitle: title }, action)
            else detail(action, () => novelList(kind, item))
          })
          action.setAttribute('aria-label', action.textContent + ' ' + item.title)
          line.append(description(item.title, book ? title : plugins[kind].name), action)
          list.append(line)
          if (offset++ === start && (move || start)) focus(action)
        }
        if (offset < matches.length) {
          const next = element('div', 'row')
          next.append(button('Show more', () => { next.remove(); more() }))
          list.append(next)
        }
      }
      more()
    }
    area.append(row, list)
    draw(false)
  }, true)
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
    files: '0 compatible sources. This title has no public MP4 that can play on this TV.',
    episode: 'No public HTTPS audio episodes for this show.',
  }[kind] || 'No matches. Try another search or category.'
}

function saveButton(item) {
  const save = button('', () => {
    library.toggle(item)
    update()
    for (const tile of content.querySelectorAll('[data-item]')) {
      if (tile.dataset.item === item.id) tile.update()
    }
  })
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
  const feature = element('section')
  const series = element('section')
  const { row, field } = searchBox('Search films in this collection', run)
  function run(move) {
    const query = field.value.trim()
    const title = query || (chosen === 'Series' ? 'Classic TV' : chosen)
    feature.replaceChildren()
    recent.hidden = !!query
    refreshContinue()
    load(area, { kind: 'watch', category: categories[chosen], query }, items => {
      if (!query) feature.append(spotlight(items.slice(0, 5), chosen, 'Watch'))
      section(area, title, query ? items : items.slice(1))
    }, move && (() => feature.querySelector('.feature')))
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
  sources.append(button('Live TV', () => detail(document.activeElement, () => search('live'))))
  row.append(button('More sources', () => detail(document.activeElement, addons.sources)))
  content.append(sources, series, row, feature)
  const recent = continueShelf()
  content.append(area)
  run(false)
}

function movie(item) {
  const actions = element('div', 'row')
  actions.append(saveButton(item))
  const area = element('section')
  content.append(titleHeader(item), actions, area)
  focus(actions.firstChild)
  load(area, { kind: 'files', id: item.id }, sources => sourceList(area, item, sources), () => area.querySelector('.listing button'))
}

function sourceList(area, item, sources) {
  const list = element('section')
  const group = source => item.addon ? source.format : source.height ? source.height + 'p' : 'Unlisted'
  const groups = [...new Set(sources.map(group))]
  area.append(element('h2', '', 'Choose source · ' + sources.length))
  if (groups.length > 1) {
    const labels = ['All · ' + sources.length, ...groups.map(name => name + ' · ' + sources.filter(s => group(s) === name).length)]
    for (let i = 0; i < labels.length; i += 5) {
      const filters = chips(labels.slice(i, i + 5), labels[0], label => {
        for (const node of area.querySelectorAll('.chips button')) node.setAttribute('aria-pressed', String(node.textContent === label))
        draw(groups[labels.indexOf(label) - 1])
      })
      area.append(filters)
    }
  }
  area.append(list)
  function draw(filter) {
    list.replaceChildren()
    for (const source of sources) {
      if (filter && filter !== group(source)) continue
      const row = element('div', 'row listing')
      const target = item.addon || sources.length === 1 ? { ...item, url: source.url }
        : { ...item, id: item.id + '/' + source.name, title: source.name, url: source.url }
      const action = button('', () => play(target, action), 'accent')
      const info = description(source.name || item.title)
      action.dataset.refresh = ''
      action.update = () => {
        const recent = library.progress(target)
        action.textContent = recent ? 'Resume' : 'Play'
        info.lastChild.textContent = [source.format || 'MP4', source.height && source.height + 'p', source.codec,
          source.size > 0 && (source.size / 1048576).toFixed(1) + ' MiB', source.note, recent && clock(recent.position) + ' played']
          .filter(Boolean).join(' · ')
      }
      action.update()
      row.append(info, action)
      list.append(row)
    }
  }
  draw()
}

function discover() {
  const mode = page
  const kind = { Read: 'book', Manga: 'manga', Podio: 'podcast' }[mode]
  const area = element('section')
  const feature = element('section')
  const hint = { book: 'Search by author or book title', manga: 'Search historical manga', podcast: 'Search podcasts' }
  const { row, field } = searchBox(hint[kind], run)
  const heading = { book: 'Popular books', manga: 'Japanese woodblock prints', podcast: 'Science podcasts' }
  function run(move) {
    const query = field.value.trim()
    recent.hidden = !!query
    recent.promoted = null
    refreshContinue()
    feature.replaceChildren()
    load(area, { kind, query }, items => {
      if (query) return section(area, 'Search results', items)
      const unfinished = kind === 'podcast'
        ? library.state.recent.find(item => item.kind === 'episode')
        : library.state.reading.find(item => item.kind === kind && library.enabled(item.provider || kind))
      const titles = unfinished ? discoverVideo.unique([unfinished, ...items]) : items
      if (unfinished) {
        recent.promoted = unfinished.id
        refreshContinue(recent)
      }
      feature.append(spotlight(titles.slice(0, 5), plugins[kind].name, mode))
      section(area, heading[kind], titles.slice(1))
    }, move && (() => feature.querySelector('.feature')))
  }
  const first = kind === 'podcast' ? 'Podcasts' : 'Discover'
  const actions = chips([first, 'Saved'], first, label => {
    row.hidden = label === 'Saved'
    if (!row.hidden) return run(false)
    recent.hidden = true
    refreshContinue()
    feature.replaceChildren()
    area.replaceChildren()
    const saved = library.state.saved.filter(item => item.kind === kind || (kind === 'podcast' && item.kind === 'episode'))
    if (saved.length) section(area, 'Saved', saved)
    else area.append(element('p', '', 'Choose + My list on a title to save it here.'))
  })
  if (kind === 'podcast') {
    actions.append(button('Live radio', () => detail(document.activeElement, () => search('radio'))),
      button('Podcast queue', () => detail(document.activeElement, queuePage)))
  }
  if (kind === 'book') actions.append(button('Web novels', () => detail(document.activeElement, () => {
    content.append(element('h1', '', 'Web novels'))
    novelManagement()
  })))
  if (kind !== 'manga') actions.append(button('Downloads', () => detail(document.activeElement, showDownloads)))
  content.append(actions, row, feature)
  const recent = continueShelf()
  content.append(area)
  run(false)
}

function podcast(show) {
  const actions = element('div', 'row')
  actions.append(saveButton(show), button('Podcast queue', () => detail(document.activeElement, queuePage)))
  const area = element('section')
  content.append(titleHeader(show), actions, area)
  focus(actions.firstChild)
  load(area, { kind: 'episode', id: show.id }, items => {
    area.append(element('h2', '', 'Episodes · ' + items.length))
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
  } else row.append(queueButton(item), downloads.control(item))
  return row
}

function queueButton(item) {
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
  return add
}

function queuePage() {
  const queue = element('section')
  queue.id = 'queue'
  content.append(element('h1', '', 'Podcast queue'), queueDownloads.shortcut(), queue)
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
  const empty = element('p', '', 'Download a book from its reader or choose Download beside a podcast episode.')
  const present = new Set()
  content.append(element('h1', '', 'Downloads'), queueDownloads.shortcut(), queueDownloads.formatOptions(),
    element('h2', '', 'Saved on this TV'), area)
  area.dataset.files = ''
  area.addFile = ({ item, size, format }) => {
    const id = item.kind + ':' + item.id
    if (present.has(id)) return
    present.add(id)
    empty.remove()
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
        present.delete(id)
        row.remove()
        if (!present.size) area.append(empty)
        if (content.contains(area)) focus(area.querySelector('button') || content.querySelector('button'))
      } catch (_) { remove.textContent = 'Retry removal' }
    }))
    const label = [item.subtitle, format === 'aac' && 'AAC', (size / 1048576).toFixed(1) + ' MiB'].filter(Boolean).join(' · ')
    row.append(description(item.title, label), start, remove)
    area.append(row)
  }
  try {
    const items = await downloads.all()
    if (!area.isConnected) return
    if (!items.length && !present.size) area.append(empty)
    items.forEach(area.addFile)
  } catch (_) {
    area.append(element('p', '', 'Download storage is unavailable on this TV.'))
  }
}
