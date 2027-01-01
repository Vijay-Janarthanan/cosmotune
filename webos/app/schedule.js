'use strict'

// The queue is the TV's downloadable playlist. Re-read it at each run and
// keep only the local clock setting on disk. A missed run catches up once.
function nextDownloadTime(minutes, now = Date.now()) {
  const date = new Date(now)
  date.setHours(Math.floor(minutes / 60), minutes % 60, 0, 0)
  if (date.getTime() <= now) {
    date.setDate(date.getDate() + 1)
    date.setHours(Math.floor(minutes / 60), minutes % 60, 0, 0)
  }
  return date.getTime()
}

function episodeAllowed(item, state) {
  const selected = state.showTypes?.[item.series] || state.downloadTypes || 'all'
  return selected === 'all' || !['full', 'trailer', 'bonus'].includes(item.episodeType) || selected === item.episodeType
}

function episodeFilter(series, changed) {
  const options = series ? ['default', 'all', 'full', 'trailer', 'bonus'] : ['all', 'full', 'trailer', 'bonus']
  const state = library.state
  if (!state.showTypes) state.showTypes = {}
  let selected = (series ? state.showTypes[series] : state.downloadTypes) || options[0]
  const choice = button('', () => {
    selected = options[(options.indexOf(selected) + 1) % options.length]
    if (!series) state.downloadTypes = selected
    else if (selected === 'default') delete state.showTypes[series]
    else state.showTypes[series] = selected
    library.write()
    label()
    if (changed) changed()
  })
  function label() { choice.textContent = (series ? 'Show type · ' : 'Download type · ') + selected }
  label()
  return choice
}

