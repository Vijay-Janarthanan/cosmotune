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
