'use strict'

// Stremio JSON only. An add-on never gets a Luna bridge, code execution,
// arbitrary headers or a privileged proxy. Only public, unconfigured manifests
// on the hosts named in the CSP can be installed.
const addons = (() => {
  const cinemeta = 'https://v3-cinemeta.strem.io'
  const publicDomain = 'https://caching.stremio.net/publicdomainmovies.now.sh'
  const text = value => typeof value === 'string' ? value.trim().slice(0, 150) : ''
  const id = value => typeof value === 'string' && /^[a-z0-9][\w:.-]{0,119}$/i.test(value)
  const find = base => library.state.addons.find(plugin => plugin.base === base)
  function premiere(value) {
    if (typeof value !== 'string') return null
    const date = /^\d{4}-\d\d-\d\d$/.test(value)
    if (!date && !/^\d{4}-\d\d-\d\dT.+(?:Z|[+-]\d\d:\d\d)$/i.test(value)) return null
    const at = Date.parse(date ? value + 'T00:00:00' : value)
    return Number.isFinite(at) ? { at, label: date ? value : new Date(at).toLocaleString() } : null
  }
  const validBase = base => base === cinemeta || base === publicDomain ||
    /^https:\/\/[a-z0-9-]{1,63}\.(?:vercel\.app|onrender\.com|netlify\.app|github\.io(?:\/[\w-]{1,64})?)$/.test(base)

  function source(value) {
    if (typeof value !== 'string' || !value.endsWith('/manifest.json')) return ''
    const base = value.slice(0, -14)
    return validBase(base) ? base : ''
  }

  function media(value) {
    try {
      const url = new URL(value)
      // A manifest cannot use a poster or stream to send the TV to an
      // arbitrary DNS name. Only public archive, image or CDN origins.
      const hosted = /(?:^|\.)(?:archive\.org|metahub\.space|media-amazon\.com|tmdb\.org|storage\.googleapis\.com|githubusercontent\.com|github\.io|vercel\.app|netlify\.app|onrender\.com|cloudfront\.net|akamaized\.net|b-cdn\.net|r2\.dev)$/
      if (url.protocol !== 'https:' || url.username || url.password || url.port || url.search || url.hash ||
          !hosted.test(url.hostname) || value.length > 1500) return ''
      return url.href
    } catch (_) { return '' }
  }

  function manifest(base, data) {
    const name = text(data.name)
    const catalogs = []
    if (!validBase(base) || !name || !Array.isArray(data.catalogs)) throw new Error('Invalid manifest')
    for (const type of ['movie', 'series']) {
      const row = data.catalogs.find(row => row.type === type && id(row.id) && !(row.extra || []).some(extra => extra.isRequired))
      if (row) catalogs.push({ type, id: row.id, search: (row.extra || []).some(extra => extra.name === 'search') })
    }
    if (!catalogs.length) throw new Error('No public catalogues')
    const services = (data.resources || []).map(resource => resource.name || resource)
    return { base, name, catalogs, stream: services.includes('stream'), meta: services.includes('meta') }
  }

  async function json(base, path) {
    if (!validBase(base)) throw new Error('Unsupported source')
    const controller = new AbortController()
    const timer = setTimeout(() => controller.abort(), 14000)
    try {
      const reply = await fetch(base + path, {
        credentials: 'omit', referrerPolicy: 'no-referrer', signal: controller.signal,
        redirect: base === cinemeta ? 'follow' : 'error',
      })
      if (!reply.ok || !/application\/json/i.test(reply.headers.get('Content-Type'))) throw new Error('No JSON')
      const reader = reply.body.getReader()
      const decoder = new TextDecoder()
      let bytes = 0
      let body = ''
      while (true) {
        const chunk = await reader.read()
        if (chunk.done) return JSON.parse(body + decoder.decode())
        bytes += chunk.value.length
        if (bytes > 2 * 1024 * 1024) throw new Error('Oversize catalogue')
        body += decoder.decode(chunk.value, { stream: true })
      }
    } finally {
      clearTimeout(timer)
      controller.abort()
    }
  }

  function settings(parent) {
    const installed = element('section')
    const note = element('p')
    note.setAttribute('role', 'status')
    function draw() {
      installed.replaceChildren()
      for (const plugin of library.state.addons) {
        const row = element('div', 'row listing')
        const browse = button('Browse', () => detail(browse, () => cataloguePage(plugin)))
        const toggle = button('', () => {
          plugin.off = !plugin.off
          library.write()
          update()
        })
        function update() {
          toggle.textContent = plugin.off ? 'Off' : 'On'
          toggle.setAttribute('aria-pressed', String(!plugin.off))
          browse.hidden = plugin.off
        }
        update()
        const remove = button('Remove', () => ask('Remove ' + plugin.name + ', its saved titles and progress?', 'Remove', () => {
          library.state.addons = library.state.addons.filter(value => value !== plugin)
          for (const list of ['saved', 'recent']) library.state[list] = library.state[list].filter(item => item.addon !== plugin.base)
          library.write()
          draw()
          focus(installed.querySelector('button') || add)
        }))
        row.append(description(plugin.name, new URL(plugin.base).hostname), browse, toggle, remove)
        installed.append(row)
      }
    }
    function install(base) {
      if (!validBase(base)) { note.textContent = 'Enter a supported public URL ending in /manifest.json without tokens.'; return }
      if (find(base)) { note.textContent = 'This provider is already installed.'; return }
      if (library.state.addons.length >= 8) { note.textContent = 'Remove a provider before adding another.'; return }
      ask('Allow ' + new URL(base).hostname + ' to see searches and titles you open there?', 'Add', async () => {
        note.textContent = 'Checking provider…'
        try {
          const plugin = manifest(base, await json(base, '/manifest.json'))
          if (!content.contains(installed) || find(base)) return
          library.state.addons.push(plugin)
          library.write()
          note.textContent = plugin.name + ' added to Watch · More sources.'
          draw()
          focus(installed.lastChild.querySelector('button'))
        } catch (_) { note.textContent = 'No compatible public movie or series catalogue. Check the URL and try again.' }
      })
    }
    const actions = element('div', 'row')
    const add = button('Add Cinemeta', () => install(cinemeta))
    const custom = button('Add by URL', () => {
      const controls = searchBox('https://example.github.io/manifest.json', () => install(source(controls.field.value.trim())))
      controls.submit.textContent = 'Add'
      custom.hidden = true
      actions.after(controls.row, element('p', '', 'Public Stremio manifest on GitHub Pages, Vercel, Render or Netlify. No keys or passwords.'))
      focus(controls.field)
    })
    actions.append(add, button('Add Public Domain Movies', () => install(publicDomain)), custom)
    parent.append(element('h2', '', 'Watch sources'), actions, note, installed)
    draw()
  }

  function sources() {
    content.append(element('h1', '', 'More sources'))
    const order = watchChoices.current().order || []
    const rank = plugin => order.includes(plugin.base) ? order.indexOf(plugin.base) : order.length
    for (const plugin of library.state.addons.filter(item => !item.off).sort((a, b) => rank(a) - rank(b))) {
      const row = element('div', 'row listing')
      const browse = button('Browse', () => detail(browse, () => cataloguePage(plugin)))
      row.append(description(plugin.name, new URL(plugin.base).hostname), browse)
      content.append(row)
    }
    const actions = element('div', 'row')
    // Open the manager as its own page so removal cannot leave stale rows.
    actions.append(button('Manage plugins', () => {
      returnFromDetail()
      detail(document.activeElement, managePlugins)
    }))
    content.append(element('p', '', 'Browse public Stremio catalogues. Playback requires direct HTTPS video or a matching Internet Archive title.'), actions)
  }

  function allowed(item, node) {
    const plugin = find(item.addon)
    if (!plugin) return false
    if (!plugin.off) return true
    ask('Turn on ' + plugin.name + '?', 'Turn on', () => {
      plugin.off = false
      library.write()
      openItem(item, node)
    })
    return false
  }

  function cataloguePage(plugin) {
    const area = element('section')
    let category = plugin.catalogs[0]
    const { row, field } = searchBox('Search ' + plugin.name, () => run())
    async function run() {
      const busy = element('p', 'loading', 'Loading…')
      area.replaceChildren(busy)
      row.hidden = !category.search
      const term = category.search ? field.value.trim() : ''
      const path = '/catalog/' + category.type + '/' + category.id + (term ? '/search=' + encodeURIComponent(term) : '') + '.json'
      try {
        const data = await json(plugin.base, path)
        if (!busy.isConnected) return
        const items = data.metas.filter(value => id(value.id) && text(value.name)).slice(0, 32).map(value => ({
          kind: 'movie', addon: plugin.base, type: category.type, external: value.id,
          id: plugin.base + '/' + category.type + '/' + value.id, image: media(value.poster), title: text(value.name),
          subtitle: [plugin.name, text(value.releaseInfo)].filter(Boolean).join(' · '),
        }))
        area.replaceChildren()
        if (items.length) section(area, term || plugin.name, items)
        else area.append(element('p', '', 'No matching titles.'))
      } catch (_) { busy.textContent = 'Catalogue unavailable. Select the category to try again.' }
    }
    const names = plugin.catalogs.map(row => row.type === 'series' ? 'Series' : 'Films')
    content.append(element('h1', '', plugin.name), chips(names, names[0], name => {
      category = plugin.catalogs[names.indexOf(name)]
      field.value = ''
      run()
    }), row, area)
    run()
  }

  async function title(item) {
    const plugin = find(item.addon)
    const actions = element('div', 'row')
    const area = element('section')
    const results = element('section')
    const series = item.type === 'series'
    function archive(term) {
      load(results, { kind: 'watch', category: series ? 'classic_tv' : 'feature_films', query: term },
        items => section(results, 'Internet Archive', items), true)
    }
    actions.append(saveButton(item), button('Find on Internet Archive', () => archive(item.show || item.title)))
    content.append(titleHeader(item), actions, results, area)
    if (!plugin || !id(item.external) || !['movie', 'series'].includes(item.type)) return
    const key = item.type + '/' + item.external + '.json'
    try {
      if (series && !item.show && plugin.meta) {
        const data = (await json(plugin.base, '/meta/' + key)).meta
        const synopsis = typeof data.description === 'string' ? data.description.trim() : ''
        area.append(element('p', '', synopsis.length > 450 ? synopsis.slice(0, 450).replace(/\s+\S*$/, '') + '…' : synopsis))
        for (const episode of (data.videos || []).filter(row => id(row.id) && text(row.name)).slice(0, 100)) {
          const row = element('div', 'row listing')
          const target = { ...item, id: item.id + '/' + episode.id, external: episode.id, show: item.title, title: text(episode.name) }
          const open = button('Open', () => detail(open, () => title(target)))
          const caption = [Number.isInteger(episode.season) && 'Season ' + episode.season,
            Number.isInteger(episode.episode) && 'Episode ' + episode.episode].filter(Boolean).join(' · ')
          const info = description(target.title, caption || item.title)
          const when = premiere(episode.released)
          if (when) {
            const refresh = () => {
              const wait = when.at - Date.now()
              open.disabled = wait > 0
              open.textContent = wait > 0 ? 'Upcoming' : 'Open'
              info.lastChild.textContent = [caption, when.label].filter(Boolean).join(' · ')
              if (wait > 0) setTimeout(() => { if (row.isConnected) refresh() }, Math.min(wait, 3600000))
            }
            refresh()
          }
          row.append(info, open)
          area.append(row)
        }
        return
      }
      if (plugin.stream) {
        const data = await json(plugin.base, '/stream/' + key)
        const sources = []
        for (const stream of data.streams.slice(0, 24)) {
          const url = media(stream.url)
          if (!/\.(mp4|m3u8)$/i.test(url) || stream.behaviorHints?.proxyHeaders) continue
          const name = text(stream.name) || plugin.name
          const note = text(stream.title)
          const height = Number(/\b(360|480|720|1080|1440|2160)p\b/i.exec(name + ' ' + note)?.[1]) || undefined
          const subtitles = Array.isArray(stream.subtitles) ? stream.subtitles.map(s => text(s?.lang || s?.language)) : []
          const audio = Array.isArray(stream.audioLanguages) ? stream.audioLanguages.map(text) : [text(stream.language)]
          sources.push({ url, name, note, height, audio, subtitles,
            format: /\.m3u8$/i.test(url) ? 'HLS' : 'MP4' })
        }
        if (sources.length) sourceList(area, item, sources)
      }
      if (!area.children.length) area.append(element('p', '', '0 compatible sources. No direct MP4 or HLS stream. Check the archive for this title.'))
    } catch (_) { area.append(element('p', '', 'Source unavailable. You can still search the archive.')) }
  }

  return { settings, sources, title, allowed, source, media, manifest, premiere }
})()
