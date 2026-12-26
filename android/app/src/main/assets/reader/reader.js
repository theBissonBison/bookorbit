// Runs inside the reader's WebView. It drives the ebook engine and answers to ReaderBridge.kt.
import '../foliate/view.js'
import { Overlayer } from '../foliate/overlayer.js'

const post = (type, data = {}) => window.Host.post(type, JSON.stringify(data))
const fail = (e) => post('error', { message: String(e?.message ?? e) })
window.addEventListener('unhandledrejection', (e) => console.warn('reader', e.reason))

let view, book, settings = {}, marks = new Map(), pageLabels = [], tocList = [], opening = true
let layout = { key: '', counts: new Map(), per: 0 }, styles = 0
const BLOCKS = new Set('article aside blockquote caption dd details dialog div dl dt figcaption figure footer form h1 h2 h3 h4 h5 h6 header hgroup li main nav ol p pre section td th tr ul'.split(' '))

// Styles. The rules follow the web reader, so a book looks the same in both.

const KEYWORDS = { 'xx-small': 9, 'x-small': 10, small: 13, medium: 16, large: 18, 'x-large': 24, 'xx-large': 32, 'xxx-large': 48 }
const FONT_SIZE = /(\/\*[\s\S]*?\*\/|"(?:\\[\s\S]|[^"\\])*"|'(?:\\[\s\S]|[^'\\])*')|(^|[^-\w])(font-size\s*:\s*)([^;{}!"'/]*?)(?=\s*(?:!\s*important\s*)?(?:[;}]|$))/gi
const scalable = (css) => css.replace(FONT_SIZE, (all, skip, before, name, value) => {
  if (skip !== undefined) return all
  const word = value.trim().toLowerCase()
  if (KEYWORDS[word]) return `${before}${name}var(--reader-font-${word}, ${value})`
  if (/^\+?(?:\d+\.?\d*|\.\d+)(?:px|pt|pc|in|cm|mm|q)$/i.test(word)) return `${before}${name}calc(${value} * var(--reader-font-scale, 1))`
  return all
})

const css = (s) => {
  const { fg, bg, link, dark } = s
  const own = s.own
  const force = own && (dark || bg.toLowerCase() !== '#ffffff')
  const k = s.fontSize / 16
  return `
${s.fontFaces ?? ''}
html { color-scheme: normal; color: ${fg}; ${own ? `font-size: ${s.fontSize}px; --reader-font-scale: ${k}; ${Object.entries(KEYWORDS).map(([w, px]) => `--reader-font-${w}: ${px * k}px;`).join(' ')}` : ''} -webkit-text-size-adjust: none; text-size-adjust: none; }
body { -webkit-touch-callout: none; }
a:any-link { color: ${link}; text-decoration-color: color-mix(in srgb, currentColor 40%, transparent); text-underline-offset: .1em; }
::selection { background-color: ${s.selection ?? 'rgba(128,128,128,.35)'}; }
pre { white-space: pre-wrap !important; tab-size: 2; }
${own ? `
${s.fontFamily ? `body { font-family: ${s.fontFamily} !important; } body * { font-family: inherit !important; }` : ''}
html { line-height: ${s.lineHeight} !important; hanging-punctuation: allow-end last; orphans: 2; widows: 2; }
h1, h2, h3, h4, h5, h6, hgroup, th { text-wrap: balance; }
p, li, blockquote, dd { line-height: ${s.lineHeight} !important; hyphens: ${s.hyphenate ? 'auto' : 'none'}; ${s.letterSpacing != null ? `letter-spacing: ${s.letterSpacing}em !important;` : ''} ${s.wordSpacing != null ? `word-spacing: ${s.wordSpacing}em !important;` : ''} }
:where(:root:not([data-align-probe])) :is(p, li, blockquote, dd):where(:not([data-book-align])) { text-align: ${s.justify ? 'justify' : 'start'} !important; }
${s.paragraphSpacing > 0 ? `p { margin-block: 0 ${s.paragraphSpacing}em !important; } :is(hgroup, header) p { margin-block: unset !important; }` : ''}
${s.textIndent != null ? `p { text-indent: ${s.textIndent}em !important; } :is(hgroup, header, figure, figcaption, blockquote, li) > p { text-indent: unset !important; }` : ''}
` : ''}
${force ? `
html, body { color: ${fg} !important; background: none !important; }
body * { color: inherit !important; border-color: currentColor !important; background-color: transparent !important; }
a:any-link { color: ${link} !important; }
svg, img { background-color: transparent !important; ${dark ? '' : 'mix-blend-mode: multiply;'} }` : ''}
${s.noMargins ? `body, body :is(div, section, article, main, p, blockquote, ul, ol) { margin-left: 0 !important; margin-right: 0 !important; padding-left: 0 !important; padding-right: 0 !important; max-width: none !important; width: auto !important; } body :is(ul, ol) { padding-inline-start: 1.4em !important; }` : ''}
${s.noBreaks ? `* { break-before: auto !important; break-after: auto !important; -webkit-column-break-before: auto !important; -webkit-column-break-after: auto !important; }` : ''}
::highlight(spoken) { color: ${s.voiceInk ?? link}; }
::highlight(names) { text-decoration: underline dotted ${link}; text-underline-offset: .25em; }
.reader-dim body, .reader-dim body * { color: color-mix(in srgb, ${fg} 38%, transparent) !important; }
::highlight(lit) { color: ${fg}; }
`
}

