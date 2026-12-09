/*
 * Shiori reader. The app serves the book at BOOK_BASE and this page from assets; it calls Reader.init(...) once and
 * Reader.next()/prev()/highlight()/clearHighlight() afterwards. Everything the app needs back goes through
 * window.ShioriBridge (an @JavascriptInterface): ready, tap, progress (= save bookmark), saveSettings, close, bars,
 * picking, haptic, translateWith, copyText.
 *
 * The whole book is one continuous scroll, like ッツ Ebook Reader: init fetches every spine item and appends them all to
 * #content, each in a <div class="ttu-chapter" data-chapter="i"> around ttsu's html/body wrappers. Swipes scroll freely
 * through the book (vertical text scrolls horizontally, right to left); next()/prev() move one screen less a line.
 * Contents, chapter buttons, links and goTo() scroll within the document instead of loading anything.
 *
 * Book styling follows ッツ Ebook Reader: the book's stylesheets are combined and run through ttsu's formatter
 * (ttu-css.js). Bookmarks follow ttsu too: the bookmark is where the book reopens; the 栞 button sets it, and auto
 * bookmark sets it once the reader has stopped (no scrolling for a moment, no finger down) and left the page alone for
 * a few seconds. A ribbon in the page margin marks the bookmarked character.
 *
 * A position is (chapter, offset): the chapter is the spine index, the offset counts characters in that chapter's
 * text with ruby readings (<rt>, <rp>) left out, measured inside its .ttu-chapter element, so it survives font, size
 * and direction changes. The current chapter (bars, contents) is the chapter of the first visible character. The
 * counter at the bottom right shows explored / total characters counted by ttsu's rule (see countChars).
 */
