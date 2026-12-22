'use strict'

// The footer occupies its own row. Neither it nor a loading/error surface
// covers the embedded player or the controls provided by YouTube.
const playback = (() => {
  const player = $('player')
  const stage = $('stage')
  const toggle = $('toggle')
  const save = $('save')
  const retry = $('retry')
  const pure = $('pure')
  const currentButtons = () => [...$('actions').querySelectorAll('button:not([hidden])')]
  let session
  let fade
  let timeout

  const errors = {
    2: 'Invalid YouTube video ID.',
    5: 'YouTube cannot play this format on this TV.',
    100: 'YouTube marked this video private or removed it.',
    101: 'The owner disabled embedded playback.',
    150: 'The owner disabled embedded playback.',
    153: 'YouTube could not identify this app. Retry or choose another video.',
  }

  function pureLabel(node) {
    node.textContent = 'Pure Audio · ' + (library.state.pureAudio ? 'On' : 'Off')
    node.setAttribute('aria-pressed', String(library.state.pureAudio))
  }

  // Native playback and the official iframe already run without a Cosmotune
  // effects chain or crossfade. Apply 1× without changing the saved rate.
  function applySpeed(s) {
    if (!s.canSeek) return
    const locked = library.state.pureAudio
    const rate = locked ? 1 : s.speed
    if (s.frame) s.frame.contentWindow.postMessage({ type: 'speed', rate, locked }, s.origin)
    if (s.media) {
      s.media.defaultPlaybackRate = rate
      s.media.playbackRate = rate
    }
  }

  function togglePure(node) {
    library.state.pureAudio = !library.state.pureAudio
    library.write()
    pureLabel(node)
    if (session) applySpeed(session)
  }

  function audioOptions() {
    const row = element('div', 'row audio-options')
    const mode = button('', () => togglePure(mode))
    const speed = button('', () => {
      const { state, speeds } = library
      state.speed = speeds[(speeds.indexOf(state.speed) + 1) % speeds.length]
      library.write()
      label()
    })
    function label() { speed.textContent = 'Saved speed · ' + library.state.speed + '×' }
    pureLabel(mode)
    label()
    row.append(mode, speed)
    return row
  }

  function reveal() {
    clearTimeout(fade)
    player.classList.remove('cinema')
    if (session.playing && !session.audio && document.activeElement === player) {
      fade = setTimeout(() => player.classList.add('cinema'), 4200)
    }
  }

  function describe() {
    const s = session
    toggle.textContent = s.playing ? 'Pause' : 'Play'
    save.textContent = library.saved(s.item) ? '✓ My list' : '+ My list'
    save.setAttribute('aria-pressed', String(library.saved(s.item)))
    const timing = s.total > 0 && s.canSeek ? clock(s.position) + ' / ' + clock(s.total) : s.item.subtitle
    const hint = s.canSeek ? '← → 10s · ↓ Controls' : '↓ Controls'
    $('status').textContent = s.notice || (s.playing ? '' : 'Paused · ') + timing + ' · ' + hint
  }

  function remember() {
    const s = session
    if (s.media && s.canSeek && s.pendingPosition == null && Number.isFinite(s.media.duration)) {
      s.position = s.media.currentTime
      s.total = s.media.duration
    }
    if (s.started && s.canSeek && (s.ended || s.total > 0)) {
      if (s.ended && ['video', 'movie'].includes(s.item.kind)) library.finishWatching(s.item, true)
      else library.remember(s.item, s.ended ? 0 : s.position, s.total)
    }
  }

  function fail(message) {
    clearTimeout(timeout)
    remember()
    disconnect()
    stage.replaceChildren(element('h2', 'loading', 'Playback unavailable'))
    session.notice = message
    session.playing = false
    session.failed = true
    toggle.hidden = $('restart').hidden = pure.hidden = true
    retry.hidden = false
    reveal()
    retry.focus()
    describe()
  }

  function restartStream(s, automatic) {
    const position = s.canSeek ? s.pendingPosition ?? s.position : 0
    unload()
    open(s.item, s.after, s.file, { position, speed: s.speed, automatic })
  }

  // Retry a transient network failure once per selection. Respect a pause,
  // app suspension, source restrictions and the user's choice of offline file.
  function reconnect(message) {
    const s = session
    if (s.automatic || s.file || s.paused || s.ended || document.hidden) return fail(message)
    clearTimeout(timeout)
    remember()
    disconnect()
    s.reconnecting = true
    s.playing = false
    s.notice = 'Reconnecting…'
    stage.append(element('h2', 'loading', s.notice))
    reveal()
    describe()
    timeout = setTimeout(() => {
      if (session !== s || s.failed) return
      if (document.hidden) return fail('Playback paused. Retry to reconnect.')
      restartStream(s, true)
    }, 1000)
  }

  function buffering(s) {
    s.notice = 'Buffering…'
    if (!s.started || !s.playing || s.waiting) return
    s.waiting = true
    timeout = setTimeout(() => {
      if (session === s && !s.failed && s.playing && s.waiting) reconnect('The stream stopped responding. Retry to resume.')
    }, 15000)
  }

  function watchStartup(s) {
    clearTimeout(timeout)
    timeout = setTimeout(() => {
      if (session === s && !s.started && !s.failed) {
        fail('Playback did not start. Check your connection and retry.')
      }
    }, Math.max(0, Math.min(25000, s.startupLimit - Date.now())))
  }

  function state(value) {
    const s = session
    if (s.failed) return
    if (value === 3 || value === -1) {
      buffering(s)
    } else if ([0, 1, 2].includes(value)) {
      clearTimeout(timeout)
      s.waiting = false
      if (s.media) s.media.onprogress = null
      s.playing = value === 1
      s.ended = value === 0
      s.notice = s.ended ? 'Finished' : ''
      if (s.playing) {
        s.started = true
        s.paused = false
        if (document.hidden) command('pause')
      } else remember()
      if (s.ended && s.item.kind === 'episode') {
        library.dequeue(s.item)
        if (!document.hidden && library.state.queue.length) return advance()
      }
    }
    describe()
    reveal()
  }

  window.addEventListener('message', event => {
    const s = session
    if (!s || !s.frame || s.failed || event.source !== s.frame.contentWindow ||
        event.origin !== s.origin || !event.data) return
    const data = event.data
    switch (data.type) {
      case 'ready':
        applySpeed(s)
        if (document.hidden) command('pause')
        break
      case 'speed':
        if (!library.state.pureAudio && Number.isFinite(data.rate) && data.rate >= 0.25 && data.rate <= 2) s.speed = data.rate
        break
      case 'state':
        state(data.state)
        break
      case 'progress':
        if (!Number.isFinite(data.position) || !Number.isFinite(data.duration)) return
        s.position = data.position
        s.total = data.duration
        if (s.playing && Math.abs(s.lastWrite - s.position) >= 10) {
          s.lastWrite = s.position
          remember()
        }
        describe()
        break
      case 'blocked':
        clearTimeout(timeout)
        s.notice = 'Press Play or select the YouTube play button.'
        s.playing = false
        toggle.focus()
        describe()
        reveal()
        break
      case 'error':
        fail(errors[data.code] || 'YouTube could not play this video here. Try another title.')
        break
      case 'network':
        reconnect('Could not reach YouTube. Check your connection and retry.')
        break
    }
  })

  async function youtube(s) {
    const url = await request('player', { id: s.item.id, start: s.position })
    if (session !== s || s.failed) return
    if (!/^http:\/\/127\.0\.0\.1:\d+\/[0-9a-f]{40}$/.test(url)) throw new Error('Invalid player origin')
    s.origin = new URL(url).origin
    const frame = s.frame = element('iframe')
    frame.title = 'YouTube · ' + s.item.title
    frame.allow = 'autoplay; encrypted-media'
    frame.sandbox = 'allow-same-origin allow-scripts allow-presentation'
    frame.tabIndex = -1
    frame.src = url
    stage.replaceChildren(frame)
  }

  // Keep Back and the D-pad in the packaged app after a Magic Remote click
  // inside a cross-origin frame. Native YouTube controls remain clickable.
  window.addEventListener('blur', () => setTimeout(() => {
    if (session && document.activeElement === session.frame) player.focus()
  }, 0))

  async function stream(s) {
    if (s.item.kind === 'episode' && !s.file) {
      s.file = await downloads.get(s.item).catch(() => null)
      if (s !== session || s.failed) return
    }
    const media = s.media = element(s.audio ? 'audio' : 'video')
    if (s.audio) {
      const cover = element('div', 'station')
      const info = element('p', '', s.item.subtitle)
      cover.append(artwork(s.item), element('h2', '', s.item.title), info)
      if (s.item.station && library.enabled('schedule')) {
        const update = () => catalogue({ kind: 'schedule', id: s.item.station }).then(slots => {
          if (s === session) info.textContent = programmeLine(slots) || s.item.subtitle
        }).catch(() => { info.textContent = s.item.subtitle })
        update()
        s.schedule = setInterval(update, 60000)
      }
      stage.replaceChildren(cover, media)
    } else {
      stage.replaceChildren(media)
    }
    media.onplaying = () => state(1)
    media.onwaiting = () => { if (!media.paused) state(3) }
    media.onpause = () => state(2)
    media.onended = () => state(0)
    media.onerror = () => {
      if (media.error?.code === 2) reconnect('The connection dropped. Retry to resume.')
      else fail('Stream unavailable on this TV. Retry or choose another title.')
    }
    if (s.item.kind === 'movie') {
      // Large MP4s may need multiple requests before the first frame. A stalled
      // connection still times out, even if it keeps firing progress events.
      let bufferedEnd = 0
      media.onprogress = () => {
        const ranges = media.buffered
        const end = ranges.length ? ranges.end(ranges.length - 1) : 0
        if (end > bufferedEnd && session === s && !s.started && !s.failed && Date.now() < s.startupLimit) {
          bufferedEnd = end
          watchStartup(s)
        }
      }
    }
    if (s.canSeek) {
      const applyPosition = () => {
        if (!Number.isFinite(media.duration) || media.duration <= 0) return
        s.total = media.duration
        if (s.pendingPosition == null) return
        const target = s.pendingPosition
        s.pendingPosition = null
        if (target < s.total || s.userSeek) media.currentTime = Math.min(target, s.total)
      }
      media.onloadedmetadata = applyPosition
      media.ontimeupdate = () => {
        applyPosition()
        if (s.pendingPosition != null) return
        s.position = media.currentTime
        if (s.playing && Math.abs(s.position - s.lastWrite) >= 10) {
          s.lastWrite = s.position
          remember()
        }
        describe()
      }
    }
    if (s.file) s.blob = URL.createObjectURL(s.file)
    if (!s.blob && !/^https:\/\//.test(s.item.url)) return fail('Unsupported stream address.')
    media.src = s.blob || s.item.url
    applySpeed(s)
    command('play')
  }

  function command(action) {
    const s = session
    if (s.failed) return
    if (s.reconnecting) {
      if (action === 'pause') fail('Playback paused. Retry to reconnect.')
      else if (action === 'play') restartStream(s, true)
      return
    }
    if (action === 'pause' || action === 'play') s.paused = action === 'pause'
    if (s.media) {
      if (action === 'play') {
        s.media.play().catch(error => {
          if (s !== session || s.failed || s.reconnecting || error.name === 'AbortError') return
          if (error.name === 'NotAllowedError') {
            clearTimeout(timeout)
            s.media.onprogress = null
            s.notice = 'Press Play to start the stream.'
            describe()
            toggle.focus()
          } else if (s.media.error?.code === 2) reconnect('The connection dropped. Retry to resume.')
          else fail('This stream could not start. Check your connection or choose another title.')
        })
      } else if (action === 'pause') s.media.pause()
      else if (s.canSeek) {
        const from = s.pendingPosition == null ? s.media.currentTime : s.pendingPosition
        const target = action === 'restart' ? 0 : Math.max(0, from + (action === 'rewind' ? -10 : 10))
        if (s.total > 0) s.media.currentTime = Math.min(s.total, target)
        else {
          s.userSeek = true
          s.pendingPosition = target
        }
        if (action === 'restart') command('play')
      }
    } else if (s.frame) {
      s.frame.contentWindow.postMessage(action, s.origin)
    }
    reveal()
  }

  function disconnect() {
    if (session.media) {
      const media = session.media
      media.onplaying = media.onpause = media.onended = media.onerror = media.onwaiting = null
      media.onloadedmetadata = media.ontimeupdate = media.onprogress = null
      clearInterval(session.schedule)
      media.pause()
      media.removeAttribute('src')
      media.load()
      session.media = null
      if (session.blob) URL.revokeObjectURL(session.blob)
    }
    stage.replaceChildren()
    session.frame = null
  }

  function unload() {
    clearTimeout(timeout)
    clearTimeout(fade)
    remember()
    disconnect()
    session = null
  }

  function open(item, after, file, retryState) {
    const previous = library.progress(item)
    const position = retryState ? retryState.position : previous ? previous.position : 0
    const s = session = {
      item, after, position, total: 0, lastWrite: 0,
      pendingPosition: position > 0 ? position : null,
      startupLimit: Date.now() + 60000, speed: retryState?.speed || library.state.speed,
      automatic: retryState?.automatic,
      file, audio: ['episode', 'radio'].includes(item.kind),
      canSeek: ['video', 'movie', 'episode'].includes(item.kind) && item.duration !== 'LIVE',
      notice: 'Connecting…', playing: false,
    }
    $('browse').hidden = true
    player.hidden = false
    player.focus()
    retry.hidden = true
    toggle.hidden = false
    $('restart').hidden = !s.canSeek
    pure.hidden = !s.canSeek
    pureLabel(pure)
    $('next').hidden = item.kind !== 'episode' || !library.enabled('podcast') || !library.state.queue.some(entry => entry.id !== item.id)
    $('now').textContent = item.title
    stage.append(element('h2', 'loading', 'Connecting…'))
    reveal()
    describe()
    watchStartup(s)
    if (item.kind === 'video') {
      youtube(s).catch(() => { if (session === s) fail('Could not load the YouTube player. Please retry.') })
    } else stream(s).catch(() => { if (session === s) fail('Could not start playback. Please retry.') })
  }

  function advance() {
    if (!library.enabled('podcast')) return
    library.dequeue(session.item)
    const next = library.state.queue[0]
    if (!next) return
    const after = session.after
    unload()
    open(next, after)
  }

  function close() {
    const after = session.after
    unload()
    player.hidden = true
    $('browse').hidden = false
    after()
  }

  retry.onclick = () => restartStream(session, false)
  $('next').onclick = advance
  pure.onclick = () => togglePure(pure)
  $('leave').onclick = close
  $('restart').onclick = () => { player.focus(); command('restart') }
  toggle.onclick = () => { player.focus(); command(session.playing ? 'pause' : 'play') }
  save.onclick = () => { library.toggle(session.item); describe() }
  player.onfocusin = () => { if (session) reveal() }
  player.onmousemove = () => { if (session && player.classList.contains('cinema')) reveal() }

  function key(code) {
    const focused = document.activeElement
    const buttons = currentButtons()
    const index = buttons.indexOf(focused)
    switch (code) {
      case 461: case 27: case 8: case 413: close(); break
      case 415: command('play'); break
      case 19: command('pause'); break
      case 13: case 32: case 179:
        if (index >= 0 && code === 13) focused.click()
        else if (session.failed) retry.click()
        else toggle.click()
        break
      case 38: player.focus(); reveal(); break
      case 40: reveal(); (session.failed ? retry : toggle).focus(); break
      case 37: case 39: case 417: case 412:
        if (index >= 0 && (code === 37 || code === 39)) {
          const target = buttons[index + (code === 37 ? -1 : 1)]
          if (target) target.focus()
        } else if (session.canSeek) command(code === 37 || code === 412 ? 'rewind' : 'forward')
        else { reveal(); (session.failed ? retry : toggle).focus() }
        break
      default: return false
    }
    return true
  }

  document.addEventListener('visibilitychange', () => {
    if (session && document.hidden) {
      if (!session.started && !session.failed) return close()
      command('pause')
      remember()
    }
  })
  window.addEventListener('pagehide', () => { if (session) close() })
  return { open, key, audioOptions, active: () => !!session }
})()