const keepsAlignment = ({ textAlign: a, direction: d }) => ['center', '-webkit-center', 'end'].includes(a) || (d !== 'rtl' ? ['right', '-webkit-right'] : ['left', '-webkit-left']).includes(a)
/** Text the book centres on purpose stays centred when the reader justifies the rest. */
const markAlignment = (doc) => {
  const root = doc.documentElement
  root.setAttribute('data-align-probe', '')
  try { for (const el of doc.body.querySelectorAll('p, li, blockquote, dd')) el.toggleAttribute('data-book-align', keepsAlignment(doc.defaultView.getComputedStyle(el))) } finally { root.removeAttribute('data-align-probe') }
}

const applyStyle = () => {
  const r = view?.renderer
  if (!r) return
  if (view.isFixedLayout) { r.setAttribute('zoom', settings.fixedWidth ? 'fit-width' : 'fit-page'); return }
  r.setAttribute('max-column-count', String(settings.columns))
  r.setAttribute('gap', `${settings.gap * 100}%`)
  r.setAttribute('max-inline-size', '720px')
  r.setAttribute('max-block-size', '1440px')
  r.setAttribute('margin', `${settings.margin}px`)
  r.toggleAttribute('animated', settings.turn === 'slide')
  if (r.getAttribute('flow') !== settings.flow) r.setAttribute('flow', settings.flow)
  r.setStyles(css(settings))
}

// Text as sentences. The same rules run on the page that shows and on pages that do not, so numbers match.

const texts = new WeakMap()
const segmentText = (doc) => {
  if (texts.has(doc)) return texts.get(doc)
  const list = []
  const lang = doc.documentElement.lang || view.language?.canonical || 'en'
  let segmenter
  try { segmenter = new Intl.Segmenter(lang, { granularity: 'sentence' }) } catch { segmenter = new Intl.Segmenter('en', { granularity: 'sentence' }) }
  let nodes = [], text = '', paragraph = 0
  const flush = () => {
    if (text.trim()) {
      for (const { segment, index } of segmenter.segment(text)) {
        const lead = segment.length - segment.trimStart().length
        const words = segment.trim()
        if (!/[\p{L}\p{N}]/u.test(words)) continue
        list.push({ text: words, raw: segment.slice(lead, lead + words.length), from: index + lead, to: index + lead + words.length, nodes, paragraph })
      }
      paragraph++
    }
    nodes = []; text = ''
  }
  const walk = (node) => {
    if (node.nodeType === 3) { if (node.data) { nodes.push({ node, at: text.length }); text += node.data.replace(/\s/g, ' ') } return }
    if (node.nodeType !== 1) return
    const name = node.localName
    if (name === 'script' || name === 'style' || name === 'rt' || name === 'rp' || name === 'template' || node.hidden) return
    if (name === 'br') { nodes.push({ node: null, at: text.length }); text += ' '; return }
    const block = BLOCKS.has(name)
    if (block) flush()
    for (const child of node.childNodes) walk(child)
    if (block) flush()
  }
  if (doc.body) walk(doc.body)
  flush()
  texts.set(doc, list)
  return list
}

const rangeOf = (doc, s, from = 0, to = s.to - s.from) => {
  const range = doc.createRange()
  const find = (offset, end) => {
    const list = s.nodes.filter((n) => n.node)
    let hit = list[0]
    for (const n of list) { if (end ? n.at < offset : n.at <= offset) hit = n; else break }
    return [hit.node, Math.max(0, Math.min(hit.node.data.length, offset - hit.at))]
  }
  range.setStart(...find(s.from + from, false))
  range.setEnd(...find(s.from + to, true))
  return range
}

const shown = () => view?.renderer?.getContents?.()?.[0]
/**
 * Saved places are a point between two letters. At the end of a line that point still belongs to the line before it,
 * which may be the last one of the page before. The letter after it is what the reader saw first, so go to that.
 */