const queueDownloads = (() => {
  const state = library.state
  const plan = state.downloadSchedule
  if (!plan || !Number.isInteger(plan.minutes) || plan.minutes < 0 || plan.minutes >= 1440 ||
      !Number.isSafeInteger(plan.at) || plan.at <= 0 || typeof plan.daily !== 'boolean') delete state.downloadSchedule
  let timer
  let job
  let sessionOnly = false

  function persist() {
    sessionOnly = !library.write()
  }

  function paused() {
    if (!library.enabled('podcast')) return 'Apple Podcasts is off'
    if (document.hidden) return 'Waiting for Cosmotune to reopen'
    if (navigator.onLine === false) return 'Waiting for a connection'
    return ''
  }

  function displayTime(minutes) {
    return [Math.floor(minutes / 60), minutes % 60].map(value => String(value).padStart(2, '0')).join(':')
  }

  function status() {
    const schedule = state.downloadSchedule
    if (!schedule) return state.downloadReport || 'Save the episodes in your queue once or every day.'
    const when = schedule.daily ? 'Daily' : new Date(schedule.at).toLocaleDateString()
    const progress = job ? 'Saving ' + job.index + ' of ' + job.total : state.downloadReport
    return [when + ' · ' + displayTime(schedule.minutes), paused() || progress, sessionOnly && 'This session only'].filter(Boolean).join(' · ')
  }

  function refresh() {
    for (const node of document.querySelectorAll('[data-schedule]')) node.update()
  }

  async function run(schedule) {
    const entries = new Map()
    for (const item of state.queue.slice(0, 40)) {
      if (!item || !episodeAllowed(item, state)) continue
      if (item?.kind === 'episode' && typeof item.id === 'string' && /^[1-9]\d{0,15}$/.test(item.id) && /^https:\/\//.test(item.url)) {
        entries.set(item.id, item)
      }
    }
    const active = job = { total: entries.size, index: 0 }
    const format = state.downloadFormat
    const counts = { saved: 0, existing: 0, busy: 0, unsupported: 0, failed: 0 }
    for (const item of entries.values()) {
      active.index++
      active.controller = new AbortController()
      refresh()
      try {
        const result = await downloads.transfer(item, active.controller, format)
        counts[result]++
      } catch (error) {
        if (error.message === 'AAC unavailable') counts.unsupported++
        else counts.failed++
      }
      if (active.interrupted || paused()) break
    }
    job = null
    if (!active.interrupted && !paused() && state.downloadSchedule === schedule) {
      state.downloadReport = !entries.size ? 'The podcast queue was empty.' : [
        counts.saved + ' saved', counts.existing && counts.existing + ' already saved',
        counts.busy && counts.busy + ' in progress', counts.unsupported && counts.unsupported + ' without AAC',
        counts.failed && counts.failed + ' failed',
      ].filter(Boolean).join(' · ')
      if (schedule.daily) schedule.at = nextDownloadTime(schedule.minutes)
      else delete state.downloadSchedule
      persist()
    }
    check()
  }

  function check() {
    clearTimeout(timer)
    refresh()
    const schedule = state.downloadSchedule
    if (!schedule || paused()) {
      if (job) {
        job.interrupted = true
        job.controller.abort()
      }
      return
    }
    if (job) return
    const remaining = schedule.at - Date.now()
    if (remaining > 0) timer = setTimeout(check, Math.min(remaining, 60000))
    else return run(schedule)
  }

  function cancel() {
    delete state.downloadSchedule
    state.downloadReport = 'Schedule cancelled. Saved files are kept.'
    persist()
    check()
  }

  function start() {
    document.addEventListener('visibilitychange', check)
    document.addEventListener('podcastschange', check)
    window.addEventListener('online', check)
    window.addEventListener('offline', check)
    check()
  }

  function formatOptions() {
    const area = element('section')
    const choices = chips(['Original', 'AAC only'], state.downloadFormat === 'aac' ? 'AAC only' : 'Original', label => {
      state.downloadFormat = label === 'AAC only' ? 'aac' : 'source'
      library.write()
    })
    area.append(element('h2', '', 'Episode download format'), choices,
      element('p', '', 'AAC only skips episodes without a verified AAC file. Playback and existing downloads stay the same.'))
    return area
  }

  function shortcut() {
    const row = element('div', 'row download-plan')
    const note = element('span', 'subtitle')
    note.setAttribute('role', 'status')
    const action = button('Schedule downloads', () => detail(action, editor))
    row.dataset.schedule = ''
    row.update = () => { note.textContent = status() }
    row.update()
    row.append(action, note)
    return row
  }

  function editor() {
    const schedule = state.downloadSchedule
    const next = new Date(Date.now() + 300000)
    let minutes = schedule?.minutes ?? (next.getHours() * 60 + next.getMinutes())
    let daily = schedule?.daily || false
    const interval = chips(['Once', 'Daily'], daily ? 'Daily' : 'Once', label => { daily = label === 'Daily' })
    const adjust = element('div', 'row download-plan')
    const time = element('strong')
    time.setAttribute('role', 'status')
    const date = element('p')
    function change(offset) {
      minutes = (minutes + offset + 1440) % 1440
      time.textContent = displayTime(minutes)
      date.textContent = 'Next run · ' + new Date(nextDownloadTime(minutes)).toLocaleString([], { weekday: 'long', month: 'long', day: 'numeric' })
    }
    adjust.append(time)
    for (const [label, offset] of [['−1 hour', -60], ['+1 hour', 60], ['−10 min', -10], ['+10 min', 10], ['−1 min', -1], ['+1 min', 1]]) {
      adjust.append(button(label, () => change(offset)))
    }
    change(0)
    const actions = element('div', 'row')
    const save = button('Save schedule', () => {
      state.downloadSchedule = { minutes, daily, at: nextDownloadTime(minutes) }
      delete state.downloadReport
      persist()
      check()
      back()
    }, 'accent')
    const stop = button('Cancel schedule', () => {
      cancel()
      back()
    })
    const note = element('p')
    note.dataset.schedule = ''
    note.update = () => {
      note.textContent = state.downloadSchedule ? status() : ''
      stop.hidden = !state.downloadSchedule
      save.disabled = !!job
      if (stop.hidden && document.activeElement === stop) focus(save)
    }
    note.update()
    actions.append(save, stop)
    const format = state.downloadFormat === 'aac' ? 'AAC only' : 'Original'
    content.append(element('span', 'label plan-label', 'Podcast queue · ' + format), element('h1', '', 'Schedule downloads'),
      element('p', '', 'At the selected TV time, save any episodes in the queue that you haven’t downloaded. If Cosmotune is closed, downloads start when you reopen it.'),
      interval, adjust, date, actions, note)
    const types = element('div', 'row')
    types.append(episodeFilter(), element('span', 'subtitle', 'Unlabelled episodes are included. A show’s own type overrides this choice.'))
    content.append(types)
  }

  return { start, check, cancel, formatOptions, shortcut }
})()
