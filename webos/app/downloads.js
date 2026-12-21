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
  const remove = item => run('readwrite', (items, files) => {
    items.delete(key(item))
    return files.delete(key(item))
  })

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
  async function audio(item, signal, progress) {
    const limit = 96 * 1024 * 1024
    const response = await fetch(item.url, { signal, credentials: 'omit', referrerPolicy: 'no-referrer' })
    const type = response.headers.get('Content-Type') || ''
    const length = Number(response.headers.get('Content-Length'))
    if (response.status !== 200 || length > limit || !/^audio\//i.test(type)) throw new Error('Unsupported episode')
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
    return new Blob(chunks, { type })
  }

  function control(item, text) {
    function completed() {
      if (document.activeElement === node) {
        const target = item.kind === 'book' ? $('reader').querySelector('article') : node.parentElement.querySelector('button')
        if (target) target.focus({ preventScroll: true })
      }
      node.textContent = 'Downloaded'
      node.disabled = true
    }
    const node = button('Download', async () => {
      const id = key(item)
      const pending = jobs.get(id)
      if (pending) return pending.abort()
      const notice = node.parentElement.nextElementSibling
      if (notice?.classList.contains('download-error')) notice.remove()
      const controller = new AbortController()
      const interval = setTimeout(() => controller.abort(), 150000)
      const label = node.textContent
      jobs.set(id, controller)
      node.textContent = 'Cancel'
      try {
        const progress = (bytes, total) => {
          const value = 'Cancel · ' + (total ? Math.floor(bytes * 100 / total) + '%' : Math.ceil(bytes / 1048576) + ' MB')
          if (node.textContent !== value) node.textContent = value
        }
        const file = item.kind === 'book' ? new Blob([text || await book(item, controller.signal, progress)], { type: 'text/plain' })
          : await audio(item, controller.signal, progress)
        if (controller.signal.aborted) throw new Error('Cancelled')
        await run('readwrite', (items, files) => {
          items.put({ item, size: file.size }, id)
          return files.put(file, id)
        })
        completed()
      } catch (_) {
        node.textContent = controller.signal.aborted ? label : 'Retry download'
        if (!controller.signal.aborted && node.isConnected) {
          const message = element('p', 'download-error', item.kind === 'book'
            ? 'Could not save this book. Check your connection and available storage.'
            : 'Could not save this episode. The host must allow downloads and the file must fit within 96 MB and available TV storage.')
          message.setAttribute('role', 'alert')
          if (!node.parentElement.nextElementSibling?.classList.contains('download-error')) node.parentElement.after(message)
        }
      } finally {
        clearTimeout(interval)
        controller.abort()
        jobs.delete(id)
      }
    })
    if (item.kind === 'episode') {
      run('readonly', items => items.getKey(key(item))).then(existing => {
        if (existing && !jobs.has(existing)) completed()
      }).catch(() => {})
    }
    return node
  }
  return { all, get, remove, book, control }
})()