const letterAfter = (r) => {
  if (!r?.collapsed || r.startContainer.nodeType !== 3) return r
  const t = r.startContainer.data; let i = r.startOffset
  while (i < t.length && /\s/.test(t[i])) i++
  if (i >= t.length) return r
  const n = r.cloneRange(); n.setEnd(r.startContainer, i + 1); n.setStart(r.startContainer, i)
  return n
}
const goTo = async (t) => {
  if (typeof t !== 'string' || !t.startsWith('epubcfi(') || view.isFixedLayout) return view.goTo(t)
  const to = view.resolveNavigation(t)
  if (!to) return
  await view.renderer.goTo({ ...to, anchor: (doc) => letterAfter(to.anchor?.(doc)) })
  view.history.pushState(t)
  return to
}
const documentOf = async (index) => { const c = shown(); return c?.index === index ? c.doc : book.sections[index]?.createDocument ? await book.sections[index].createDocument() : null }

// Where the reader is

const flatten = (items, depth = 0, out = []) => { for (const t of items ?? []) { out.push({ label: (t.label ?? '').trim(), href: t.href, depth }); flatten(t.subitems, depth + 1, out) } return out }
const minutesOf = (from, to) => { let size = 0; for (let i = from; i < to; i++) if (book.sections[i]?.linear !== 'no') size += book.sections[i]?.size ?? 0; return Math.max(1, Math.round(size / 1600)) }

const visible = () => view.lastLocation?.range
const pageNumbers = (d) => {
  const label = d.pageItem?.label
  if (settings.print !== false && pageLabels.length) return { page: label ?? pageLabels[0], pages: pageLabels[pageLabels.length - 1], print: true }
  const r = view.renderer, size = book.sections[d.section?.current]?.size ?? 0
  if (view.isFixedLayout) return { page: String((d.section?.current ?? 0) + 1), pages: String(book.sections.length), print: false }
  // Chapters that were open are remembered with their exact length. The guess for the others is made once and then kept,
  // so that a turn never moves the number by more or less than one. Another text size or screen starts over.
  const key = [settings.flow, innerWidth, innerHeight, styles].join(), current = d.section?.current ?? 0
  if (layout.key !== key) layout = { key, counts: new Map(), per: 0 }
  if (settings.flow !== 'scrolled' && r.pages > 2) { layout.counts.set(current, r.pages - 2); if (!layout.per && size > 2000) layout.per = size / (r.pages - 2) }
  const per = layout.per || 1500
  if (settings.flow === 'scrolled') { const pages = Math.max(1, Math.round(book.sections.reduce((n, s) => n + (s.linear !== 'no' ? s.size ?? 0 : 0), 0) / per)); return { page: String(Math.min(pages, Math.floor((d.fraction ?? 0) * pages) + 1)), pages: String(pages), print: false } }
  // The open chapter is counted exactly and the others by their length, so every turn moves the number by one.
  const now = d.section?.current ?? 0, inside = Math.max(1, r.pages - 2)
  let before = 0, pages = 0
  book.sections.forEach((s, i) => { if (s.linear === 'no' && i !== now) return; const n = i === now ? inside : layout.counts.get(i) ?? Math.max(1, Math.round((s.size ?? 0) / per)); if (i < now) before += n; pages += n })
  return { page: String(before + Math.min(inside, Math.max(1, r.page))), pages: String(pages), print: false }
}

const relocated = ({ detail: d }) => {
  const c = shown()
  const flat = tocList.findIndex((t) => t.href === d.tocItem?.href)
  post('place', {
    reason: opening ? 'open' : d.reason, cfi: d.cfi, fraction: d.fraction ?? 0, index: d.section?.current ?? c?.index ?? 0, chapter: d.tocItem?.label?.trim() ?? '', href: d.tocItem?.href ?? '', toc: flat,
    minutesChapter: Math.round(d.time?.section ?? 0), minutesBook: Math.round(d.time?.total ?? 0), ...pageNumbers(d), end: (d.fraction ?? 0) > .985 && !!view.renderer.atEnd, start: !!view.renderer.atStart,
  })
  if (d.reason === 'page' || d.reason === 'snap' || d.reason === 'scroll' || d.reason === 'navigation') followCheck(d.reason)
}

// Touch

let press, swiped = false, listening = false, lastTap = 0, tapTimer
const place = (doc, x, y) => { const f = doc.defaultView.frameElement.getBoundingClientRect(); return { x: f.left + x, y: f.top + y } }
const selected = (doc) => { const s = doc.getSelection?.(); return s && !s.isCollapsed && s.toString().trim() ? s : null }

