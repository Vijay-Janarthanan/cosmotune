'use strict'

// The packaged TV has local viewing preferences. No profile identifiers, media URLs or language guesses are synced.
const watchChoices = (() => {
  const state = library.state
  if (!Array.isArray(state.watchChoices)) state.watchChoices = []
  if (![0, 1, 2, 3].includes(state.watchViewer)) state.watchViewer = 0
  function current() { return state.watchChoices[state.watchViewer] || {} }
  function save(change) {
    state.watchChoices[state.watchViewer] = { ...current(), ...change }
    library.write()
  }
  const languages = { Tamil: ['ta', 'tam', 'tamil'], English: ['en', 'eng', 'english'],
    Hindi: ['hi', 'hin', 'hindi'], Malayalam: ['ml', 'mal', 'malayalam'], Telugu: ['te', 'tel', 'telugu'] }
  function matches(raw, language) {
    return !!languages[language]?.includes(String(raw).trim().toLowerCase().split(/[-_]/)[0])
  }
  function accepts(source, prefs = current()) {
    return (!prefs.height || (source.height > 0 && source.height <= prefs.height)) &&
      (!prefs.audio || (source.audio || []).some(code => matches(code, prefs.audio))) &&
      (!prefs.subtitles || (source.subtitles || []).some(code => matches(code, prefs.subtitles)))
  }
  function tracks(media) {
    for (const [group, key] of [['audioTracks', 'audio'], ['textTracks', 'subtitles']]) {
      const list = Array.from(media[group] || [])
      const choice = list.find(track => matches(track.language, current()[key]))
      if (!choice) continue
      for (const track of list) {
        if (key === 'audio') track.enabled = track === choice
        else if (['captions', 'subtitles'].includes(track.kind)) track.mode = track === choice ? 'showing' : 'disabled'
      }
    }
  }
  function summary() {
    const prefs = current()
    return ['Viewer ' + (state.watchViewer + 1), prefs.audio, prefs.height && 'Up to ' + prefs.height + 'p',
      prefs.subtitles && prefs.subtitles + ' subtitles'].filter(Boolean).join(' · ')
  }
  function controls(parent, redraw) {
    const panel = element('section')
    parent.append(panel)
    function draw() {
      panel.replaceChildren()
      const prefs = current()
      const row = element('div', 'row')
      const viewer = button('Viewer ' + (state.watchViewer + 1), () => {
        state.watchViewer = (state.watchViewer + 1) % 4
        library.write()
        draw()
        redraw()
        focus(panel.querySelector('button'))
      })
      row.append(viewer)
      function option(name, key, values) {
        const label = () => name + ' · ' + (current()[key] ? current()[key] + (key === 'height' ? 'p' : '') : 'Any')
        const toggle = button(label(), () => {
          const i = values.indexOf(current()[key] || null)
          save({ [key]: values[(i + 1) % values.length] })
          toggle.textContent = label()
          redraw()
        })
        row.append(toggle)
      }
      option('Audio', 'audio', [null, ...Object.keys(languages)])
      option('Up to', 'height', [null, 1080, 720, 480, 2160])
      option('Subtitles', 'subtitles', [null, ...Object.keys(languages)])
      panel.append(row)
      const plugins = state.addons.filter(plugin => !plugin.off)
      if (plugins.length > 1) {
        panel.append(element('p', '', 'More sources · Choose a provider to move it to the front.'))
        const order = Array.from(new Set([...(prefs.order || []), ...plugins.map(p => p.base)])).filter(base => plugins.some(p => p.base === base))
        for (let i = 0; i < order.length; i += 3) {
          const list = element('div', 'row')
          for (const base of order.slice(i, i + 3)) {
            const plugin = plugins.find(p => p.base === base)
            list.append(button((order.indexOf(base) + 1) + '. ' + plugin.name, () => {
              save({ order: [base, ...order.filter(id => id !== base)] })
              draw()
              focus(panel.querySelectorAll('button')[4])
            }))
          }
          panel.append(list)
        }
      }
    }
    draw()
  }
  return { current, save, accepts, tracks, summary, controls }
})()
