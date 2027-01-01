'use strict'

const plugins = {
  video: { name: 'YouTube', use: 'Home, Music, Video and video search' },
  watch: { name: 'Internet Archive', use: 'Classic films and series' },
  live: { name: 'iptv-org', use: 'Live TV streams' },
  guide: { name: 'epg.pw', use: 'Regional listings for iptv-org' },
  radio: { name: 'Radio Browser', use: 'Station search and playback' },
  schedule: { name: 'BBC, Sveriges Radio and NTS', use: 'Station schedules and direct streams' },
  podcast: { name: 'Apple Podcasts', use: 'Find shows and play publisher audio' },
  book: { name: 'Project Gutenberg', use: 'Full text editions indexed by Gutendex' },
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
  if (node && node !== document.body && node !== currentTab() && !content.contains(node)) return
  const previous = element('div')
  previous.hidden = true
  trail.push({ previous, node, scroll: content.scrollTop, column })
  lastControl = null
  $('browse').append(previous)
  previous.append(...content.childNodes)
  const backRow = element('div', 'row')
  backRow.append(button('Back', back))
  content.append(backRow)
  content.scrollTop = column = 0
  render()
  focus(cells(content)[1] || backRow.firstChild)
}

function returnFromDetail() {
  const prior = trail.pop()
  if (!prior) return
  lastControl = null
  content.replaceChildren(...prior.previous.childNodes)
  prior.previous.remove()
  const queue = content.querySelector('#queue')
  if (queue && prior.node?.dataset.episode) {
    const id = prior.node.dataset.episode
    const oldIndex = [...queue.querySelectorAll('[data-episode]')].indexOf(prior.node)
    drawQueue()
    const rows = [...queue.querySelectorAll('[data-episode]')]
    prior.node = rows.find(row => row.dataset.episode === id) || rows[Math.min(oldIndex, rows.length - 1)] || currentTab()
  }
  if (['My list', 'Settings'].includes(page) && !trail.length) {
    const index = [...content.querySelectorAll('button')].indexOf(prior.node)
    if (page === 'Settings') {
      // Leaving Settings ended any phone pairing request. Recreate the
      // controls and visibility listener before another pairing attempt.
      const results = content.querySelector('.settings-results')
      const state = {
        query: content.querySelector('.search input').value,
        submitted: !!results.childElementCount,
        index: [...results.querySelectorAll('button')].indexOf(returnToSettingsSearch),
      }
      content.replaceChildren()
      settings(state)
    } else showList()
    prior.node = content.querySelectorAll('button')[Math.max(0, index)]
  }
  for (const action of content.querySelectorAll('[data-item], [data-refresh], [data-queued]')) action.update()
  if (!trail.length) refreshContinue()
  column = prior.column
  content.scrollTop = prior.scroll
  const replacement = prior.node?.dataset.item && [...content.querySelectorAll('[data-item]')]
    .find(tile => tile.dataset.item === prior.node.dataset.item)
  focus(content.contains(prior.node) && prior.node.offsetWidth && !prior.node.disabled
    ? prior.node : replacement || cells(content)[0] || currentTab())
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
  if (!plugins[key] && item.kind === 'book') {
    detail(node, () => {
      content.append(element('h1', '', item.title), element('p', '', 'This catalogue is no longer available.'))
      const matches = element('section')
      content.append(saveButton(item), matches)
      load(matches, { kind: 'book', query: item.title }, rows => section(matches, 'Full text editions', rows), true)
    })
    return false
  }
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
  load(area, { kind: 'files', id: item.id }, sources => sourceList(area, item, sources), () => area.querySelector('.listing button, .show-all button'))
}