const sendSelection = (doc) => {
  const s = selected(doc)
  if (!s) { post('selection', {}); return }
  const range = s.getRangeAt(0)
  const rects = [...range.getClientRects()].map((r) => ({ ...place(doc, r.left, r.top), w: r.width, h: r.height })).filter((r) => r.w > 0 && r.x + r.w > 0 && r.x < innerWidth)
  if (!rects.length) return
  const index = shown().index
  post('selection', { text: s.toString(), cfi: view.getCFI(index, range), index, left: Math.min(...rects.map((r) => r.x)), right: Math.max(...rects.map((r) => r.x + r.w)), top: Math.min(...rects.map((r) => r.y)), bottom: Math.max(...rects.map((r) => r.y + r.h)), sentence: sentenceAt(doc, range), context: contextOf(doc, range) })
}
const sentenceAt = (doc, range) => segmentText(doc).findIndex((s) => { try { const r = rangeOf(doc, s); return r.compareBoundaryPoints(Range.START_TO_END, range) > 0 } catch { return false } })
/** The passage around a selection: its paragraph, or in a long one the sentence with those beside it. */
const contextOf = (doc, range) => {
  const all = segmentText(doc), i = sentenceAt(doc, range)
  if (i < 0) return ''
  const at = all[i].paragraph
  let from = i, to = i, size = all[i].text.length
  const fits = (s) => s && s.paragraph === at && size + s.text.length < 420
  for (let more = true; more;) {
    more = false
    if (fits(all[from - 1])) { size += all[--from].text.length + 1; more = true }
    if (fits(all[to + 1])) { size += all[++to].text.length + 1; more = true }
  }
  return all.slice(from, to + 1).map((s) => s.text.replace(/\s+/g, ' ')).join(' ')
}

const attach = (doc) => {
  let timer, moved = false
  doc.addEventListener('selectionchange', () => { clearTimeout(timer); timer = setTimeout(() => sendSelection(doc), 160) })
  const start = (e) => { const t = e.changedTouches[0]; press = { x: t.screenX, y: t.screenY, at: e.timeStamp, top: view.renderer.start ?? 0 }; swiped = false; moved = false; post('touch') }
  const move = (e) => {
    moved = true
    if (selected(doc)) return
    // Sliding with the finger belongs to the engine. Curl and None, or swiping switched off, are handled here.
    if (settings.flow === 'paginated' && (settings.turn !== 'slide' || !settings.swipe) && !view.isFixedLayout) { e.preventDefault(); e.stopImmediatePropagation() }
  }
  const end = (e) => {
    const t = e.changedTouches[0], dx = t.screenX - press.x, dy = t.screenY - press.y
    if (selected(doc)) return
    const own = settings.flow === 'paginated' && (settings.turn !== 'slide' || !settings.swipe)
    // After a touch the engine settles on the nearest page. For a tap that would undo the page turn it asked for.
    if ((own || !moved) && !view.isFixedLayout) e.stopImmediatePropagation()
    if (Math.abs(dx) > 36 || Math.abs(dy) > 36) swiped = true
    if ((own || view.isFixedLayout) && settings.swipe && Math.abs(dx) > 42 && Math.abs(dx) > Math.abs(dy) * 1.3) post('swipe', { forward: dx < 0 !== isRtl() })
    if (settings.flow === 'scrolled' && Math.abs(dy) > 70) {
      const r = view.renderer
      if (dy < 0 && r.viewSize - r.end < 3 && press.top + r.size >= r.viewSize - 4) R.next(); else if (dy > 0 && r.start <= 2 && press.top <= 2) R.prev()
    }
  }
  const o = { capture: true, passive: false }
  doc.addEventListener('touchstart', start, o); doc.addEventListener('touchmove', move, o); doc.addEventListener('touchend', end, o)
  doc.addEventListener('click', (e) => {
    if (swiped || selected(doc) || e.target.closest?.('a[href]')) return
    const p = place(doc, e.clientX, e.clientY)
    // The engine finds out after this listener whether a highlight was hit, so look a moment later.
    const send = () => { if (view.hitAnnotation) view.hitAnnotation = false; else post('tap', { x: p.x / innerWidth, y: p.y / innerHeight }) }
    if (!listening) return setTimeout(send)
    // While the voice reads, a double tap moves it, so a single tap waits a moment.
    clearTimeout(tapTimer)
    if (e.timeStamp - lastTap < 330) { lastTap = 0; const r = doc.caretRangeFromPoint(e.clientX, e.clientY); if (r) post('voiceFrom', { index: shown().index, sentence: sentenceAt(doc, r) }) } else { lastTap = e.timeStamp; tapTimer = setTimeout(send, 340) }
  })
  doc.addEventListener('contextmenu', (e) => { if (e.target.localName === 'img') e.preventDefault() })
}
const isRtl = () => book?.dir === 'rtl' || view?.renderer?.getAttribute?.('dir') === 'rtl'

// The voice's marks on the page

let voice = null, following = true, layer
const SVG = 'http://www.w3.org/2000/svg'
const el = (name, attrs, parent) => { const e = document.createElementNS(SVG, name); for (const [k, v] of Object.entries(attrs)) e.setAttribute(k, v); parent?.append(e); return e }
const lines = (range) => { const out = []; for (const r of range.getClientRects()) { if (!r.width || !r.height) continue; const l = out.find((x) => Math.abs(x.y - r.top) < r.height * .5 && Math.abs(x.x - r.left) < innerWidth); if (l) { const right = Math.max(l.x + l.w, r.right); l.x = Math.min(l.x, r.left); l.w = right - l.x } else out.push({ x: r.left, y: r.top, w: r.width, h: r.height }) } return out }
const wipe = () => { layer?.remove(); layer = null; const w = shown()?.doc?.defaultView; w?.CSS?.highlights?.delete('spoken'); w?.CSS?.highlights?.delete('lit'); w?.document.documentElement.classList.remove('reader-dim') }

