'use strict'

function programmeTime(ms) {
  const date = new Date(ms)
  return date.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })
}

function programmeLine(slots) {
  const now = Date.now()
  const current = slots.find(slot => slot.start <= now && now < slot.end)
  const next = slots.find(slot => slot.start >= (current ? current.end : now))
  return [current && 'Now · ' + current.title, next && 'Next at ' + programmeTime(next.start) + ' · ' + next.title].filter(Boolean).join('   /   ')
}

function showGuide() {
  const regions = { India: 'in', USA: 'us', UK: 'gb', Australia: 'au', Canada: 'ca', France: 'fr', Germany: 'de', Brazil: 'br' }
  const area = element('section')
  function select(name, move) {
    load(area, { kind: 'guide', category: regions[name] }, channels => {
      for (const { slots, ...item } of channels) {
        const row = element('div', 'row guide')
        const channel = button('', () => play(item, channel))
        const programme = description(item.title)
        const subtitle = programme.querySelector('.subtitle')
        subtitle.textContent = programmeLine(slots)
        subtitle.update = () => { subtitle.textContent = programmeLine(slots) || 'Refresh for later broadcasts' }
        channel.append(artwork(item), programme)
        row.append(channel, saveButton(item))
        area.append(row)
      }
    }, move)
  }
  content.append(element('h1', '', 'Programme guide'))
  if (!library.enabled('live')) {
    content.append(area)
    return unavailable(area, 'live')
  }
  content.append(element('p', '', 'Now and next · epg.pw listings in your TV’s local time'),
    chips(Object.keys(regions), 'India', name => select(name, true)), area)
  select('India')
}

function radioGuide() {
  const bbc = 'https://a.files.bbci.co.uk/ms6/live/3441A116-B12E-4D2F-ACA8-C1984642FA4B/audio/simulcast/hls/nonuk/audio_syndication_low_sbr_v1/aks/'
  const feeds = {
    'SR P1': ['p1', 'https://live1.sr.se/p1-mp3-128'],
    'SR P2': ['p2', 'https://live1.sr.se/p2-mp3-128'],
    'SR P3': ['p3', 'https://live1.sr.se/p3-mp3-128'],
    'NTS 1': ['nts1', 'https://stream-relay-geo.ntslive.net/stream'],
    'NTS 2': ['nts2', 'https://stream-relay-geo.ntslive.net/stream2'],
    'BBC World Service': ['bbc_world_service', 'https://stream.live.vc.bbcmedia.co.uk/bbc_world_service'],
    'BBC Radio 1': ['bbc_radio_one', bbc + 'bbc_radio_one.m3u8'],
    'BBC Radio 2': ['bbc_radio_two', bbc + 'bbc_radio_two.m3u8'],
  }
  const area = element('section')
  const actions = element('div', 'row')
  function select(title) {
    const [station, url] = feeds[title]
    const subtitle = title.startsWith('SR') ? 'Sveriges Radio' : title.startsWith('NTS') ? 'NTS Radio' : 'BBC'
    const item = { kind: 'radio', provider: 'schedule', station, url, title, subtitle, id: 'schedule-' + station }
    const listen = button('Listen live', () => play(item, listen), 'accent')
    actions.replaceChildren(listen, saveButton(item))
    load(area, { kind: 'schedule', id: station }, slots => {
      for (const slot of slots) {
        const row = element('div', 'row guide')
        const time = programmeTime(slot.start) + ' – ' + programmeTime(slot.end)
        const show = button('', () => play(item, show))
        show.append(description(slot.title, time + ' · Listen live'))
        row.append(show)
        if (slot.start > Date.now()) row.append(radioReminders.control(item, slot))
        area.append(row)
      }
    })
  }
  content.append(element('h1', '', 'Radio schedules'))
  if (!library.enabled('schedule')) {
    content.append(area)
    return unavailable(area, 'schedule')
  }
  content.append(element('p', '', 'BBC, Sveriges Radio and NTS · Local time'),
    chips(Object.keys(feeds), 'SR P1', select), actions, area)
  select('SR P1')
}

const radioReminders = (() => {
  const state = library.state
  let busy = false
  function update(value) {
    state.radioReminder = value
    library.write()
    for (const node of document.querySelectorAll('[data-reminder]')) node.update()
  }
  function control(item, slot) {
    const selected = () => state.radioReminder?.item.id === item.id && state.radioReminder.slot.start === slot.start
    const node = button('', () => update(selected() ? null : { item, slot }))
    node.dataset.reminder = ''
    node.update = () => { node.textContent = selected() ? 'Cancel reminder' : state.radioReminder ? 'Replace reminder' : 'Remind me' }
    node.update()
    return node
  }
  function live(slot, rows, now) {
    return now >= slot.start && now < slot.end && rows.some(row => row.start === slot.start && row.end === slot.end && row.title === slot.title)
  }
  async function verify({ item, slot }) {
    if (!library.enabled('schedule')) return false
    try { return live(slot, await request('browse', { kind: 'schedule', id: item.station }), Date.now()) }
    catch (_) { return false }
  }
  async function check() {
    const reminder = state.radioReminder
    const playing = playback.current()
    if (!reminder || busy || document.hidden || !dialog.hidden || reader.active() ||
        (playing && !['episode', 'radio'].includes(playing.kind))) return
    const { item, slot, resume } = reminder
    if (Date.now() < (resume ? slot.end : slot.start)) return
    busy = true
    try {
      if (resume) {
        update(null)
        if (playing?.id === item.id && library.enabled('podcast')) {
          ask('Return to ' + resume.title + ' at your saved position?', 'Resume', () => playback.switchAudio(resume))
        }
      } else {
        const current = await verify(reminder)
        if (state.radioReminder !== reminder || !dialog.hidden || document.hidden || reader.active()) return
        update(null)
        if (!current) return
        ask(slot.title + ' is on ' + item.title + ' until ' + programmeTime(slot.end), 'Tune in', async () => {
          if (!(await verify(reminder)) || document.hidden || reader.active() || playback.current() !== playing) return
          const podcast = playing?.kind === 'episode' ? playing : library.state.recent.find(row => row.kind === 'episode')
          playback.switchAudio(item)
          if (podcast) update({ item, slot, resume: podcast })
        })
        const activeDialog = dismiss
        setTimeout(() => { if (dismiss === activeDialog && !dialog.hidden) dismiss() }, Math.max(0, slot.end - Date.now()))
      }
    } finally { busy = false }
  }
  function start() { setInterval(check, 10000); document.addEventListener('visibilitychange', check); check() }
  return { start, control, live }
})()
