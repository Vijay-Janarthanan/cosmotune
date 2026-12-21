'use strict'

// Local subscriptions use the public channel ID on a search result. Group names,
// recent positions and selection never need a YouTube or Google account.
const discoverVideo = (() => {
  const groups = ['Music', 'Learning', 'Entertainment']
  const languages = ['Global', 'English', 'Hindi', 'Tamil', 'Telugu', 'Malayalam', 'Kannada', 'Bengali', 'Marathi', 'Punjabi']
  const follows = () => Array.isArray(library.state.channels) ? library.state.channels : []
  const language = () => languages.includes(library.state.language) ? library.state.language : 'Global'
  function musicQuery(topic) {
    if (language() === 'Global') return topics.Music[topic]
    return language() + ' ' + (topic === 'Live sessions' ? 'songs live sessions' : topic + ' music videos')
  }
  function unique(items, seen = new Set()) {
    return items.filter(item => {
      const key = item.kind + ':' + item.id
      if (seen.has(key)) return false
      seen.add(key)
      return true
    })
  }

  function manage(items, control, updated) {
    const options = new Map(follows().map(c => [c.id, c]))
    for (const item of items) {
      if (item.channel && !options.has(item.channel)) options.set(item.channel, { id: item.channel, name: item.subtitle })
    }
    detail(control, () => {
      content.append(element('h1', '', 'Channels'), element('p', '',
        'Choose a group to follow a channel on this TV. Search YouTube to find other channels. Each group holds six.'))
      for (const channel of options.values()) {
        const row = element('div', 'row chips')
        const caption = element('span', '', channel.name)
        caption.style.cssText = 'flex:1;overflow:hidden;text-overflow:ellipsis;white-space:nowrap'
        row.append(caption)
        const message = element('p')
        message.hidden = true
        message.setAttribute('role', 'status')
        function render() {
          const entry = follows().find(item => item.id === channel.id)
          for (const choice of row.querySelectorAll('button')) {
            choice.setAttribute('aria-pressed', String(entry ? choice.textContent === entry.group : choice.textContent === 'Off'))
            choice.setAttribute('aria-label', channel.name + ' · ' + choice.textContent)
          }
        }
        for (const group of [...groups, 'Off']) {
          row.append(button(group, () => {
            const next = follows().filter(item => item.id !== channel.id)
            if (group !== 'Off' && next.filter(item => item.group === group).length >= 6) {
              message.textContent = 'This group is full. Remove a channel or choose another group.'
              message.hidden = false
              return
            }
            if (group !== 'Off') next.push({ id: channel.id, name: channel.name, group })
            library.state.channels = next
            library.write()
            message.hidden = true
            render()
            updated()
          }))
        }
        render()
        row.style.marginTop = '10rem'
        content.append(row, message)
      }
    })
  }

  function channelAction(area, items, updated = () => {}) {
    if (!items.some(item => item.channel) && !follows().length) return
    const row = element('div', 'row')
    const action = button('Manage channels', () => manage(items, action, updated))
    row.append(action)
    row.style.marginTop = '18rem'
    area.append(row)
  }

  function videoShelf(items) {
    const area = $('video-history')
    if (!area) return
    if (items) area.items = items
    const seen = new Set()
    area.replaceChildren()
    const current = library.state.recent.filter(item => item.kind === 'video').slice(0, 4)
    section(area, 'Continue watching', unique(current, seen), 4, true)
    const later = library.state.saved.filter(item => item.kind === 'video' && !seen.has('video:' + item.id)).slice(0, 4)
    section(area, 'Watch later', unique(later, seen))
    const subscriptions = element('section')
    const topicsArea = element('section', 'topics')
    const choices = element('section')
    area.append(choices, subscriptions, topicsArea)
    function draw(groupsItems = []) {
      const remaining = new Set(seen)
      if (groupsItems.length) section(subscriptions, 'Latest uploads', unique(groupsItems, remaining), 8)
      topicsArea.replaceChildren()
      section(topicsArea, area.topic, unique(area.items || [], remaining))
    }
    function refresh() {
      const active = groups.filter(group => follows().some(c => c.group === group))
      if (!active.includes(area.group)) area.group = active[0]
      const existing = choices.querySelector('button')
      const focused = trail.find(entry => entry.node === existing)
      choices.replaceChildren()
      subscriptions.replaceChildren()
      channelAction(choices, area.items || [], refresh)
      if (focused) focused.node = choices.querySelector('button')
      draw()
      if (!active.length) return
      const select = (group, move) => {
        area.group = group
        const ids = follows().filter(c => c.group === group).map(c => c.id)
        load(subscriptions, { kind: 'video', id: ids }, items => draw(items.slice(0, 8)), move)
      }
      choices.append(element('h2', '', 'Subscriptions'), chips(active, area.group, group => select(group, true)))
      select(area.group, false)
    }
    refresh()
  }

  function music(area, onChange) {
    const row = element('div', 'row')
    row.style.marginTop = '15rem'
    let previous
    const undo = button('Undo', () => {
      if (!previous) return
      library.state.language = previous
      previous = null
      apply()
    })
    const change = button('', () => detail(change, () => {
      content.append(element('h1', '', 'Music language'))
      for (let i = 0; i < languages.length; i += 5) {
        const line = chips(languages.slice(i, i + 5), language(), selected => {
          if (selected !== language()) {
            previous = language()
            library.state.language = selected
            back()
            apply()
          } else back()
        })
        line.style.marginTop = '16rem'
        content.append(line)
      }
    }))
    function apply() {
      change.textContent = 'Language · ' + language()
      undo.hidden = !previous
      library.write()
      focus(change)
      onChange()
    }
    change.textContent = 'Language · ' + language()
    undo.hidden = true
    row.append(change, undo)
    area.before(row)
  }
  return { unique, musicQuery, music, videoShelf, channelAction }
})()