const inView = (range) => { const c = shown(); if (!c) return false; const f = c.doc.defaultView.frameElement.getBoundingClientRect(); for (const r of range.getClientRects()) { const x = f.left + r.left, y = f.top + r.top; if (settings.flow === 'scrolled' ? y >= -2 && y + r.height <= innerHeight + 2 : x >= -2 && x < innerWidth - 4) return true } return false }

const draw = async () => {
  if (!voice) return wipe()
  const c = shown()
  if (!c || c.index !== voice.index) { wipe(); if (following && voice) await view.renderer.goTo({ index: voice.index, anchor: (doc) => { const s = segmentText(doc)[voice.sentence]; return s ? rangeOf(doc, s) : 0 } }); if (shown()?.index !== voice?.index) return }
  const { doc, overlayer } = shown()
  const list = segmentText(doc)
  let s, whole, word
  if (voice.fragment) { const n = doc.getElementById(voice.fragment); if (!n) return; whole = doc.createRange(); whole.selectNodeContents(n) } else { s = list[voice.sentence]; if (!s) return; whole = rangeOf(doc, s); if (voice.from != null) word = rangeOf(doc, s, voice.from, voice.to) }
  if (following && !inView(word ?? whole)) { await view.renderer.scrollToAnchor(word ?? whole); if (!voice) return }
  const v = settings.voice, strength = { subtle: .55, standard: 1, strong: 1.7 }[v.strength] ?? 1
  let unit = whole
  if (v.unit === 'paragraph' && s) { const same = list.filter((x) => x.paragraph === s.paragraph); unit = doc.createRange(); const a = rangeOf(doc, same[0]), b = rangeOf(doc, same[same.length - 1]); unit.setStart(a.startContainer, a.startOffset); unit.setEnd(b.endContainer, b.endOffset) }
  const w = doc.defaultView
  if (!layer || layer.ownerSVGElement !== overlayer.element) { layer?.remove(); layer = el('g', {}, overlayer.element); layer.rects = [] }
  const boxes = []
  const add = (range, opacity, pad, radius, kind) => { for (const l of lines(range)) boxes.push({ x: l.x - pad, y: l.y + (kind === 'marker' ? l.h * .1 : -1), w: l.w + pad * 2, h: kind === 'marker' ? l.h * .86 : l.h + 2, o: Math.min(.85, opacity * strength), r: radius, kind }) }
  w.CSS?.highlights?.delete('spoken'); w.CSS?.highlights?.delete('lit')
  doc.documentElement.classList.toggle('reader-dim', v.style === 'lamplight' && !!w.CSS?.highlights)
  const byWord = v.unit === 'word' && word
  if (v.style === 'glide') { add(byWord ? whole : unit, byWord ? .16 : .26, 2, 4, 'base'); if (byWord) add(word, .42, 2, 5, 'word') }
  else if (v.style === 'highlighter') { if (byWord) { const done = doc.createRange(); done.setStart(whole.startContainer, whole.startOffset); done.setEnd(word.endContainer, word.endOffset); add(done, .4, 1, 2, 'marker') } else add(unit, .4, 1, 2, 'marker') }
  else if (v.style === 'lamplight') { add(byWord ? whole : unit, .13, 7, 12, 'glow'); if (w.Highlight) w.CSS.highlights.set('lit', new w.Highlight(byWord ? whole : unit)); if (byWord) add(word, .2, 3, 7, 'word') }
  else { add(byWord ? whole : unit, .1, 2, 4, 'base'); if (w.Highlight) { const ink = doc.createRange(); const u = byWord ? whole : unit; ink.setStart(u.startContainer, u.startOffset); const e = byWord ? word : u; ink.setEnd(e.endContainer, e.endOffset); w.CSS.highlights.set('spoken', new w.Highlight(ink)) } }
  while (layer.rects.length > boxes.length) layer.rects.pop().remove()
  boxes.forEach((b, i) => {
    const r = layer.rects[i] ??= el('rect', {}, layer)
    r.style.transition = b.kind === 'word' ? 'x .16s ease-out, y .16s ease-out, width .16s ease-out, opacity .2s' : 'opacity .2s'
    r.style.x = `${b.x}px`; r.style.y = `${b.y}px`; r.style.width = `${b.w}px`; r.style.height = `${b.h}px`; r.style.rx = `${b.r}px`; r.style.opacity = b.o; r.setAttribute('fill', v.color)
  })
  layer.icon?.remove(); layer.icon = null
  if (v.margin !== 'hidden') {
    const l = lines(byWord ? word : whole)[0]
    if (l) {
      const step = view.renderer.size || innerWidth, column = settings.flow === 'scrolled' ? 0 : Math.floor(l.x / step) * step
      const g = layer.icon = el('g', { fill: v.color, opacity: .95 }, layer)
      const x = column + 4, y = l.y + l.h / 2
      for (const k of [0, 1]) { const b = el('rect', { x: x + k * 5, y: y - 6, width: 3, height: 12, rx: 1.5 }, g); if (v.margin === 'animated' && voice.moving !== false && !settings.still) { const a = el('animate', { attributeName: 'height', values: k ? '4;12;6;12;4' : '12;5;12;4;12', dur: '.9s', repeatCount: 'indefinite' }, b); el('animate', { attributeName: 'y', values: k ? `${y - 2};${y - 6};${y - 3};${y - 6};${y - 2}` : `${y - 6};${y - 2.5};${y - 6};${y - 2};${y - 6}`, dur: '.9s', repeatCount: 'indefinite' }, b) } }
    }
  }
}
/** The page follows the voice until the user turns to another page, and follows again once the voice is back in view. */
const followCheck = (reason) => {
  if (!voice || voice.drawing) return
  let here = false
  const c = shown()
  if (c?.index === voice.index) { try { const s = segmentText(c.doc)[voice.sentence]; here = voice.fragment ? true : !!s && inView(rangeOf(c.doc, s)) } catch { here = false } }
  if (here !== following && (here || reason !== 'navigation' || voice.userMoved)) { following = here; post('follow', { following }) }
  voice.userMoved = false
}

