'use strict'

// Only the public YouTube artwork has a CORS contract for palette sampling.
// Other hosts can still supply a backdrop without giving the canvas access.
function colorFromCover(image) {
  if (!content.contains(image)) return
  const canvas = element('canvas')
  canvas.width = canvas.height = 8
  const context = canvas.getContext('2d')
  if (!context) return
  context.drawImage(image, 0, 0, 8, 8)
  const data = context.getImageData(0, 0, 8, 8).data
  const rgb = [0, 0, 0]
  for (let i = 0; i < data.length; i += 4) {
    for (let c = 0; c < 3; c++) rgb[c] += data[i + c] / 64
  }
  const peak = Math.max(...rgb, 1)
  const color = amount => 'rgb(' + rgb.map(value => Math.round(12 + amount * Math.pow(value / peak, 3))).join(',') + ')'
  document.documentElement.style.setProperty('--tint', color(94))
  document.documentElement.style.setProperty('--wash', color(60))
}

function featureInfo(item) {
  const mark = library.bookmark(item)
  const recent = mark || library.progress(item)
  const reading = item.kind === 'book' || item.kind === 'manga'
  const action = {
    movie: 'Choose source', podcast: 'View episodes', episode: 'Play episode',
    manga: 'Read volume', book: 'Read', video: 'Play video',
  }[item.kind]
  const resume = item.kind === 'movie' && !item.url ? action : reading ? 'Resume reading' : 'Resume'
  const position = !recent ? '' : item.kind === 'manga' ? 'Page ' + (recent.position + 1) + ' of ' + recent.total
    : reading ? Math.floor(recent.position * 100 / recent.total) + '% read'
      : clock(recent.total - recent.position) + ' left'
  return {
    label: recent ? resume : action,
    metadata: [item.subtitle, position || item.duration, library.completed(item) && 'Completed'].filter(Boolean).join(' · '),
    percent: recent ? recent.position * 100 / recent.total : 0,
  }
}

// Keep the remote on the same control while browsing recommendations. Never
// advance on a timer or rebuild the shelves beneath the selected title.
function spotlight(items, heading, mode) {
  const panel = element('section', 'spotlight')
  if (mode === 'Video' || mode === 'Home') panel.classList.add('video-feature')
  if (mode === 'Watch') panel.classList.add('watch-feature')
  const jacket = ['Music', 'Podio', 'Read', 'Manga'].includes(mode)
  if (jacket) panel.classList.add('jacket')
  if (jacket && mode !== 'Music') panel.classList.add('compact')
  if (mode === 'Read' || mode === 'Manga') panel.classList.add('reading')
  const info = element('div', 'headline')
  const label = element('span', 'label')
  const title = element('h1')
  const byline = element('span', 'subtitle')
  const meter = element('span', 'meter')
  const progress = element('span', 'progress')
  meter.append(progress)
  const actions = element('div', 'row feature-actions')
  let index = 0
  let item
  let cover
  let save
  const start = button('', () => openItem(item, start), 'accent feature')
  start.dataset.refresh = ''
  start.update = () => {
    const { label, metadata, percent } = featureInfo(item)
    start.textContent = label
    byline.textContent = metadata
    meter.hidden = !percent
    progress.style.width = percent + '%'
  }
  actions.append(start)
  info.append(label, title, byline, meter, actions)
  panel.append(info)
  function show(offset) {
    index = (index + offset + items.length) % items.length
    item = items[index]
    if (cover) cover.remove()
    panel.querySelector('.backdrop')?.remove()
    cover = artwork(item, item.kind === 'video' ? colorFromCover : null, true)
    cover.setAttribute('aria-hidden', 'true')
    const image = cover.querySelector('img')
    if (jacket && image && library.state.theme === 'dynamic') {
      image.addEventListener('load', () => {
        if (!panel.contains(image)) return
        const backdrop = image.cloneNode()
        backdrop.className = 'backdrop'
        panel.prepend(backdrop)
      }, { once: true })
    }
    panel.prepend(cover)
    label.textContent = item.kind === 'episode' ? 'Continue listening' : library.bookmark(item) ? 'Continue reading' : heading
    title.textContent = item.title
    title.classList.toggle('long', item.title.length > 44)
    start.update()
    if (save) save.remove()
    actions.querySelector('[data-queued]')?.remove()
    save = saveButton(item)
    start.after(save)
    if (item.kind === 'episode') save.after(queueButton(item))
  }
  if (items.length > 1) {
    for (const step of [-1, 1]) {
      const arrow = button('', () => show(step), step < 0 ? 'previous' : 'next')
      arrow.setAttribute('aria-label', step < 0 ? 'Previous title' : 'Next title')
      actions.append(arrow)
    }
  }
  show(0)
  return panel
}

function titleHeader(item) {
  const header = element('header', 'title-header')
  const copy = element('div')
  copy.append(element('h1', '', item.title), element('p', '', item.subtitle))
  header.append(artwork(item), copy)
  return header
}
