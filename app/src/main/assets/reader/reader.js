/*
 * Shiori reader. The app serves the book at BOOK_BASE and this page from assets; it calls Reader.init(...) once and
 * Reader.next()/prev()/highlight()/clearHighlight() afterwards. Everything the app needs back goes through
 * window.ShioriBridge (an @JavascriptInterface): ready, tap, progress, saveSettings, close, bars.
 *
 * Text offsets everywhere are counts of characters in the chapter's text with ruby readings (<rt>, <rp>) left out,
 * so a position survives font, size and direction changes.
 */
(function () {
  'use strict';

  const bridge = window.ShioriBridge || {
    ready() {}, tap() {}, progress() {}, saveSettings() {}, close() {}, bars() {},
  };
  const $ = (id) => document.getElementById(id);
  const viewport = $('viewport');
  const content = $('content');

  const BLOCKS = 'p,div,li,h1,h2,h3,h4,h5,h6,blockquote,td,th,dd,dt,figcaption,section,article,body';
  const DROP = 'script,style,link,meta,iframe,object,embed,noscript,form,input,button,audio,video';

  const state = {
    base: '', spine: [], toc: [], title: '',
    chapter: 0, loading: false,
    settings: { vertical: true, fontSize: 22, theme: 'dark', sans: false },
    lastTap: null, // { block, index }
  };

  // ── text model ────────────────────────────────────────────────────────────

  /** Text nodes under [root] in document order, without ruby readings. */
  function textNodes(root) {
    const out = [];
    const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT, {
      acceptNode(n) {
        return n.parentElement && n.parentElement.closest('rt,rp') ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_ACCEPT;
      },
    });
    for (let n = walker.nextNode(); n; n = walker.nextNode()) out.push(n);
    return out;
  }

  /** Offset of (node, offset) within [root]'s ruby-free text, or -1 when node is not counted. */
  function offsetOf(root, node, offset) {
    let total = 0;
    for (const n of textNodes(root)) {
      if (n === node) return total + offset;
      total += n.data.length;
    }
    return -1;
  }

  /** (node, offset) for a ruby-free text offset within [root]; clamps to the end. */
  function pointAt(root, target) {
    const nodes = textNodes(root);
    let total = 0;
    for (const n of nodes) {
      if (target <= total + n.data.length) return { node: n, offset: Math.max(0, target - total) };
      total += n.data.length;
    }
    const last = nodes[nodes.length - 1];
    return last ? { node: last, offset: last.data.length } : null;
  }

  function rangeOf(root, start, end) {
    const a = pointAt(root, start);
    const b = pointAt(root, end);
    if (!a || !b) return null;
    const r = document.createRange();
    r.setStart(a.node, a.offset);
    r.setEnd(b.node, b.offset);
    return r;
  }

  const blockText = (block) => textNodes(block).map((n) => n.data).join('');

  // ── chapters ──────────────────────────────────────────────────────────────

  function abs(url, against) {
    try { return new URL(url, against).href; } catch (e) { return url; }
  }

  async function fetchChapter(i) {
    const url = state.base + state.spine[i].split('/').map(encodeURIComponent).join('/');
    const res = await fetch(url);
    if (!res.ok) throw new Error('HTTP ' + res.status + ' for ' + state.spine[i]);
    const src = await res.text();
    let doc = new DOMParser().parseFromString(src, 'application/xhtml+xml');
    if (doc.querySelector('parsererror')) doc = new DOMParser().parseFromString(src, 'text/html');
    const body = doc.body || doc.querySelector('body') || doc.documentElement;
    body.querySelectorAll(DROP).forEach((e) => e.remove());
    body.querySelectorAll('[style]').forEach((e) => e.removeAttribute('style'));
    body.querySelectorAll('img[src]').forEach((e) => e.setAttribute('src', abs(e.getAttribute('src'), url)));
    body.querySelectorAll('image').forEach((e) => {
      for (const attr of ['href', 'xlink:href']) {
        const v = e.getAttribute(attr) || e.getAttributeNS('http://www.w3.org/1999/xlink', 'href');
        if (v) e.setAttributeNS('http://www.w3.org/1999/xlink', 'xlink:href', abs(v, url));
      }
    });
    // Links keep their resolved target in data-href only: a real href would navigate the reader page away.
    body.querySelectorAll('a[href]').forEach((e) => {
      e.setAttribute('data-href', abs(e.getAttribute('href'), url));
      e.removeAttribute('href');
    });
    const frag = document.createDocumentFragment();
    for (const child of Array.from(body.childNodes)) frag.appendChild(document.importNode(child, true));
    return frag;
  }

  async function showChapter(i, at /* {offset} | {end:true} | {fragment} */) {
    if (i < 0 || i >= state.spine.length || state.loading) return false;
    state.loading = true;
    try {
      const frag = await fetchChapter(i);
      clearHighlight();
      content.replaceChildren(frag);
      state.chapter = i;
      await imagesSettled();
      if (at && at.end) scrollToEnd();
      else if (at && at.fragment) scrollToFragment(at.fragment);
      else scrollToOffset(at && at.offset ? at.offset : 0);
      updateBars();
      reportProgress();
      return true;
    } catch (e) {
      flash('Could not open this chapter: ' + e.message);
      return false;
    } finally {
      state.loading = false;
    }
  }

  function imagesSettled() {
    const imgs = Array.from(content.querySelectorAll('img')).filter((im) => !im.complete);
    return Promise.race([
      Promise.all(imgs.map((im) => new Promise((r) => { im.onload = im.onerror = r; }))),
      new Promise((r) => setTimeout(r, 1500)),
    ]);
  }

  // ── geometry and paging ───────────────────────────────────────────────────

  const vertical = () => state.settings.vertical;
  const linePx = () => state.settings.fontSize * 1.85;

  /** How far into the chapter the viewport is, 0..1. Vertical scrollLeft runs from 0 to negative. */
  function scrolled() {
    if (vertical()) {
      const max = viewport.scrollWidth - viewport.clientWidth;
      return max <= 0 ? 1 : Math.min(1, Math.abs(viewport.scrollLeft) / max);
    }
    const max = viewport.scrollHeight - viewport.clientHeight;
    return max <= 0 ? 1 : Math.min(1, viewport.scrollTop / max);
  }

  const atEnd = () => scrolled() >= 0.999;
  const atStart = () => (vertical() ? Math.abs(viewport.scrollLeft) < 2 : viewport.scrollTop < 2);

  /** One page, less one line so a line cut by the edge is shown whole on the next page. */
  function step(dir) {
    if (vertical()) viewport.scrollBy({ left: -dir * (viewport.clientWidth - linePx()), behavior: 'instant' });
    else viewport.scrollBy({ top: dir * (viewport.clientHeight - linePx()), behavior: 'instant' });
  }

  async function next() {
    clearHighlight();
    if (atEnd()) { if (state.chapter < state.spine.length - 1) await showChapter(state.chapter + 1, { offset: 0 }); else flash('End of book'); }
    else step(1);
    reportProgressSoon();
  }

  async function prev() {
    clearHighlight();
    if (atStart()) { if (state.chapter > 0) await showChapter(state.chapter - 1, { end: true }); }
    else step(-1);
    reportProgressSoon();
  }

  function scrollToEnd() {
    if (vertical()) viewport.scrollLeft = -(viewport.scrollWidth - viewport.clientWidth);
    else viewport.scrollTop = viewport.scrollHeight;
  }

  /** Puts [rect] (viewport coordinates) at the reading start edge. */
  function bringToStart(rect) {
    if (vertical()) viewport.scrollLeft += rect.right - (viewport.clientWidth - 8);
    else viewport.scrollTop += rect.top - 8;
  }

  function scrollToOffset(offset) {
    if (vertical()) viewport.scrollLeft = 0; else viewport.scrollTop = 0;
    if (!offset) return;
    const p = pointAt(content, offset);
    if (!p) return;
    const r = document.createRange();
    r.setStart(p.node, p.offset);
    r.setEnd(p.node, Math.min(p.node.data.length, p.offset + 1));
    const rect = r.getBoundingClientRect();
    if (rect.width || rect.height) bringToStart(rect);
  }

  function scrollToFragment(id) {
    const el = id && document.getElementById(id);
    if (vertical()) viewport.scrollLeft = 0; else viewport.scrollTop = 0;
    if (el) bringToStart(el.getBoundingClientRect());
  }

  /** Ruby-free offset of the first character at the reading start of the viewport. */
  function firstVisibleOffset() {
    // The bars and dialogs sit over the text; take them out of hit-testing while probing.
    const overlays = [$('topbar'), $('bottombar'), $('toc'), $('message')];
    overlays.forEach((e) => { e.style.visibility = 'hidden'; });
    try { return probeFirstVisible(); } finally { overlays.forEach((e) => { e.style.visibility = ''; }); }
  }

  function probeFirstVisible() {
    // Probe just inside where text starts: the content's padding edge (the column is centred when horizontal).
    const cs = getComputedStyle(content);
    const box = content.getBoundingClientRect();
    const half = linePx() / 2;
    const probes = vertical()
      ? [[viewport.clientWidth - 4 - half, box.top + parseFloat(cs.paddingTop) + 4],
         [viewport.clientWidth - 4 - 3 * half, box.top + parseFloat(cs.paddingTop) + 4]]
      : [[box.left + parseFloat(cs.paddingLeft) + 4, 4 + half], [box.left + parseFloat(cs.paddingLeft) + 4, 4 + 3 * half]];
    for (const [x, y] of probes) {
      const c = document.caretRangeFromPoint(x, y);
      if (c && content.contains(c.startContainer) && c.startContainer.nodeType === Node.TEXT_NODE) {
        const o = offsetOf(content, c.startContainer, c.startOffset);
        if (o >= 0) return o;
      }
    }
    // Fall back to the first text node whose box is on screen.
    for (const n of textNodes(content)) {
      const r = document.createRange();
      r.selectNodeContents(n);
      const b = r.getBoundingClientRect();
      if (b.right > 0 && b.left < viewport.clientWidth && b.bottom > 0 && b.top < viewport.clientHeight) {
        return offsetOf(content, n, 0);
      }
    }
    return 0;
  }

  let progressTimer = 0;
  function reportProgressSoon() { clearTimeout(progressTimer); progressTimer = setTimeout(reportProgress, 250); }
  function reportProgress() {
    const fraction = (state.chapter + scrolled()) / Math.max(1, state.spine.length);
    $('progress').textContent = Math.round(fraction * 100) + '%  ·  ' + (state.chapter + 1) + ' / ' + state.spine.length;
    bridge.progress(state.chapter, firstVisibleOffset(), fraction);
  }
  viewport.addEventListener('scroll', reportProgressSoon, { passive: true });

  // ── taps, lookup and highlight ────────────────────────────────────────────

  function charRect(node, offset) {
    if (offset < 0 || offset >= node.data.length) return null;
    const r = document.createRange();
    r.setStart(node, offset);
    r.setEnd(node, offset + 1);
    return r.getBoundingClientRect();
  }

  const inside = (rect, x, y, slop) =>
    rect && x >= rect.left - slop && x <= rect.right + slop && y >= rect.top - slop && y <= rect.bottom + slop;

  /** The character under (x, y): {node, offset, rect}, or null when the tap is not on text. */
  function charAt(x, y) {
    const c = document.caretRangeFromPoint(x, y);
    if (!c || c.startContainer.nodeType !== Node.TEXT_NODE || !content.contains(c.startContainer)) return null;
    const node = c.startContainer;
    if (node.parentElement.closest('rt,rp')) return null;
    // The caret sits between characters; the hit is whichever neighbour's box holds the point.
    for (const o of [c.startOffset, c.startOffset - 1]) {
      const rect = charRect(node, o);
      if (inside(rect, x, y, 2) && !/\s/.test(node.data[o])) return { node, offset: o, rect };
    }
    return null;
  }

  function onTap(e) {
    e.preventDefault();
    if (!$('toc').classList.contains('hidden')) return;
    const link = e.target.closest && e.target.closest('a[data-href]');
    const hit = charAt(e.clientX, e.clientY);
    if (!hit) {
      if (link) { followLink(link.getAttribute('data-href')); return; }
      toggleBars();
      return;
    }
    if (barsShown()) { toggleBars(false); return; }
    const block = hit.node.parentElement.closest(BLOCKS) || content;
    const root = content.contains(block) ? block : content;
    const index = offsetOf(root, hit.node, hit.offset);
    state.lastTap = { block: root, index };
    const r = hit.rect;
    bridge.tap(blockText(root), index, r.left, r.top, r.right, r.bottom);
  }
  viewport.addEventListener('click', onTap);

  function highlight(length) {
    clearHighlight();
    const t = state.lastTap;
    if (!t || !window.CSS || !CSS.highlights) return;
    const range = rangeOf(t.block, t.index, t.index + Math.max(1, length));
    if (range) CSS.highlights.set('shiori-lookup', new Highlight(range));
  }

  function clearHighlight() {
    if (window.CSS && CSS.highlights) CSS.highlights.delete('shiori-lookup');
  }

  function followLink(href) {
    if (!href.startsWith(state.base)) return;
    const path = decodeURIComponent(href.slice(state.base.length).split('#')[0]);
    const frag = href.includes('#') ? href.split('#')[1] : null;
    const i = state.spine.indexOf(path);
    if (i === state.chapter && frag) { scrollToFragment(frag); reportProgressSoon(); }
    else if (i >= 0) showChapter(i, { fragment: frag });
  }

  // ── bars, contents, settings ──────────────────────────────────────────────

  const barsShown = () => !$('topbar').classList.contains('hidden');
  function toggleBars(show) {
    const on = show === undefined ? !barsShown() : show;
    $('topbar').classList.toggle('hidden', !on);
    $('bottombar').classList.toggle('hidden', !on);
    if (on) $('back').focus({ preventScroll: true });
    if (bridge.bars) bridge.bars(on);
  }

  function chapterTitle() {
    let title = '';
    for (const t of state.toc) if (t.spineIndex <= state.chapter) title = t.title;
    return title;
  }

  function updateBars() {
    $('book-title').textContent = state.title;
    $('chapter-title').textContent = chapterTitle();
    $('direction').textContent = vertical() ? '横' : '縦';
    $('font').textContent = state.settings.sans ? '明' : 'ゴ';
    $('prev-ch').disabled = state.chapter === 0;
    $('next-ch').disabled = state.chapter >= state.spine.length - 1;
  }

  function showToc() {
    const list = $('toc-list');
    list.replaceChildren();
    const entries = state.toc.length
      ? state.toc
      : state.spine.map((_, i) => ({ title: 'Chapter ' + (i + 1), spineIndex: i, fragment: null, depth: 0 }));
    let current = null;
    for (const t of entries) {
      const b = document.createElement('button');
      b.textContent = t.title;
      b.style.paddingInlineStart = 12 + 16 * (t.depth || 0) + 'px';
      if (t.spineIndex <= state.chapter) current = b;
      b.addEventListener('click', (ev) => {
        ev.stopPropagation();
        $('toc').classList.add('hidden');
        toggleBars(false);
        showChapter(t.spineIndex, { fragment: t.fragment });
      });
      list.appendChild(b);
    }
    if (current) current.classList.add('current');
    $('toc').classList.remove('hidden');
    (current || list.firstChild)?.focus();
    current?.scrollIntoView({ block: 'center' });
  }
  $('toc').addEventListener('click', (e) => { if (e.target.id === 'toc') $('toc').classList.add('hidden'); });

  /** Re-lays the page out, keeping the reader on the same character. */
  function applySettings(save, keep = content.childNodes.length ? firstVisibleOffset() : 0) {
    const s = state.settings;
    document.body.className = [s.vertical ? 'vertical' : 'horizontal', s.theme, s.sans ? 'sans' : ''].join(' ').trim();
    document.documentElement.style.setProperty('--font-size', s.fontSize + 'px');
    updateBars();
    if (content.childNodes.length) scrollToOffset(keep);
    if (save) bridge.saveSettings(JSON.stringify(s));
    reportProgressSoon();
  }

  const button = (id, fn) => $(id).addEventListener('click', (e) => { e.stopPropagation(); fn(); });
  button('back', () => bridge.close());
  button('toc-btn', showToc);
  /** Changes a setting, measuring the reading position BEFORE the change (the probe depends on the layout). */
  const change = (fn) => () => {
    const keep = content.childNodes.length ? firstVisibleOffset() : 0;
    fn(state.settings);
    applySettings(true, keep);
  };
  button('smaller', change((s) => { s.fontSize = Math.max(12, s.fontSize - 2); }));
  button('larger', change((s) => { s.fontSize = Math.min(48, s.fontSize + 2); }));
  button('direction', change((s) => { s.vertical = !s.vertical; }));
  button('font', change((s) => { s.sans = !s.sans; }));
  button('theme', change((s) => { s.theme = s.theme === 'dark' ? 'light' : 'dark'; }));
  button('prev-ch', () => showChapter(state.chapter - 1, { offset: 0 }));
  button('next-ch', () => showChapter(state.chapter + 1, { offset: 0 }));

  let flashTimer = 0;
  function flash(text) {
    const m = $('message');
    m.textContent = text;
    m.classList.remove('hidden');
    clearTimeout(flashTimer);
    flashTimer = setTimeout(() => m.classList.add('hidden'), 2200);
  }

  // Keyboard (desktop testing; the app forwards gamepad keys as next/prev itself).
  document.addEventListener('keydown', (e) => {
    if (barsShown() || !$('toc').classList.contains('hidden')) {
      if (e.key === 'Escape') { $('toc').classList.add('hidden'); toggleBars(false); }
      return;
    }
    const fwd = vertical() ? ['ArrowLeft', 'PageDown', ' '] : ['ArrowDown', 'PageDown', ' '];
    const back = vertical() ? ['ArrowRight', 'PageUp'] : ['ArrowUp', 'PageUp'];
    if (fwd.includes(e.key)) { e.preventDefault(); next(); }
    else if (back.includes(e.key)) { e.preventDefault(); prev(); }
  });

  // ── entry points for the app ──────────────────────────────────────────────

  window.Reader = {
    /** config: {base, spine:[path], toc:[{title,spineIndex,fragment,depth}], title, chapter, offset, settings} */
    async init(config) {
      Object.assign(state, {
        base: config.base, spine: config.spine, toc: config.toc || [], title: config.title || '',
      });
      Object.assign(state.settings, config.settings || {});
      applySettings(false);
      await showChapter(Math.min(config.chapter || 0, state.spine.length - 1), { offset: config.offset || 0 });
    },
    next, prev, highlight, clearHighlight,
    toggleBars: () => toggleBars(),
    goTo: (chapter, offset) => showChapter(chapter, { offset }),
    // For tests.
    _state: state, _firstVisibleOffset: firstVisibleOffset, _textOf: () => blockText(content),
  };
  bridge.ready();
})();