const R = {
  async open(o) {
    try {
      opening = true
      settings = o.settings
      view?.close?.(); view?.remove(); wipe(); voice = null; layout = { key: '', counts: new Map(), per: 0 }
      const answer = await fetch(o.url)
      if (!answer.ok) throw new Error('The file could not be read')
      const file = new File([await answer.blob()], o.name)
      const { makeBook } = await import('../foliate/view.js')
      book = await makeBook(file)
      // Noise passes for a book without chapters.
      if (!book?.sections?.length) throw new Error('There are no chapters in it. The file may be damaged.')
      if (o.dir) book.dir = o.dir
      if (book.rendition?.layout === 'pre-paginated' && o.settings.spread === 'none') book.rendition.spread = 'none'
      book.transformTarget?.addEventListener('css', ({ detail }) => { if (typeof detail.data === 'string') detail.data = scalable(detail.data) })
      book.transformTarget?.addEventListener('data', ({ detail }) => { if (detail.type === 'text/css') detail.data = Promise.resolve(detail.data).then((x) => (typeof x === 'string' ? scalable(x) : x)) })
      view = document.createElement('foliate-view')
      document.body.append(view)
      view.addEventListener('load', ({ detail: { doc } }) => { doc.documentElement.style.touchAction = settings.flow === 'scrolled' ? 'pan-y' : 'none'; setTimeout(applyStyle); if (!view.isFixedLayout) markAlignment(doc); attach(doc); markNames(doc); setTimeout(() => voice && draw(), 60) })
      view.addEventListener('relocate', relocated)
      view.addEventListener('create-overlay', ({ detail: { index } }) => { for (const m of marks.values()) if (m.index === undefined || m.index === index) view.addAnnotation({ ...m, value: m.cfi }).catch(() => {}) })
      view.addEventListener('draw-annotation', ({ detail: { draw, annotation: { color, style } } }) => draw({ underline: Overlayer.underline, strikethrough: Overlayer.strikethrough, squiggly: Overlayer.squiggly }[style] ?? Overlayer.highlight, { color }))
      view.addEventListener('show-annotation', ({ detail: { value, range } }) => { view.hitAnnotation = true; setTimeout(() => (view.hitAnnotation = false), 60); const m = marks.get(value); if (!m) return; const doc = range.startContainer.ownerDocument, r = [...range.getClientRects()].map((x) => ({ ...place(doc, x.left, x.top), w: x.width, h: x.height })); post('mark', { id: m.id, cfi: value, left: Math.min(...r.map((x) => x.x)), right: Math.max(...r.map((x) => x.x + x.w)), top: Math.min(...r.map((x) => x.y)), bottom: Math.max(...r.map((x) => x.y + x.h)) }) })
      view.addEventListener('external-link', (e) => { e.preventDefault(); post('link', { href: e.detail.href }) })
      view.addEventListener('link', () => post('jump'))
      marks = new Map((o.marks ?? []).filter((m) => m.cfi).map((m) => [m.cfi, m]))
      await view.open(book)
      applyStyle()
      pageLabels = flatten(book.pageList).map((p) => p.label).filter(Boolean)
      tocList = flatten(book.toc)
      const indexes = tocList.map((t) => { try { return book.resolveHref(t.href)?.index ?? -1 } catch { return -1 } })
      const total = book.sections.length
      const toc = tocList.map((t, i) => { const at = indexes[i]; let next = total; for (let k = i + 1; k < indexes.length; k++) if (indexes[k] > at) { next = indexes[k]; break } return { ...t, index: at, minutes: at < 0 ? 0 : minutesOf(at, next) } })
      let done = false
      const go = async (t) => { if (t == null || t === '' || done) return; try { done = !!(await goTo(t)) && !!shown() } catch { done = false } }
      if (!view.isFixedLayout) await go(o.cfi)
      if (!done && o.href) await go(o.href)
      if (!done && o.fraction > 0) { try { await view.goToFraction(o.fraction); done = !!shown() } catch { done = false } }
      if (!done) try { await view.goToTextStart() } catch (e) { console.warn(e) }
      // The first chapter may be missing from the file. Then the book starts with the first one that is there.
      for (let i = 0; !shown() && i < Math.min(total, 60); i++) try { await goTo(i) } catch (e) { console.warn(e) }
      if (!shown()) throw new Error('None of its chapters can be shown. The file may be damaged.')
      const fractions = view.getSectionFractions()
      const title = book.metadata?.title
      post('opened', {
        toc, landmarks: (book.landmarks ?? []).map((l) => ({ label: l.label ?? '', type: [l.type].flat().join(' '), href: l.href })), sections: total, fixed: view.isFixedLayout, rtl: isRtl(), pageList: pageLabels.length, lang: view.language?.canonical ?? '', title: typeof title === 'string' ? title : title ? Object.values(title)[0] : '',
        ticks: [...new Set(toc.filter((t) => t.depth === 0 && t.index >= 0).map((t) => fractions[t.index]))].filter((x) => x != null), overlay: book.sections.some((s) => s.mediaOverlay),
      })
      opening = false
    } catch (e) { fail(e) }
  },
  style(s) { const flow = settings.flow, print = settings.print; settings = s; applyStyle(); const d = shown()?.doc; if (d) d.documentElement.style.touchAction = s.flow === 'scrolled' ? 'pan-y' : 'none'; styles++; if (print !== s.print && view.lastLocation) relocated({ detail: view.lastLocation }); setTimeout(() => voice && draw(), 120) },
  next: () => (voice && (voice.userMoved = true), view?.next()), prev: () => (voice && (voice.userMoved = true), view?.prev()),
  async goTo(t) { if (voice) voice.userMoved = true; await goTo(t) },
  async goPage(label) { const all = flatten(book.pageList); const hit = all.find((p) => p.label.toLowerCase() === String(label).trim().toLowerCase()); if (hit) { await R.goTo(hit.href); post('went', { ok: true }) } else { const n = parseInt(label, 10); const total = parseInt(pageNumbers(view.lastLocation).pages, 10); if (!pageLabels.length && n >= 1 && n <= total) { await R.goFraction((n - .5) / total); post('went', { ok: true }) } else post('went', { ok: false }) } },
  async goFraction(f) { if (voice) voice.userMoved = true; await view.goToFraction(Math.max(0, Math.min(.9999, f))) },
  chapter(step) { const at = tocList.findIndex((t) => t.href === view.lastLocation?.tocItem?.href); const index = shown()?.index ?? 0; if (at >= 0 && tocList[at + step]) return R.goTo(tocList[at + step].href); const to = index + step; if (book.sections[to]) return R.goTo(to) },
  setMarks(list) { for (const cfi of marks.keys()) view.deleteAnnotation({ value: cfi })?.catch?.(() => {}); marks = new Map(list.filter((m) => m.cfi).map((m) => [m.cfi, m])); for (const m of marks.values()) view.addAnnotation({ ...m, value: m.cfi }).catch(() => {}) },
  deselect() { for (const { doc } of view?.renderer?.getContents?.() ?? []) doc.defaultView.getSelection().removeAllRanges() },
  async search(id, query, o) {
    R.searching = id
    try {
      let n = 0
      for await (const r of view.search({ query, matchCase: o.case, matchWholeWords: o.words, matchDiacritics: o.accents })) {
        if (R.searching !== id) return
        if (r === 'done') break
        if (r.subitems) { n += r.subitems.length; post('found', { id, label: r.label, items: r.subitems.map((s) => ({ cfi: s.cfi, pre: s.excerpt.pre, match: s.excerpt.match, post: s.excerpt.post })) }) } else if (r.progress != null) post('found', { id, progress: r.progress, items: [] })
        if (n > 2000) break
      }
      post('found', { id, done: true, items: [] })
    } catch (e) { post('found', { id, done: true, items: [], error: String(e) }) }
  },
  stopSearch() { R.searching = null }, clearSearch() { R.searching = null; view?.clearSearch() },
  async sentences(call, index) {
    try {
      const doc = await documentOf(index)
      const list = doc ? segmentText(doc) : []
      post('answer', { call, value: list.map((s, i) => ({ t: s.text, p: s.paragraph, c: i % 4 === 0 ? view.getCFI(index, rangeOf(doc, s)) : null })) })
    } catch (e) { post('answer', { call, value: [], error: String(e) }) }
  },
  /** The first sentence on the page that shows. */
  firstSentence(call) { const c = shown(), r = visible(); let i = 0; if (c && r) i = Math.max(0, segmentText(c.doc).findIndex((s) => { try { return rangeOf(c.doc, s).compareBoundaryPoints(Range.START_TO_START, r) >= 0 } catch { return false } })); post('answer', { call, value: { index: c?.index ?? 0, sentence: i } }) },
  async sentenceOf(call, cfi) { try { const { index, anchor } = view.resolveNavigation(cfi); const doc = await documentOf(index); const range = anchor(doc); post('answer', { call, value: { index, sentence: Math.max(0, sentenceAt(doc, range)) } }) } catch { post('answer', { call, value: null }) } },
  async mark(v) { const first = !voice; listening = true; voice = { ...v }; if (first) following = true; voice.drawing = true; const mine = voice; try { await draw() } catch (e) { console.warn(e) } mine.drawing = false },
  moving(on) { if (voice && voice.moving !== on) { voice.moving = on; draw() } },
  unmark() { voice = null; listening = false; following = true; wipe() },
  follow() { following = true; if (voice) draw(); post('follow', { following }) },
  /** Text before the end of this page, for questions about the story so far. Never a word from later on. */
  async textBefore(call, limit, chapterOnly) {
    const c = shown(); const out = []
    let left = limit
    const now = segmentText(c.doc), r = visible()
    const till = now.filter((s) => { try { return !r || rangeOf(c.doc, s).compareBoundaryPoints(Range.START_TO_START, r) < 0 || r.intersectsNode(s.nodes[0].node) } catch { return true } }).map((s) => s.text).join(' ')
    out.unshift(till.slice(-left)); left -= till.length
    for (let i = c.index - 1; i >= 0 && left > 0 && !chapterOnly; i--) { try { const d = await book.sections[i].createDocument?.(); const t = d ? segmentText(d).map((s) => s.text).join(' ') : ''; if (t) { out.unshift(t.slice(-left)); left -= t.length } } catch { /* a page that cannot be read is left out */ } }
    post('answer', { call, value: out })
  },
  pageText(call) { const r = visible(); post('answer', { call, value: r ? r.toString() : '' }) },
  names(list, marked) { R.nameList = list; R.nameMarks = marked; const d = shown()?.doc; if (d) markNames(d) },
  /** How far the open page reaches, counted in the text of its section. */
  where(call) {
    const c = shown(), r = visible()
    if (!c || !r) return post('answer', { call, value: null })
    const all = c.doc.createRange(); all.selectNodeContents(c.doc.body); all.setEnd(r.endContainer, r.endOffset)
    const from = c.doc.createRange(); from.selectNodeContents(c.doc.body); from.setEnd(r.startContainer, r.startOffset)
    post('answer', { call, value: { index: c.index, from: from.toString().length, to: all.toString().length } })
  },
  /** Goes to a place given as characters into the text of a section. */
  async goText(index, offset, length) {
    const d = await documentOf(index)
    if (!d) return
    const walker = d.createTreeWalker(d.body, NodeFilter.SHOW_TEXT); const r = d.createRange()
    let seen = 0, started = false
    for (let n = walker.nextNode(); n; n = walker.nextNode()) {
      const end = seen + n.data.length
      if (!started && offset < end) { r.setStart(n, Math.max(0, offset - seen)); started = true }
      if (started && offset + length <= end) { r.setEnd(n, Math.max(0, offset + length - seen)); break }
      seen = end
    }
    if (started) R.goTo(view.getCFI(index, r))
  },
  async sectionText(call, index) { try { const d = await documentOf(index); post('answer', { call, value: d?.body?.textContent ?? '' }) } catch { post('answer', { call, value: '' }) } },
}
const markNames = (doc) => {
  const w = doc.defaultView
  if (!w?.Highlight) return
  w.CSS.highlights.delete('names')
  if (!R.nameMarks || !R.nameList?.length) return
  const words = R.nameList.map((n) => n.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).sort((a, b) => b.length - a.length)
  const find = new RegExp(`(?<![\\p{L}\\p{N}])(?:${words.join('|')})(?![\\p{L}\\p{N}])`, 'gu')
  const h = new w.Highlight(), walker = doc.createTreeWalker(doc.body, NodeFilter.SHOW_TEXT)
  for (let n = walker.nextNode(); n; n = walker.nextNode()) for (const m of n.data.matchAll(find)) { const r = doc.createRange(); r.setStart(n, m.index); r.setEnd(n, m.index + m[0].length); h.add(r) }
  w.CSS.highlights.set('names', h)
}
window.R = R
post('ready')