function sourceList(area, item, sources) {
  const list = element('section')
  const group = source => item.addon ? source.format : source.height ? source.height + 'p' : 'Unlisted'
  const groups = [...new Set(sources.map(group))]
  const heading = element('h2')
  area.append(heading)
  let selected
  let all = false
  watchChoices.controls(area, () => { all = false; draw(selected) })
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
    selected = filter
    list.replaceChildren()
    const choices = sources.filter(source => (!filter || filter === group(source)) && (all || watchChoices.accepts(source)))
    heading.textContent = 'Choose source · ' + choices.length + (choices.length === sources.length ? '' : ' of ' + sources.length)
    if (!sources.length) {
      list.append(element('p', '', 'No compatible copies were reported for this title.'))
      return
    }
    if (!choices.length) {
      const row = element('div', 'row show-all')
      row.append(button('Show all', () => {
        all = true
        for (const chip of area.querySelectorAll('.chips button')) chip.setAttribute('aria-pressed', String(chip.textContent.startsWith('All')))
        draw()
        focus(list.querySelector('button'))
      }))
      list.append(element('p', '', 'No reported match for ' + watchChoices.summary() + '.'), row)
    }
    for (const source of choices) {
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
    function nextPage(items, number) {
      if (kind !== 'book' || !items[0].moreBooks || number >= 1000) return
      const target = element('section')
      const next = button('More books', () => {
        load(target, { kind, query, bookPage: number + 1, bookSource: items[0].moreBooks }, results => {
          section(target, query ? 'More results' : 'More books', results)
          nextPage(results, number + 1)
        }, true)
      })
      target.append(next)
      area.append(target)
    }
    load(area, { kind, query }, items => {
      if (query) {
        section(area, 'Search results', items)
        nextPage(items, 1)
        return
      }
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
      nextPage(items, 1)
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
      button('Following', () => detail(document.activeElement, podcastInbox)),
      button('Podcast queue', () => detail(document.activeElement, queuePage)))
  }
  if (kind === 'book') actions.append(button('Web novels', () => detail(document.activeElement, () => {
    content.append(element('h1', '', 'Web novels'))
    novelManagement()
  })))
  if (kind !== 'manga') actions.append(button('Downloads', () => detail(document.activeElement, showDownloads)))
  if (kind === 'book') actions.append(button('Vocabulary', () => detail(document.activeElement, vocabularyPage)))
  if (kind !== 'podcast') {
    const privacy = button('', () => {
      library.state.privateReading = !library.state.privateReading
      library.write()
      privacy.update()
    })
    privacy.dataset.refresh = ''
    privacy.update = () => {
      privacy.textContent = library.state.privateReading ? 'Private · Time and positions paused' : 'Read ' + clock((library.state.readingMs || 0) / 1000) + ' · Go private'
    }
    privacy.update()
    actions.append(privacy)
  }
  content.append(actions, row, feature)
  const recent = continueShelf()
  content.append(area)
  run(false)
}

function vocabularyPage() {
  const cards = library.state.vocabulary
  const area = element('section')
  content.append(element('h1', '', 'Vocabulary'), area)
  if (!cards.length) return area.append(element('p', '', 'Open a book and choose Words to save a word on this TV.'))
  const start = Math.floor(Math.random() * cards.length)
  function review(index) {
    const card = cards[(index + start) % cards.length]
    const row = element('div', 'row')
    const next = button(index + 1 >= Math.min(cards.length, 5) ? 'Finish' : 'Next', () => {
      if (index + 1 >= Math.min(cards.length, 5)) back()
      else review(index + 1)
    })
    row.append(next)
    if (window.speechSynthesis) row.append(button('Pronounce', event => {
      const voice = speechSynthesis.getVoices().find(v => v.localService && v.lang.split('-')[0] === card.language.split('-')[0])
      if (!voice) { event.target.textContent = 'No local voice'; return }
      const speech = new SpeechSynthesisUtterance(card.word)
      speech.voice = voice
      speechSynthesis.speak(speech)
    }))
    row.append(button('Delete deck', () => ask('Delete all vocabulary saved on this TV?', 'Delete', () => {
      library.state.vocabulary = []
      library.write()
      back()
    })))
    area.replaceChildren(element('h2', '', card.word + ' · ' + card.language), row)
    for (const place of card.passages) {
      const line = element('div', 'row')
      const go = button(place.item.title, () => {
        if (allowed(place.item, go)) reader.open(place.item, () => focus(go), null, place.offset)
      })
      line.append(go)
      area.append(line)
    }
    focus(next)
  }
  review(0)
}

async function refreshPodcastBatch(shows, state, fetchEpisodes) {
  if (!shows.length) return
  const feeds = state.podcastFeeds || {}
  const start = Math.max(0, shows.findIndex(show => show.id === state.podcastCursor))
  const batch = Array.from({ length: Math.min(8, shows.length) }, (_, index) => shows[(start + index) % shows.length])
  for (let i = 0; i < batch.length; i += 4) {
    await Promise.all(batch.slice(i, i + 4).map(async show => {
      try {
        const items = await fetchEpisodes(show.id)
        feeds[show.id] = { items: items.slice(0, 3), success: Date.now() }
      } catch (_) { feeds[show.id] = { ...feeds[show.id], failed: true } }
    }))
  }
  state.podcastCursor = shows[(start + batch.length) % shows.length].id
  state.podcastFeeds = Object.fromEntries(shows.filter(show => feeds[show.id]).map(show => [show.id, feeds[show.id]]))
}

function podcastInbox() {
  const shows = library.state.saved.filter(item => item.kind === 'podcast')
  const area = element('section')
  const actions = element('div', 'row')
  content.append(element('h1', '', 'Following'), actions, area)
  if (!shows.length) return area.append(element('p', '', 'Save a podcast to My list to follow it here.'))
  if (!library.enabled('podcast')) return unavailable(area, 'podcast')
  const check = button(shows.length > 8 ? 'Check next 8 shows' : 'Refresh', refresh)
  const status = element('span', 'subtitle')
  actions.append(check, status)
  let busy = false
  function render() {
    area.replaceChildren()
    for (const show of shows) {
      const feed = library.state.podcastFeeds?.[show.id]
      const when = feed?.success ? 'Last success ' + new Date(feed.success).toLocaleString() : 'Not checked yet'
      area.append(element('h2', '', show.title), element('p', '', (feed?.failed ? 'Feed unavailable · ' : '') + when))
      for (const item of feed?.items || []) if (episodeAllowed(item, library.state)) area.append(episodeRow(item))
    }
  }
  async function refresh() {
    if (busy || !library.enabled('podcast')) return
    busy = true
    status.textContent = 'Checking…'
    await refreshPodcastBatch(shows, library.state, id => request('browse', { kind: 'episode', id }))
    status.textContent = library.write() ? '' : 'This session only'
    busy = false
    render()
  }
  render()
  refresh()
}

function podcast(show) {
  const actions = element('div', 'row')
  actions.append(saveButton(show), button('Podcast queue', () => detail(document.activeElement, queuePage)))
  const area = element('section')
  content.append(titleHeader(show), actions, area)
  focus(actions.firstChild)
  load(area, { kind: 'episode', id: show.id }, items => {
    function render() {
      const visible = items.filter(item => episodeAllowed(item, library.state))
      area.replaceChildren(element('h2', '', 'Episodes · ' + visible.length),
        element('p', '', 'The selected type applies to this show and scheduled downloads. Unlabelled episodes stay visible.'))
      for (const item of visible) area.append(episodeRow(item))
    }
    actions.append(episodeFilter(show.id, render))
    render()
  }, true)
}

function episodeAction(item) {
  const start = button('', () => play(item, start))
  start.dataset.refresh = ''
  start.update = () => {
    const recent = library.progress(item)
    start.textContent = recent ? 'Resume' : 'Play'
  }
  start.update()
  return start
}

function episodeDetails(item) {
  const actions = element('div', 'row')
  actions.append(episodeAction(item), queueButton(item), downloads.control(item))
  content.append(titleHeader(item), actions)
  const meta = [item.date, item.duration, item.episodeType].filter(Boolean).join(' · ')
  if (meta) content.append(element('p', '', meta))
  if (item.summary) content.append(element('p', 'episode-summary', item.summary))
}

function episodeRow(item, index) {
  const row = element('div', 'row listing')
  const start = episodeAction(item)
  const info = button('', () => detail(info, () => episodeDetails(item)), 'description episode-title')
  info.dataset.episode = item.id
  info.append(element('strong', '', item.title), element('span', 'subtitle'))
  info.dataset.refresh = ''
  info.update = () => {
    const recent = library.progress(item)
    info.lastChild.textContent = [index === undefined ? item.date : item.subtitle, item.duration, recent ? clock(recent.position) : '']
      .filter(Boolean).join(' · ')
  }
  info.update()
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
