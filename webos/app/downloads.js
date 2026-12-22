'use strict'

// Keep blobs in IndexedDB and the small searchable index in the same
// transaction. Never write partial downloads or object URLs to the library.
const downloads = (() => {
  const key = item => item.kind + ':' + item.id
  const jobs = new Map()
  let database
  function open() {
    if (!database) database = new Promise((resolve, reject) => {
      const db = indexedDB.open('cosmotune.offline', 1)
      db.onupgradeneeded = () => {
        db.result.createObjectStore('items')
        db.result.createObjectStore('files')
      }
      db.onsuccess = () => resolve(db.result)
      db.onerror = db.onblocked = () => reject(new Error('Storage unavailable'))
    })
    return database
  }
  async function run(mode, callback) {
    const db = await open()
    return new Promise((resolve, reject) => {
      const tx = db.transaction(['items', 'files'], mode)
      tx.onabort = () => reject(new Error('Storage unavailable'))
      const action = callback(tx.objectStore('items'), tx.objectStore('files'))
      tx.oncomplete = () => resolve(action.result)
    })
  }
  const all = () => run('readonly', items => items.getAll())
  const get = item => run('readonly', (_, files) => files.get(key(item)))
  const existing = item => run('readonly', items => items.getKey(key(item)))
  async function remove(item) {
    await run('readwrite', (items, files) => {
      items.delete(key(item))
      return files.delete(key(item))
    })
    updateControls(item, 'Download')
  }

  async function book(item, signal, progress) {
    let body = ''
    let length
    do {
      const data = await request('text', { id: item.id, offset: body.length })
      if (signal.aborted || !data.chunk || (length && length !== data.length)) throw new Error('Interrupted')
      body += data.chunk
      length = data.length
      progress(body.length, length)
    } while (body.length < length)
    return body
  }

  // Only the published enclosure is requested, directly from this browser.
  // The CSP limits initial requests and redirects to supported audio CDNs.
  async function audio(item, signal, progress, format) {
    const limit = 96 * 1024 * 1024
    if (item.kind !== 'episode' || !/^https:\/\//.test(item.url)) throw new Error('Unsupported episode')
    const response = await fetch(item.url, { signal, credentials: 'omit', referrerPolicy: 'no-referrer' })
    const type = response.headers.get('Content-Type') || ''
    const length = Number(response.headers.get('Content-Length'))
    if (response.status !== 200 || length > limit || !/^audio\//i.test(type)) throw new Error('Unsupported episode')
    if (format === 'aac' && /^audio\/(?:mpeg|mp3)(?:;|$)/i.test(type) && /\.mp3(?:[?#]|$)/i.test(item.url)) {
      throw new Error('AAC unavailable')
    }
    const chunks = []
    const reader = response.body.getReader()
    let size = 0
    while (true) {
      const next = await reader.read()
      if (next.done) break
      size += next.value.length
      if (size > limit) throw new Error('Episode too large')
      chunks.push(next.value)
      progress(size, length)
    }
    if (!size || (length && size !== length)) throw new Error('Incomplete episode')
    const file = new Blob(chunks, { type })
    if (format === 'aac' && !await isAac(file)) throw new Error('AAC unavailable')
    return file
  }

  function updateControls(item, label) {
    for (const node of document.querySelectorAll('[data-download]')) {
      if (node.dataset.download === key(item)) node.show(label)
    }
  }

  // The queue and individual buttons share the same in-flight key, byte
  // checks, cancellation and atomic write. Never replace a completed file.
  async function transfer(item, controller, format, text) {
    const id = key(item)
    if (jobs.has(id)) return 'busy'
    jobs.set(id, controller)
    const { signal } = controller
    const interval = setTimeout(() => controller.abort(), 150000)
    let previous
    const progress = (bytes, total) => {
      const value = total ? Math.floor(bytes * 100 / total) + '%' : Math.ceil(bytes / 1048576) + ' MB'
      if (previous !== value) updateControls(item, 'Cancel · ' + value)
      previous = value
    }
    updateControls(item, 'Cancel')
    try {
      if (await existing(item)) {
        updateControls(item, 'Downloaded')
        return 'existing'
      }
      if (signal.aborted) throw new Error('Cancelled')
      const bookFile = item.kind === 'book'
      const file = bookFile ? new Blob([text || await book(item, signal, progress)], { type: 'text/plain' })
        : await audio(item, signal, progress, format)
      if (signal.aborted) throw new Error('Cancelled')
      const entry = { item, size: file.size, format: bookFile ? 'text' : format }
      await run('readwrite', (items, files) => {
        items.add(entry, id)
        return files.add(file, id)
      })
      updateControls(item, 'Downloaded')
      for (const area of document.querySelectorAll('[data-files]')) area.addFile(entry)
      return 'saved'
    } catch (error) {
      updateControls(item, signal.aborted ? 'Download' : 'Retry download')
      throw error
    } finally {
      clearTimeout(interval)
      jobs.delete(id)
      controller.abort()
    }
  }

  function control(item, text) {
    const id = key(item)
    const node = button('Download', async () => {
      const pending = jobs.get(id)
      if (pending) return pending.abort()
      const notice = node.parentElement.nextElementSibling
      if (notice?.classList.contains('download-error')) notice.remove()
      const controller = new AbortController()
      try {
        await transfer(item, controller, library.state.downloadFormat, text)
      } catch (error) {
        if (node.textContent === 'Retry download' && node.isConnected) {
          const message = element('p', 'download-error', item.kind === 'book'
            ? 'Could not save this book. Check your connection and available storage.'
            : error.message === 'AAC unavailable' ? 'AAC unavailable. Choose Original in Downloads to save the publisher’s format.'
              : 'Could not save this episode. The host must allow downloads and the file must fit within 96 MiB and available TV storage.')
          message.setAttribute('role', 'alert')
          if (!node.parentElement.nextElementSibling?.classList.contains('download-error')) node.parentElement.after(message)
        }
      }
    })
    node.dataset.download = id
    node.show = label => {
      const done = label === 'Downloaded'
      if (done && document.activeElement === node) {
        const target = item.kind === 'book' ? $('reader').querySelector('article') : node.parentElement.querySelector('button')
        if (target) target.focus({ preventScroll: true })
      }
      if (node.textContent !== label) node.textContent = label
      node.disabled = done
    }
    if (jobs.has(id)) node.show('Cancel')
    else if (item.kind === 'episode') existing(item).then(value => {
      if (value && !jobs.has(id)) node.show('Downloaded')
    }).catch(() => {})
    return node
  }
  return { all, get, remove, book, control, transfer }
})()
