'use strict'

const reader = (() => {
  const root = $('reader')
  let session

  function flush(s, pause = false) {
    const now = performance.now()
    if (s.since != null && !library.isPrivate(s.item)) {
      const elapsed = Math.max(0, Math.min(now, s.moved + 180000) - s.since)
      if (elapsed > 0) {
        library.state.readingMs = (library.state.readingMs || 0) + Math.floor(elapsed)
        library.write()
      }
    }
    s.since = pause || document.hidden || !s.total ? null : now
  }
  document.addEventListener('visibilitychange', () => {
    if (!session) return
    flush(session, document.hidden)
    if (!document.hidden) session.moved = performance.now()
  })
  window.addEventListener('pagehide', () => { if (session) flush(session, true) })

  // A word picker for the remote. Offsets stay in the original text across zoom and line wrapping.
  function chooseWord(s) {
    const words = [...s.text.slice(s.at, s.end).matchAll(/[\p{L}\p{M}\u200c\u200d]+/gu)]
    if (!words.length) return
    let index = 0
    const bar = element('footer')
    const word = element('strong', 'book-title')
    const languages = [...new Set([s.item.language || navigator.language || 'und', 'en', 'hi', 'ta', 'bn', 'te', 'ml', 'kn', 'mr', 'fr', 'de', 'ja', 'und'])]
    let language = 0
    const lang = button(languages[0], () => { language = (language + 1) % languages.length; lang.textContent = languages[language] })
    const save = button('Save word', () => {
      const selected = words[index]
      save.textContent = library.saveWord(s.item, selected[0], languages[language], s.at + selected.index) ? 'Saved' : 'Could not save'
    })
    function point(delta) {
      index = (index + delta + words.length) % words.length
      word.textContent = words[index][0]
      save.textContent = 'Save word'
      const node = s.view.firstChild
      if (node?.nodeType === 3) {
        const range = document.createRange()
        range.setStart(node, words[index].index)
        range.setEnd(node, words[index].index + words[index][0].length)
        window.getSelection().removeAllRanges()
        window.getSelection().addRange(range)
      }
    }
    function done() {
      window.getSelection().removeAllRanges()
      s.exitWords = null
      bar.replaceWith(s.toolbar)
      s.view.focus()
    }
    s.exitWords = done
    const next = button('Next word', () => point(1))
    bar.append(word, button('Previous', () => point(-1)), next, lang, save, button('Done', done))
    s.toolbar.replaceWith(bar)
    point(0)
    next.focus()
  }

  // Fit the actual TV font and viewport. Store character offsets, so a
  // different zoom level or screen size keeps the same place in the text.
  function pageText(s, backwards) {
    const end = backwards ? s.at : s.text.length
    const start = backwards ? 0 : s.at
    const text = s.text
    const view = s.view
    let low = 1
    let high = Math.min(4096, end - start)
    while (low < high) {
      const count = Math.ceil((low + high) / 2)
      view.textContent = backwards ? text.slice(end - count, end) : text.slice(start, start + count)
      if (view.scrollHeight > view.clientHeight) high = count - 1
      else low = count
    }
    if (backwards) {
      const left = end - low
      const space = text.slice(left, end).search(/\s/)
      s.at = left === 0 || space < 0 || space === low - 1 ? left : left + space + 1
      s.end = end
    } else {
      const length = text.slice(start, start + low).search(/\s+\S*$/)
      s.end = start + (start + low >= end || length <= 0 ? low : length + 1)
    }
    view.textContent = text.slice(s.at, s.end)
  }

  function render(s, backwards) {
    if (s.manga) {
      const image = element('img')
      image.alt = s.item.title + ', page ' + (s.at + 1)
      s.view.replaceChildren(image)
      image.onerror = () => {
        if (!image.isConnected) return
        s.view.replaceChildren(element('p', '', 'Page unavailable. Press OK to retry or turn the page.'))
        s.view.focus()
      }
      image.src = 'https://archive.org/download/' + s.item.id + '/page/n' + s.at + '_w1000.jpg'
      s.view.scrollTop = 0
      s.end = s.at + 1
    } else pageText(s, backwards)
    s.progress.textContent = s.manga ? 'Page ' + (s.at + 1) + ' of ' + s.total
      : Math.floor(100 * s.end / s.total) + '% read'
    s.previous.disabled = s.at === 0
    s.next.disabled = s.end >= s.total
    if (document.activeElement.disabled) s.view.focus()
    flush(s)
    s.moved = performance.now()
    library.mark(s.item, s.at, s.total)
  }

  function turn(s, forward) {
    if (!s.total) return
    if (forward && s.end < s.total) {
      if (!s.manga) s.history.push(s.at)
      s.at = s.end
      render(s)
    } else if (!forward && s.at > 0) {
      if (s.manga) s.at--
      else if (!s.history.length) return render(s, true)
      else s.at = s.history.pop()
      render(s)
    }
  }

  function close() {
    const s = session
    flush(s, true)
    s.controller.abort()
    session = null
    root.hidden = true
    root.replaceChildren()
    $('browse').hidden = false
    s.after()
  }

  async function open(item, after, file, offset) {
    const manga = item.kind === 'manga'
    const s = session = {
      item, after, manga, controller: new AbortController(), history: [],
      at: offset ?? library.bookmark(item)?.position ?? 0,
      view: element('article', manga ? 'scan' : 'prose'),
      progress: element('span', 'subtitle', 'Opening…'),
      previous: button('Previous', () => turn(s, false)),
      next: button('Next', () => turn(s, true)),
    }
    s.view.tabIndex = 0
    s.view.onclick = () => {
      if (s.exitWords) return
      if (!s.total) return
      if (manga && !s.view.querySelector('img')) render(s)
      else turn(s, true)
    }
    const toolbar = element('footer')
    s.toolbar = toolbar
    const details = element('div', 'book-title')
    details.append(element('strong', '', item.title), s.progress)
    const zoom = button('Zoom', () => {
      s.view.classList.toggle('large')
      s.history = []
      s.view.scrollTop = 0
      if (!manga) render(s)
      s.view.focus()
    })
    const save = saveButton(item)
    toolbar.append(details, button('Back', close), s.previous, s.next, zoom, save)
    if (manga) {
      const privacy = button('', () => {
        flush(s)
        const ids = library.state.privateSeries
        library.state.privateSeries = ids.includes(item.id) ? ids.filter(id => id !== item.id) : [...ids, item.id]
        library.write()
        label()
        s.progress.textContent = library.isPrivate(item) ? 'Private · Position and time paused' : 'Reading history on'
      })
      function label() {
        privacy.textContent = library.state.privateReading ? 'Private · All' : library.isPrivate(item) ? 'Private · On' : 'Private · Off'
        privacy.disabled = !!library.state.privateReading
      }
      label()
      toolbar.append(privacy)
    } else toolbar.append(button('Words', () => { if (s.text && s.total) chooseWord(s) }))
    root.replaceChildren(s.view, toolbar)
    $('browse').hidden = true
    root.hidden = false
    s.view.focus()
    try {
      if (manga) {
        if (!/^[a-zA-Z0-9][a-zA-Z0-9._-]{0,99}$/.test(item.id) || !Number.isInteger(item.pages)) throw new Error()
        s.total = item.pages
      } else {
        zoom.hidden = s.previous.hidden = s.next.hidden = true
        const stored = file || await downloads.get(item).catch(() => null)
        if (s !== session) return
        const body = stored ? await stored.text() : await downloads.book(item, s.controller.signal, (n, total) => {
          s.progress.textContent = 'Opening · ' + Math.round(100 * n / total) + '%'
        })
        if (s !== session) return
        s.text = body.replace(/\n{3,}/g, '\n\n').replace(/([^\n])\n(?=\S)/g, '$1 ')
        s.total = s.text.length
        zoom.hidden = s.previous.hidden = s.next.hidden = false
        if (!stored) toolbar.append(downloads.control(item, body))
        await document.fonts.ready
        if (s !== session) return
      }
      if (s.at >= s.total) s.at = 0
      render(s)
    } catch (_) {
      if (s !== session) return
      s.progress.textContent = 'Edition unavailable'
      s.view.textContent = 'This edition could not open. Check your connection or choose another title.'
      const retry = button('Retry', () => open(item, after, file))
      toolbar.append(retry)
      retry.focus()
    }
  }

  function key(code) {
    const s = session
    const buttons = [...root.querySelectorAll('button:not([hidden]):not(:disabled)')]
    const index = buttons.indexOf(document.activeElement)
    if ([461, 27, 8, 413].includes(code)) s.exitWords ? s.exitWords() : close()
    else if (code === 13 || code === 32) document.activeElement.click()
    else if (s.exitWords) {
      const next = buttons[index + (code === 37 ? -1 : code === 39 ? 1 : 0)]
      if (next) next.focus()
    }
    else if (index >= 0 && (code === 37 || code === 39)) {
      const next = buttons[index + (code === 37 ? -1 : 1)]
      if (next) next.focus()
    } else if (code === 37 || code === 39) turn(s, code === 39)
    else if ((code === 412 || code === 417) && s.total) {
      const step = Math.ceil(s.total / 10) * (code === 412 ? -1 : 1)
      s.at = Math.max(0, Math.min(s.total - 1, s.at + step))
      if (!s.manga) {
        while (s.at && !/\s/.test(s.text[s.at - 1])) s.at--
        s.history = []
      }
      render(s)
    }
    else if (code === 38 || code === 40) {
      if (index >= 0) s.view.focus()
      else if (s.manga && s.view.classList.contains('large') && (code === 38 ||
          s.view.scrollTop + s.view.clientHeight < s.view.scrollHeight - 1)) {
        s.view.scrollTop += s.view.clientHeight * (code === 38 ? -0.65 : 0.65)
      } else (buttons.includes(s.next) ? s.next : buttons[0]).focus()
    } else return false
    return true
  }

  return { open, key, active: () => !!session }
})()