(function () {
  'use strict';

  const bridge = window.ShioriBridge || {
    ready() {}, tap() {}, progress() {}, pending() {}, saveSettings() {}, close() {}, bars() {}, haptic() {},
    picking() {}, translateWith() {}, copyText() {},
  };
  const $ = (id) => document.getElementById(id);
  const viewport = $('viewport');
  const content = $('content');

  const clamp = (v, lo, hi) => Math.min(hi, Math.max(lo, v));
  const BLOCKS = 'p,div,li,h1,h2,h3,h4,h5,h6,blockquote,td,th,dd,dt,figcaption,section,article,body';
  const DROP = 'script,style,link,meta,iframe,object,embed,noscript,form,input,button,audio,video';
  const SHEETS = ['toc', 'settings'];
  const HINT = 'Tap a word to look it up. Long-press a sentence to pick sentences to translate.';
  const CONTEXT_CHARS = 400; // book text before a tap, sent to the app as translation context

  const state = {
    base: '', spine: [], toc: [], title: '',
    chapter: 0, chapters: [], total: 0, // chapters: [{el, nodes, offs, text, count, before}]
    // ttsu's defaults: 20px, line height 1.65, auto bookmark after 3 s.
    // theme: 'system' follows the phone (config.systemDark), 'dark' and 'light' are fixed. hintShown: the first-open tips were shown.
    settings: { vertical: true, fontSize: 20, lineHeight: 1.65, theme: 'system', sans: false, autoBookmark: true, autoBookmarkTime: 3, hintShown: false },
    systemDark: true, // the phone's dark mode, given by the app in Reader.init
    anchor: null, // {chapter, offset} the layout is held on while images load, until the reader moves
    lastTap: null, // { block, index }
    bookmark: null, // { chapter, offset }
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

  /*
   * Character counting is ported from ッツ Ebook Reader's get-character-count (BSD-3-Clause, Copyright (c) 2026
   * ッツ Reader Authors): only Japanese characters, digits and letters count; punctuation, spaces and symbols do not.
   * Like ttsu we count code points (Array.from). Furigana never reaches this: it works on the ruby-free text.
   */
  const NOT_COUNTED = /[^0-9A-Z○◯々-〇〻ぁ-ゖゝ-ゞァ-ヺー０-９Ａ-Ｚｦ-ﾝ\p{Radical}\p{Unified_Ideograph}]+/gimu;
  const countChars = (text) => Array.from(text.replace(NOT_COUNTED, '')).length;

  const chapterEl = (i) => (state.chapters[i] ? state.chapters[i].el : null);
  const chapterOf = (node) => {
    const el = node && (node.nodeType === Node.TEXT_NODE ? node.parentElement : node);
    const c = el && el.closest && el.closest('.ttu-chapter');
    return c ? Number(c.dataset.chapter) : -1;
  };

  /** Indexes each chapter once, after load: its text nodes, their offsets, the ruby-free text and character counts. */
  function indexChapters() {
    let before = 0;
    for (const c of state.chapters) {
      c.nodes = textNodes(c.el);
      c.offs = new Map();
      c.cum = new Map(); // counted characters before each text node, so the live counter needs no scan of the text
      let t = 0, k = 0;
      const parts = [];
      for (const n of c.nodes) { c.offs.set(n, t); c.cum.set(n, k); k += countChars(n.data); t += n.data.length; parts.push(n.data); }
      c.text = parts.join('');
      c.count = countChars(c.text);
      c.before = before;
      before += c.count;
    }
    state.total = before;
  }

  /** Offset of (node, offset) within its chapter's ruby-free text, or -1. */
  function chapterOffset(i, node, offset) {
    const c = state.chapters[i];
    const o = c && c.offs.get(node);
    return o === undefined ? -1 : o + offset;
  }

  /** (node, offset) for a ruby-free offset within chapter [i]; clamps to the end. */
  function chapterPoint(i, target) {
    const c = state.chapters[i];
    if (!c || !c.nodes.length) return null;
    for (const n of c.nodes) {
      const o = c.offs.get(n);
      if (target <= o + n.data.length) return { node: n, offset: Math.max(0, target - o) };
    }
    const last = c.nodes[c.nodes.length - 1];
    return { node: last, offset: last.data.length };
  }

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
    const htmlClass = (doc.documentElement && doc.documentElement.getAttribute('class')) || '';
    const bodyClass = body.getAttribute('class') || '';
    const bodyId = body.getAttribute('id') || '';
    body.querySelectorAll(DROP).forEach((e) => e.remove());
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
    // ttsu's wrappers: the book's html/body classes (and body id) live on divs, so class-based book CSS still matches.
    const bodyDiv = document.createElement('div');
    bodyDiv.className = ('ttu-book-body-wrapper ' + bodyClass).trim();
    if (bodyId) bodyDiv.id = bodyId;
    for (const child of Array.from(body.childNodes)) bodyDiv.appendChild(document.importNode(child, true));
    const htmlDiv = document.createElement('div');
    htmlDiv.className = ('ttu-book-html-wrapper ' + htmlClass).trim();
    htmlDiv.appendChild(bodyDiv);
    if (!bodyDiv.textContent.trim()) { htmlDiv.classList.add('ttu-no-text'); bodyDiv.classList.add('ttu-no-text'); }
    const frag = document.createDocumentFragment();
    frag.appendChild(htmlDiv);
    return frag;
  }

  /** The book's stylesheets, combined, with url() made absolute, formatted and scoped by ttsu's formatter. */
  async function loadBookStyles(paths) {
    let css = '';
    for (const p of paths || []) {
      const url = state.base + p.split('/').map(encodeURIComponent).join('/');
      try {
        const res = await fetch(url);
        if (!res.ok) continue;
        const text = await res.text();
        css += text.replace(/url\(\s*(['"]?)([^'")]+)\1\s*\)/g, (m, q, ref) =>
          ref.startsWith('data:') ? m : 'url("' + abs(ref, url) + '")') + '\n';
      } catch (e) { /* a missing stylesheet must not stop the book */ }
    }
    let formatted = '';
    try { formatted = css && window.TtuCss ? TtuCss.formatBookCss(css, '#content') : ''; } catch (e) { formatted = ''; }
    $('book-style').textContent = formatted;
  }

  /** Fetches every chapter, a few at a time, keeping spine order. A chapter that fails becomes a small inline note. */
  async function fetchAll(onProgress) {
    const out = new Array(state.spine.length);
    let next = 0, done = 0;
    async function worker() {
      while (next < out.length) {
        const i = next++;
        try { out[i] = { frag: await fetchChapter(i) }; } catch (e) { out[i] = { error: e.message }; }
        onProgress(++done, out.length);
      }
    }
    await Promise.all(Array.from({ length: Math.min(6, out.length) }, worker));
    return out;
  }

  function buildChapters(results) {
    const els = results.map((r, i) => {
      const el = document.createElement('div');
      el.className = 'ttu-chapter';
      el.dataset.chapter = String(i);
      if (r.frag) el.appendChild(r.frag);
      else {
        // The note is a pseudo-element, so it is not text and never counted.
        const note = document.createElement('div');
        note.className = 'ttu-chapter-error';
        note.dataset.note = 'Could not load ' + state.spine[i] + ' (' + r.error + ')';
        el.appendChild(note);
      }
      return el;
    });
    content.replaceChildren(...els);
    state.chapters = els.map((el) => ({ el, nodes: [], offs: new Map(), cum: new Map(), text: '', count: 0, before: 0 }));
    indexChapters();
  }

  function imagesSettled() {
    const imgs = Array.from(content.querySelectorAll('img')).filter((im) => !im.complete);
    return Promise.race([
      Promise.all(imgs.map((im) => new Promise((r) => { im.onload = im.onerror = r; }))),
      new Promise((r) => setTimeout(r, 3000)),
    ]);
  }

  // ── geometry and paging ───────────────────────────────────────────────────

  const vertical = () => state.settings.vertical;
  const linePx = () => state.settings.fontSize * state.settings.lineHeight;

  /** Pixels left to scroll towards the end. Vertical scrollLeft runs from 0 to negative. */
  const remaining = () => (vertical()
    ? viewport.scrollWidth - viewport.clientWidth - Math.abs(viewport.scrollLeft)
    : viewport.scrollHeight - viewport.clientHeight - viewport.scrollTop);
  const atEnd = () => remaining() < 2;
  const atStart = () => (vertical() ? Math.abs(viewport.scrollLeft) < 2 : viewport.scrollTop < 2);

  /** One page, less one line so a line cut by the edge is shown whole on the next page. */
  function step(dir) {
    if (vertical()) viewport.scrollBy({ left: -dir * (viewport.clientWidth - linePx()), behavior: 'instant' });
    else viewport.scrollBy({ top: dir * (viewport.clientHeight - linePx()), behavior: 'instant' });
  }

  function next() {
    clearHighlight();
    if (atEnd()) flash('End of book'); else step(1);
    userMoved();
  }

  function prev() {
    clearHighlight();
    if (!atStart()) step(-1);
    userMoved();
  }

  /** Puts [rect] (viewport coordinates) at the reading start edge. */
  function bringToStart(rect) {
    if (vertical()) viewport.scrollLeft += rect.right - (viewport.clientWidth - 8);
    else viewport.scrollTop += rect.top - 8;
  }

  /** Scrolls chapter [i] to [offset] (its start when 0 or the chapter has no text there). */
  function scrollToOffset(i, offset) {
    const el = chapterEl(i);
    if (!el) return;
    const p = offset ? chapterPoint(i, offset) : null;
    let rect = null;
    if (p) {
      const r = document.createRange();
      r.setStart(p.node, p.offset);
      r.setEnd(p.node, Math.min(p.node.data.length, p.offset + 1));
      rect = r.getBoundingClientRect();
      if (!rect.width && !rect.height) rect = null;
    }
    if (!rect && i === 0) { if (vertical()) viewport.scrollLeft = 0; else viewport.scrollTop = 0; return; }
    bringToStart(rect || el.getBoundingClientRect());
  }

  function scrollToFragment(i, id) {
    const el = chapterEl(i);
    if (!el) return;
    let target = null;
    try { target = id ? el.querySelector('#' + CSS.escape(id)) : null; } catch (e) { target = null; }
    bringToStart((target || el).getBoundingClientRect());
  }

  /** Moves to chapter [i]: its start, a fragment in it, or an offset. */
  function goToChapter(i, at) {
    if (!chapterEl(i)) return false;
    clearHighlight();
    if (at && at.fragment) scrollToFragment(i, at.fragment);
    else scrollToOffset(i, at && at.offset ? at.offset : 0);
    state.anchor = null;
    updateProgress();
    return true;
  }

  /** {chapter, offset} of the first character at the reading start of the viewport. */
  function firstVisibleOffset(fast) {
    // The bars and dialogs sit over the text; take them out of hit-testing while probing.
    const overlays = ['topbar', 'bottombar', 'toc', 'settings', 'message'].map($).filter((e) => !e.classList.contains('hidden'));
    overlays.forEach((e) => { e.style.visibility = 'hidden'; });
    try { return probeFirstVisible(fast); } finally { overlays.forEach((e) => { e.style.visibility = ''; }); }
  }

  /** Whether the character at (node, offset) is on screen. */
  function charOnScreen(node, offset) {
    const o = Math.min(offset, node.data.length - 1);
    if (o < 0) return false;
    const b = charRect(node, o);
    return !!b && b.right > 0 && b.left < viewport.clientWidth && b.bottom > 0 && b.top < viewport.clientHeight;
  }

  /** [fast]: only the caret probes (no fallback scan); returns null when they miss. Used per frame by the counter. */
  function probeFirstVisible(fast) {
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
        const i = chapterOf(c.startContainer);
        const o = i >= 0 ? chapterOffset(i, c.startContainer, c.startOffset) : -1;
        // Over an image the caret lands on the nearest text, which may be off screen.
        if (o >= 0 && charOnScreen(c.startContainer, c.startOffset)) return { chapter: i, offset: o, node: c.startContainer, nodeOffset: c.startOffset };
      }
    }
    if (fast) return null;
    // Fall back to chapters whose box meets the viewport (never the whole book's text): the first text node of
    // one that is on screen, or the chapter's start when it has none on screen (a cover image).
    const W = viewport.clientWidth, H = viewport.clientHeight;
    for (let i = 0; i < state.chapters.length; i++) {
      const cb = state.chapters[i].el.getBoundingClientRect();
      if (!(cb.right > 0 && cb.left < W && cb.bottom > 0 && cb.top < H)) continue;
      for (const n of state.chapters[i].nodes) {
        const r = document.createRange();
        r.selectNodeContents(n);
        const b = r.getBoundingClientRect();
        if (b.right > 0 && b.left < W && b.bottom > 0 && b.top < H) return { chapter: i, offset: chapterOffset(i, n, 0) };
      }
      return { chapter: i, offset: 0 };
    }
    return { chapter: Math.min(state.chapter, Math.max(0, state.chapters.length - 1)), offset: 0 };
  }

  // ── progress and bookmarks ────────────────────────────────────────────────

  /** Characters explored (counted before [pos]). */
  function explored(pos) {
    const c = state.chapters[pos.chapter];
    if (!c) return 0;
    if (pos.node && c.cum.has(pos.node)) return c.before + c.cum.get(pos.node) + countChars(pos.node.data.slice(0, pos.nodeOffset));
    return c.before + countChars(c.text.slice(0, pos.offset));
  }
  const fractionOf = (n) => (state.total > 0 ? Math.min(1, Math.max(0, n / state.total)) : 0);

  /** Follows the first visible character: current chapter, bars, bottom bar readout and the character counter. */
  function updateProgress(pos) {
    if (!state.chapters.length) return null;
    pos = pos || firstVisibleOffset();
    if (pos.chapter !== state.chapter) { state.chapter = pos.chapter; updateBars(); }
    const n = explored(pos);
    $('counter').textContent = n + ' / ' + state.total + ' (' + (fractionOf(n) * 100).toFixed(2) + '%)';
    $('progress').textContent = (state.chapter + 1) + ' / ' + state.spine.length;
    return { pos, n };
  }

  /** What a bookmark of the current page saves. */
  function placeOf(cur) {
    return { chapter: cur.pos.chapter, offset: cur.pos.offset, fraction: fractionOf(cur.n) };
  }

  /** Tells the app the place auto bookmark would save, or (null) that none is pending. The app saves it when the reader leaves. */
  function reportPending(cur) {
    if (!bridge.pending) return;
    if (cur) { const at = placeOf(cur); bridge.pending(at.chapter, at.offset, at.fraction); } else bridge.pending(-1, 0, 0);
  }

  /** The bookmark button shows a filled bookmark while this page is the bookmark. */
  function setBookmarked(on) {
    const b = $('bookmark-btn');
    b.classList.toggle('set', on);
    b.setAttribute('aria-pressed', String(on));
  }

  /** Saves the current page as the bookmark, where the book reopens. */
  function bookmark(manual) {
    stopAuto();
    const cur = updateProgress();
    if (!cur) return;
    const at = placeOf(cur);
    state.bookmark = { chapter: at.chapter, offset: at.offset };
    bridge.progress(at.chapter, at.offset, at.fraction); // the app drops its pending place when it saves
    setBookmarked(true);
    queueMarker();
    if (manual) flash('Bookmarked');
  }

  /*
   * Auto bookmark fires only once the reader has stopped: scrolling (a drag, a fling, the wheel) cancels a running timer at
   * once, and the timer starts (and the app is told the pending place) only when no scroll event has come for SETTLE_MS
   * and no finger or mouse button is down. Page turns by tap, key or button jump and count as stopped right away.
   */
  const SETTLE_MS = 250;
  let autoTimer = 0;
  const stopAuto = () => { clearTimeout(autoTimer); autoTimer = 0; };

  /** A page change the reader caused. With auto bookmark on, the page becomes the bookmark once left alone. */
  function userMoved() {
    state.anchor = null;
    const cur = updateProgress();
    setBookmarked(false);
    stopAuto();
    if (!state.settings.autoBookmark) return;
    if (held()) { userScrolling = true; return; } // a finger is down: wait for the release, then for the page to settle
    reportPending(cur);
    autoTimer = setTimeout(() => bookmark(false), Math.max(0, state.settings.autoBookmarkTime) * 1000);
  }

  /** The app is going to the background: don't lose a page that was about to be auto-bookmarked. */
  function flushAutoBookmark() {
    if (autoTimer) bookmark(false);
  }

  // Scrolls by swipe or wheel are the reader's; scrolls the page makes itself (restoring, relayout) are not.
  let lastInput = 0, userScrolling = false;
  for (const ev of ['touchstart', 'touchmove', 'wheel', 'pointerdown']) {
    viewport.addEventListener(ev, () => { lastInput = Date.now(); state.anchor = null; }, { passive: true });
  }
  // A finger (touch) or a mouse/pen button is down: nothing is bookmarked until it is released.
  let touchDown = false, pointerHeld = false;
  const held = () => touchDown || pointerHeld;
  const released = () => { if (!held() && userScrolling) scheduleSettle(); };
  viewport.addEventListener('touchstart', () => { touchDown = true; }, { passive: true });
  viewport.addEventListener('pointerdown', (e) => { if (e.pointerType !== 'touch') pointerHeld = true; }, { passive: true });
  for (const ev of ['touchend', 'touchcancel']) window.addEventListener(ev, () => { touchDown = false; released(); }, { passive: true, capture: true });
  for (const ev of ['pointerup', 'pointercancel']) window.addEventListener(ev, (e) => { if (e.pointerType !== 'touch') { pointerHeld = false; released(); } }, { passive: true, capture: true });
  window.addEventListener('blur', () => { touchDown = false; pointerHeld = false; });
  // Images that finish loading after the first layout move the text; until the reader moves, hold the restored place.
  let anchorTimer = 0;
  content.addEventListener('load', () => {
    queueMarker();
    if (!state.anchor) return;
    clearTimeout(anchorTimer);
    anchorTimer = setTimeout(() => { if (state.anchor) scrollToOffset(state.anchor.chapter, state.anchor.offset); }, 100);
  }, true);

  let scrollTimer = 0, frameQueued = false;
  /** The scroll has been quiet for SETTLE_MS: a reader's move starts auto bookmark, anything else only updates the readout. */
  function settled() {
    scrollTimer = 0;
    if (held()) return; // released() comes back here
    const mine = userScrolling;
    userScrolling = false;
    if (mine) userMoved(); else updateProgress();
  }
  function scheduleSettle() {
    clearTimeout(scrollTimer);
    scrollTimer = setTimeout(settled, SETTLE_MS);
  }
  viewport.addEventListener('scroll', () => {
    // The counter and chapter readout follow the scroll live: at most one update per frame.
    if (!frameQueued) {
      frameQueued = true;
      requestAnimationFrame(() => {
        frameQueued = false;
        if (!state.chapters.length) return;
        const pos = firstVisibleOffset(true);
        if (pos) updateProgress(pos);
      });
    }
    if (Date.now() - lastInput < 1500) userScrolling = true;
    if (userScrolling) stopAuto(); // the reader is moving, so the page about to be bookmarked is not the one they stay on
    scheduleSettle();
  }, { passive: true });

  // ── the bookmark marker ───────────────────────────────────────────────────

  const marker = $('bookmark-marker');
  let markerQueued = false;
  /** Re-places the marker at the next frame (one Range rect): after the bookmark moves or anything reflows the text. */
  function queueMarker() {
    if (markerQueued) return;
    markerQueued = true;
    requestAnimationFrame(() => { markerQueued = false; placeMarker(); });
  }

  /** Client rect of the first drawn character at or after [offset] in chapter [i] (skips collapsed whitespace), or null. */
  function bookmarkRect(i, offset) {
    const c = state.chapters[i];
    if (!c) return null;
    let left = 200; // characters to try
    for (const n of c.nodes) {
      const o = c.offs.get(n);
      if (offset >= o + n.data.length) continue;
      for (let k = Math.max(0, offset - o); k < n.data.length && left-- > 0; k++) {
        const r = charRect(n, k);
        if (r && (r.width || r.height)) return r;
      }
      if (left <= 0) break;
    }
    return null;
  }

  /**
   * The ribbon sits in the margin before the bookmarked character: above its column (vertical) or left of its line
   * (horizontal), inside the scrolling viewport so it moves with the text. It shrinks with the margin instead of
   * touching the glyphs.
   */
  function placeMarker() {
    const b = state.bookmark;
    const r = b && state.chapters.length ? bookmarkRect(b.chapter, b.offset) : null;
    if (!r) { marker.classList.add('hidden'); return; }
    const cs = getComputedStyle(content), box = content.getBoundingClientRect(), vp = viewport.getBoundingClientRect();
    const v = vertical();
    const pad = parseFloat(v ? cs.paddingTop : cs.paddingLeft) || 0;
    const gap = pad >= 24 ? 4 : 2;
    const size = Math.min(20, pad - gap);
    if (size < 6) { marker.classList.add('hidden'); return; }
    // Viewport coordinates of the ribbon's top-left corner, then scroll-content coordinates (scrollLeft is negative when vertical).
    const x = v ? (r.left + r.right) / 2 - size / 2 : box.left + pad - gap - size;
    const y = v ? box.top + pad - gap - size : (r.top + r.bottom) / 2 - size / 2;
    marker.style.width = marker.style.height = size + 'px';
    marker.style.left = Math.round(x - vp.left + viewport.scrollLeft) + 'px';
    marker.style.top = Math.round(y - vp.top + viewport.scrollTop) + 'px';
    marker.classList.remove('hidden');
  }
  window.addEventListener('resize', queueMarker);
  if (document.fonts && document.fonts.addEventListener) document.fonts.addEventListener('loadingdone', queueMarker);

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
    if (longPressed) { longPressed = false; return; } // the release of a long press is not a tap
    if (sheetOpen()) return;
    if (picking()) {
      // Pick mode: a tap on text toggles its sentence, a tap on blank space ends the mode. Never a lookup, bars or link.
      const at = charAt(e.clientX, e.clientY);
      if (at) togglePick(at); else endPick();
      return;
    }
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
    const first = textNodes(root)[0];
    bridge.tap(blockText(root), index, first ? textBefore(first, 0) : '', r.left, r.top, r.right, r.bottom);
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

  // ── selecting text ────────────────────────────────────────────────────────

  // Mirrors Sentences.kt: sentences end at 。！？!? and closing quotes/brackets after them; a line break ends one too. A run
  // of …/‥ ends one only before the end of the text or whitespace (それは……たしかに is one sentence), or after a 。！？ mark.
  const TERMINAL = '。．！？!?…‥';
  const CLOSERS = "」』）】〕》〉)]}”’\"'";
  const ELLIPSIS = '…‥';
  const terminalEnds = (text, p) => {
    if (!ELLIPSIS.includes(text[p])) return true;
    if (p + 1 < text.length && ELLIPSIS.includes(text[p + 1])) return false;
    let s = p;
    while (s > 0 && ELLIPSIS.includes(text[s - 1])) s--;
    if (s > 0 && TERMINAL.includes(text[s - 1])) return true;
    let q = p + 1;
    if (q < text.length && TERMINAL.includes(text[q])) return false;
    while (q < text.length && CLOSERS.includes(text[q])) q++;
    return q >= text.length || /\s/.test(text[q]);
  };
  const endsSentenceAt = (text, i) => {
    let k = i;
    while (k >= 0 && CLOSERS.includes(text[k])) k--;
    return k >= 0 && TERMINAL.includes(text[k]) && terminalEnds(text, k);
  };
  /** [start, end) of the sentence containing [index] in [text] ([0, 0] for empty text). */
  function sentenceBounds(text, index) {
    if (!text) return [0, 0];
    const i = clamp(index, 0, text.length - 1);
    let start = i;
    while (start > 0) {
      const prev = text[start - 1];
      if (prev === '\n') break;
      if (endsSentenceAt(text, start - 1)) break;
      start--;
    }
    let end = i;
    while (end < text.length && text[end] !== '\n' && !(TERMINAL.includes(text[end]) && terminalEnds(text, end))) end++;
    while (end < text.length && TERMINAL.includes(text[end])) end++;
    while (end < text.length && CLOSERS.includes(text[end])) end++;
    while (start < end && /\s/.test(text[start])) start++;
    return [start, end];
  }

  const blockOf = (node) => {
    const el = node.nodeType === Node.TEXT_NODE ? node.parentElement : node;
    const b = el && el.closest(BLOCKS);
    return b && content.contains(b) ? b : content;
  };

  /**
   * The book text before (node, offset), where node is a counted text node: at most CONTEXT_CHARS characters, without
   * furigana, '\n' between blocks, crossing paragraphs and chapters. Walks backwards and stops once it has enough,
   * so it costs about CONTEXT_CHARS characters of text whatever the book's size. Only called on a tap.
   */
  function textBefore(node, offset) {
    const walker = document.createTreeWalker(content, NodeFilter.SHOW_TEXT, {
      acceptNode(n) {
        return n.parentElement && n.parentElement.closest('rt,rp') ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_ACCEPT;
      },
    });
    walker.currentNode = node;
    const parts = []; // last piece first
    let len = 0, block = blockOf(node), data = node.data.slice(0, offset);
    for (let n = node; ; ) {
      if (data && !(/^\s*$/.test(data) && data.includes('\n'))) { // markup indentation between blocks is not text
        const b = blockOf(n);
        if (b !== block && len) { parts.push('\n'); len++; }
        block = b;
        parts.push(data.slice(-(CONTEXT_CHARS - len)));
        len += parts[parts.length - 1].length;
      }
      if (len >= CONTEXT_CHARS) break;
      n = walker.previousNode();
      if (!n) break;
      data = n.data;
    }
    return parts.reverse().join('').slice(-CONTEXT_CHARS);
  }

  /** (node, offset) at ruby-free [target] in [root], as a range start (so the start of a node is not the end of the one before). */
  function startPoint(root, target) {
    let total = 0;
    for (const n of textNodes(root)) {
      if (target < total + n.data.length) return { node: n, offset: target - total };
      total += n.data.length;
    }
    return pointAt(root, target);
  }

  /** The sentence around (node, offset): {block, start, end, range} (ruby-free offsets in block), or null when that is not book text. */
  function sentenceAt(node, offset) {
    if (node.nodeType !== Node.TEXT_NODE || !content.contains(node) || node.parentElement.closest('rt,rp')) return null;
    const root = blockOf(node);
    const index = offsetOf(root, node, offset);
    if (index < 0) return null;
    const [a, b] = sentenceBounds(blockText(root), index);
    if (b <= a) return null;
    const s = startPoint(root, a), e = pointAt(root, b);
    if (!s || !e) return null;
    const range = document.createRange();
    range.setStart(s.node, s.offset);
    range.setEnd(e.node, e.offset);
    return { block: root, start: a, end: b, range };
  }

  // ── picking sentences ─────────────────────────────────────────────────────
  //
  // A long press picks the sentence under the finger and starts pick mode (no native selection: the page keeps
  // user-select off and the app consumes the long click). While picking, a tap on book text toggles its sentence, a tap
  // on blank space ends the mode, and a bar at the bottom offers Translate, Copy and ✕. The picks are painted with the
  // CSS Custom Highlight API, so the text is never touched.

  const LONG_PRESS_MS = 400;
  const pick = { items: [], copyTimer: 0, on: false }; // items: [{block, start, end, range}] in document order
  const picking = () => pick.items.length > 0;
  const call = (name, ...args) => { if (bridge[name]) bridge[name](...args); };

  const sameSentence = (a, b) => a.block === b.block && a.start === b.start;

  /** The picked text: sentences in document order, without furigana; the same paragraph joined directly, others by a line break. */
  function pickedText() {
    let out = '', last = null;
    for (const it of pick.items) {
      if (last && it.block !== last) out += '\n';
      last = it.block;
      out += blockText(it.block).slice(it.start, it.end);
    }
    return out;
  }

  function renderPick() {
    if (window.CSS && CSS.highlights) {
      if (picking()) CSS.highlights.set('shiori-pick', new Highlight(...pick.items.map((it) => it.range)));
      else CSS.highlights.delete('shiori-pick');
    }
    const n = pick.items.length;
    if (pick.on !== (n > 0)) { pick.on = n > 0; call('picking', pick.on); }
    $('pickbar').classList.toggle('hidden', !n);
    if (!pick.copyTimer) $('pick-count').textContent = n === 1 ? '1 sentence' : n + ' sentences';
  }

  function endPick() {
    pick.items = [];
    clearTimeout(pick.copyTimer);
    pick.copyTimer = 0;
    renderPick();
  }

  /** Adds the sentence at [hit] to the picks, or removes it when it is already picked; the last removal ends pick mode. */
  function togglePick(hit) {
    const s = sentenceAt(hit.node, hit.offset);
    if (!s) return;
    const at = pick.items.findIndex((it) => sameSentence(it, s));
    if (at >= 0) pick.items.splice(at, 1);
    else {
      pick.items.push(s);
      pick.items.sort((a, b) => a.range.compareBoundaryPoints(Range.START_TO_START, b.range));
    }
    renderPick();
  }

  function startPick(hit) {
    clearHighlight();
    if (barsShown()) toggleBars(false);
    const first = !picking();
    togglePick(hit);
    if (first && picking()) call('haptic');
  }

  // A still press of 400 ms on book text, or the contextmenu Android's WebView fires on a long press.
  let press = null, longPressed = false;
  const stopPress = () => { if (press) clearTimeout(press.timer); press = null; };
  function longPress(x, y) {
    const hit = charAt(x, y);
    if (!hit) return false;
    longPressed = true;
    startPick(hit);
    return true;
  }
  viewport.addEventListener('pointerdown', (e) => {
    stopPress();
    longPressed = false;
    if (e.button > 0 || sheetOpen()) return;
    press = { x: e.clientX, y: e.clientY, timer: setTimeout(() => { const p = press; press = null; if (p) longPress(p.x, p.y); }, LONG_PRESS_MS) };
  }, { passive: true });
  viewport.addEventListener('pointermove', (e) => {
    if (press && (Math.abs(e.clientX - press.x) > 10 || Math.abs(e.clientY - press.y) > 10)) stopPress();
  }, { passive: true });
  for (const ev of ['pointerup', 'pointercancel']) viewport.addEventListener(ev, stopPress, { passive: true });
  viewport.addEventListener('contextmenu', (e) => {
    e.preventDefault();
    if (press && !longPressed && longPress(press.x, press.y)) stopPress();
  });

  function followLink(href) {
    if (!href.startsWith(state.base)) return;
    const path = decodeURIComponent(href.slice(state.base.length).split('#')[0]);
    const frag = href.includes('#') ? decodeURIComponent(href.split('#')[1]) : null;
    const i = state.spine.indexOf(path);
    if (i >= 0 && goToChapter(i, { fragment: frag })) userMoved();
  }

  // ── bars, contents, settings ──────────────────────────────────────────────

  const barsShown = () => !$('topbar').classList.contains('hidden');
  function toggleBars(show) {
    const on = show === undefined ? !barsShown() : show;
    if (on && picking()) return; // the pick bar owns the bottom of the screen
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
    $('prev-ch').disabled = state.chapter === 0;
    $('next-ch').disabled = state.chapter >= state.spine.length - 1;
  }

  // ── bottom sheets ─────────────────────────────────────────────────────────
  // A sheet is `hidden` (display: none), `open` (shown) or `closing` (sliding out for 200 ms, then hidden again).

  const sheetOpen = () => SHEETS.some((id) => { const c = $(id).classList; return !c.contains('hidden') && !c.contains('closing'); });
  const reduceMotion = () => !!window.matchMedia && matchMedia('(prefers-reduced-motion: reduce)').matches;
  const sheetOpener = {};

  /** Slides the sheet up and focuses [focus] (default: its first control); closing returns focus to [opener]. */
  function openSheet(id, opener, focus) {
    const el = $(id);
    clearTimeout(el._timer);
    el.classList.remove('closing', 'hidden');
    el.querySelector('.panel').style.transform = '';
    void el.offsetWidth; // the slide starts from the closed position
    el.classList.add('open');
    sheetOpener[id] = opener;
    (focus || el.querySelector('button')).focus({ preventScroll: true });
  }

  function closeSheet(id, restoreFocus = true) {
    const el = $(id);
    if (el.classList.contains('hidden') || el.classList.contains('closing')) return false;
    const panel = el.querySelector('.panel');
    panel.style.transition = '';
    panel.style.transform = '';
    el.classList.remove('open');
    el.classList.add('closing');
    const done = () => { el.classList.remove('closing'); el.classList.add('hidden'); };
    if (reduceMotion()) done(); else el._timer = setTimeout(done, 210);
    const opener = sheetOpener[id];
    if (restoreFocus && opener && !opener.closest('.hidden')) opener.focus({ preventScroll: true });
    return true;
  }

  function closeSheets() {
    let any = false;
    for (const id of SHEETS) any = closeSheet(id) || any;
    return any;
  }

  for (const id of SHEETS) {
    const el = $(id);
    el.addEventListener('click', (e) => { if (e.target === el) closeSheet(id); });
    // A downward drag on the handle and heading closes the sheet, like the platform's bottom sheet.
    const panel = el.querySelector('.panel'), head = el.querySelector('.sheet-head');
    let drag = null;
    head.addEventListener('pointerdown', (e) => {
      if (e.button > 0) return;
      drag = { y: e.clientY, t: performance.now(), dy: 0 };
      head.setPointerCapture(e.pointerId);
      panel.style.transition = 'none';
    });
    head.addEventListener('pointermove', (e) => {
      if (!drag) return;
      drag.dy = Math.max(0, e.clientY - drag.y);
      panel.style.transform = 'translateY(' + drag.dy + 'px)';
    });
    const release = () => {
      if (!drag) return;
      const d = drag;
      drag = null;
      panel.style.transition = '';
      const quick = d.dy / Math.max(1, performance.now() - d.t) > 0.5; // px per ms
      if (d.dy > 80 || (d.dy > 24 && quick)) closeSheet(id); else panel.style.transform = '';
    };
    head.addEventListener('pointerup', release);
    head.addEventListener('pointercancel', release);
    // Focus stays in an open sheet.
    el.addEventListener('keydown', (e) => {
      if (e.key !== 'Tab') return;
      const items = Array.from(el.querySelectorAll('button:not(:disabled)')).filter((b) => !b.closest('.hidden'));
      if (!items.length) return;
      const at = items.indexOf(document.activeElement);
      const next = e.shiftKey ? (at <= 0 ? items.length - 1 : at - 1) : (at + 1) % items.length;
      e.preventDefault();
      items[next].focus();
    });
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
      b.style.paddingInlineStart = 16 + 16 * (t.depth || 0) + 'px';
      if (t.spineIndex <= state.chapter) current = b;
      b.addEventListener('click', (ev) => {
        ev.stopPropagation();
        closeSheet('toc', false);
        toggleBars(false);
        if (goToChapter(t.spineIndex, { fragment: t.fragment })) userMoved();
      });
      list.appendChild(b);
    }
    if (current) { current.classList.add('current'); current.setAttribute('aria-current', 'true'); }
    openSheet('toc', $('toc-btn'), current || list.firstChild);
    // Centre the current chapter; measured after the sheet is laid out, without scrolling anything else.
    if (current) list.scrollTop = current.offsetTop - (list.clientHeight - current.offsetHeight) / 2;
  }

  /** Whether the stored theme is one we know; anything else follows the phone. */
  const themeSetting = () => (state.settings.theme === 'dark' || state.settings.theme === 'light' ? state.settings.theme : 'system');
  /** The theme the page is drawn in: the setting, or the phone's mode for 'system'. */
  const resolvedTheme = () => (themeSetting() === 'system' ? (state.systemDark ? 'dark' : 'light') : themeSetting());

  function renderSettings() {
    const s = state.settings;
    $('size-val').textContent = s.fontSize + ' px';
    $('line-val').textContent = s.lineHeight.toFixed(2);
    $('time-val').textContent = s.autoBookmarkTime + ' s';
    $('auto-time-row').classList.toggle('hidden', !s.autoBookmark);
    $('auto-switch').setAttribute('aria-checked', String(!!s.autoBookmark));
    const on = new Set([s.vertical ? 'vertical' : 'horizontal', s.sans ? 'sans' : 'serif', themeSetting()]);
    document.querySelectorAll('#settings [data-on]').forEach((b) => {
      const sel = on.has(b.dataset.on);
      b.classList.toggle('on', sel);
      b.setAttribute('aria-pressed', String(sel));
    });
  }

  function showSettings() {
    renderSettings();
    openSheet('settings', $('settings-btn'), $('settings').querySelector('[data-act]'));
  }

  const ACTIONS = {
    'size-': (s) => { s.fontSize = clamp(s.fontSize - 1, 12, 48); },
    'size+': (s) => { s.fontSize = clamp(s.fontSize + 1, 12, 48); },
    'line-': (s) => { s.lineHeight = clamp(Math.round((s.lineHeight - 0.05) * 100) / 100, 1.2, 2.5); },
    'line+': (s) => { s.lineHeight = clamp(Math.round((s.lineHeight + 0.05) * 100) / 100, 1.2, 2.5); },
    vertical: (s) => { s.vertical = true; },
    horizontal: (s) => { s.vertical = false; },
    serif: (s) => { s.sans = false; },
    sans: (s) => { s.sans = true; },
    system: (s) => { s.theme = 'system'; },
    dark: (s) => { s.theme = 'dark'; },
    light: (s) => { s.theme = 'light'; },
    'auto-on': (s) => { s.autoBookmark = true; },
    'auto-off': (s) => { s.autoBookmark = false; stopAuto(); reportPending(null); },
    'auto-toggle': (s) => { ACTIONS[s.autoBookmark ? 'auto-off' : 'auto-on'](s); },
    'time-': (s) => { s.autoBookmarkTime = clamp(s.autoBookmarkTime - 1, 1, 30); },
    'time+': (s) => { s.autoBookmarkTime = clamp(s.autoBookmarkTime + 1, 1, 30); },
  };

  /** Re-lays the page out, keeping the reader on the same character. */
  function applySettings(save, keep = state.chapters.length ? firstVisibleOffset() : null) {
    const s = state.settings;
    document.body.className = [s.vertical ? 'vertical' : 'horizontal', resolvedTheme(), s.sans ? 'sans' : ''].join(' ').trim();
    document.documentElement.style.setProperty('--font-size', s.fontSize + 'px');
    document.documentElement.style.setProperty('--line', String(s.lineHeight));
    updateBars();
    renderSettings();
    if (keep) scrollToOffset(keep.chapter, keep.offset);
    if (save) bridge.saveSettings(JSON.stringify(s));
    updateProgress();
    queueMarker();
  }

  const button = (id, fn) => $(id).addEventListener('click', (e) => { e.stopPropagation(); fn(); });
  button('back', () => bridge.close());
  button('pick-translate', () => call('translateWith', pickedText()));
  button('pick-copy', () => {
    call('copyText', pickedText());
    $('pick-count').textContent = 'Copied';
    clearTimeout(pick.copyTimer);
    pick.copyTimer = setTimeout(() => { pick.copyTimer = 0; renderPick(); }, 1200);
  });
  button('pick-close', endPick);
  button('toc-btn', showToc);
  /** Changes a setting, measuring the reading position BEFORE the change (the probe depends on the layout). */
  const change = (fn) => () => {
    const keep = state.chapters.length ? firstVisibleOffset() : null;
    fn(state.settings);
    applySettings(true, keep);
  };
  button('bookmark-btn', () => bookmark(true));
  button('settings-btn', showSettings);
  document.querySelectorAll('#settings [data-act]').forEach((b) =>
    b.addEventListener('click', (e) => { e.stopPropagation(); change(ACTIONS[b.dataset.act])(); }));
  button('prev-ch', () => { if (goToChapter(state.chapter - 1)) userMoved(); });
  button('next-ch', () => { if (goToChapter(state.chapter + 1)) userMoved(); });

  /** A short message; [ms] 0 keeps it up until hideMessage(). */
  let flashTimer = 0;
  function flash(text, ms = 2200) {
    const m = $('message');
    m.textContent = text;
    m.classList.remove('hidden');
    clearTimeout(flashTimer);
    if (ms) flashTimer = setTimeout(() => m.classList.add('hidden'), ms);
  }
  const hideMessage = () => { clearTimeout(flashTimer); $('message').classList.add('hidden'); };

  // Keyboard (desktop testing; the app forwards gamepad keys as next/prev itself).
  document.addEventListener('keydown', (e) => {
    if (e.key === 'Escape' && picking()) { endPick(); return; }
    if (barsShown() || sheetOpen()) {
      if (e.key === 'Escape') {
        if (sheetOpen()) closeSheets();
        else toggleBars(false);
      }
      return;
    }
    const fwd = vertical() ? ['ArrowLeft', 'PageDown', ' '] : ['ArrowDown', 'PageDown', ' '];
    const back = vertical() ? ['ArrowRight', 'PageUp'] : ['ArrowUp', 'PageUp'];
    if (fwd.includes(e.key)) { e.preventDefault(); next(); }
    else if (back.includes(e.key)) { e.preventDefault(); prev(); }
  });

  // ── entry points for the app ──────────────────────────────────────────────

  let initToken = 0;
  window.Reader = {
    /**
     * config: {base, spine:[path], styles:[path], toc:[{title,spineIndex,fragment,depth}], title,
     *          chapter, offset (the bookmark), settings, systemDark (the phone is in dark mode: what theme 'system' means)}
     */
    async init(config) {
      const token = ++initToken;
      Object.assign(state, {
        base: config.base, spine: config.spine, toc: config.toc || [], title: config.title || '',
        chapters: [], total: 0, anchor: null,
      });
      Object.assign(state.settings, config.settings || {});
      state.systemDark = config.systemDark !== false;
      content.replaceChildren();
      marker.classList.add('hidden');
      $('counter').textContent = '';
      applySettings(false);
      await loadBookStyles(config.styles);
      const chapter = Math.max(0, Math.min(config.chapter || 0, state.spine.length - 1));
      const offset = config.offset || 0;
      state.chapter = chapter;
      state.bookmark = { chapter, offset };
      placeMarker(); // no chapters yet: hides it while the book loads
      flash('Loading…', 0);
      const results = await fetchAll((n, total) => { if (token === initToken) flash('Loading… ' + n + ' / ' + total, 0); });
      if (token !== initToken) return;
      buildChapters(results);
      await imagesSettled();
      if (token !== initToken) return;
      hideMessage();
      scrollToOffset(chapter, offset);
      state.anchor = { chapter, offset };
      updateBars();
      updateProgress();
      setBookmarked(true);
      placeMarker();
      if (!state.settings.hintShown) {
        state.settings.hintShown = true;
        bridge.saveSettings(JSON.stringify(state.settings));
        flash(HINT, 6000);
      }
    },
    next, prev, highlight, clearHighlight, flushAutoBookmark,
    bookmark: () => bookmark(true),
    /** Back / B: ends pick mode, then closes a sheet, then the bars; returns false when nothing was open. */
    back() {
      if (picking()) { endPick(); return true; }
      if (sheetOpen()) { closeSheets(); return true; }
      if (barsShown()) { toggleBars(false); return true; }
      return false;
    },
    toggleBars: () => toggleBars(),
    goTo: (chapter, offset) => goToChapter(chapter, { offset }),
    // For tests.
    _state: state, _firstVisibleOffset: firstVisibleOffset, _sentenceBounds: sentenceBounds, _pickedText: pickedText, _textOf: () => blockText(content),
  };
  bridge.ready();
})();
